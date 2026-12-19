package com.montajee

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * تقليل ضوضاء طيفي حقيقي (مش gate):
 *
 * 1) بصمة ضوضاء: أول ~350 مللي ثانية من التسجيل بتتحسب كمتوسط طيف وتُستخدم كمرجع.
 * 2) طرح طيفي متحفظ (over-subtraction 1.2–1.5) مع أرضية عند -12 ديسيبل وتنعيم زمني للأرباح.
 * 3) حماية نطاق الكلام (300 هرتز – 4 كيلو): طرح أخف وأرضية أعلى عشان الكلام يفضل طبيعي.
 * 4) expander ناعم في الآخر بدل قطع السكوت المفاجئ، ودي-إسر خفيف على الحروف الساكنة.
 *
 * كل قناة ليها حالتها. التأخير الكلي إطار واحد (1024 عينة، ~21 مللي ثانية عند 48 كيلو).
 */
class DenoiseChannel(
    private val sampleRate: Int,
    strength: Float,
    fftSize: Int = 1024,
    protect: Float = 0.6f,
    gateSens: Float = 0.5f,
) {

    @Volatile var strength: Float = strength.coerceIn(0f, 1f)
    /** حماية نطاق الكلام 0..1. */
    @Volatile var protect: Float = protect.coerceIn(0f, 1f)
    /** حساسية السكوت 0..1. */
    @Volatile var gateSens: Float = gateSens.coerceIn(0f, 1f)

    private val n = fftSize.coerceIn(256, 4096)
    private val hop = n / 2
    private val bins = n / 2 + 1
    private val win = FloatArray(n) { (0.5 - 0.5 * cos(2.0 * PI * it / (n - 1))).toFloat() }

    private val inBuf = FloatArray(n)
    private var inFill = 0
    private val acc = FloatArray(n)              // overlap-add
    private val outRing = FloatArray(hop)        // مخرج جاهز بدون أي تخصيص ذاكرة
    private var outPos = hop

    private val noise = FloatArray(bins)
    private var noiseFrames = 0
    private val profileFrames = max(8, (0.35 * sampleRate / hop).toInt())

    private val prevGain = FloatArray(bins) { 1f }
    private val re = FloatArray(n)
    private val im = FloatArray(n)

    // expander ناعم + دي-إسر
    private var env = 0f
    private var gainSm = 1f
    private var deEssLp = 0f
    private var deEssEnv = 0f

    private var s = strength.coerceIn(0f, 1f)
    private var alpha = 1.3f + 0.4f * s
    // أرضية الكسب -18 ديسيبل: الضوضاء تختفي فعلاً بدل ما تفضل مسموعة
    private var floorGain = if (s < 0.05f) 1f else 0.125f
    private val speechLo = max(1, (300.0 * n / sampleRate).toInt())
    private val speechHi = min(bins - 1, (4000.0 * n / sampleRate).toInt())
    private val deEssCoef = (1.0 - kotlin.math.exp(-2.0 * PI * 5000.0 / sampleRate)).toFloat()

    /** عينة واحدة داخل، عينة واحدة خارج (بعد التأخير). */
    fun next(x0: Float): Float {
        s = strength.coerceIn(0f, 1f)
        alpha = 1.3f + 0.4f * s
        floorGain = if (s < 0.05f) 1f else 0.125f
        var x = x0
        // expander ناعم: بيقلل السكوت بالتدريج بدل القطع
        val a = abs(x)
        env = if (a > env) env + (a - env) * 0.35f else env + (a - env) * 0.02f
        val target = when {
            env > 0.02f -> 1f
            env > 0.004f -> 0.55f + (env - 0.004f) / 0.016f * 0.45f
            else -> 0.55f
        }
        gainSm += (target - gainSm) * 0.002f
        x *= 1f - s * (1f - gainSm)

        // دي-إسر خفيف على الحروف الساكنة
        if (s > 0.05f) {
            deEssLp += deEssCoef * (x - deEssLp)
            val sib = abs(x - deEssLp)
            deEssEnv = if (sib > deEssEnv) sib else deEssEnv * 0.9993f
            x *= 1f / (1f + s * deEssEnv * 5f)
        }

        inBuf[inFill++] = x
        if (inFill >= n) {
            frame()
            System.arraycopy(inBuf, hop, inBuf, 0, n - hop)
            inFill = hop
        }
        return if (outPos < hop) outRing[outPos++] else 0f
    }

    private fun frame() {
        for (i in 0 until n) {
            re[i] = inBuf[i] * win[i]
            im[i] = 0f
        }
        fft(re, im, false)
        // هل فيه كلام في الفريم ده؟ بنقارن طاقة نطاق الكلام بأرضية الضوضاء.
        // لو مفيش كلام، بنشيل الضوضاء بأقصى قوة بدل ما نحمي نطاق فاضي.
        var speechNow = false
        if (noiseFrames >= profileFrames) {
            var e = 0f; var en = 0f
            for (k in speechLo..speechHi) {
                e += sqrt(re[k] * re[k] + im[k] * im[k])
                en += noise[k]
            }
            // حساسية السكوت: كل ما زادت، الفريم بيتحسب سكوت أسهل فالتنظيف يبقى أقوى
            speechNow = e > en * (1.0f + 1.2f * gateSens.coerceIn(0f, 1f))
        }
        for (k in 0 until bins) {
            val mag = sqrt(re[k] * re[k] + im[k] * im[k])
            if (noiseFrames < profileFrames) {
                noise[k] += mag
            } else {
                if (speechNow && k in speechLo..speechHi) {
                    // حماية الكلام: طرح أخف وأرضية أعلى
                    val pr = protect.coerceIn(0f, 1f)
                    val a = alpha * (0.30f + 0.55f * (1f - pr))
                    val fl = max(floorGain, 0.45f + 0.45f * pr)
                    val g = max(fl, 1f - a * (noise[k] / max(mag, 1e-6f)))
                    prevGain[k] = prevGain[k] * 0.55f + g * 0.45f
                } else {
                    val g = max(floorGain, 1f - alpha * (noise[k] / max(mag, 1e-6f)))
                    prevGain[k] = prevGain[k] * 0.55f + g * 0.45f
                }
                val g = if (s < 0.02f) 1f else prevGain[k]
                re[k] *= g; im[k] *= g
                if (k > 0 && k < bins - 1) { re[n - k] *= g; im[n - k] *= g }
            }
        }
        if (noiseFrames < profileFrames) {
            noiseFrames++
            if (noiseFrames == profileFrames) for (k in 0 until bins) noise[k] /= profileFrames.toFloat()
        }
        fft(re, im, true)
        // تصحيح مستوى إعادة التركيب: نافذة هان مرتين مع تداخل 50% بترفع المستوى 1.5 مرة
        for (i in 0 until n) {
            acc[i] += re[i] * win[i] * 1.3333f
            if (i < hop) outRing[i] = acc[i]
        }
        outPos = 0
        System.arraycopy(acc, hop, acc, 0, n - hop)
        java.util.Arrays.fill(acc, n - hop, n, 0f)
    }

    /** FFT تكراري في المكان (radix-2). */
    private fun fft(r: FloatArray, im: FloatArray, inverse: Boolean) {
        val nn = r.size
        var j = 0
        for (i in 1 until nn) {
            var bit = nn shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) {
                var t = r[i]; r[i] = r[j]; r[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= nn) {
            val ang = 2.0 * PI / len * (if (inverse) 1 else -1)
            val wr = cos(ang).toFloat()
            val wi = kotlin.math.sin(ang).toFloat()
            var i = 0
            while (i < nn) {
                var curR = 1f; var curI = 0f
                for (k in 0 until len / 2) {
                    val ur = r[i + k]; val ui = im[i + k]
                    val vr = r[i + k + len / 2] * curR - im[i + k + len / 2] * curI
                    val vi = r[i + k + len / 2] * curI + im[i + k + len / 2] * curR
                    r[i + k] = ur + vr; im[i + k] = ui + vi
                    r[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val nr = curR * wr - curI * wi
                    curI = curR * wi + curI * wr
                    curR = nr
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until nn) { r[i] /= nn; im[i] /= nn }
    }
}

/** يحسب مقدار التخفيض المتوقع للضوضاء الثابتة، للاختبارات والفحص السريع. */
fun denoiseNoiseFloorDb(strength: Float): Float = 20f * log10(max(0.25f, 1f - (1.2f + 0.3f * strength.coerceIn(0f, 1f)) * 0.6f))
