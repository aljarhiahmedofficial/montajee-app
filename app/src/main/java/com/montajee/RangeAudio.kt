package com.montajee

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.sin

/**
 * Lowers the level of everything that passes through it. strength 1 = complete silence,
 * 0 = untouched. Used on the marked range of a video to bury a spoken word.
 */
@OptIn(UnstableApi::class)
class MuteProcessor(private val strength: Float) : BaseAudioProcessor() {
    private var fmt: AudioFormat? = null

    @Throws(UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw UnhandledAudioFormatException(inputAudioFormat)
        fmt = inputAudioFormat
        return inputAudioFormat
    }

    override fun onFlush() {}

    override fun onReset() {}

    override fun queueInput(inputBuffer: ByteBuffer) {
        val rem = inputBuffer.remaining()
        if (rem <= 0) return
        val gain = 1f - strength.coerceIn(0f, 1f)
        val out = replaceOutputBuffer(rem)
        while (inputBuffer.remaining() >= 2) {
            val v = inputBuffer.short
            out.putShort((v * gain).toInt().coerceIn(-32768, 32767).toShort())
        }
        out.flip()
    }
}

/**
 * Covers the range with a steady tone so the speech underneath cannot be made out, while the
 * original audio is pushed down. strength controls how loud the tone is.
 */
@OptIn(UnstableApi::class)
class BeepProcessor(private val strength: Float, private val freqHz: Double = 1000.0) : BaseAudioProcessor() {
    private var fmt: AudioFormat? = null
    private var phase = 0.0

    @Throws(UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw UnhandledAudioFormatException(inputAudioFormat)
        fmt = inputAudioFormat
        return inputAudioFormat
    }

    override fun onFlush() { phase = 0.0 }

    override fun onReset() { phase = 0.0 }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val f = fmt ?: return
        val rem = inputBuffer.remaining()
        if (rem <= 0) return
        val ch = f.channelCount.coerceAtLeast(1)
        val sr = f.sampleRate.toDouble().coerceAtLeast(8000.0)
        val s = strength.coerceIn(0f, 1f)
        val keep = 1f - 0.9f * s
        val amp = 0.55 * s * 32767.0
        val out = replaceOutputBuffer(rem)
        var i = 0
        while (inputBuffer.remaining() >= 2) {
            val v = inputBuffer.short
            if (i % ch == 0) {
                phase += 2.0 * PI * freqHz / sr
                if (phase > 2.0 * PI) phase -= 2.0 * PI
            }
            val mixed = v * keep + sin(phase) * amp
            out.putShort(mixed.toInt().coerceIn(-32768, 32767).toShort())
            i++
        }
        out.flip()
    }
}

/**
 * Preview-only processor: mutes or tones the marked range while the player runs, driven by the
 * position the screen pushes in. The exported file uses [MuteProcessor] / [BeepProcessor] on the
 * clipped range instead, which is sample accurate.
 */
@OptIn(UnstableApi::class)
class RangeGateProcessor : BaseAudioProcessor() {
    @Volatile var startMs = 0L
    @Volatile var endMs = 0L
    @Volatile var method = 0
    @Volatile var strength = 1f
    @Volatile var enabled = true
    @Volatile var nowMs = 0L
    private var fmt: AudioFormat? = null
    private var phase = 0.0

    @Throws(UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw UnhandledAudioFormatException(inputAudioFormat)
        fmt = inputAudioFormat
        return inputAudioFormat
    }

    override fun onFlush() { phase = 0.0 }

    override fun onReset() { phase = 0.0 }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val rem = inputBuffer.remaining()
        if (rem <= 0) return
        val out = replaceOutputBuffer(rem)
        val active = enabled && endMs > startMs && nowMs >= startMs && nowMs < endMs
        val f = fmt
        if (!active || f == null) {
            while (inputBuffer.remaining() >= 2) out.putShort(inputBuffer.short)
            out.flip()
            return
        }
        val ch = f.channelCount.coerceAtLeast(1)
        val sr = f.sampleRate.toDouble().coerceAtLeast(8000.0)
        val s = strength.coerceIn(0f, 1f)
        if (method == 1) {
            val keep = 1f - 0.9f * s
            val amp = 0.55 * s * 32767.0
            var i = 0
            while (inputBuffer.remaining() >= 2) {
                val v = inputBuffer.short
                if (i % ch == 0) {
                    phase += 2.0 * PI * 1000.0 / sr
                    if (phase > 2.0 * PI) phase -= 2.0 * PI
                }
                out.putShort((v * keep + sin(phase) * amp).toInt().coerceIn(-32768, 32767).toShort())
                i++
            }
        } else {
            val gain = 1f - s
            while (inputBuffer.remaining() >= 2) {
                out.putShort((inputBuffer.short * gain).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
        out.flip()
    }
}
