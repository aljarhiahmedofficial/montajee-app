package com.montajee

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** كل شريط في لوحة إزالة الضوضاء لازم يغيّر الناتج فعلاً: نقيس RMS لكل قيمة. */
class DenoiseSlidersTest {

    private val sr = 48000
    private val total = sr * 4

    private fun noisy(): FloatArray {
        val d = FloatArray(total)
        val rnd = Random(3)
        var lp = 0f
        for (i in 0 until total) {
            val w = rnd.nextFloat() * 2f - 1f
            lp += 0.12f * (w - lp)
            d[i] = lp * 0.5f
        }
        // كلام شبيه بالحقيقي: نغمات متعددة + ضجيج مضمّن (الحقيقي مش نغمة نقية)
        val rnd2 = Random(9)
        for (i in (sr * 2).toInt() until (sr * 3).toInt()) {
            val t = i.toDouble()
            var v = 0.22 * sin(2 * PI * 180 * t / sr) + 0.16 * sin(2 * PI * 520 * t / sr) +
                0.12 * sin(2 * PI * 1100 * t / sr) + 0.08 * sin(2 * PI * 2400 * t / sr)
            v += (rnd2.nextFloat() * 2f - 1f) * 0.05
            d[i] += v.toFloat()
        }
        return d
    }

    private fun rms(a: FloatArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += a[i].toDouble() * a[i]
        return sqrt(s / (to - from).coerceAtLeast(1))
    }

    private fun run(fx: StudioFx, input: FloatArray): FloatArray {
        val chain = LiveChain(fx, sr, 1, preview = false)
        val buf = input.copyOf()
        var k = 0
        while (k < total) {
            val n = minOf(4096, total - k)
            val block = buf.copyOfRange(k, k + n)
            chain.process(block, n)
            System.arraycopy(block, 0, buf, k, n)
            k += n
        }
        return buf
    }

    private fun base() = StudioFx().also {
        it.denoiseOn = true; it.denoiseStrength = 0.5f
        it.denoiseProtect = 0.6f; it.denoiseGate = 0.5f
        it.hpfOn = true; it.hpfHz = 90f; it.outputGainDb = 0f
    }

    private fun dropDb(input: FloatArray, out: FloatArray): Double {
        val a = (sr * 0.6).toInt(); val b = (sr * 1.4).toInt()
        return 20.0 * log10(rms(input, a, b) / rms(out, a, b))
    }

    @Test
    fun everySliderChangesTheResult() {
        val input = noisy()
        val ref = base()

        val s20 = dropDb(input, run(base().also { it.denoiseStrength = 0.2f }, input))
        val s80 = dropDb(input, run(base().also { it.denoiseStrength = 0.8f }, input))

        // الحماية بتأثر على نطاق الكلام: نقيس مستوى الكلام بعد التنظيف
        val speechFrom = (sr * 2.2).toInt(); val speechTo = (sr * 2.8).toInt()
        val p0out = run(base().also { it.denoiseProtect = 0f }, input)
        val p100out = run(base().also { it.denoiseProtect = 1f }, input)
        val speechRef = rms(input, speechFrom, speechTo)
        val p0 = 20.0 * log10(speechRef / rms(p0out, speechFrom, speechTo))
        val p100 = 20.0 * log10(speechRef / rms(p100out, speechFrom, speechTo))

        val g0 = dropDb(input, run(base().also { it.denoiseGate = 0f }, input))
        val g100 = dropDb(input, run(base().also { it.denoiseGate = 1f }, input))

        val h40 = dropDb(input, run(base().also { it.hpfHz = 40f }, input))
        val h200 = dropDb(input, run(base().also { it.hpfHz = 200f }, input))

        val low = run(base().also { it.outputGainDb = -6f }, input)
        val high = run(base().also { it.outputGainDb = 6f }, input)
        val gainDelta = 20.0 * log10(rms(high, 0, total) / rms(low, 0, total))

        println(
            "SLIDERS strength20=${"%.2f".format(s20)}dB strength80=${"%.2f".format(s80)}dB | " +
                "protect0_speechLoss=${"%.2f".format(p0)}dB protect100_speechLoss=${"%.2f".format(p100)}dB | " +
                "gate0=${"%.2f".format(g0)}dB gate100=${"%.2f".format(g100)}dB | " +
                "hpf40=${"%.2f".format(h40)}dB hpf200=${"%.2f".format(h200)}dB | gainDelta=${"%.2f".format(gainDelta)}dB"
        )
        assertTrue("القوة مش بتأثر: $s20 vs $s80", s80 > s20 + 1.0)
        assertTrue("الحماية مش بتأثر على الكلام: $p0 vs $p100", p100 < p0 - 0.5)
        assertTrue("حساسية السكوت مش بتأثر: $g0 vs $g100", g100 > g0 + 0.5)
        assertTrue("قطع الترددات مش بيأثر: $h40 vs $h200", h200 > h40 + 0.5)
        assertTrue("مكسب الخرج مش بيأثر: $gainDelta", kotlin.math.abs(gainDelta - 12.0) < 1.5)
        // والافتراضي لازم ينضف فعلاً
        assertTrue("الافتراضي ضعيف: ${dropDb(input, run(ref, input))}dB", dropDb(input, run(ref, input)) > 10.0)
    }
}
