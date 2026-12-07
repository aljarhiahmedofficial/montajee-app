package com.montajee

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Pure-Kotlin audio effects (EQ -> echo -> reverb -> gain). Interleaved float samples in [-1,1]. */
class FxEngine(private val params: FxParams, private val sampleRate: Int, private val channels: Int) {

    private class Biquad {
        var b0 = 1f; var b1 = 0f; var b2 = 0f; var a1 = 0f; var a2 = 0f
        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
        fun process(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }
    }

    private class Comb(size: Int) {
        val buf = FloatArray(size); var idx = 0; var store = 0f
        fun process(x: Float, feedback: Float, damp: Float): Float {
            val out = buf[idx]
            store = out * (1f - damp) + store * damp
            buf[idx] = x + store * feedback
            if (++idx >= buf.size) idx = 0
            return out
        }
    }

    private class Allpass(size: Int) {
        val buf = FloatArray(size); var idx = 0
        fun process(x: Float): Float {
            val b = buf[idx]
            val out = -x + b
            buf[idx] = x + b * 0.5f
            if (++idx >= buf.size) idx = 0
            return out
        }
    }

    private val bands = Array(channels) { Array(5) { Biquad() } }
    private val maxDelay = sampleRate * 2
    private val delayBuf = Array(channels) { FloatArray(maxDelay) }
    private var delayW = 0
    private val combTune = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
    private val apTune = intArrayOf(556, 441, 341, 225)
    private val combs = Array(channels) { ch ->
        Array(8) { Comb(max(8, ((combTune[it] + ch * 23) * sampleRate / 44100.0).toInt())) }
    }
    private val aps = Array(channels) { ch ->
        Array(4) { Allpass(max(8, ((apTune[it] + ch * 23) * sampleRate / 44100.0).toInt())) }
    }
    private var seenVersion = -1
    private var eqActive = false
    private var delaySamples = 1
    private var fb = 0f; private var echoMix = 0f; private var echoOn = false
    private var revOn = false; private var revFb = 0.8f; private var revDamp = 0.3f; private var revMix = 0f
    private var gain = 1f

    private fun refresh() {
        seenVersion = params.version
        eqActive = false
        for (b in 0 until 5) {
            val g = params.eq[b]
            if (g != 0f) eqActive = true
            for (c in 0 until channels) setBand(bands[c][b], b, g)
        }
        echoOn = params.echoOn
        delaySamples = (params.echoDelayMs * sampleRate / 1000f).toInt().coerceIn(1, maxDelay - 1)
        fb = params.echoFeedback.coerceIn(0f, 0.85f)
        echoMix = params.echoMix.coerceIn(0f, 1f)
        revOn = params.reverbOn
        revFb = 0.7f + 0.28f * params.reverbRoom.coerceIn(0f, 1f)
        revDamp = 0.1f + 0.7f * params.reverbDamp.coerceIn(0f, 1f)
        revMix = params.reverbMix.coerceIn(0f, 1f)
        gain = 10f.pow(params.gainDb / 20f)
    }

    private fun setBand(f: Biquad, band: Int, gainDb: Float) {
        val freq = floatArrayOf(60f, 250f, 1000f, 4000f, 12000f)[band].coerceAtMost(sampleRate * 0.45f)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * freq / sampleRate
        val cw = cos(w0); val sw = sin(w0)
        val b0: Double; val b1: Double; val b2: Double; val a0: Double; val a1: Double; val a2: Double
        when (band) {
            0 -> { // low shelf, S=1
                val alpha = sw / 2.0 * sqrt(2.0)
                val t = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1) - (a - 1) * cw + t)
                b1 = 2 * a * ((a - 1) - (a + 1) * cw)
                b2 = a * ((a + 1) - (a - 1) * cw - t)
                a0 = (a + 1) + (a - 1) * cw + t
                a1 = -2 * ((a - 1) + (a + 1) * cw)
                a2 = (a + 1) + (a - 1) * cw - t
            }
            4 -> { // high shelf
                val alpha = sw / 2.0 * sqrt(2.0)
                val t = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1) + (a - 1) * cw + t)
                b1 = -2 * a * ((a - 1) + (a + 1) * cw)
                b2 = a * ((a + 1) + (a - 1) * cw - t)
                a0 = (a + 1) - (a - 1) * cw + t
                a1 = 2 * ((a - 1) - (a + 1) * cw)
                a2 = (a + 1) - (a - 1) * cw - t
            }
            else -> { // peaking, Q = 1
                val alpha = sw / (2.0 * 1.0)
                b0 = 1 + alpha * a; b1 = -2 * cw; b2 = 1 - alpha * a
                a0 = 1 + alpha / a; a1 = -2 * cw; a2 = 1 - alpha / a
            }
        }
        f.b0 = (b0 / a0).toFloat(); f.b1 = (b1 / a0).toFloat(); f.b2 = (b2 / a0).toFloat()
        f.a1 = (a1 / a0).toFloat(); f.a2 = (a2 / a0).toFloat()
    }

    /** Process [frames] interleaved frames in place. */
    fun process(data: FloatArray, frames: Int) {
        if (seenVersion != params.version) refresh()
        for (n in 0 until frames) {
            val wIdx = delayW
            val rIdx = (delayW - delaySamples + maxDelay) % maxDelay
            for (c in 0 until channels) {
                var x = data[n * channels + c]
                if (eqActive) for (b in 0 until 5) x = bands[c][b].process(x)
                var y = x
                if (echoOn) {
                    val d = delayBuf[c][rIdx]
                    delayBuf[c][wIdx] = x + d * fb
                    y = x + d * echoMix
                } else {
                    delayBuf[c][wIdx] = 0f
                }
                if (revOn) {
                    val inp = y * 0.015f
                    var acc = 0f
                    for (k in 0 until 8) acc += combs[c][k].process(inp, revFb, revDamp)
                    for (k in 0 until 4) acc = aps[c][k].process(acc)
                    y += acc * revMix * 3f
                }
                y *= gain
                data[n * channels + c] = min(1f, max(-1f, y))
            }
            delayW = (delayW + 1) % maxDelay
        }
    }
}
