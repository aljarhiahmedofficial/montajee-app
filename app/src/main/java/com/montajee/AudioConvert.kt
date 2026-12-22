package com.montajee

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Target of a conversion: receives 16-bit interleaved PCM and writes the chosen container. */
data class ConvertParams(
    val format: String,
    val bitrateKbps: Int,
    val sampleRate: Int,
    val mono: Boolean,
) {
    companion object {
        const val MP3 = "mp3"
        const val WAV = "wav"
        const val M4A = "m4a"
    }
}

/**
 * Decodes any audio track (from an audio or video file) to PCM and re-encodes it in the
 * requested format. No FFmpeg: MP3 through the bundled LAME port, WAV written directly,
 * AAC/M4A through the platform encoder.
 */
object AudioConvert {

    fun convert(
        ctx: Context,
        src: Uri,
        out: File,
        p: ConvertParams,
        cancelled: () -> Boolean,
        onProgress: (Int) -> Unit,
    ) {
        val ex = MediaExtractor()
        var dec: MediaCodec? = null
        var sink: Sink? = null
        try {
            ex.setDataSource(ctx, src, null)
            var track = -1
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) { track = i; fmt = f; break }
            }
            if (track < 0 || fmt == null) error("لا يوجد مسار صوتي في هذا الملف.")
            ex.selectTrack(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            val srcRate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            val srcCh = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L

            val outRate = p.sampleRate
            val outCh = if (p.mono) 1 else 2
            sink = when (p.format) {
                ConvertParams.WAV -> WavSink(out, outRate, outCh)
                ConvertParams.MP3 -> Mp3Sink(out, outRate, outCh, p.bitrateKbps)
                else -> AacSink(out, outRate, outCh, p.bitrateKbps)
            }
            val mixer = Mixer(srcRate, srcCh, outRate, outCh)

            dec = MediaCodec.createDecoderByType(mime)
            dec.configure(fmt, null, null, 0)
            dec.start()

            val info = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawOutputEos = false
            // حماية من التعليق: لو مفيش تقدم خالص، بنوقف برسالة واضحة بدل ما الشاشة تفضل معلقة.
            val started = System.currentTimeMillis()
            val maxTotalMs = if (durUs > 0) (durUs / 1000) * 4 + 60_000 else 180_000
            var lastProgressAt = started
            var lastPct = -1
            while (!sawOutputEos) {
                if (cancelled()) error("أُلغي التحويل.")
                val now = System.currentTimeMillis()
                if (now - started > maxTotalMs) error("التحويل واقف من غير سبب واضح. جرّب صيغة تانية أو ملف أقصر.")
                if (now - lastProgressAt > 20_000) error("الملف ده مش مدعوم أو الكوديك مش قادر يقراه. جرّب ملف تاني.")
                if (!sawInputEos) {
                    val inIdx = dec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = dec.getInputBuffer(inIdx)!!
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0) {
                            dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEos = true
                        } else {
                            dec.queueInputBuffer(inIdx, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val outIdx = dec.dequeueOutputBuffer(info, 10_000)
                if (outIdx >= 0) {
                    val buf = dec.getOutputBuffer(outIdx)!!
                    if (info.size > 0) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val sh = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val pcm = ShortArray(sh.remaining())
                        sh.get(pcm)
                        val converted = mixer.process(pcm, pcm.size)
                        if (converted.isNotEmpty()) sink.write(converted, converted.size)
                        if (durUs > 0) {
                            val pct = ((info.presentationTimeUs * 100) / durUs).toInt().coerceIn(0, 99)
                            if (pct != lastPct) { lastPct = pct; lastProgressAt = System.currentTimeMillis(); onProgress(pct) }
                        } else lastProgressAt = System.currentTimeMillis()
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) sawOutputEos = true
                    dec.releaseOutputBuffer(outIdx, false)
                }
            }
            sink.finish()
        } catch (t: Throwable) {
            try { sink?.abort() } catch (_: Throwable) {}
            try { out.delete() } catch (_: Throwable) {}
            throw t
        } finally {
            try { dec?.stop() } catch (_: Throwable) {}
            try { dec?.release() } catch (_: Throwable) {}
            try { ex.release() } catch (_: Throwable) {}
        }
    }

    /** Linear resampler plus channel folding, carrying its state between buffers. */
    private class Mixer(private val inRate: Int, private val inCh: Int, private val outRate: Int, private val outCh: Int) {
        private var pos = 0.0
        private var prev: FloatArray = FloatArray(0)
        private val step = if (outRate > 0 && inRate > 0) inRate.toDouble() / outRate else 1.0

        fun process(input: ShortArray, count: Int): ShortArray {
            val frames = count / inCh.coerceAtLeast(1)
            if (frames <= 0) return ShortArray(0)
            // fold to the output channel count
            val mono = FloatArray(frames)
            for (i in 0 until frames) {
                var acc = 0f
                for (c in 0 until inCh) acc += input[i * inCh + c].toFloat()
                mono[i] = acc / inCh
            }
            val channelData = if (outCh == 1) {
                mono
            } else {
                FloatArray(frames * 2).also { d ->
                    for (i in 0 until frames) {
                        val v = mono[i]
                        if (inCh == 1) { d[i * 2] = v; d[i * 2 + 1] = v } else {
                            d[i * 2] = input[i * inCh].toFloat()
                            d[i * 2 + 1] = input[i * inCh + 1].toFloat()
                        }
                    }
                }
            }
            val frameCh = if (outCh == 1) 1 else 2
            if (step == 1.0) {
                prev = FloatArray(0)
                val o = ShortArray(frames * frameCh)
                for (i in 0 until o.size) o[i] = channelData[i].toInt().coerceIn(-32768, 32767).toShort()
                return o
            }
            val all = FloatArray(prev.size + channelData.size)
            System.arraycopy(prev, 0, all, 0, prev.size)
            System.arraycopy(channelData, 0, all, prev.size, channelData.size)
            val totalFrames = all.size / frameCh
            val outFrames = ArrayList<Float>()
            while (true) {
                val idx = pos.toInt()
                if (idx + 1 >= totalFrames) break
                val frac = (pos - idx).toFloat()
                for (c in 0 until frameCh) {
                    val a = all[idx * frameCh + c]
                    val b = all[(idx + 1) * frameCh + c]
                    outFrames.add(a + (b - a) * frac)
                }
                pos += step
            }
            // keep the tail for the next round
            val consumedFrames = pos.toInt().coerceAtMost(totalFrames)
            val tailStart = consumedFrames * frameCh
            prev = all.copyOfRange(tailStart.coerceAtMost(all.size), all.size)
            pos -= consumedFrames
            val o = ShortArray(outFrames.size)
            for (i in o.indices) o[i] = outFrames[i].toInt().coerceIn(-32768, 32767).toShort()
            return o
        }
    }

    private interface Sink {
        fun write(pcm: ShortArray, count: Int)
        fun finish()
        fun abort()
    }

    private class WavSink(file: File, private val rate: Int, private val channels: Int) : Sink {
        private val raf = RandomAccessFile(file, "rw")
        private var dataBytes = 0L
        private var finished = false

        init {
            raf.setLength(0)
            writeHeader(0)
        }

        private fun writeHeader(dataLen: Long) {
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray())
            h.putInt((36 + dataLen).toInt())
            h.put("WAVE".toByteArray())
            h.put("fmt ".toByteArray())
            h.putInt(16)
            h.putShort(1)
            h.putShort(channels.toShort())
            h.putInt(rate)
            h.putInt(rate * channels * 2)
            h.putShort((channels * 2).toShort())
            h.putShort(16)
            h.put("data".toByteArray())
            h.putInt(dataLen.toInt())
            raf.seek(0)
            raf.write(h.array())
        }

        override fun write(pcm: ShortArray, count: Int) {
            val bb = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) bb.putShort(pcm[i])
            raf.write(bb.array())
            dataBytes += count * 2L
        }

        override fun finish() {
            if (finished) return
            finished = true
            writeHeader(dataBytes)
            raf.close()
        }

        override fun abort() {
            try { raf.close() } catch (_: Throwable) {}
        }
    }

    private class Mp3Sink(file: File, rate: Int, private val channels: Int, bitrate: Int) : Sink {
        private val enc = Mp3Encoder(rate, channels, bitrate)
        private val os: OutputStream = FileOutputStream(file)
        private var finished = false

        override fun write(pcm: ShortArray, count: Int) = enc.encode(pcm, count, channels, os)

        override fun finish() {
            if (finished) return
            finished = true
            try { enc.flush(os) } catch (_: Throwable) {}
            try { os.close() } catch (_: Throwable) {}
            enc.close()
        }

        override fun abort() {
            try { os.close() } catch (_: Throwable) {}
            enc.close()
        }
    }

    private class AacSink(file: File, private val rate: Int, private val channels: Int, bitrateKbps: Int) : Sink {
        private val enc: MediaCodec
        private val muxer: MediaMuxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private var trackIdx = -1
        private var started = false
        private val info = MediaCodec.BufferInfo()
        private var ptsUs = 0L
        private var finished = false

        init {
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels)
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps * 1000)
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
        }

        override fun write(pcm: ShortArray, count: Int) {
            var offset = 0
            while (offset < count) {
                val inIdx = enc.dequeueInputBuffer(10_000)
                if (inIdx < 0) break
                val buf = enc.getInputBuffer(inIdx)!!
                buf.clear()
                val room = buf.remaining() / 2
                val n = minOf(room, count - offset)
                val sb = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                sb.put(pcm, offset, n)
                enc.queueInputBuffer(inIdx, 0, n * 2, ptsUs, 0)
                ptsUs += (n / channels.toLong()) * 1_000_000L / rate
                offset += n
                drain(false)
            }
        }

        private fun drain(endOfStream: Boolean) {
            while (true) {
                val idx = enc.dequeueOutputBuffer(info, 0)
                if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) return
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    trackIdx = muxer.addTrack(enc.outputFormat)
                    muxer.start()
                    started = true
                    continue
                }
                if (idx < 0) continue
                val buf = enc.getOutputBuffer(idx) ?: continue
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) { info.size = 0 }
                if (info.size > 0 && started && trackIdx >= 0) {
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    muxer.writeSampleData(trackIdx, buf, info)
                }
                enc.releaseOutputBuffer(idx, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                if (endOfStream && idx >= 0) return
            }
        }

        override fun finish() {
            if (finished) return
            finished = true
            try {
                val inIdx = enc.dequeueInputBuffer(20_000)
                if (inIdx >= 0) enc.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                drain(true)
            } catch (_: Throwable) {}
            try { enc.stop() } catch (_: Throwable) {}
            try { enc.release() } catch (_: Throwable) {}
            try { if (started) muxer.stop() } catch (_: Throwable) {}
            try { muxer.release() } catch (_: Throwable) {}
        }

        override fun abort() {
            try { enc.stop() } catch (_: Throwable) {}
            try { enc.release() } catch (_: Throwable) {}
            try { muxer.release() } catch (_: Throwable) {}
        }
    }
}
