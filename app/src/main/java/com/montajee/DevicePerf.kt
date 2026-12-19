package com.montajee

import java.io.File

/**
 * تقدير قوة الجهاز عشان نختار وضع الأداء المناسب: الأجهزة الاقتصادية (زي OPPO A16)
 * بتقطع لو شغّلنا كل المؤثرات حية، فبنشتغل عليها بمعاينة خفيفة وبنسجل ٤٤٫١ كيلوهرتز مونو.
 */
object DevicePerf {

    @Volatile private var cached: Boolean? = null

    fun isWeak(): Boolean {
        cached?.let { return it }
        val weak = try { compute() } catch (_: Throwable) { false }
        cached = weak
        return weak
    }

    private fun compute(): Boolean {
        val cores = Runtime.getRuntime().availableProcessors()
        var maxKhz = 0L
        try {
            val base = File("/sys/devices/system/cpu")
            base.listFiles()?.forEach { d ->
                val f = File(d, "cpufreq/cpuinfo_max_freq")
                if (f.exists()) {
                    val v = f.readText().trim().toLongOrNull() ?: 0L
                    if (v > maxKhz) maxKhz = v
                }
            }
        } catch (_: Throwable) { }
        // أنوية قليلة أو تردد أقصى أقل من ٢ جيجاهرتز = جهاز اقتصادي
        if (cores <= 4) return true
        if (maxKhz in 1..2_000_000L) return true
        // ذاكرة صغيرة كمان علامة
        return false
    }
}
