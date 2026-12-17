package com.montajee

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/** Media3 wrapper around [FxEngine]. Used in the ExoPlayer preview and in the Transformer render. */
@OptIn(UnstableApi::class)
class FxProcessor(private val params: FxParams, private val withTail: Boolean) : BaseAudioProcessor() {
    private var engine: FxEngine? = null
    private var fmt: AudioFormat? = null

    @Throws(UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount !in 1..2) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        fmt = inputAudioFormat
        return inputAudioFormat
    }

    override fun onFlush() {
        val f = fmt ?: return
        engine = FxEngine(params, f.sampleRate, f.channelCount)
    }

    override fun onReset() { engine = null }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val e = engine ?: return
        val f = fmt ?: return
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val samples = remaining / 2
        val frames = samples / f.channelCount
        val data = FloatArray(frames * f.channelCount)
        for (i in data.indices) data[i] = inputBuffer.short / 32768f
        e.process(data, frames)
        val out = replaceOutputBuffer(data.size * 2)
        for (v in data) out.putShort((v * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        out.flip()
    }

    override fun onQueueEndOfStream() {
        if (!withTail) return
        val e = engine ?: return
        val f = fmt ?: return
        val tailFrames = (params.tailMs() * f.sampleRate / 1000).toInt()
        if (tailFrames <= 0) return
        val data = FloatArray(tailFrames * f.channelCount)
        e.process(data, tailFrames)
        val out = replaceOutputBuffer(data.size * 2)
        for (v in data) out.putShort((v * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        out.flip()
    }
}
