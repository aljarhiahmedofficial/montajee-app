package com.montajee

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val eqNames = listOf("الجهير العميق (٦٠ هرتز)", "الجهير (٢٥٠ هرتز)", "الأصوات المتوسطة (١ كيلوهرتز)", "الوضوح (٤ كيلوهرتز)", "الحدة والهواء (١٢ كيلوهرتز)")

private class Preset(val name: String, val apply: (FxParams) -> Unit)

private fun reset(f: FxParams) {
    for (i in f.eq.indices) f.eq[i] = 0f
    f.echoOn = false; f.reverbOn = false; f.gainDb = 0f
    f.echoDelayMs = 320f; f.echoFeedback = 0.35f; f.echoMix = 0.35f
    f.reverbRoom = 0.5f; f.reverbDamp = 0.5f; f.reverbMix = 0.25f
}

private val presets = listOf(
    Preset("بدون تأثير") { reset(it) },
    Preset("وضوح الصوت البشري") { reset(it); it.eq[0] = -6f; it.eq[1] = -2f; it.eq[3] = 4f; it.eq[4] = 2f },
    Preset("صوت عميق") { reset(it); it.eq[0] = 5f; it.eq[1] = 3f; it.eq[3] = -2f },
    Preset("تعزيز الجهير") { reset(it); it.eq[0] = 8f; it.eq[1] = 4f },
    Preset("قاعة") { reset(it); it.reverbOn = true; it.reverbRoom = 0.8f; it.reverbMix = 0.35f },
    Preset("صدى الغرفة") { reset(it); it.echoOn = true; it.echoDelayMs = 220f; it.echoFeedback = 0.3f; it.echoMix = 0.3f },
    Preset("صدى طويل") { reset(it); it.echoOn = true; it.echoDelayMs = 520f; it.echoFeedback = 0.5f; it.echoMix = 0.4f; it.reverbOn = true; it.reverbMix = 0.15f },
)

@Composable
fun FxScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val fx = vm.fx
    val tick = vm.fxTick
    var preset by remember { mutableStateOf(presets[0]) }
    val ps = rememberPState(vm.audio, { arrayOf(FxProcessor(fx, false)) })
    fun change(block: () -> Unit) { block(); fx.touch(); vm.fxTick++ }
    Page("إضافة صدى وترددات", { vm.pop() }) {
        AudioInput(vm)
        if (ps != null) {
            PlayerControls(ps, fine = false)
            InfoCard("المعاينة مباشرة: غيّر أي إعداد وستسمع التأثير أثناء التشغيل.")
            ChoiceGroup("إعداد جاهز", presets, preset, { it.name }) { p -> preset = p; change { p.apply(fx) } }
            SectionTitle("معادل الترددات")
            eqNames.forEachIndexed { i, n ->
                LabeledSlider(n, fx.eq[i], -12f..12f, 1f, { "${it.toInt()} ديسيبل" }) { v -> change { fx.eq[i] = v } }
            }
            SectionTitle("الصدى")
            SwitchRow("تفعيل الصدى", fx.echoOn) { v -> change { fx.echoOn = v } }
            if (fx.echoOn) {
                LabeledSlider("زمن الصدى", fx.echoDelayMs, 50f..1000f, 10f, { "${it.toInt()} ملّي ثانية" }) { v -> change { fx.echoDelayMs = v } }
                LabeledSlider("تكرار الصدى", fx.echoFeedback, 0f..0.85f, 0.05f, ::pct) { v -> change { fx.echoFeedback = v } }
                LabeledSlider("شدة الصدى", fx.echoMix, 0f..1f, 0.05f, ::pct) { v -> change { fx.echoMix = v } }
            }
            SectionTitle("الريفرب (صدى القاعة)")
            SwitchRow("تفعيل الريفرب", fx.reverbOn) { v -> change { fx.reverbOn = v } }
            if (fx.reverbOn) {
                LabeledSlider("حجم المكان", fx.reverbRoom, 0f..1f, 0.05f, ::pct) { v -> change { fx.reverbRoom = v } }
                LabeledSlider("امتصاص الحدة", fx.reverbDamp, 0f..1f, 0.05f, ::pct) { v -> change { fx.reverbDamp = v } }
                LabeledSlider("شدة الريفرب", fx.reverbMix, 0f..1f, 0.05f, ::pct) { v -> change { fx.reverbMix = v } }
            }
            SectionTitle("مستوى الخرج")
            LabeledSlider("رفع أو خفض الصوت", fx.gainDb, -12f..12f, 1f, { "${it.toInt()} ديسيبل" }) { v -> change { fx.gainDb = v } }
            PrimaryButton("تطبيق وحفظ النتيجة") { startJob(vm, ctx, Job.AudioFx(vm.audio!!, fx.copy()), Screen.FxSetup) }
        }
    }
}

@Composable
fun AudioDenoiseScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val ps = rememberPState(vm.audio, { arrayOf(DenoiseProcessor(vm.dnAudio)) })
    Page("إزالة الضوضاء من الصوت", { vm.pop() }) {
        AudioInput(vm)
        if (ps != null) {
            PlayerControls(ps, fine = false)
            DenoisePanel(vm, vm.dnAudio)
            PrimaryButton("تطبيق وحفظ النتيجة") { startJob(vm, ctx, Job.AudioDenoise(vm.audio!!, vm.dnAudio.copy()), Screen.AudioDenoiseSetup) }
        }
    }
}

@Composable
fun ConvertAudioScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val formats = listOf("mp3", "wav", "m4a")
    var format by remember { mutableStateOf("mp3") }
    var bitrate by remember { mutableStateOf(192) }
    var rate by remember { mutableStateOf(44100) }
    var mono by remember { mutableStateOf(false) }
    fun fmtLabel(f: String) = when (f) {
        "mp3" -> "MP3 (أصغر حجم)"
        "wav" -> "WAV (بدون ضغط)"
        else -> "M4A (AAC)"
    }
    Page("تحويل صيغة الصوت", { vm.pop() }) {
        AudioInput(vm)
        ChoiceGroup("الصيغة", formats, format, { fmtLabel(it) }) { format = it }
        if (format != "wav") {
            ChoiceGroup("جودة الصوت", listOf(96, 128, 192, 320), bitrate, { "$it كيلوبت/ثانية" }) { bitrate = it }
        }
        ChoiceGroup("معدل العينات", listOf(44100, 48000), rate, { if (it == 44100) "44.1 كيلوهرتز" else "48 كيلوهرتز" }) { rate = it }
        ChoiceGroup("القنوات", listOf(false, true), mono, { if (it) "أحادي" else "ستيريو" }) { mono = it }
        InfoCard("ملف واحد فقط يُحوَّل في كل مرة، ثم تعاينه وتحفظه في Music/Montajee.")
        PrimaryButton("بدء التحويل", enabled = vm.audio != null) {
            startJob(vm, ctx, Job.ConvertAudio(vm.audio!!, ConvertParams(format, bitrate, rate, mono), "Montajee"), Screen.ConvertAudio)
        }
    }
}

@Composable
fun AudioTrimScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var keepMode by remember { mutableStateOf(true) }
    var regions by remember { mutableStateOf(listOf<Seg>()) }
    val ps = rememberPState(vm.audio)
    val wave by produceState<AudioAnalysis.Result?>(null, vm.audio) {
        value = null
        val u = vm.audio
        if (u != null) value = withContext(Dispatchers.IO) { AudioAnalysis.analyze(ctx, u, false) }
    }
    Page("قص الصوت", { vm.pop() }) {
        AudioInput(vm)
        if (ps != null) {
            val desc = if (wave == null) "جارٍ تحليل شكل الموجة" else "شكل موجة الصوت، " +
                (if (regions.isEmpty()) "لا توجد مناطق محددة" else "${regions.size} منطقة محددة")
            Waveform(wave?.peak, wave?.frameMs ?: 20, ps.dur, regions, ps.pos, desc)
            PlayerControls(ps)
            ChoiceGroup("نوع القص", listOf(true, false), keepMode, { if (it) "الاحتفاظ بالمنطقة المحددة فقط" else "حذف المناطق المحددة" }) {
                keepMode = it; regions = emptyList()
            }
            MarkerPanel(ps, regions, keepMode, { regions = it },
                if (keepMode) "تحديد بداية الجزء المحتفظ به" else "تحديد بداية منطقة الحذف",
                if (keepMode) "تحديد نهاية الجزء المحتفظ به" else "تحديد نهاية منطقة الحذف")
            PrimaryButton("بدء القص", enabled = regions.isNotEmpty() && ps.dur > 0) {
                val keep = if (keepMode) regions else keepFromCuts(regions, ps.dur)
                startJob(vm, ctx, Job.AudioCut(vm.audio!!, keep), Screen.AudioTrim)
            }
        }
    }
}

@Composable
fun ImageToVideoScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val pickImg = rememberPicker(arrayOf("image/*"), "Pictures") { u, n -> vm.image = u; vm.imageName = n }
    val sizes = listOf("أفقي 1920×1080" to (1920 to 1080), "أفقي 1280×720" to (1280 to 720), "عمودي 1080×1920" to (1080 to 1920), "مربع 1080×1080" to (1080 to 1080))
    var size by remember { mutableStateOf(sizes[0]) }
    Page("تحويل الصوت إلى فيديو", { vm.pop() }) {
        PickRow("الصورة", vm.imageName, if (vm.image == null) "اختيار صورة" else "تغيير الصورة", pickImg)
        AudioInput(vm)
        ChoiceGroup("أبعاد الفيديو", sizes, size, { it.first }) { size = it }
        InfoCard("الصورة تظهر كاملة طوال مدة الصوت.")
        PrimaryButton("إنشاء الفيديو", enabled = vm.image != null && vm.audio != null) {
            startJob(vm, ctx, Job.ImageToVideo(vm.image!!, vm.audio!!, size.second.first, size.second.second), Screen.ImageToVideoSetup)
        }
    }
}

@Composable
fun RecorderScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val st by Bus.rec.collectAsState()
    var rate by remember { mutableStateOf(44100) }
    var stereo by remember { mutableStateOf(false) }
    var gain by remember { mutableFloatStateOf(1f) }
    var ns by remember { mutableStateOf(true) }
    var agc by remember { mutableStateOf(false) }
    val s = RecSettings(rate, stereo, gain, ns, agc)
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) RecordService.start(ctx, s)
    }
    LaunchedEffect(Unit) { if (st is RecUi.Done || st is RecUi.Failed) Bus.rec.value = RecUi.Idle }
    LaunchedEffect(st) {
        val d = st
        if (d is RecUi.Done) {
            vm.resultPath = d.path; vm.resultKind = Kind.AUDIO; vm.resultNote = "مدة التسجيل: ${spoken(d.durationMs)}."
            vm.retry = Screen.Recorder
            Bus.rec.value = RecUi.Idle
            vm.replaceTop(Screen.AudioPreview)
        }
    }
    Page("تسجيل الصوت", { if (st !is RecUi.Recording) vm.pop() }) {
        when (val r = st) {
            is RecUi.Recording -> {
                Text("المدة: ${fmtTime(r.elapsedMs)}", style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics { contentDescription = "مدة التسجيل ${spoken(r.elapsedMs)}" })
                Text(if (r.paused) "التسجيل متوقف مؤقتًا" else "جارٍ التسجيل", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                LinearProgressIndicator(progress = { r.level.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "مستوى الصوت"; stateDescription = if (r.level > 0.9f) "مرتفع جدًا" else if (r.level > 0.05f) "جيد" else "هادئ"
                })
                InfoCard("يستمر التسجيل إذا خرجت من التطبيق، وسيظهر إشعار مع زر إيقاف.")
                if (r.paused) PrimaryButton("استئناف التسجيل") { RecordService.resume(ctx) }
                else SecondaryButton("إيقاف مؤقت") { RecordService.pause(ctx) }
                PrimaryButton("إنهاء التسجيل وحفظه") { RecordService.stop(ctx) }
            }
            is RecUi.Failed -> {
                Text(r.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
                PrimaryButton("حاول مرة أخرى") { Bus.rec.value = RecUi.Idle }
            }
            else -> {
                ChoiceGroup("معدل العينات", listOf(44100, 48000), rate, { if (it == 44100) "44.1 كيلوهرتز (قياسي)" else "48 كيلوهرتز (للفيديو)" }) { rate = it }
                ChoiceGroup("القنوات", listOf(false, true), stereo, { if (it) "ستيريو" else "أحادي (مناسب للصوت البشري)" }) { stereo = it }
                LabeledSlider("تضخيم الصوت", gain, 0.5f..4f, 0.1f, { "%.1f×".format(it) }) { gain = it }
                SwitchRow("تقليل الضوضاء من المايكروفون (إن كان مدعومًا)", ns) { ns = it }
                SwitchRow("ضبط مستوى الصوت تلقائيًا", agc) { agc = it }
                InfoCard("يُحفظ WAV بجودة عالية.")
                PrimaryButton("بدء التسجيل") { perm.launch(Manifest.permission.RECORD_AUDIO) }
            }
        }
    }
}
