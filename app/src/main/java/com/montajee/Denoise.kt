package com.montajee

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class DenoiseParams {
    @Volatile var strength = 0.5f   // 0..1
    @Volatile var enabled = true     // false = bypass (used only for A/B in the preview)
    fun copy() = DenoiseParams().also { it.strength = strength; it.enabled = enabled }
}

/**
 * Streaming spectral-subtraction denoiser (Wiener-style gain) with a minimum-statistics noise tracker,
 * a high-pass stage and temporal/frequency gain smoothing. 1024-point STFT, 50% overlap, sqrt-Hann.
 * Output has the same length and timing as the input (the hop latency is compensated).
 */
class DenoiseEngine(private val params: DenoiseParams, private val sampleRate: Int, private val channels: Int) {
    private val n = 1024
    private val hop = n / 2
    private val bins = n / 2 + 1
    private val win = FloatArray(n) { sqrt(0.5f * (1f - cos(2.0 * PI * it / n).toFloat())) }
    private val cosT = FloatArray(n / 2) { cos(2.0 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { -sin(2.0 * PI * it / n).toFloat() }
    private val rev = IntArray(n).also { r ->
        val bits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) { var x = i; var y = 0; for (b in 0 until bits) { y = (y shl 1) or (x and 1); x = x shr 1 }; r[i] = y }
    }

    private inner class Chan {
        val inBuf = FloatArray(n)          // sliding analysis frame
        var filled = hop                   // primed with hop zeros so output aligns with input
        val ola = FloatArray(n)            // overlap-add accumulator
        val noise = FloatArray(bins)
        val pow = FloatArray(bins)
        val gPrev = FloatArray(bins) { 1f }
        var frames = 0
        val re = FloatArray(n); val im = FloatArray(n)
        val g = FloatArray(bins)
        // high-pass biquad state
        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
        val outQ = FloatArray(hop * 4)     // pending output samples
        var outW = 0; var outR = 0
        var skip = hop                     // latency compensation
        fun pending() = outW - outR
    }

    private val ch = Array(channels) { Chan() }
    private val profileFrames = (0.4 * sampleRate / hop).toInt().coerceAtLeast(4)
    private var hb0 = 1f; private var hb1 = 0f; private var hb2 = 0f; private var ha1 = 0f; private var ha2 = 0f
    private var lastStrength = -1f

    private fun setup(strength: Float) {
        lastStrength = strength
        val fc = 60.0 + 60.0 * strength
        val w0 = 2.0 * PI * fc / sampleRate
        val alpha = sin(w0) / (2.0 * 0.7071)
        val c = cos(w0)
        val a0 = 1 + alpha
        hb0 = ((1 + c) / 2 / a0).toFloat(); hb1 = (-(1 + c) / a0).toFloat(); hb2 = hb0
        ha1 = (-2 * c / a0).toFloat(); ha2 = ((1 - alpha) / a0).toFloat()
    }

    private fun fft(re: FloatArray, im: FloatArray, inverse: Boolean) {
        for (i in 0 until n) { val j = rev[i]; if (j > i) { val tr = re[i]; re[i] = re[j]; re[j] = tr; val ti = im[i]; im[i] = im[j]; im[j] = ti } }
        var size = 2
        while (size <= n) {
            val half = size / 2; val step = n / size
            var start = 0
            while (start < n) {
                var k = 0
                for (j in start until start + half) {
                    val wr = cosT[k]; val wi = if (inverse) -sinT[k] else sinT[k]
                    val xr = re[j + half] * wr - im[j + half] * wi
                    val xi = re[j + half] * wi + im[j + half] * wr
                    re[j + half] = re[j] - xr; im[j + half] = im[j] - xi
                    re[j] += xr; im[j] += xi
                    k += step
                }
                start += size
            }
            size *= 2
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }

    private fun processFrame(c: Chan, strength: Float) {
        for (i in 0 until n) { c.re[i] = c.inBuf[i] * win[i]; c.im[i] = 0f }
        fft(c.re, c.im, false)
        // Over-subtraction 1.3 ثابت، وأرضية الكسب -12 ديسيبل (وأعمق شوية مع زيادة القوة).
        val alpha = 1.3f
        // أرضية الكسب: -18 ديسيبل في الوضع المتوسط وأعمق مع زيادة القوة (الضوضاء تختفي فعلاً)
        val gMin = 10f.pow(-(18f + 10f * strength) / 20f)
        val xiMin = 10f.pow(-25f / 20f)
        for (k in 0 until bins) {
            val p = c.re[k] * c.re[k] + c.im[k] * c.im[k]
            c.pow[k] = if (c.frames == 0) p else 0.6f * c.pow[k] + 0.4f * p
            if (c.frames < profileFrames) {
                // بصمة الضوضاء: متوسط أول ٤٠٠ مللي من التسجيل (سكوت المستخدم قبل ما يتكلم).
                c.noise[k] = if (c.frames == 0) p else c.noise[k] + (p - c.noise[k]) / (c.frames + 1).toFloat()
            } else {
                // Track the noise floor: follow it down at once, let it rise slowly.
                c.noise[k] = if (c.pow[k] < c.noise[k]) 0.65f * c.noise[k] + 0.35f * c.pow[k] else c.noise[k] * 1.005f
            }
            val noise = c.noise[k] * alpha + 1e-12f
            val gamma = c.pow[k] / noise
            // Decision-directed a-priori SNR: the gain from the previous frame feeds back into this
            // one, which removes most of the musical noise a plain subtraction leaves behind.
            val prevG = c.gPrev[k]
            val xi = (0.65f * prevG * prevG * c.pow[k] / noise + 0.35f * max(gamma - 1f, 0f))
                .coerceAtLeast(xiMin)
            var gg = xi / (1f + xi)
            if (gg > 1f) gg = 1f
            if (gg < gMin) gg = gMin
            // temporal smoothing: fast attack (speech onset), slower release
            val prev = c.gPrev[k]
            gg = if (gg > prev) 0.25f * prev + 0.75f * gg else 0.6f * prev + 0.4f * gg
            c.gPrev[k] = gg
            c.g[k] = gg
        }
        // frequency smoothing: wider at high strength, which hides what is left of the musical noise
        val side = 0.18f + 0.22f * strength
        val mid = 1f - 2f * side
        for (k in 1 until bins - 1) {
            val s = side * c.g[k - 1] + mid * c.g[k] + side * c.g[k + 1]
            c.re[k] *= s; c.im[k] *= s
        }
        c.re[0] *= c.g[0]; c.im[0] *= c.g[0]
        c.re[bins - 1] *= c.g[bins - 1]; c.im[bins - 1] *= c.g[bins - 1]
        for (k in 1 until n / 2) { c.re[n - k] = c.re[k]; c.im[n - k] = -c.im[k] }
        fft(c.re, c.im, true)
        for (i in 0 until n) c.ola[i] += c.re[i] * win[i]
        c.frames++
        // emit first hop samples
        ensureQ(c, hop)
        for (i in 0 until hop) c.outQ[c.outW++] = c.ola[i]
        System.arraycopy(c.ola, hop, c.ola, 0, n - hop)
        java.util.Arrays.fill(c.ola, n - hop, n, 0f)
        // slide input
        System.arraycopy(c.inBuf, hop, c.inBuf, 0, n - hop)
        c.filled = n - hop
    }

    private fun ensureQ(c: Chan, extra: Int) {
        if (c.outW + extra > c.outQ.size) {
            val pend = c.pending()
            if (c.outR > 0) {
                System.arraycopy(c.outQ, c.outR, c.outQ, 0, pend)
                c.outW = pend; c.outR = 0
            }
        }
    }

    private var inFrames = 0L
    private var outFrames = 0L
    private var skipFrames = hop   // latency compensation: drop the first hop output frames

    private fun pushSample(c: Chan, x: Float, strength: Float) {
        val y = hb0 * x + hb1 * c.x1 + hb2 * c.x2 - ha1 * c.y1 - ha2 * c.y2
        c.x2 = c.x1; c.x1 = x; c.y2 = c.y1; c.y1 = y
        c.inBuf[c.filled++] = y
        if (c.filled == n) { ensureQ(c, hop); processFrame(c, strength) }
    }

    /** Process interleaved frames; returns the number of interleaved output frames written to [out]. */
    fun process(data: FloatArray, frames: Int, out: FloatArray): Int {
        val s = params.strength.coerceIn(0f, 1f)
        if (s != lastStrength) setup(s)
        var produced = 0
        for (f in 0 until frames) {
            inFrames++
            for (c in 0 until channels) pushSample(ch[c], data[f * channels + c], s)
            while (ch[0].pending() >= 1) {
                if (skipFrames > 0) {
                    skipFrames--
                    for (c in 0 until channels) ch[c].outR++
                } else {
                    for (c in 0 until channels) { out[produced * channels + c] = ch[c].outQ[ch[c].outR++] }
                    produced++; outFrames++
                }
            }
        }
        return produced
    }

/** Flush remaining latency: feed zeros so the delayed samples come out. Returns frames produced. */
    fun flush(out: FloatArray, maxFrames: Int): Int {
        val owed = (inFrames - outFrames).toInt().coerceAtLeast(0)
        val zeros = FloatArray(hop * 2 * channels)
        val tmp = FloatArray(hop * 2 * channels + 16)
        val n1 = process(zeros, hop * 2, tmp)
        val take = min(min(n1, maxFrames), owed)
        System.arraycopy(tmp, 0, out, 0, take * channels)
        return take
    }
}

@OptIn(UnstableApi::class)
class DenoiseProcessor(private val params: DenoiseParams) : BaseAudioProcessor() {
    private var engine: DenoiseEngine? = null
    private var fmt: AudioFormat? = null

    @Throws(UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount !in 1..2)
            throw UnhandledAudioFormatException(inputAudioFormat)
        fmt = inputAudioFormat
        return inputAudioFormat
    }

    override fun onFlush() {
        val f = fmt ?: return
        engine = DenoiseEngine(params, f.sampleRate, f.channelCount)
    }

    override fun onReset() { engine = null }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val e = engine ?: return
        val f = fmt ?: return
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val frames = remaining / 2 / f.channelCount
        val data = FloatArray(frames * f.channelCount)
        for (i in data.indices) data[i] = inputBuffer.short / 32768f
        if (!params.enabled) {
            val o = replaceOutputBuffer(data.size * 2)
            for (v in data) o.putShort((v * 32768f).toInt().coerceIn(-32768, 32767).toShort())
            o.flip(); return
        }
        val out = FloatArray(frames * f.channelCount + hop2 * f.channelCount)
        val produced = e.process(data, frames, out)
        val o = replaceOutputBuffer(produced * f.channelCount * 2)
        for (i in 0 until produced * f.channelCount) o.putShort((out[i] * 32768f).toInt().coerceIn(-32768, 32767).toShort())
        o.flip()
    }

    override fun onQueueEndOfStream() {
        val e = engine ?: return
        val f = fmt ?: return
        if (!params.enabled) return
        val out = FloatArray(hop2 * f.channelCount * 2)
        val produced = e.flush(out, hop2)
        if (produced <= 0) return
        val o = replaceOutputBuffer(produced * f.channelCount * 2)
        for (i in 0 until produced * f.channelCount) o.putShort((out[i] * 32768f).toInt().coerceIn(-32768, 32767).toShort())
        o.flip()
    }

    private val hop2 = 512
}
