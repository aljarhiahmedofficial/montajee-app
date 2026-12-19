package com.montajee

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import java.io.File

private val eqLabels = arrayOf("٣١ هرتز", "٦٢ هرتز", "١٢٥ هرتز", "٢٥٠ هرتز", "٥٠٠ هرتز", "١ كيلو", "٢ كيلو", "٤ كيلو", "٨ كيلو", "١٦ كيلو")

private fun db(v: Float): String = "${v.toInt()} ديسيبل"

/** شاشة الاستوديو: قبل التسجيل، أثناء التسجيل، وبعد التسجيل. */
@Composable
fun StudioScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val st by Bus.studio.collectAsState()
    val fx = vm.studioFx
    val tick = vm.studioTick
    var preset by remember { mutableStateOf(StudioPresets.all[0]) }
    var dryPath by remember { mutableStateOf<String?>(null) }
    var dryDur by remember { mutableLongStateOf(0L) }
    var name by remember { mutableStateOf("تسجيل صوتي") }
    var announce by remember { mutableStateOf("") }
    var setup by remember { mutableStateOf(RecPrefs.load(ctx)) }
    fun updateSetup(s2: RecSetup) { setup = s2; RecPrefs.save(ctx, s2) }
    val haptic = LocalHapticFeedback.current
    fun change(block: () -> Unit) {
        block(); fx.touch(); vm.studioTick++
        // حفظ تلقائي بعد كل تغيير عشان الإعدادات تفضل زي ما هي بعد ما يقفل التطبيق
        FxStore.save(ctx, fx)
    }
    fun startRec() {
        Bus.studio.value = StudioUi.Idle
        StudioRecorder.start(ctx, StudioSettings(fx, 1f, setup))
        vm.push(Screen.RecorderActive)
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startRec()
        else Bus.studio.value = StudioUi.Failed("من غير إذن المايكروفون مش هينفع نسجل. اضغط حاول تاني واسمح بالإذن.")
    }
    LaunchedEffect(st) {
        val d = st
        if (d is StudioUi.Done) {
            dryPath = d.dryPath; dryDur = d.durationMs
            Bus.studio.value = StudioUi.Idle
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    val rec = st as? StudioUi.Recording
    val dryUri = dryPath?.let { File(it).let { f -> if (f.exists()) android.net.Uri.fromFile(f) else null } }
    val ps = rememberPState(if (rec == null) dryUri else null, { arrayOf(LiveFxProcessor(fx, true)) })

    Page("الاستوديو", { if (rec == null) vm.pop() }) {
        if (rec != null) {
            Text("المدة: ${fmtTime(rec.elapsedMs)}", style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.semantics { contentDescription = "مدة التسجيل ${spoken(rec.elapsedMs)}" })
            Text(if (rec.paused) "التسجيل متوقف مؤقتًا" else "جارٍ التسجيل بالمؤثرات", style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            LiveWave(rec.peaks, if (rec.paused) "التسجيل متوقف مؤقتًا" else "موجة الصوت أثناء التسجيل")
            LinearProgressIndicator(progress = { rec.level.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = "مستوى الصوت"; stateDescription = if (rec.level > 0.9f) "مرتفع جدًا" else if (rec.level > 0.05f) "جيد" else "هادئ"
            })
            InfoCard("المؤثرات الحالية: ${fx.summary()}. تأخير تقديري ${rec.latencyMs} مللي ثانية. استخدم سماعة سلكية لأقل تأخير.")
            SectionTitle("بدّل الإعداد أثناء التسجيل")
            ChoiceGroup("إعداد جاهز", StudioPresets.all, preset, { it.name }) { p -> preset = p; change { p.apply(fx) } }
            PrimaryButton("تفعيل أداء القراء") {
                preset = StudioPresets.all.first { it.name == "أداء القراء" }
                change { StudioPresets.applyReciter(fx) }
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                announce = "اتفعّل مؤثر القراء. حرّك شريط قوة مؤثر القراء من 0 لـ100."
            }
            if (announce.isNotEmpty()) InfoCard(announce)
            SectionTitle("تعديل المؤثرات أثناء التسجيل")
            InfoCard("أي شريط تغيّره هنا بيتطبق على صوتك في نفس اللحظة.")
            FxPanel(fx, tick) { change(it) }
            if (rec.paused) PrimaryButton("استئناف التسجيل") { StudioRecorder.resume(ctx); haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
            else SecondaryButton("إيقاف مؤقت") { StudioRecorder.pause(ctx) }
            SecondaryButton("إلغاء وإعادة التسجيل من الأول") { StudioRecorder.cancel(ctx) }
            PrimaryButton("إنهاء وحفظ التسجيل") { StudioRecorder.stop(ctx) }
        } else {
            when (val f = st) {
                is StudioUi.Failed -> {
                    Text(f.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
                    PrimaryButton("حاول مرة أخرى") { Bus.studio.value = StudioUi.Idle }
                }
                else -> Unit
            }
            if (dryPath != null) {
                SectionTitle("تسجيل جاهز (${spoken(dryDur)})")
                if (ps != null) PlayerControls(ps, fine = false)
                InfoCard("غيّر أي مؤثر الآن وستسمعه فورًا في المعاينة، وبعد كده احفظ.")
                androidx.compose.material3.OutlinedTextField(
                    value = name, onValueChange = { name = it }, label = { Text("اسم التسجيل") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                PrimaryButton("معاينة وتصدير (كل الصيغ)") {
                    startJob(vm, ctx, Job.StudioRender(dryPath!!, fx.copy()), Screen.Recorder)
                }
                SecondaryButton(if (setup.format == "m4a") "حفظ سريع M4A بالمؤثرات" else "حفظ سريع WAV بالمؤثرات") {
                    val p = if (setup.format == "m4a") ConvertParams("m4a", setup.bitrateKbps, setup.rate, setup.channels == 1) else null
                    startJob(vm, ctx, Job.StudioSave(dryPath!!, fx.copy(), name.ifBlank { "تسجيل صوتي" }, false, p), Screen.Recorder)
                }
                SecondaryButton("إلغاء التسجيل وإعادة من الأول") { dryPath = null; Bus.studio.value = StudioUi.Idle }
                InfoCard("بعد المعاينة تقدر تصدّر بأي صيغة، أو تطبّق ميزة تانية على التسجيل، أو تحوّله فيديو بصورة.")
            } else {
                SectionTitle("إعدادات التسجيل")
                InfoCard("الإعداد ده بيتطبق على التسجيل نفسه، وبيتحفظ كافتراضي للتسجيل الجاي. الحالي: ${setup.spoken()}.")
                ChoiceGroup(
                    "معدل العينات", listOf(48000, 44100, 22050, 16000), setup.rate,
                    { r -> when (r) { 48000 -> "48 كيلوهرتز، الأعلى جودة"; 44100 -> "44.1 كيلوهرتز، قياسي"; 22050 -> "22.05 كيلوهرتز، أخف"; else -> "16 كيلوهرتز، أصغر حجم" } },
                ) { r -> updateSetup(setup.copy(rate = r)) }
                ChoiceGroup(
                    "القنوات", listOf(1, 2), setup.channels,
                    { c -> if (c == 1) "مونو، قناة واحدة" else "ستيريو، قناتين" },
                ) { c -> updateSetup(setup.copy(channels = c)) }
                ChoiceGroup(
                    "صيغة الملف", listOf("wav", "m4a"), setup.format,
                    { f -> if (f == "wav") "WAV، بدون ضغط" else "M4A، مضغوط AAC" },
                ) { f -> updateSetup(setup.copy(format = f)) }
                if (setup.format == "wav") {
                    ChoiceGroup(
                        "جودة WAV", listOf(16, 24), setup.bits,
                        { b -> if (b == 16) "16 بت" else "24 بت، أدق" },
                    ) { b -> updateSetup(setup.copy(bits = b)) }
                } else {
                    ChoiceGroup(
                        "جودة M4A", listOf(96, 128, 192, 256), setup.bitrateKbps,
                        { k -> "$k كيلوبت في الثانية" },
                    ) { k -> updateSetup(setup.copy(bitrateKbps = k)) }
                }

                SectionTitle("قبل التسجيل: اضبط المؤثرات")
                PrimaryButton("تفعيل أداء القراء") {
                    preset = StudioPresets.all.first { it.name == "أداء القراء" }
                    change { StudioPresets.applyReciter(fx) }
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    Bus.studio.value = StudioUi.Idle
                    announce = "اتفعّل مؤثر القراء: تنظيف ضوضاء وتوازن ترددات وكومبريسور لطيف، وبعده شريط قوة مؤثر القراء من 0 لـ100. الصوت قريب والصدى هو اللي بيتغير."
                }
                if (announce.isNotEmpty()) InfoCard(announce)
                ChoiceGroup("إعداد جاهز", StudioPresets.all, preset, { "${it.name}، ${it.hint}" }) { p -> preset = p; change { p.apply(fx) } }
                InfoCard("كل اللي تظبطه هنا بيتطبق على صوتك أثناء التسجيل نفسه، وبعدها تقدر تغيّره.")
                FxPanel(fx, tick) { change(it) }
                PrimaryButton("بدء التسجيل") { perm.launch(Manifest.permission.RECORD_AUDIO) }
            }
        }
    }
}

@Composable
private fun LiveWave(peaks: FloatArray, desc: String) {
    Canvas(
        Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(14.dp)).background(Color.White)
            .semantics { contentDescription = desc },
    ) {
        val h = size.height
        val w = size.width
        if (peaks.isEmpty()) {
            drawRect(TealSoft, Offset(0f, h / 2f - 1f), Size(w, 2f)); return@Canvas
        }
        val step = (w / peaks.size).coerceAtLeast(1f)
        for (i in peaks.indices) {
            val bh = (peaks[i].coerceIn(0f, 1f) * h * 0.95f).coerceAtLeast(2f)
            drawRect(Teal, Offset(i * step, (h - bh) / 2f), Size((step - 1f).coerceAtLeast(1f), bh))
        }
    }
}

/** لوحة المؤثرات: كل مؤثر بمفتاح تشغيل وأشرطة بقيم مقروءة. */
@Composable
fun FxPanel(fx: StudioFx, tick: Int, onChange: ((() -> Unit) -> Unit)) {
    SectionTitle("المدخل والمونيتور")
    InfoCard("المونيتور: تسمع صوتك بالمؤثرات في السماعة أثناء التسجيل. تضخيم الدخل يقوّي إشارة المايك قبل المعالجة.")
    SwitchRow("سماع صوتك بالمؤثرات أثناء التسجيل", fx.monitorOn) { v -> onChange { fx.monitorOn = v } }
    LabeledSlider("مستوى المونيتور", fx.monitorLevel, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.monitorLevel = v } }
    LabeledSlider("تضخيم الدخل", fx.inputGainDb, -12f..24f, 1f, ::db) { v -> onChange { fx.inputGainDb = v } }

    SectionTitle("تنظيف الضوضاء")
    InfoCard("يشيل الضوضاء الخلفية من الكلام نفسه مش وقت السكوت بس، ويخفض الترددات الواطية زي دوشة المروحة.")
    SwitchRow("إزالة الضوضاء", fx.denoiseOn) { v -> onChange { fx.denoiseOn = v } }
    if (fx.denoiseOn) {
        InfoCard("لوحة إزالة الضوضاء: التنظيف بيتطبق على التسجيل بعد ما تخلص، وكل شريط هنا بيغيّر الناتج فعلاً. جرب وشوف الفرق من زرار المقارنة في المعاينة.")
        LabeledSlider("قوة التنظيف", fx.denoiseStrength * 100f, 0f..100f, 5f, { it.toInt().toString() }) { v ->
            onChange { fx.denoiseStrength = (v / 100f).coerceIn(0f, 1f) }
        }
        var adv by remember { mutableStateOf(false) }
        SecondaryButton(if (adv) "إخفاء الإعدادات المتقدمة" else "إعدادات متقدمة") { adv = !adv }
        if (adv) {
            LabeledSlider("حماية الصوت", fx.denoiseProtect * 100f, 0f..100f, 5f, { it.toInt().toString() }) { v ->
                onChange { fx.denoiseProtect = (v / 100f).coerceIn(0f, 1f) }
            }
            LabeledSlider("قطع الترددات الواطية", fx.hpfHz, 40f..200f, 10f, { "${it.toInt()} هرتز" }) { v ->
                onChange { fx.hpfOn = true; fx.hpfHz = v }
            }
            LabeledSlider("حساسية السكوت", fx.denoiseGate * 100f, 0f..100f, 5f, { it.toInt().toString() }) { v ->
                onChange { fx.denoiseGate = (v / 100f).coerceIn(0f, 1f) }
            }
            LabeledSlider("مكسب الخرج", fx.outputGainDb, -12f..12f, 1f, ::db) { v ->
                onChange { fx.outputGainDb = v }
            }
        }
        SecondaryButton("إرجاع إزالة الضوضاء للافتراضي") {
            onChange {
                fx.denoiseStrength = 0.5f; fx.denoiseProtect = 0.6f
                fx.denoiseGate = 0.5f; fx.hpfHz = 90f; fx.outputGainDb = 0f
            }
        }
        InfoCard("الافتراضي: قوة ٥٠، وفي الإعدادات المتقدمة: حماية ٦٠، قطع ٩٠ هرتز، حساسية ٥٠، ومكسب الخرج صفر.")
    }
    SwitchRow("قطع الترددات الواطية", fx.hpfOn) { v -> onChange { fx.hpfOn = v } }
    if (fx.hpfOn) LabeledSlider("تردد القطع", fx.hpfHz, 40f..300f, 10f, { "${it.toInt()} هرتز" }) { v -> onChange { fx.hpfHz = v } }

    SectionTitle("معادل الترددات (١٠ أشرطة)")
    InfoCard("كل شريط يرفع أو يخفض نطاق ترددات: الواطي للجهير، الوسط للكلام، العالي للوضوح والهوا.")
    for (i in 0 until 10) {
        LabeledSlider(eqLabels[i], fx.eq[i], -12f..12f, 1f, ::db) { v -> onChange { fx.eq[i] = v } }
    }

    SectionTitle("الكومبريسور")
    InfoCard("يوحّد مستوى الصوت: يخفّض العالي ويرفع الواطي، فالكلام يبان ثابت من غير ما يعلّي فجأة.")
    SwitchRow("تفعيل الكومبريسور", fx.compOn) { v -> onChange { fx.compOn = v } }
    if (fx.compOn) {
        LabeledSlider("العتبة", fx.compThreshold, -60f..0f, 1f, ::db) { v -> onChange { fx.compThreshold = v } }
        LabeledSlider("نسبة الضغط", fx.compRatio, 1f..20f, 1f, { "${it.toInt()} : 1" }) { v -> onChange { fx.compRatio = v } }
        LabeledSlider("سرعة الضغط", fx.compAttackMs, 1f..100f, 1f, { "${it.toInt()} ملّي ثانية" }) { v -> onChange { fx.compAttackMs = v } }
        LabeledSlider("سرعة الرجوع", fx.compReleaseMs, 20f..1000f, 10f, { "${it.toInt()} ملّي ثانية" }) { v -> onChange { fx.compReleaseMs = v } }
        LabeledSlider("تعويض الصوت", fx.compMakeupDb, 0f..24f, 1f, ::db) { v -> onChange { fx.compMakeupDb = v } }
        LabeledSlider("خلط الكومبريسور", fx.compMix, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.compMix = v } }
    }

    SectionTitle("تصحيح الطبقة (أوتوتيون)")
    InfoCard("يقرّب صوتك من أقرب نوتة مزبوطة حسب المفتاح والمقام. القوة تحدد مقدار التصحيح، والسرعة تحدد قد إيه يلحق الطبقة.")
    SwitchRow("تفعيل تصحيح الطبقة", fx.tuneOn) { v -> onChange { fx.tuneOn = v } }
    if (fx.tuneOn) {
        ChoiceGroup("المفتاح", MusicKeys.keyNames.toList(), MusicKeys.keyNames[fx.tuneKey], { it }) { k ->
            onChange { fx.tuneKey = MusicKeys.keyNames.indexOf(k) }
        }
        ChoiceGroup("المقام", MusicKeys.scaleNames.toList(), MusicKeys.scaleNames[fx.tuneScale], { it }) { s ->
            onChange { fx.tuneScale = MusicKeys.scaleNames.indexOf(s) }
        }
        LabeledSlider("قوة التصحيح", fx.tuneStrength, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.tuneStrength = v } }
        LabeledSlider("سرعة الرجوع للطبقة", fx.tuneSpeed, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.tuneSpeed = v } }
    }

    SectionTitle("هارموني وكورس")
    InfoCard("يضيف نسخ من صوتك بطبقات قريبة، فتحس إن صوتك متعدد الطبقات زي الكورس.")
    SwitchRow("تفعيل الهارموني", fx.harmOn) { v -> onChange { fx.harmOn = v } }
    if (fx.harmOn) {
        LabeledSlider("عدد الطبقات", fx.harmVoices.toFloat(), 1f..3f, 1f, { "${it.toInt()}" }) { v -> onChange { fx.harmVoices = v.toInt() } }
        LabeledSlider("مقدار الطبقة", fx.harmDetuneCents, 0f..50f, 1f, { "${it.toInt()} سنت" }) { v -> onChange { fx.harmDetuneCents = v } }
        LabeledSlider("شدة الهارموني", fx.harmMix, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.harmMix = v } }
        LabeledSlider("الاتساع", fx.harmWidth, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.harmWidth = v } }
    }

    SectionTitle("الطبقة ولون الصوت")
    InfoCard("تغيير الطبقة يرفع أو يخفض الصوت بنص نوتة. لون الصوت يغيّر خشونة الصوت بدون تغيير الطبقة.")
    SwitchRow("تغيير الطبقة", fx.shiftOn) { v -> onChange { fx.shiftOn = v } }
    if (fx.shiftOn) LabeledSlider("الطبقة", fx.shiftSemitones, -12f..12f, 1f, { "${it.toInt()} نصف نوتة" }) { v -> onChange { fx.shiftSemitones = v } }
    LabeledSlider("لون الصوت (فورمانت)", fx.formant, -100f..100f, 5f, { "${it.toInt()}" }) { v -> onChange { fx.formant = v } }

    SectionTitle("فوكودر")
    InfoCard("يحوّل صوتك لصوت إلكتروني معدني. النوتة تحدد طبقة النغمة، والحدّة تحدد لمعانه.")
    SwitchRow("تفعيل الفوكودر", fx.vocoderOn) { v -> onChange { fx.vocoderOn = v } }
    if (fx.vocoderOn) {
        LabeledSlider("نوتة الصوت", fx.vocoderNote, -12f..12f, 1f, { "${it.toInt()}" }) { v -> onChange { fx.vocoderNote = v } }
        LabeledSlider("الحدّة", fx.vocoderBright, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.vocoderBright = v } }
        LabeledSlider("شدة الفوكودر", fx.vocoderMix, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.vocoderMix = v } }
    }

    SectionTitle("الإيكو")
    InfoCard("يكرر الصوت بعد فترة. الزمن بين التكرارات، والتكرار قد إيه التكرار يفضل، والشدة قد إيه تسمعه.")
    SwitchRow("تفعيل الإيكو", fx.echoOn) { v -> onChange { fx.echoOn = v } }
    if (fx.echoOn) {
        LabeledSlider("زمن الإيكو", fx.echoMs, 40f..1000f, 10f, { "${it.toInt()} ملّي ثانية" }) { v -> onChange { fx.echoMs = v } }
        LabeledSlider("التكرار", fx.echoFeedback, 0f..0.85f, 0.05f, ::pct) { v -> onChange { fx.echoFeedback = v } }
        LabeledSlider("شدة الإيكو", fx.echoMix, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.echoMix = v } }
        LabeledSlider("كتم الإيكو وقت الكلام", fx.echoDuck, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.echoDuck = v } }
    }

    SectionTitle("مؤثر القراء")
    InfoCard("شريط واحد بس: 0 صوت جاف نضيف، 50 توازن احترافي، 100 صدى مسجد واسع والصوت لسه قريب ومفهوم. الصوت الجاف ثابت والصدى هو اللي بيتغير.")
    SwitchRow("تفعيل مؤثر القراء", fx.readerOn) { v ->
        onChange { fx.readerOn = v; if (v) StudioPresets.applyReaderStrength(fx) }
    }
    if (fx.readerOn) {
        LabeledSlider("قوة مؤثر القراء", fx.readerStrength, 0f..100f, 1f, { it.toInt().toString() }) { v ->
            onChange { fx.readerStrength = v; StudioPresets.applyReaderStrength(fx) }
        }
        InfoCard(if (fx.readerHall == 0) "النمط الحالي: مسجد، ذيل طويل واسع." else "النمط الحالي: استوديو، ذيل قصير نضيف.")
        SecondaryButton(if (fx.readerHall == 0) "تحويل إلى نمط الاستوديو" else "تحويل إلى نمط المسجد") {
            onChange { fx.readerHall = if (fx.readerHall == 0) 1 else 0; StudioPresets.applyReaderStrength(fx) }
        }
    }

    SectionTitle("الريفيرب")
    InfoCard("يحاكي صدى المكان: حجم المكان، امتصاص الحدة، تأخير البداية، العرض، والشدة.")
    SwitchRow("تفعيل الريفيرب", fx.reverbOn) { v -> onChange { fx.reverbOn = v } }
    if (fx.reverbOn) {
        LabeledSlider("زمن الذيل (ثانية)", 0.4f + fx.revRoom * 3.1f, 0.4f..3.5f, 0.1f, { "%.1f ثانية".format(it) }) { v ->
            onChange {
                val t = ((v - 0.4f) / 3.1f).coerceIn(0f, 1f)
                fx.revRoom = t
                fx.revDamp = (0.75f - 0.45f * t).coerceIn(0.2f, 0.8f)
            }
        }
        LabeledSlider("حجم المكان", fx.revRoom, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.revRoom = v } }
        LabeledSlider("امتصاص الحدة", fx.revDamp, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.revDamp = v } }
        LabeledSlider("تأخير البداية", fx.revPreDelayMs, 0f..120f, 5f, { "${it.toInt()} ملّي ثانية" }) { v -> onChange { fx.revPreDelayMs = v } }
        LabeledSlider("العرض", fx.revWidth, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.revWidth = v } }
        LabeledSlider("شدة الريفيرب", fx.revMix, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.revMix = v } }
    }

    SectionTitle("فيبريتو ودستورشن")
    InfoCard("الفيبريتو رجفة خفيفة في الطبقة. الدستورشن يضيف خشونة وتشويش مقصود.")
    SwitchRow("فيبريتو", fx.vibratoOn) { v -> onChange { fx.vibratoOn = v } }
    if (fx.vibratoOn) {
        LabeledSlider("سرعة الفيبريتو", fx.vibRateHz, 0.5f..8f, 0.5f, { "%.1f هرتز".format(it) }) { v -> onChange { fx.vibRateHz = v } }
        LabeledSlider("عمق الفيبريتو", fx.vibDepth, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.vibDepth = v } }
    }
    SwitchRow("دستورشن", fx.distOn) { v -> onChange { fx.distOn = v } }
    if (fx.distOn) {
        LabeledSlider("شدة الدستورشن", fx.distDrive, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.distDrive = v } }
        LabeledSlider("خلط الدستورشن", fx.distMix, 0f..1f, 0.05f, ::pct) { v -> onChange { fx.distMix = v } }
    }

    SectionTitle("الخرج")
    InfoCard("مستوى الصوت النهائي بعد كل المؤثرات. خلّيه ما يعدّيش الصفر عشان ما يحصلش قص.")
    LabeledSlider("مستوى الخرج", fx.outputGainDb, -12f..12f, 1f, ::db) { v -> onChange { fx.outputGainDb = v } }
}

/** مركز مؤثرات الصوت: كل المؤثرات على أي ملف صوت، مش على التسجيلات بس. */
@Composable
fun FxHubScreen(vm: AppVm) {
    Page("مؤثرات الصوت", { vm.pop() }) {
        AudioInput(vm)
        InfoCard("المؤثرات هنا بتشتغل على أي ملف صوت، وبتحفظ نسخة جديدة والملف الأصلي بيفضل زي ما هو.")
        SectionTitle("المستوى الأول")
        InfoCard("أدوات التحرير الأولى: المؤثرات اللي بتغيّر شكل الصوت نفسه.")
        InfoCard("أوتوتيون، هارموني، فوكودر، كومبريسور، معادل، إيكو، ريفيرب، فيبريتو، دستورشن، تغيير طبقة. تظبطها وتسمعها قبل الحفظ.")
        PrimaryButton("افتح مؤثرات الغناء", enabled = vm.audio != null) { vm.push(Screen.FxAdvanced) }
        SectionTitle("المستوى الثاني")
        InfoCard("أدوات التحرير الثانية: القص والمستوى والترددات والدمج.")
        InfoCard("قص، حذف، إدراج صمت، فيد، تسوية، تضخيم، إزالة ضوضاء، إيكولايزر، كومبريسور، طبقة، إيقاع، سرعة، دمج، قنوات.")
        PrimaryButton("افتح أدوات التحرير", enabled = vm.audio != null) { vm.push(Screen.AudioTools) }
    }
}

/** سلسلة مؤثرات الغناء على ملف صوت كامل، بمعاينة حية وحفظ على نسخة. */
@Composable
fun FxAdvancedScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val fx = vm.studioFx
    val tick = vm.studioTick
    fun change(block: () -> Unit) {
        block(); fx.touch(); vm.studioTick++
        FxStore.save(ctx, fx)
    }
    val ps = rememberPState(vm.audio, { arrayOf(LiveFxProcessor(fx, true)) })
    Page("مؤثرات الغناء", { vm.pop() }) {
        AudioInput(vm)
        if (ps != null) {
            PlayerControls(ps, fine = false)
            InfoCard("غيّر أي شريط وستسمعه فورًا في المعاينة، وبعدين احفظ نسخة بالمؤثرات.")
        }
        PrimaryButton("مؤثر القراء") {
            change { StudioPresets.applyReciter(fx) }
        }
        InfoCard("مؤثر القراء: سلسلة جاهزة لصوت التلاوة، بتوقف أي إعداد تاني وتخلي الصوت قريب وواضح مع ريفيرب خفيف جدًا.")
        FxPanel(fx, tick) { change(it) }
        PrimaryButton("حفظ نسخة بالمؤثرات", enabled = vm.audio != null) {
            val p = ToolParams().also { it.kind = "fx"; it.fx = fx.copy() }
            startJob(vm, ctx, Job.AudioTool(vm.audio!!.toString(), p), Screen.FxAdvanced)
        }
    }
}
