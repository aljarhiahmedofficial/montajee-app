package com.montajee

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import java.util.Random

class DspTest {
    private fun rms(a: FloatArray, from: Int, to: Int): Double {
        var s = 0.0; for (i in from until to) s += a[i] * a[i]; return sqrt(s / (to - from))
    }
    private fun db(x: Double) = 20 * log10(x + 1e-12)

    @Test fun denoiseKeepsLengthReducesNoiseKeepsTone() {
        val sr = 44100; val n = sr * 4
        val rnd = Random(1)
        val x = FloatArray(n) { (rnd.nextGaussian() * 0.02).toFloat() }
        // tone burst (voice-like 440+880) from 2s to 3s
        for (i in 2 * sr until 3 * sr) x[i] += (0.3 * sin(2 * PI * 440 * i / sr) + 0.15 * sin(2 * PI * 880 * i / sr)).toFloat()
        val p = DenoiseParams().also { it.strength = 0.8f }
        val e = DenoiseEngine(p, sr, 1)
        val out = FloatArray(n + 4096)
        var w = 0
        var i = 0
        while (i < n) {
            val len = minOf(1000, n - i)
            val inp = x.copyOfRange(i, i + len)
            val tmp = FloatArray(len + 600)
            val got = e.process(inp, len, tmp)
            System.arraycopy(tmp, 0, out, w, got); w += got; i += len
        }
        val tmp = FloatArray(2000)
        val got = e.flush(tmp, 2000)
        System.arraycopy(tmp, 0, out, w, got); w += got
        assertEquals("output length must equal input", n, w)
        val inNoise = db(rms(x, sr / 2, sr)); val outNoise = db(rms(out, sr / 2, sr))
        println("noise in=$inNoise out=$outNoise")
        assertTrue("noise reduced >= 10 dB", inNoise - outNoise >= 10.0)
        val inTone = db(rms(x, 2 * sr + 4000, 3 * sr - 4000)); val outTone = db(rms(out, 2 * sr + 4000, 3 * sr - 4000))
        println("tone in=$inTone out=$outTone")
        assertTrue("tone kept within 3 dB", inTone - outTone < 3.0)
        // timing: tone onset aligned (energy at 2.5s similar phase scale)
    }

    @Test fun eqBoostsOneKhz() {
        val sr = 44100
        val f = FxParams(); f.eq[2] = 12f; f.touch()
        val e = FxEngine(f, sr, 1)
        val x = FloatArray(sr) { (0.05 * sin(2 * PI * 1000 * it / sr)).toFloat() }
        val ref = x.copyOf()
        e.process(x, x.size)
        val gain = db(rms(x, 10000, 40000)) - db(rms(ref, 10000, 40000))
        println("eq gain=$gain")
        assertEquals(12.0, gain, 1.5)
    }

    @Test fun echoRepeatsAtDelay() {
        val sr = 44100
        val f = FxParams(); f.echoOn = true; f.echoDelayMs = 200f; f.echoMix = 0.5f; f.echoFeedback = 0f; f.touch()
        val e = FxEngine(f, sr, 1)
        val x = FloatArray(sr); x[0] = 0.8f
        e.process(x, x.size)
        val d = (0.2 * sr).toInt()
        assertTrue("echo at delay", x[d] > 0.3f)
        assertTrue("silence before echo", kotlin.math.abs(x[d / 2]) < 0.01f)
    }

    @Test fun reverbAddsTail() {
        val sr = 44100
        val f = FxParams(); f.reverbOn = true; f.reverbMix = 0.5f; f.touch()
        val e = FxEngine(f, sr, 2)
        val x = FloatArray(sr * 2); x[0] = 0.8f; x[1] = 0.8f
        e.process(x, sr)
        assertTrue("reverb tail", rms(x, 5000, 20000) > 0.0005)
        assertTrue("no blowup", x.all { kotlin.math.abs(it) <= 1f })
    }

    @Test fun silenceSegmentsRemoveLongPauses() {
        // 20ms frames: 1s speech, 2s silence(noise floor), 1s speech
        val db = FloatArray(200) { if (it < 50 || it >= 150) -20f else -60f }
        val r = AudioAnalysis.Result(20, db, FloatArray(200), 4000)
        val segs = AudioAnalysis.speechSegments(r, 4000, 0.5f, 500, 150)
        println(segs)
        assertEquals(2, segs.size)
        assertTrue(segs[0].endMs in 1000..1200)
        assertTrue(segs[1].startMs in 2800..3000)
    }

    @Test fun keepFromCutsComplement() {
        val keep = keepFromCuts(listOf(Seg(2000, 3000), Seg(2500, 4000)), 10000)
        assertEquals(listOf(Seg(0, 2000), Seg(4000, 10000)), keep)
    }
}
