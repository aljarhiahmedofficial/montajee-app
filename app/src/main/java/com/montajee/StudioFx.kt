package com.montajee

/**
 * إعدادات الاستوديو: كل مؤثر له مفتاح تشغيل وبارامترات مستقلة، مشتركة بين التسجيل الحي
 * والمعاينة والحفظ. كل القيم volatile حتى يقرأها خيط الصوت فورًا بدون قفل.
 */
class StudioFx {
    @Volatile var version = 0

    // المدخل والمونيتور
    @Volatile var inputGainDb = 0f
    @Volatile var monitorOn = true
    @Volatile var monitorLevel = 0.85f

    // تقليل الضوضاء
    @Volatile var denoiseOn = false
    @Volatile var denoiseStrength = 0.5f

    // فلتر الترددات المنخفضة
    @Volatile var hpfOn = false
    @Volatile var hpfHz = 90f

    /** عشرة ترددات: 31، 62، 125، 250، 500، 1k، 2k، 4k، 8k، 16k هرتز، بالديسيبل. */
    val eq = FloatArray(10)

    // الكومبريسور
    @Volatile var compOn = false
    @Volatile var compThreshold = -20f
    @Volatile var compRatio = 3f
    @Volatile var compAttackMs = 10f
    @Volatile var compReleaseMs = 140f
    @Volatile var compMakeupDb = 0f
    @Volatile var compMix = 1f

    // تصحيح الطبقة
    @Volatile var tuneOn = false
    @Volatile var tuneKey = 0
    @Volatile var tuneScale = 1
    @Volatile var tuneStrength = 0.85f
    @Volatile var tuneSpeed = 0.55f

    // هارموني وكورس
    @Volatile var harmOn = false
    @Volatile var harmVoices = 2
    @Volatile var harmDetuneCents = 14f
    @Volatile var harmMix = 0.35f
    @Volatile var harmWidth = 0.6f

    // تغيير الطبقة ولون الصوت
    @Volatile var shiftOn = false
    @Volatile var shiftSemitones = 0f
    @Volatile var formant = 0f

    // فوكودر
    @Volatile var vocoderOn = false
    @Volatile var vocoderNote = 0f
    @Volatile var vocoderBright = 0.5f
    @Volatile var vocoderMix = 0.8f

    // إيكو
    @Volatile var echoOn = false
    @Volatile var echoMs = 320f
    @Volatile var echoFeedback = 0.35f
    @Volatile var echoMix = 0.3f
    @Volatile var echoDuck = 0f

    // ريفيرب
    @Volatile var reverbOn = false
    @Volatile var revRoom = 0.55f
    @Volatile var revDamp = 0.45f
    @Volatile var revPreDelayMs = 20f
    @Volatile var revWidth = 0.7f
    @Volatile var revMix = 0.25f

    // فيبريتو
    @Volatile var vibratoOn = false
    @Volatile var vibRateHz = 5f
    @Volatile var vibDepth = 0.3f

    // دستورشن
    @Volatile var distOn = false
    @Volatile var distDrive = 0.3f
    @Volatile var distMix = 0.4f

    // الخرج
    @Volatile var outputGainDb = 0f

    fun touch() { version++ }

    fun copy(): StudioFx = StudioFx().also { d ->
        d.inputGainDb = inputGainDb; d.monitorOn = monitorOn; d.monitorLevel = monitorLevel
        d.denoiseOn = denoiseOn; d.denoiseStrength = denoiseStrength
        d.hpfOn = hpfOn; d.hpfHz = hpfHz
        for (i in eq.indices) d.eq[i] = eq[i]
        d.compOn = compOn; d.compThreshold = compThreshold; d.compRatio = compRatio
        d.compAttackMs = compAttackMs; d.compReleaseMs = compReleaseMs
        d.compMakeupDb = compMakeupDb; d.compMix = compMix
        d.tuneOn = tuneOn; d.tuneKey = tuneKey; d.tuneScale = tuneScale
        d.tuneStrength = tuneStrength; d.tuneSpeed = tuneSpeed
        d.harmOn = harmOn; d.harmVoices = harmVoices; d.harmDetuneCents = harmDetuneCents
        d.harmMix = harmMix; d.harmWidth = harmWidth
        d.shiftOn = shiftOn; d.shiftSemitones = shiftSemitones; d.formant = formant
        d.vocoderOn = vocoderOn; d.vocoderNote = vocoderNote; d.vocoderBright = vocoderBright; d.vocoderMix = vocoderMix
        d.echoOn = echoOn; d.echoMs = echoMs; d.echoFeedback = echoFeedback; d.echoMix = echoMix; d.echoDuck = echoDuck
        d.reverbOn = reverbOn; d.revRoom = revRoom; d.revDamp = revDamp
        d.revPreDelayMs = revPreDelayMs; d.revWidth = revWidth; d.revMix = revMix
        d.vibratoOn = vibratoOn; d.vibRateHz = vibRateHz; d.vibDepth = vibDepth
        d.distOn = distOn; d.distDrive = distDrive; d.distMix = distMix
        d.outputGainDb = outputGainDb
    }

    /** أي وحدة مفعّلة الآن؟ يُستخدم لتفادي تشغيل السلسلة كلها على الفاضي. */
    fun anyOn(): Boolean = denoiseOn || hpfOn || eq.any { it != 0f } || compOn || tuneOn || harmOn ||
        shiftOn || formant != 0f || vocoderOn || echoOn || reverbOn || vibratoOn || distOn ||
        inputGainDb != 0f || outputGainDb != 0f

    /** طول الذيل (الإيكو والريفيرب) حتى لا يُقطع آخر الصوت عند الحفظ. */
    fun tailMs(): Long {
        var t = 0L
        if (echoOn && echoMix > 0.01f) t = maxOf(t, (echoMs * 6).toLong().coerceAtMost(4000L))
        if (reverbOn && revMix > 0.01f) t = maxOf(t, 2500L)
        return t
    }

    fun summary(): String {
        val on = ArrayList<String>()
        if (denoiseOn) on.add("تنظيف")
        if (hpfOn) on.add("فلتر")
        if (eq.any { it != 0f }) on.add("ترددات")
        if (compOn) on.add("كومبريسور")
        if (tuneOn) on.add("أوتوتيون")
        if (harmOn) on.add("هارموني")
        if (shiftOn || formant != 0f) on.add("طبقة")
        if (vocoderOn) on.add("فوكودر")
        if (echoOn) on.add("إيكو")
        if (reverbOn) on.add("ريفيرب")
        if (vibratoOn) on.add("فيبريتو")
        if (distOn) on.add("دستورشن")
        return if (on.isEmpty()) "بدون مؤثرات" else on.joinToString("، ")
    }
}

/** أسماء المفاتيح والمقامات، مشتركة بين الشاشة والصوت. */
object MusicKeys {
    val keyNames = arrayOf("دو", "دو دييز", "ري", "مي بيمول", "مي", "فا", "فا دييز", "صول", "صول دييز", "لا", "سي بيمول", "سي")
    val scaleNames = arrayOf(
        "كل النوتات", "ماچور", "مينور", "حجاز", "بياتي", "راست", "كرد", "صبا",
    )
    private val major = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val minor = intArrayOf(0, 2, 3, 5, 7, 8, 10)
    private val hijaz = intArrayOf(0, 1, 4, 5, 7, 8, 10)
    private val bayati = intArrayOf(0, 2, 3, 5, 7, 8, 10)
    private val rast = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val kurd = intArrayOf(0, 1, 3, 5, 7, 8, 10)
    private val saba = intArrayOf(0, 2, 3, 5, 6, 8, 10)

    fun scaleSteps(index: Int): IntArray = when (index) {
        1 -> major; 2 -> minor; 3 -> hijaz; 4 -> bayati; 5 -> rast; 6 -> kurd; 7 -> saba
        else -> IntArray(12) { it }
    }

    /** أقرب نوتة مسموحة للطبقة (بتردد هرتز) داخل المفتاح والمقام. */
    fun nearestAllowed(freq: Double, key: Int, scale: Int): Double {
        if (freq <= 0.0) return freq
        val midi = 69.0 + 12.0 * (Math.log(freq / 440.0) / Math.log(2.0))
        val steps = scaleSteps(scale)
        val best = DoubleArray(1)
        var bestDist = Double.MAX_VALUE
        val center = Math.round(midi).toInt()
        for (n in center - 7..center + 7) {
            val pc = ((n - key) % 12 + 12) % 12
            if (steps.contains(pc)) {
                val d = Math.abs(n - midi)
                if (d < bestDist) { bestDist = d; best[0] = n.toDouble() }
            }
        }
        if (bestDist == Double.MAX_VALUE) return freq
        return 440.0 * Math.pow(2.0, (best[0] - 69.0) / 12.0)
    }
}
