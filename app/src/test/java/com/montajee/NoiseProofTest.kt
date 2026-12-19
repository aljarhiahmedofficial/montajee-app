package com.montajee

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * إثبات رقمي إن التنظيف بيشيل الضوضاء: نولّد تسجيل فيه ضوضاء مروحة/تكييف + كلام،
 * ونقيس RMS في مقطع سكوت قبل وبعد، ولازم ينزل ١٠ ديسيبل على الأقل مع بقاء الكلام.
 */
class NoiseProofTest {
    private fun rms(a: FloatArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += a[i].toDouble() * a[i]
        return sqrt(s / (to - from).coerceAtLeast(1))
    }

    @Test fun noiseDropsAtLeast10dB() {
        val sr = 48000
        val total = sr * 4
        val input = FloatArray(total)
        val rnd = Random(7)
        var lp = 0f
        for (i in 0 until total) {
            val w = rnd.nextFloat() * 2f - 1f
            lp += 0.15f * (w - lp)
            input[i] = lp * 0.6f
        }
        val from = (sr * 1.2).toInt()
        val to = (sr * 2.4).toInt()
        for (i in from until to) {
            val x = sin(2 * PI * 220 * i / sr) + 0.5 * sin(2 * PI * 440 * i / sr) +
                0.25 * sin(2 * PI * 660 * i / sr)
            input[i] += (0.3 * x).toFloat()
        }

        val p = DenoiseParams().also { it.strength = 1f }
        val eng = DenoiseEngine(p, sr, 1)
        val out = FloatArray(total + 16384)
        val tmp = FloatArray(4096)
        var o = 0
        var i = 0
        while (i < total) {
            val f = min(480, total - i)
            val chunk = FloatArray(f) { input[i + it] }
            val produced = eng.process(chunk, f, tmp)
            System.arraycopy(tmp, 0, out, o, produced)
            o += produced
            i += f
        }

        val a = (sr * 0.6).toInt(); val b = (sr * 1.1).toInt()
        val before = rms(input, a, b)
        val after = rms(out, a, b)
        val dropDb = 20.0 * log10(before / after)
        val speechBefore = rms(input, (sr * 1.5).toInt(), (sr * 2.0).toInt())
        val speechAfter = rms(out, (sr * 1.5).toInt(), (sr * 2.0).toInt())
        val speechLossDb = 20.0 * log10(speechBefore / speechAfter)
        println("noise RMS before=${before} after=${after} drop=${dropDb}dB speechLoss=${speechLossDb}dB")
        assertTrue("الضوضاء نزلت ${dropDb}dB بس", dropDb >= 10.0)
        assertTrue("الكلام اتضعف ${speechLossDb}dB", speechLossDb < 3.0)
    }
}
