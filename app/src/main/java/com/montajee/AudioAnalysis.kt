package com.montajee

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max

/** Decodes the audio track and returns per-frame loudness (dBFS) and peak amplitude. */
object AudioAnalysis {
    class Result(val frameMs: Int, val db: FloatArray, val peak: FloatArray, val durationMs: Long)

    const val FRAME_MS = 20

    fun analyze(ctx: Context, uri: Uri, highPass: Boolean, shouldStop: () -> Boolean = { false }, progress: (Int) -> Unit = {}): Result? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, uri, null)
            var track = -1
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; fmt = f; break }
            }
            if (track < 0 || fmt == null) return null
            ex.selectTrack(track)
            val totalUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0)
            codec.start()

            var sr = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
            var floatPcm = false

            val dbList = ArrayList<Float>()
            val peakList = ArrayList<Float>()
            var frameLen = sr * FRAME_MS / 1000
            var cnt = 0
            var sumSq = 0.0
            var pk = 0f
            var hpA = exp(-2.0 * PI * 100.0 / sr).toFloat()
            var px = 0f; var py = 0f

            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            var lastPct = -1
            while (!outDone) {
                if (shouldStop()) return null
                if (!inDone) {
                    val ii = codec.dequeueInputBuffer(5000)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inDone = true
                        } else {
                            codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                            ex.advance()
                            if (totalUs > 0) {
                                val p = ((ex.sampleTime.coerceAtLeast(0)) * 100 / totalUs).toInt().coerceIn(0, 100)
                                if (p != lastPct) { lastPct = p; progress(p) }
                            }
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 5000)
                when {
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = codec.outputFormat
                        sr = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            of.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                        frameLen = sr * FRAME_MS / 1000
                        hpA = exp(-2.0 * PI * 100.0 / sr).toFloat()
                    }
                    oi >= 0 -> {
                        val ob = codec.getOutputBuffer(oi)!!
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        ob.order(ByteOrder.nativeOrder())
                        if (floatPcm) {
                            val fb = ob.asFloatBuffer()
                            while (fb.remaining() >= ch) {
                                var s = 0f
                                for (c in 0 until ch) s += fb.get()
                                s /= ch
                                val y = if (highPass) { val v = hpA * (py + s - px); px = s; py = v; v } else s
                                sumSq += (y * y).toDouble(); pk = max(pk, abs(s)); cnt++
                                if (cnt >= frameLen) { dbList.add(toDb(sumSq / cnt)); peakList.add(pk); cnt = 0; sumSq = 0.0; pk = 0f }
                            }
                        } else {
                            val sb = ob.asShortBuffer()
                            while (sb.remaining() >= ch) {
                                var s = 0f
                                for (c in 0 until ch) s += sb.get() / 32768f
                                s /= ch
                                val y = if (highPass) { val v = hpA * (py + s - px); px = s; py = v; v } else s
                                sumSq += (y * y).toDouble(); pk = max(pk, abs(s)); cnt++
                                if (cnt >= frameLen) { dbList.add(toDb(sumSq / cnt)); peakList.add(pk); cnt = 0; sumSq = 0.0; pk = 0f }
                            }
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    }
                }
            }
            if (cnt > 0) { dbList.add(toDb(sumSq / cnt)); peakList.add(pk) }
            return Result(FRAME_MS, dbList.toFloatArray(), peakList.toFloatArray(), dbList.size.toLong() * FRAME_MS)
        } catch (e: Exception) {
            return null
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            ex.release()
        }
    }

    private fun toDb(meanSq: Double): Float = (10.0 * log10(meanSq + 1e-12)).toFloat()

    /**
     * Speech segments (to KEEP). strength 0..1: higher removes more (treats quieter-than-voice sounds as silence).
     * The threshold sits above the estimated noise floor, so steady hum/hiss is treated as silence.
     */
    fun speechSegments(r: Result, durationMs: Long, strength: Float, minSilenceMs: Int, padMs: Int): List<Seg> {
        val n = r.db.size
        if (n == 0) return emptyList()
        val sorted = r.db.sortedArray()
        val floor = sorted[(n * 0.10f).toInt().coerceIn(0, n - 1)].coerceAtLeast(-80f)
        val margin = 8f + 16f * strength.coerceIn(0f, 1f)
        val thr = (floor + margin).coerceAtMost(-22f)
        val minFrames = max(1, minSilenceMs / r.frameMs)
        val speech = BooleanArray(n) { r.db[it] > thr }
        // find silent runs >= minFrames; everything else is speech
        val keepFlags = BooleanArray(n) { true }
        var i = 0
        while (i < n) {
            if (!speech[i]) {
                var j = i
                while (j < n && !speech[j]) j++
                if (j - i >= minFrames) for (k in i until j) keepFlags[k] = false
                i = j
            } else i++
        }
        val segs = ArrayList<Seg>()
        i = 0
        val padFrames = padMs / r.frameMs
        while (i < n) {
            if (keepFlags[i]) {
                var j = i
                while (j < n && keepFlags[j]) j++
                segs.add(Seg(((i - 0) * r.frameMs).toLong(), (j * r.frameMs).toLong()))
                i = j
            } else i++
        }
        // silent runs are kept only partly: add padding to each side of kept segments
        val padded = ArrayList<Seg>()
        for (s in segs) {
            val st = max(0L, s.startMs - 0)
            padded.add(Seg(st, s.endMs))
        }
        // We already keep short pauses (< minSilence). For long silences, keep padMs at each side.
        val out = ArrayList<Seg>()
        for (idx in padded.indices) {
            val s = padded[idx]
            val isFirst = idx == 0
            val isLast = idx == padded.lastIndex
            val st = if (isFirst && s.startMs == 0L) 0L else max(0L, s.startMs - padMs)
            val en = if (isLast && s.endMs >= n.toLong() * r.frameMs) durationMs else minOf(durationMs, s.endMs + padMs)
            out.add(Seg(st, en))
        }
        // merge overlaps, drop blips shorter than 120ms that are mostly silence
        val merged = ArrayList<Seg>()
        for (s in out.sortedBy { it.startMs }) {
            val l = merged.lastOrNull()
            if (l != null && s.startMs <= l.endMs) merged[merged.lastIndex] = Seg(l.startMs, max(l.endMs, s.endMs))
            else merged.add(s)
        }
        @Suppress("UNUSED_VARIABLE") val unused = padFrames
        return merged.filter { it.endMs - it.startMs >= 120 }
    }
}
