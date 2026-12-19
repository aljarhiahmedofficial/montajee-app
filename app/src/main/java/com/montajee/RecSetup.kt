package com.montajee

import android.content.Context

/**
 * إعدادات التسجيل اللي بيختارها المستخدم قبل ما يبدأ: معدل العينات، القنوات، الصيغة والجودة.
 * الإعداد بيتحفظ ويبقى الافتراضي للتسجيل الجاي.
 */
data class RecSetup(
    val rate: Int = 48000,
    val channels: Int = 1,
    val format: String = "wav",      // "wav" أو "m4a"
    val bits: Int = 16,              // 16 أو 24 (لـWAV)
    val bitrateKbps: Int = 192,      // لـM4A/AAC
) {
    val rateLabel: String get() = when (rate) {
        44100 -> "44.1 كيلوهرتز"
        48000 -> "48 كيلوهرتز"
        22050 -> "22.05 كيلوهرتز"
        16000 -> "16 كيلوهرتز"
        else -> "$rate هرتز"
    }
    val channelsLabel: String get() = if (channels == 2) "ستيريو" else "مونو"
    val formatLabel: String get() = if (format == "m4a") "M4A، $bitrateKbps كيلوبت" else "WAV، $bits بت"

    fun summary(): String = "$rateLabel، $channelsLabel، $formatLabel"
    fun spoken(): String = "معدل العينات $rateLabel، القنوات $channelsLabel، الصيغة $formatLabel"
}

object RecPrefs {
    private const val PREFS = "montajee"
    private const val KEY_RATE = "rec_rate"
    private const val KEY_CH = "rec_channels"
    private const val KEY_FMT = "rec_format"
    private const val KEY_BITS = "rec_bits"
    private const val KEY_BR = "rec_bitrate"

    fun load(ctx: Context): RecSetup = try {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        RecSetup(
            rate = p.getInt(KEY_RATE, 48000),
            channels = p.getInt(KEY_CH, 1),
            format = p.getString(KEY_FMT, "wav") ?: "wav",
            bits = p.getInt(KEY_BITS, 16),
            bitrateKbps = p.getInt(KEY_BR, 192),
        )
    } catch (_: Throwable) { RecSetup() }

    fun save(ctx: Context, s: RecSetup) {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_RATE, s.rate).putInt(KEY_CH, s.channels)
                .putString(KEY_FMT, s.format).putInt(KEY_BITS, s.bits)
                .putInt(KEY_BR, s.bitrateKbps).apply()
        } catch (_: Throwable) { }
    }
}
