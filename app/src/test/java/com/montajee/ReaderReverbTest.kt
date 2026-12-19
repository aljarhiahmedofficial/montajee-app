package com.montajee

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin

/**
 * فحص مؤثر القراء بالشريط الواحد: الـWet بس هو اللي بيتغير، والذيل بيتطوّل مع القوة،
 * ومسار الصدى مفلتر (مفيش طنّة واطية) وما بيبقاش فيه NaN.
 */
class ReaderReverbTest {

    private val sr = 48000

    /** يشغّل سلسلة ريفيرب بس (من غير تنظيف ولا كومبريسور) على نبضة، ويرجّع الخرج. */
    private fun impulse(fx: StudioFx, seconds: Double = 6.0): FloatArray {
        val chain = LiveChain(fx, sr, 1)
        val n = (sr * seconds).toInt()
        val data = FloatArray(n)
        data[0] = 0.6f
        chain.process(data, n)
        return data
    }

    private fun rms(a: FloatArray, from: Int = 0, to: Int = a.size): Double {
        var s = 0.0
        var c = 0
        for (i in from until minOf(to, a.size)) { s += a[i].toDouble() * a[i]; c++ }
        return if (c == 0) 0.0 else Math.sqrt(s / c)
    }

    private fun readerFx(strength: Float, hall: Int): StudioFx = StudioFx().also { f ->
        f.readerStrength = strength
        f.readerHall = hall
        f.revHpHz = 220f
        f.revLpHz = 8000f
        StudioPresets.applyReaderStrength(f)
        f.denoiseOn = false
        f.compOn = false
        f.hpfOn = false
        for (i in f.eq.indices) f.eq[i] = 0f
        f.echoOn = false
        f.tuneOn = false
        f.harmOn = false
        f.shiftOn = false
        f.vocoderOn = false
        f.vibratoOn = false
        f.distOn = false
    }

    /** زمن الهبوط 60 ديسيبل (RT60) من منحنى الطاقة في النافذة اللي بعد النبضة. */
    private fun rt60(out: FloatArray): Double {
        val win = sr / 20 // 50 مللي ثانية
        val env = ArrayList<Double>()
        var i = win
        while (i + win < out.size) {
            env.add(rms(out, i, i + win))
            i += win
        }
        val peak = env.maxOrNull() ?: return 0.0
        if (peak <= 0.0) return 0.0
        val start = env.indexOfFirst { it > peak * 0.35 }.coerceAtLeast(0)
        var last = -1.0
        var lastAt = 0
        for (k in start until env.size) {
            val db = 20 * log10((env[k] + 1e-9) / peak)
            if (db > -55.0) { last = db; lastAt = k }
        }
        val first = start
        val firstDb = 20 * log10((env[first] + 1e-9) / peak)
        if (last >= firstDb) return 0.0
        val frames = (lastAt - first).toDouble()
        if (frames <= 0.0) return 0.0
        val slopePerFrame = (last - firstDb) / frames
        if (slopePerFrame >= 0.0) return 0.0
        return (-60.0 / slopePerFrame) * (win.toDouble() / sr)
    }

    @Test
    fun strengthRaisesTheWetOnly() {
        val dry = readerFx(0f, 0)
        val mid = readerFx(50f, 0)
        val max = readerFx(100f, 0)
        assertTrue("0 المفروض صوت جاف", dry.revMix < 0.01f)
        assertTrue("50 لازم يبقى صدى متوازن", mid.revMix in 0.10f..0.20f)
        assertTrue("100 لازم يبقى أعلى من 50", max.revMix > mid.revMix)
        assertTrue("الصدى في كل الأحوال تحت الصوت الأصلي", max.revMix < 0.6f)
        assertTrue("البري ديلاي لازم يفضل قصير", mid.revPreDelayMs in 15f..25f)
    }

    @Test
    fun tailGrowsWithStrengthAndStaysControlled() {
        val t0 = rt60(impulse(readerFx(10f, 0)))
        val t50 = rt60(impulse(readerFx(50f, 0)))
        val t100 = rt60(impulse(readerFx(100f, 0)))
        assertTrue("الذيل لازم يطول مع القوة: $t0 / $t50 / $t100", t100 > t50 && t50 > t0)
        assertTrue("ذيل المسجد في أقصى قوة لازم يبقى بين 2 و6 ثواني: $t100", t100 in 2.0..6.0)
    }

    @Test
    fun wetIsFilteredAndFinite() {
        val fx = readerFx(80f, 0)
        val out = impulse(fx)
        assertTrue("خرج فيه قيم فاسدة", out.all { it.isFinite() })
        assertTrue("الخرج بيطلع فوق الحد", out.all { kotlin.math.abs(it) <= 1.0001f })
        // مقارنة مسار الصدى على نغمة واطية (60 هرتز) ونغمة متوسطة (1 كيلو): الهاي باس لازم يخفّض الواطي.
        fun toneWet(hz: Double): Double {
            val f = readerFx(80f, 0)
            val chain = LiveChain(f, sr, 1)
            val n = sr
            val data = FloatArray(n) { (0.3 * sin(2 * PI * hz * it / sr)).toFloat() }
            val dryCopy = data.copyOf()
            chain.process(data, n)
            val wetOnly = FloatArray(n) { data[it] - dryCopy[it] }
            return rms(wetOnly, n / 2, n)
        }
        val low = toneWet(60.0)
        val midTone = toneWet(1000.0)
        assertTrue("الطنّة الواطية لازم تبقى أقل بكتير من الوسط: $low / $midTone", low < midTone * 0.6)
    }

    @Test
    fun studioModeIsShorterThanMosque() {
        val mosque = rt60(impulse(readerFx(70f, 0)))
        val studio = rt60(impulse(readerFx(70f, 1)))
        assertTrue("الاستوديو لازم يبقى أقصر من المسجد: $mosque / $studio", studio < mosque)
    }
}
