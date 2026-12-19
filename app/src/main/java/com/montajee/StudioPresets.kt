package com.montajee

/** إعداد جاهز للاستوديو: اسم عربي وطريقة تطبيقه على [StudioFx]. */
class StudioPreset(val name: String, val hint: String, val apply: (StudioFx) -> Unit)

object StudioPresets {

    private fun clear(f: StudioFx) {
        f.inputGainDb = 0f; f.outputGainDb = 0f
        f.denoiseOn = false; f.denoiseStrength = 0.5f
        f.hpfOn = false; f.hpfHz = 90f
        for (i in f.eq.indices) f.eq[i] = 0f
        f.compOn = false; f.compThreshold = -20f; f.compRatio = 3f
        f.compAttackMs = 10f; f.compReleaseMs = 140f; f.compMakeupDb = 0f; f.compMix = 1f
        f.tuneOn = false; f.tuneStrength = 0.85f; f.tuneSpeed = 0.55f
        f.harmOn = false; f.harmVoices = 2; f.harmDetuneCents = 14f; f.harmMix = 0.35f; f.harmWidth = 0.6f
        f.shiftOn = false; f.shiftSemitones = 0f; f.formant = 0f
        f.vocoderOn = false; f.vocoderNote = 0f; f.vocoderMix = 0.8f; f.vocoderBright = 0.5f
        f.echoOn = false; f.echoMs = 320f; f.echoFeedback = 0.35f; f.echoMix = 0.3f; f.echoDuck = 0f
        f.reverbOn = false; f.revRoom = 0.55f; f.revDamp = 0.45f; f.revPreDelayMs = 20f; f.revWidth = 0.7f; f.revMix = 0.25f
        f.revHpHz = 120f; f.revLpHz = 12000f; f.revDeEss = 0f
        f.readerOn = false; f.readerStrength = 50f; f.readerHall = 0
        f.vibratoOn = false; f.vibRateHz = 5f; f.vibDepth = 0.3f
        f.distOn = false; f.distDrive = 0.3f; f.distMix = 0.4f
    }

    /** يرجّع كل المؤثرات لأصلها (زر الإعدادات الافتراضية). */
    fun clearAll(f: StudioFx) { clear(f); f.touch() }

    /** إعداد «أداء القراء»: سلسلة مضبوطة لصوت التلاوة — قريب وواضح مع ريفيرب خفيف جدًا. */
    fun applyReciter(f: StudioFx) {
        clear(f)
        // مبني على تحليل تسجيل الشيخ سعد أزويت (مسجد الأخيار): RT60 للجزء الأول ~1.7 ثانية،
        // عرض ستيريو 0.78، فرق الذيل عن الكلام -9 ديسيبل، أرضية ضوضاء -41 dBFS وSNR 22،
        // وهمّ خفيف عند 50 هرتز. الريفيرب هنا أخف من المقطع نفسه عشان ما يتكررش فوق صوت القاعة.
        f.denoiseOn = true; f.denoiseStrength = 0.5f
        f.hpfOn = true; f.hpfHz = 95f
        f.eq[0] = -4f; f.eq[1] = -2f; f.eq[2] = 1f; f.eq[3] = -1f
        f.eq[5] = 2f; f.eq[6] = 2f; f.eq[7] = 1f
        f.compOn = true; f.compThreshold = -22f; f.compRatio = 2.5f
        f.compAttackMs = 12f; f.compReleaseMs = 180f; f.compMakeupDb = 3f; f.compMix = 1f
        // الريفيرب هنا بيتظبط من شريط «قوة مؤثر القراء» الوحيد: Dry ثابت، والـWet بس هو اللي بيتغير،
        // مع هاي باس 220 هرتز ولو باس 8 كيلو ودي-إسر على مسار الصدى عشان ما يبقاش فيه طنّة ولا رنين.
        f.readerOn = true
        f.readerStrength = 50f
        f.revHpHz = 220f
        f.revLpHz = 8000f
        applyReaderStrength(f)
        f.outputGainDb = 0f
        f.touch()
    }

    /**
     * الشريط الوحيد لمؤثر القراء: 0 = صوت جاف نضيف، 50 = توازن احترافي، 100 = صدى مسجد واسع
     * والصوت لسه مفهوم. الزيادة بتزوّد الـWet وزمن الذيل والبري ديلاي مع بعض، والـDry ثابت.
     */
    fun applyReaderStrength(f: StudioFx) {
        val s = f.readerStrength.coerceIn(0f, 100f) / 100f
        val mosque = f.readerHall == 0
        val curve = Math.pow(s.toDouble(), 1.35).toFloat()
        f.readerOn = true
        f.reverbOn = s > 0.02f
        f.revMix = (if (mosque) 0.34f else 0.24f) * curve
        f.revRoom = if (mosque) 0.45f + 0.43f * s else 0.30f + 0.25f * s
        f.revDamp = if (mosque) 0.55f else 0.38f
        f.revPreDelayMs = 15f + 10f * s
        f.revWidth = if (mosque) 0.85f else 0.55f
        f.revDeEss = 0.35f + 0.25f * s
        f.revHpHz = 220f
        f.revLpHz = 8000f
        f.touch()
    }

    val all: List<StudioPreset> = listOf(
        StudioPreset("بدون مؤثرات", "صوتك زي ما هو") { clear(it) },
        StudioPreset("أداء القراء", "سلسلة جاهزة لصوت التلاوة، قريبة وواضحة") { f -> applyReciter(f) },
        StudioPreset("نظيف", "تنظيف ضوضاء وتوضيح للكلام") { f ->
            clear(f); f.denoiseOn = true; f.denoiseStrength = 0.55f
            f.hpfOn = true; f.hpfHz = 100f
            f.eq[1] = -2f; f.eq[5] = 2f; f.eq[7] = 2f
            f.compOn = true; f.compThreshold = -22f; f.compRatio = 3f; f.compMakeupDb = 3f
        },
        StudioPreset("بودكاست وإذاعة", "صوت دافئ وواضح وثابت المستوى") { f ->
            clear(f); f.denoiseOn = true; f.denoiseStrength = 0.6f
            f.hpfOn = true; f.hpfHz = 110f
            f.eq[0] = 2f; f.eq[2] = -1f; f.eq[5] = 2f; f.eq[7] = 3f; f.eq[8] = 1f
            f.compOn = true; f.compThreshold = -24f; f.compRatio = 4f; f.compAttackMs = 8f
            f.compReleaseMs = 160f; f.compMakeupDb = 4f
            f.outputGainDb = 1f
        },
        StudioPreset("أوتوتيون ناعم", "تصحيح طبقة بدون ما يبان صناعي") { f ->
            clear(f); f.tuneOn = true; f.tuneStrength = 0.6f; f.tuneSpeed = 0.45f
            f.compOn = true; f.compThreshold = -20f; f.compRatio = 3f; f.compMakeupDb = 2f
        },
        StudioPreset("أوتوتيون قوي", "تصحيح طبقة واضح زي الراب الحديث") { f ->
            clear(f); f.tuneOn = true; f.tuneStrength = 1f; f.tuneSpeed = 0.85f
            f.hpfOn = true; f.hpfHz = 90f
            f.eq[3] = 1f; f.eq[7] = 2f
            f.compOn = true; f.compThreshold = -22f; f.compRatio = 4f; f.compMakeupDb = 3f
        },
        StudioPreset("هارموني وكورس", "طبقات صوت حوالين صوتك") { f ->
            clear(f); f.harmOn = true; f.harmVoices = 2; f.harmDetuneCents = 16f
            f.harmMix = 0.4f; f.harmWidth = 0.7f
            f.reverbOn = true; f.revRoom = 0.5f; f.revMix = 0.18f
            f.tuneOn = true; f.tuneStrength = 0.4f; f.tuneSpeed = 0.4f
        },
        StudioPreset("فوكودر روبوت", "صوت إلكتروني معدني") { f ->
            clear(f); f.vocoderOn = true; f.vocoderMix = 0.85f; f.vocoderBright = 0.55f
            f.compOn = true; f.compThreshold = -26f; f.compRatio = 4f; f.compMakeupDb = 4f
        },
        StudioPreset("إيكو وقاعة", "صدى وريفيرب واسع") { f ->
            clear(f); f.echoOn = true; f.echoMs = 320f; f.echoFeedback = 0.35f; f.echoMix = 0.3f
            f.reverbOn = true; f.revRoom = 0.75f; f.revMix = 0.32f; f.revDamp = 0.4f
            f.tuneOn = true; f.tuneStrength = 0.35f; f.tuneSpeed = 0.4f
        },
        StudioPreset("خطابة ومسجد", "صوت كبير وواضح في مكان واسع") { f ->
            clear(f); f.denoiseOn = true; f.denoiseStrength = 0.5f
            f.hpfOn = true; f.hpfHz = 85f
            f.eq[0] = 3f; f.eq[1] = 1f; f.eq[5] = 1f; f.eq[7] = 2f
            f.compOn = true; f.compThreshold = -24f; f.compRatio = 3.5f; f.compMakeupDb = 4f
            f.reverbOn = true; f.revRoom = 0.8f; f.revDamp = 0.35f; f.revMix = 0.28f; f.revPreDelayMs = 35f
        },
        StudioPreset("صوت عميق", "طبقة أخفض ولون أتقل") { f ->
            clear(f); f.shiftOn = true; f.shiftSemitones = -3f; f.formant = -35f
            f.eq[0] = 4f; f.eq[1] = 2f; f.eq[7] = -2f
            f.compOn = true; f.compThreshold = -22f; f.compRatio = 3f; f.compMakeupDb = 3f
        },
        StudioPreset("صوت رفيع", "طبقة أعلى زي الأطفال والكرتون") { f ->
            clear(f); f.shiftOn = true; f.shiftSemitones = 4f; f.formant = 40f
            f.eq[0] = -4f; f.eq[7] = 3f
        },
    )
}
