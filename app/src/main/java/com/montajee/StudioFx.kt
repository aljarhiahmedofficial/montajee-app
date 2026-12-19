package com.montajee

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * إعدادات الاستوديو: كل مؤثر له مفتاح تشغيل وبارامترات مستقلة، مشتركة بين التسجيل الحي
 * والمعاينة والحفظ. كل القيم volatile حتى يقرأها خيط الصوت فورًا بدون قفل.
 */
class StudioFx {
    var version by mutableStateOf(0)

    // المدخل والمونيتور
    var inputGainDb by mutableStateOf(0f)
    var monitorOn by mutableStateOf(true)
    var monitorLevel by mutableStateOf(0.85f)

    // تقليل الضوضاء
    var denoiseOn by mutableStateOf(false)
    var denoiseStrength by mutableStateOf(0.5f)
    /** حماية نطاق الكلام 0..1: كل ما زادت، التدخل في الكلام يقل. */
    var denoiseProtect by mutableStateOf(0.6f)
    /** حساسية السكوت 0..1: كل ما زادت، بيعتبر السكوت سكوت أسرع وينظف أقوى. */
    var denoiseGate by mutableStateOf(0.5f)
    /** إزالة الضوضاء أثناء التسجيل نفسه (مطفية افتراضيًا لأنها قد تسبب تقطيع). */
    var denoiseLive by mutableStateOf(false)

    // فلتر الترددات المنخفضة
    var hpfOn by mutableStateOf(false)
    var hpfHz by mutableStateOf(90f)

    /** عشرة ترددات: 31، 62، 125، 250، 500، 1k، 2k، 4k، 8k، 16k هرتز، بالديسيبل. */
    val eq = mutableStateListOf<Float>().also { l -> repeat(10) { l.add(0f) } }

    // الكومبريسور
    var compOn by mutableStateOf(false)
    var compThreshold by mutableStateOf(-20f)
    var compRatio by mutableStateOf(3f)
    var compAttackMs by mutableStateOf(10f)
    var compReleaseMs by mutableStateOf(140f)
    var compMakeupDb by mutableStateOf(0f)
    var compMix by mutableStateOf(1f)

    // تصحيح الطبقة
    var tuneOn by mutableStateOf(false)
    var tuneKey by mutableStateOf(0)
    var tuneScale by mutableStateOf(1)
    var tuneStrength by mutableStateOf(0.85f)
    var tuneSpeed by mutableStateOf(0.55f)

    // هارموني وكورس
    var harmOn by mutableStateOf(false)
    var harmVoices by mutableStateOf(2)
    var harmDetuneCents by mutableStateOf(14f)
    var harmMix by mutableStateOf(0.35f)
    var harmWidth by mutableStateOf(0.6f)

    // تغيير الطبقة ولون الصوت
    var shiftOn by mutableStateOf(false)
    var shiftSemitones by mutableStateOf(0f)
    var formant by mutableStateOf(0f)

    // فوكودر
    var vocoderOn by mutableStateOf(false)
    var vocoderNote by mutableStateOf(0f)
    var vocoderBright by mutableStateOf(0.5f)
    var vocoderMix by mutableStateOf(0.8f)

    // إيكو
    var echoOn by mutableStateOf(false)
    var echoMs by mutableStateOf(320f)
    var echoFeedback by mutableStateOf(0.35f)
    var echoMix by mutableStateOf(0.3f)
    var echoDuck by mutableStateOf(0f)

    // ريفيرب
    var reverbOn by mutableStateOf(false)
    var revRoom by mutableStateOf(0.55f)
    var revDamp by mutableStateOf(0.45f)
    var revPreDelayMs by mutableStateOf(20f)
    var revWidth by mutableStateOf(0.7f)
    var revMix by mutableStateOf(0.25f)
    /** فلترة مسار الصدى: تحت 220 هرتز وفوق 8 كيلو بيتشالوا، وده اللي بيمنع الطنّة والرنين. */
    var revHpHz by mutableStateOf(120f)
    var revLpHz by mutableStateOf(12000f)
    /** دي-إسر خفيف على مسار الصدى بس، عشان حروف السين والشين ما تطنّش في الذيل. */
    var revDeEss by mutableStateOf(0f)

    // مؤثر القراء: شريط واحد بس («قوة مؤثر القراء») بيحرّك الـWet وزمن الذيل والبري ديلاي مع بعض.
    var readerOn by mutableStateOf(false)
    var readerStrength by mutableStateOf(50f)
    /** 0 = مسجد (ذيل طويل واسع)، 1 = استوديو (ذيل قصير نضيف). */
    var readerHall by mutableStateOf(0)

    // فيبريتو
    var vibratoOn by mutableStateOf(false)
    var vibRateHz by mutableStateOf(5f)
    var vibDepth by mutableStateOf(0.3f)

    // دستورشن
    var distOn by mutableStateOf(false)
    var distDrive by mutableStateOf(0.3f)
    var distMix by mutableStateOf(0.4f)

    // الخرج
    var outputGainDb by mutableStateOf(0f)

    fun touch() { version++ }

    fun copy(): StudioFx = StudioFx().also { d ->
        d.inputGainDb = inputGainDb; d.monitorOn = monitorOn; d.monitorLevel = monitorLevel
        d.denoiseOn = denoiseOn; d.denoiseStrength = denoiseStrength; d.denoiseLive = denoiseLive
        d.denoiseProtect = denoiseProtect; d.denoiseGate = denoiseGate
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
        d.revHpHz = revHpHz; d.revLpHz = revLpHz; d.revDeEss = revDeEss
        d.readerOn = readerOn; d.readerStrength = readerStrength; d.readerHall = readerHall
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
        if (reverbOn && revMix > 0.01f) t = maxOf(t, (800f + revRoom.coerceIn(0f, 1f) * 4500f).toLong())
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
        if (readerOn) on.add("مؤثر القراء ${readerStrength.toInt()}٪")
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
