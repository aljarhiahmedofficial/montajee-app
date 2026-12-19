package com.montajee

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

/** فحص إزالة الضوضاء الطيفية: الضوضاء الثابتة بتقل، ونغمة الكلام بتفضل موجودة. */
class DenoiseTest {

    private val sr = 48000

    private fun run(input: FloatArray, strength: Float): FloatArray {
        val d = DenoiseChannel(sr, strength)
        val out = FloatArray(input.size)
        for (i in input.indices) out[i] = d.next(input[i])
        return out
    }

    private fun rms(a: FloatArray, from: Int, to: Int): Double {
        var s = 0.0
        var n = 0
        for (i in from until minOf(to, a.size)) { s += a[i].toDouble() * a[i]; n++ }
        return if (n == 0) 0.0 else Math.sqrt(s / n)
    }

    private fun db(a: Double, b: Double): Double = 20.0 * Math.log10((a + 1e-12) / (b + 1e-12))

    private fun scene(): FloatArray {
        val rnd = Random(7)
        val n = sr * 3
        val x = FloatArray(n)
        for (i in 0 until n) {
            val noise = (rnd.nextDouble() * 2 - 1).toFloat() * 0.03f
            val tone = if (i in sr until 2 * sr) (0.35 * sin(2 * PI * 1000.0 * i / sr)).toFloat() else 0f
            x[i] = noise + tone
        }
        return x
    }

    @Test
    fun steadyNoiseIsCutAndSpeechSurvives() {
        val input = scene()
        val out = run(input, 0.5f)
        assertTrue("خرج فيه قيم فاسدة", out.all { it.isFinite() })
        assertTrue("الخرج بيطلع فوق الحد", out.all { kotlin.math.abs(it) < 1.5f })

        // الضوضاء لوحدها في الجزء الأخير (بعد ما البصمة اتعلمت)
        val noiseIn = rms(input, 2 * sr + sr / 4, 3 * sr - 1000)
        val noiseOut = rms(out, 2 * sr + sr / 4, 3 * sr - 1000)
        val cut = db(noiseIn, noiseOut)
        assertTrue("الضوضاء لازم تقل 5 ديسيبل على الأقل، اتقلت $cut", cut >= 5.0)

        // الكلام (نغمة 1 كيلو) لازم يفضل
        val speechIn = rms(input, sr + sr / 4, 2 * sr - sr / 4)
        val speechOut = rms(out, sr + sr / 4, 2 * sr - sr / 4)
        val keep = db(speechOut, speechIn)
        assertTrue("الكلام لازم يفضل محتفظ بأكتر من 60%، النسبة $keep ديسيبل", keep > -4.5)
    }

    @Test
    fun zeroStrengthLeavesAudioAlone() {
        val input = scene()
        val out = run(input, 0f)
        val keep = db(rms(out, sr, 2 * sr), rms(input, sr, 2 * sr))
        assertTrue("عند القوة صفر مفيش تغيير ملموس، الفرق $keep ديسيبل", kotlin.math.abs(keep) < 1.5)
    }
}
