package com.montajee

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

class EnhanceParams {
    /** 0 = gentle, 1 = strong. */
    @Volatile var strength = 0.6f
    /** false = bypass, used for the before/after switch in the preview. */
    @Volatile var enabled = true
    /** Loudness target in dBFS RMS for the normaliser. */
    @Volatile var targetDb = -18f

    fun copy() = EnhanceParams().also { it.strength = strength; it.enabled = enabled; it.targetDb = targetDb }
}

/**
 * The «تحسين الصوت» chain: noise reduction with a high-pass stage, a gentle voice EQ, loudness
 * normalisation to a target, a compressor that evens out loud and quiet parts, and a soft limiter.
 * Everything is plain DSP; there is no neural model.
 */
class EnhanceEngine(private val params: EnhanceParams, private val sampleRate: Int, private val channels: Int) {

    private class Biquad {
        var b0 = 1f; var b1 = 0f; var b2 = 0f; var a1 = 0f; var a2 = 0f
        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
        fun process(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }
        fun setPeaking(f0: Double, gainDb: Double, q: Double, sr: Int) {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * f0 / sr
            val alpha = sin(w0) / (2.0 * q)
            val cw = cos(w0)
            val a0 = 1 + alpha / a
            b0 = ((1 + alpha * a) / a0).toFloat()
            b1 = ((-2 * cw) / a0).toFloat()
            b2 = ((1 - alpha * a) / a0).toFloat()
            a1 = ((-2 * cw) / a0).toFloat()
            a2 = ((1 - alpha / a) / a0).toFloat()
        }
    }

    private val dnParams = DenoiseParams()
    private val dn = DenoiseEngine(dnParams, sampleRate, channels)
    private val lowMid = Array(channels) { Biquad() }
    private val presence = Array(channels) { Biquad() }
    private var tmp = FloatArray(4096)
    private var lastStrength = -1f

    private var env = 0f
    private var compGain = 1f
    private var meanSquare = 0f
    private var agcGain = 1f

    private val attack = (1.0 - kotlin.math.exp(-1.0 / (0.008 * sampleRate))).toFloat()
    private val release = (1.0 - kotlin.math.exp(-1.0 / (0.180 * sampleRate))).toFloat()
    private val agcAlpha = (1.0 - kotlin.math.exp(-1.0 / (0.500 * sampleRate))).toFloat()
    private val agcSmooth = (1.0 - kotlin.math.exp(-1.0 / (0.200 * sampleRate))).toFloat()

    private fun tune(s: Float) {
        lastStrength = s
        dnParams.strength = (0.15f + 0.65f * s)
        val cut = -2.5 * s
        val boost = 3.5 * s
        for (c in 0 until channels) {
            lowMid[c].setPeaking(320.0, cut.toDouble(), 0.9, sampleRate)
            presence[c].setPeaking(2800.0, boost.toDouble(), 1.0, sampleRate)
        }
    }

    private fun limit(x: Float): Float {
        val a = abs(x)
        if (a <= 0.9f) return x
        val s = 0.9f + 0.08f * tanh((a - 0.9f) / 0.08f)
        return if (x < 0f) -s else s
    }

    fun process(data: FloatArray, frames: Int) {
        if (frames <= 0) return
        val s = params.strength.coerceIn(0f, 1f)
        if (s != lastStrength) tune(s)
        val n = frames * channels
        if (tmp.size < n) tmp = FloatArray(n)
        dn.process(data, frames, tmp)

        val ratio = 1f + 2f * s
        val thr = 0.055f
        val targetGainMax = 0.25f + 3.0f * s
        for (i in 0 until frames) {
            val base = i * channels
            var peak = 0f
            for (c in 0 until channels) {
                val v = tmp[base + c]
                if (abs(v) > peak) peak = abs(v)
            }
            // loudness normalisation towards the target level
            meanSquare += (peak * peak - meanSquare) * agcAlpha
            val rms = sqrt(meanSquare.coerceAtLeast(1e-9f))
            val wantDb = params.targetDb - 20f * log10(rms)
            val want = 10.0.pow((wantDb / 20f).toDouble()).toFloat().coerceIn(0.25f, targetGainMax)
            val wantScaled = 1f + (want - 1f) * s
            agcGain += (wantScaled - agcGain) * agcSmooth
            // compressor: evens out loud and quiet parts
            env += (peak - env) * (if (peak > env) attack else release)
            val desired = if (env > thr) (thr + (env - thr) / ratio) / env else 1f
            compGain += (desired - compGain) * (if (desired < compGain) attack else release)
            val g = compGain * agcGain
            for (c in 0 until channels) {
                val idx = base + c
                var v = tmp[idx]
                v = lowMid[c].process(v)
                v = presence[c].process(v)
                data[idx] = limit(v * g)
            }
        }
    }
}

@OptIn(UnstableApi::class)
class EnhanceProcessor(private val params: EnhanceParams) : BaseAudioProcessor() {
    private var engine: EnhanceEngine? = null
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
        engine = EnhanceEngine(params, f.sampleRate, f.channelCount)
    }

    override fun onReset() { engine = null }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val f = fmt ?: return
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val frames = remaining / 2 / f.channelCount
        if (frames <= 0) return
        val data = FloatArray(frames * f.channelCount)
        for (i in data.indices) data[i] = inputBuffer.short / 32768f
        if (params.enabled) engine?.process(data, frames)
        val out = replaceOutputBuffer(data.size * 2)
        for (v in data) out.putShort((v * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        out.flip()
    }
}
