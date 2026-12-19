package com.montajee

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/**
 * مؤثر صوتي كامل (نفس سلسلة الاستوديو) على مقطع زمني واحد من الفيديو،
 * مع fade قصير في أول وآخر المقطع عشان مفيش طقة عند الحدود.
 */
@OptIn(UnstableApi::class)
class RangeFxProcessor(
    private val fx: StudioFx,
    private val durationMs: Long,
    private val fadeMs: Long = 8,
) : BaseAudioProcessor() {
    private var chain: LiveChain? = null
    private var fmt: AudioFormat? = null
    private var totalFrames = 0L
    private var done = 0L

    @Throws(UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount !in 1..2) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        fmt = inputAudioFormat
        totalFrames = durationMs * inputAudioFormat.sampleRate / 1000
        return inputAudioFormat
    }

    override fun onFlush() {
        val f = fmt ?: return
        chain = LiveChain(fx, f.sampleRate, f.channelCount)
        done = 0L
    }

    override fun onReset() { chain = null; done = 0L }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val e = chain ?: return
        val f = fmt ?: return
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val frames = (remaining / 2) / f.channelCount
        if (frames <= 0) return
        val data = FloatArray(frames * f.channelCount)
        for (i in data.indices) data[i] = inputBuffer.short / 32768f
        e.process(data, frames)
        // fade قصير: بيدخل بالتدريج في أول المقطع ويخرج بالتدريج في آخره
        val fadeFrames = (fadeMs * f.sampleRate / 1000).coerceAtLeast(1)
        for (n in 0 until frames) {
            val pos = done + n
            var g = 1f
            if (pos < fadeFrames) g = pos.toFloat() / fadeFrames
            val left = totalFrames - pos
            if (left in 0..fadeFrames) g = minOf(g, left.toFloat() / fadeFrames)
            if (g < 1f) for (c in 0 until f.channelCount) data[n * f.channelCount + c] *= g
        }
        done += frames
        val out = replaceOutputBuffer(data.size * 2)
        for (v in data) out.putShort((v.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        out.flip()
    }
}
