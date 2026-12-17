package com.montajee

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * كشف الطبقة وتغييرها بدون مكتبات خارجية.
 * - [detectHz]: أوتوكوريليشن مطبَّع على نافذة قصيرة.
 * - [Shifter]: إزاحة طبقة بقراءة متغيرة السرعة مع نافذتين متداخلتين (تأخير ~نافذة واحدة).
 */
object PitchDetect {
    /** يعيد التردد بالهرتز أو 0 إذا لم يجد طبقة واضحة. */
    fun detectHz(buf: FloatArray, size: Int, sampleRate: Int): Double {
        val minLag = max(16, (sampleRate / 1000.0).toInt())
        val maxLag = min(size / 2, (sampleRate / 70.0).toInt())
        if (maxLag <= minLag + 8) return 0.0
        val n = size - maxLag
        if (n < 64) return 0.0
        val r = DoubleArray(maxLag + 2)
        for (lag in minLag..maxLag) {
            var sum = 0.0; var e1 = 0.0; var e2 = 0.0
            for (i in 0 until n) {
                val a = buf[i].toDouble(); val b = buf[i + lag].toDouble()
                sum += a * b; e1 += a * a; e2 += b * b
            }
            val d = Math.sqrt(e1 * e2)
            r[lag] = if (d > 1e-9) sum / d else 0.0
        }
        var best = minLag
        for (lag in minLag..maxLag) if (r[lag] > r[best]) best = lag
        if (r[best] < 0.3) return 0.0
        // أول قمة محلية قريبة من أعلى تطابق (يمنع اختيار مضاعف الطبقة)
        var first = best
        for (lag in minLag + 1 until maxLag) {
            if (r[lag] >= 0.85 * r[best] && r[lag] > r[lag - 1] && r[lag] >= r[lag + 1]) { first = lag; break }
        }
        var refined = first.toDouble()
        if (first > minLag && first < maxLag) {
            val y0 = r[first - 1]; val y1 = r[first]; val y2 = r[first + 1]
            val den = y0 - 2 * y1 + y2
            if (abs(den) > 1e-9) refined += 0.5 * (y0 - y2) / den
        }
        val hz = sampleRate / refined
        return if (hz in 60.0..1200.0) hz else 0.0
    }

    fun semitones(from: Double, to: Double): Double =
        if (from <= 0.0 || to <= 0.0) 0.0 else 12.0 * (Math.log(to / from) / Math.log(2.0))
}

/**
 * إزاحة طبقة بسيطة: حلقتان للقراءة تتقدمان بمعدل [ratio] وتتقاطعان بنافذة Hann.
 * [ratio] = 1 يعني بدون تغيير. التأخير الكلي يساوي [window] عينة.
 */
class Shifter(private val window: Int = 1024) {
    private val buf = FloatArray(window * 8)
    private var writeIdx = 0
    private var readA = 0.0
    private var readB = 0.0
    private var phase = 0.0
    private val hop = window / 2

    fun reset() {
        buf.fill(0f); writeIdx = 0
        readA = -(window * 2).toDouble()
        readB = readA - window
        phase = 0.0
    }

    fun push(x: Float) {
        buf[writeIdx] = x
        writeIdx = (writeIdx + 1) % buf.size
    }

    /** يقرأ عينة واحدة بعد دفع [window] عينات على الأقل. */
    fun read(ratio: Double): Float {
        val r = ratio.coerceIn(0.5, 2.0)
        readA += r
        readB += r
        // إعادة ضبط الحلقة عندما تتجاوز الكتابة
        val maxAhead = (buf.size - window - 2).toDouble()
        if (readA > writeIdx - window + 0.0) readA -= window.toDouble()
        if (readB > writeIdx - window + 0.0) readB -= window.toDouble()
        if (readA < writeIdx - maxAhead) readA = writeIdx - maxAhead
        if (readB < writeIdx - maxAhead) readB = writeIdx - maxAhead
        val wa = hann(readA - (writeIdx - window))
        val wb = hann(readB - (writeIdx - window))
        val a = sampleAt(readA) * wa
        val b = sampleAt(readB) * wb
        val norm = wa + wb
        return if (norm > 1e-4f) (a + b) / norm else a + b
    }

    private fun hann(pos: Double): Float {
        val p = pos / window
        val t = p - Math.floor(p)
        return (0.5 - 0.5 * cos(2.0 * Math.PI * t)).toFloat()
    }

    private fun sampleAt(pos: Double): Float {
        val base = Math.floor(pos).toInt()
        val frac = (pos - base).toFloat()
        val i0 = ((base % buf.size) + buf.size) % buf.size
        val i1 = (i0 + 1) % buf.size
        return buf[i0] * (1f - frac) + buf[i1] * frac
    }

    companion object {
        fun ratioFor(semitones: Double): Double = 2.0.pow(semitones / 12.0)
    }
}
