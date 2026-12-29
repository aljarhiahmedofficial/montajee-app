package com.montajee

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun VideoInput(vm: AppVm) {
    val pick = rememberPicker(arrayOf("video/*", "*/*")) { u, n -> vm.video = u; vm.videoName = n }
    PickRow("الفيديو", vm.videoName, if (vm.video == null) "اختيار فيديو" else "تغيير الفيديو", pick)
}

@Composable
fun AudioInput(vm: AppVm) {
    val pick = rememberPicker(arrayOf("audio/*", "*/*")) { u, n -> vm.audio = u; vm.audioName = n }
    PickRow("الملف الصوتي", vm.audioName, if (vm.audio == null) "اختيار ملف صوتي" else "تغيير الملف الصوتي", pick)
}

fun pct(v: Float) = "${(v * 100).toInt()}٪"

@Composable
fun MixScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val pickMusic = rememberPicker(arrayOf("audio/*")) { u, n -> vm.music = u; vm.musicName = n }
    Page("إضافة خلفية صوتية", { vm.pop() }) {
        VideoInput(vm)
        PickRow("ملف الموسيقى", vm.musicName, if (vm.music == null) "اختيار ملف موسيقى" else "تغيير ملف الموسيقى", pickMusic)
        LabeledSlider("مستوى الموسيقى", vm.musicVol, 0f..1.5f, 0.05f, ::pct) { vm.musicVol = it }
        LabeledSlider("مستوى صوت الفيديو الأصلي", vm.origVol, 0f..1.5f, 0.05f, ::pct) { vm.origVol = it }
        InfoCard("الموسيقى الأقصر تُعاد تلقائيًا حتى نهاية الفيديو.")
        PrimaryButton("بدء الدمج", enabled = vm.video != null && vm.music != null) {
            startJob(vm, ctx, Job.Mix(vm.video!!, vm.music!!, vm.musicVol, vm.origVol), Screen.MixSetup)
        }
    }
}

@Composable
fun MergeScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val pick = rememberMultiPicker(arrayOf("video/*")) { uris ->
        vm.mergeClips = vm.mergeClips + uris.filter { u -> vm.mergeClips.none { it == u } }
    }
    Page("دمج الفيديوهات", { vm.pop() }) {
        PrimaryButton(if (vm.mergeClips.isEmpty()) "اختيار الفيديوهات" else "إضافة فيديوهات أخرى") { pick() }
        vm.mergeClips.forEachIndexed { i, u ->
            Text("المقطع ${i + 1}: ${displayName(ctx, u)}", style = MaterialTheme.typography.bodyLarge)
            if (i > 0) SecondaryButton("تحريك المقطع ${i + 1} لأعلى") {
                val l = vm.mergeClips.toMutableList(); val x = l.removeAt(i); l.add(i - 1, x); vm.mergeClips = l
            }
            if (i < vm.mergeClips.lastIndex) SecondaryButton("تحريك المقطع ${i + 1} لأسفل") {
                val l = vm.mergeClips.toMutableList(); val x = l.removeAt(i); l.add(i + 1, x); vm.mergeClips = l
            }
            SecondaryButton("حذف المقطع ${i + 1}") { vm.mergeClips = vm.mergeClips.filterIndexed { j, _ -> j != i } }
        }
        if (vm.mergeClips.isNotEmpty()) InfoCard("يُدمجون بالترتيب أعلاه، ويُوحَّد الحجم على أول مقطع.")
        PrimaryButton("بدء الدمج", enabled = vm.mergeClips.size >= 2) {
            startJob(vm, ctx, Job.Merge(vm.mergeClips), Screen.MergeVideos)
        }
    }
}

@Composable
fun TrimMenuScreen(vm: AppVm) {
    Page("قص الفيديو", { vm.pop() }) {
        PrimaryButton("قص أجزاء من الفيديو فقط") { vm.push(Screen.TrimRegions) }
        Text("اختر مناطق داخل الفيديو لحذفها، ويبقى باقي الفيديو متصلًا.", style = MaterialTheme.typography.bodyMedium)
        PrimaryButton("قص عادي") { vm.push(Screen.TrimNormal) }
        Text("حدّد بداية الفيديو ونهايته للاحتفاظ بالمقطع بينهما فقط.", style = MaterialTheme.typography.bodyMedium)
    }
}

fun keepFromCuts(cuts: List<Seg>, total: Long): List<Seg> {
    val sorted = cuts.sortedBy { it.startMs }
    val merged = ArrayList<Seg>()
    for (c in sorted) {
        val l = merged.lastOrNull()
        if (l != null && c.startMs <= l.endMs) merged[merged.lastIndex] = Seg(l.startMs, maxOf(l.endMs, c.endMs)) else merged.add(c)
    }
    val keep = ArrayList<Seg>()
    var cur = 0L
    for (m in merged) { if (m.startMs - cur >= 100) keep.add(Seg(cur, m.startMs)); cur = maxOf(cur, m.endMs) }
    if (total - cur >= 100) keep.add(Seg(cur, total))
    return keep
}

@Composable
fun MarkerPanel(ps: PState, regions: List<Seg>, single: Boolean, onChange: (List<Seg>) -> Unit, startLabel: String, endLabel: String) {
    var markStart by remember { mutableStateOf<Long?>(null) }
    var status by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SecondaryButton(startLabel) { markStart = ps.pos; status = "تم تحديد البداية عند ${spoken(ps.pos)}." }
        SecondaryButton(endLabel) {
            val s = markStart
            if (s == null) status = "حدّد البداية أولًا."
            else if (ps.pos - s < 100) status = "يجب أن تكون النهاية بعد البداية بأكثر من ٠٫١ ثانية."
            else {
                val r = Seg(s, ps.pos)
                onChange(if (single) listOf(r) else regions + r)
                status = "تمت إضافة المنطقة من ${spoken(s)} إلى ${spoken(ps.pos)}."
                markStart = null
            }
        }
        Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
        regions.forEachIndexed { i, r ->
            Column(Modifier.fillMaxWidth()) {
                Text("المنطقة ${i + 1}: من ${fmtTime(r.startMs)} إلى ${fmtTime(r.endMs)}", style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.semantics { contentDescription = "المنطقة ${i + 1}: من ${spoken(r.startMs)} إلى ${spoken(r.endMs)}" })
                SecondaryButton("حذف المنطقة ${i + 1}") { onChange(regions.filterIndexed { j, _ -> j != i }) }
            }
        }
    }
}

@Composable
fun TrimRegionsScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var regions by remember { mutableStateOf(listOf<Seg>()) }
    val ps = rememberPState(vm.video)
    Page("قص أجزاء من الفيديو", { vm.pop() }) {
        VideoInput(vm)
        if (ps != null) {
            VideoSurface(ps)
            PlayerControls(ps)
            MarkerPanel(ps, regions, false, { regions = it }, "تحديد المنطقة الأولى للقص", "تحديد المنطقة النهائية للقص")
            InfoCard("المناطق المحددة ستُحذف من الفيديو، ويُدمج الباقي بشكل متصل.")
            PrimaryButton("بدء القص", enabled = regions.isNotEmpty() && ps.dur > 0) {
                startJob(vm, ctx, Job.VideoCut(vm.video!!, keepFromCuts(regions, ps.dur)), Screen.TrimRegions)
            }
        }
    }
}

@Composable
fun TrimNormalScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var start by remember { mutableLongStateOf(0L) }
    var end by remember { mutableLongStateOf(0L) }
    var previewEnd by remember { mutableLongStateOf(-1L) }
    val ps = rememberPState(vm.video, null) { previewEnd }
    LaunchedEffect(ps?.dur) { if (ps != null && ps.dur > 0 && end == 0L) end = ps.dur }
    Page("قص عادي", { vm.pop() }) {
        VideoInput(vm)
        if (ps != null) {
            VideoSurface(ps)
            PlayerControls(ps)
            val d = ps.dur.coerceAtLeast(1L)
            LabeledSlider("بداية المقطع", start.toFloat(), 0f..d.toFloat(), 100f, { spoken(it.toLong()) }) { start = it.toLong().coerceAtMost(end - 100).coerceAtLeast(0) }
            SecondaryButton("تحديد البداية من الموضع الحالي") { if (ps.pos < end - 100) start = ps.pos }
            LabeledSlider("نهاية المقطع", end.toFloat(), 0f..d.toFloat(), 100f, { spoken(it.toLong()) }) { end = it.toLong().coerceAtLeast(start + 100).coerceAtMost(d) }
            SecondaryButton("تحديد النهاية من الموضع الحالي") { if (ps.pos > start + 100) end = ps.pos }
            InfoCard("المقطع المحتفظ به: من ${spoken(start)} إلى ${spoken(end)}، بمدة ${spoken(end - start)}.")
            SecondaryButton("معاينة المقطع المحدد") { previewEnd = end; ps.seekTo(start); ps.player.play() }
            PrimaryButton("بدء القص", enabled = end - start >= 200) {
                startJob(vm, ctx, Job.VideoCut(vm.video!!, listOf(Seg(start, end))), Screen.TrimNormal)
            }
        }
    }
}

@Composable
fun EchoRangeScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val ps = rememberPState(vm.video)
    var start by remember { mutableLongStateOf(0L) }
    var end by remember { mutableLongStateOf(0L) }
    val fx = remember { FxParams().also { it.echoOn = true; it.echoMix = 0.5f; it.echoDelayMs = 300f; it.echoFeedback = 0.35f } }
    LaunchedEffect(ps?.dur) { if (ps != null && ps.dur > 0 && end == 0L) end = ps.dur }
    Page("صدى على جزء من الصوت", { vm.pop() }) {
        VideoInput(vm)
        if (ps != null) {
            VideoSurface(ps)
            PlayerControls(ps)
            SecondaryButton("تحديد بداية الصدى من الموضع الحالي") {
                if (ps.pos < end - 100) start = ps.pos.coerceAtLeast(0)
            }
            SecondaryButton("تحديد نهاية الصدى من الموضع الحالي") {
                if (ps.pos > start + 100) end = if (ps.dur > 0) ps.pos.coerceAtMost(ps.dur) else ps.pos
            }
            LabeledSlider("شدة الصدى", fx.echoMix, 0f..1f, 0.05f, ::pct) { fx.echoMix = it; fx.touch() }
            LabeledSlider("زمن الصدى", fx.echoDelayMs, 80f..800f, 20f, { "${it.toInt()} ملّي ثانية" }) { fx.echoDelayMs = it; fx.touch() }
            LabeledSlider("تكرار الصدى", fx.echoFeedback, 0f..0.8f, 0.05f, ::pct) { fx.echoFeedback = it; fx.touch() }
            InfoCard("الصدى من ${spoken(start)} إلى ${spoken(end)}. باقي الصوت يبقى كما هو.")
            PrimaryButton("بدء الصدى", enabled = vm.video != null && end - start >= 200) {
                startJob(vm, ctx, Job.EchoRange(vm.video!!, start, end, fx.copy()), Screen.EchoRange)
            }
        }
    }
}

@Composable
fun SilenceScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var strength by remember { mutableFloatStateOf(0.5f) }
    var minSil by remember { mutableFloatStateOf(0.5f) }
    var pad by remember { mutableFloatStateOf(0.15f) }
    Page("إزالة الصمت", { vm.pop() }) {
        VideoInput(vm)
        LabeledSlider("قوة اكتشاف الصمت", strength, 0f..1f, 0.05f, ::pct) { strength = it }
        Text("كلما زادت القوة اعتُبرت الأصوات الخافتة والضوضاء الثابتة صمتًا وتُحذف. ابدأ بـ ٥٠٪.", style = MaterialTheme.typography.bodyMedium)
        LabeledSlider("أقل مدة للصمت حتى يُحذف", minSil, 0.2f..2f, 0.1f, { "%.1f ثانية".format(it) }) { minSil = it }
        LabeledSlider("المسافة المتروكة حول الكلام", pad, 0.05f..0.4f, 0.01f, { "${(it * 1000).toInt()} ملّي ثانية" }) { pad = it }
        InfoCard("يحذف فترات الهدوء الأطول من المدة التي تحددها، ويصل الباقي.")
        PrimaryButton("بدء إزالة الصمت", enabled = vm.video != null) {
            startJob(vm, ctx, Job.Silence(vm.video!!, strength, (minSil * 1000).toInt(), (pad * 1000).toInt()), Screen.SilenceSetup)
        }
    }
}

@Composable
fun VideoDenoiseScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val ps = rememberPState(vm.video, { arrayOf(DenoiseProcessor(vm.dnVideo)) })
    Page("إزالة الضوضاء من الفيديو", { vm.pop() }) {
        VideoInput(vm)
        if (ps != null) {
            VideoSurface(ps)
            PlayerControls(ps, fine = false)
            DenoisePanel(vm, vm.dnVideo)
            PrimaryButton("تطبيق وحفظ النتيجة") {
                startJob(vm, ctx, Job.VideoDenoise(vm.video!!, vm.dnVideo.copy()), Screen.VideoDenoiseSetup)
            }
        }
    }
}

@Composable
fun DenoisePanel(vm: AppVm, p: DenoiseParams) {
    val tick = vm.dnTick
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SwitchRow("تفعيل إزالة الضوضاء في المعاينة", p.enabled) { p.enabled = it; vm.dnTick++ }
        LabeledSlider("قوة إزالة الضوضاء", p.strength, 0f..1f, 0.05f, ::pct) { p.strength = it; vm.dnTick++ }
        InfoCard("المعاينة بنفس معالج الحفظ. ابدأ من ٥٠٪.")
    }
}

/** إعدادات استخراج الصوت: بتتحفظ كافتراضي بعد كل تغيير. */
data class ExtractSetup(
    val format: String = "m4a",
    val bitrateKbps: Int = 192,
    val sampleRate: Int = 44100,
) {
    fun spoken(): String {
        val f = when (format) { "mp3" -> "MP3"; "wav" -> "WAV غير مضغوط"; else -> "M4A" }
        return if (format == "wav") "$f، ${sampleRate / 1000} كيلوهرتز"
               else "$f، $bitrateKbps كيلوبت في الثانية، ${sampleRate / 1000} كيلوهرتز"
    }
}

object ExtractPrefs {
    private const val PREFS = "montajee"
    fun load(ctx: android.content.Context): ExtractSetup = try {
        val p = ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        ExtractSetup(
            format = p.getString("ext_format", "m4a") ?: "m4a",
            bitrateKbps = p.getInt("ext_bitrate", 192),
            sampleRate = p.getInt("ext_rate", 44100),
        )
    } catch (_: Throwable) { ExtractSetup() }

    fun save(ctx: android.content.Context, s: ExtractSetup) {
        try {
            ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit()
                .putString("ext_format", s.format)
                .putInt("ext_bitrate", s.bitrateKbps)
                .putInt("ext_rate", s.sampleRate).apply()
        } catch (_: Throwable) { }
    }
}

@Composable
fun ExtractAudioScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var setup by remember { androidx.compose.runtime.mutableStateOf(ExtractPrefs.load(ctx)) }
    fun upd(s: ExtractSetup) { setup = s; ExtractPrefs.save(ctx, s) }
    Page("استخراج الصوت من الفيديو", { vm.pop() }) {
        // بنقبل أي ملف فيه صوت: فيديو بأي صيغة، أو ملف صوتي
        val pickAny = rememberPicker(arrayOf("video/*", "audio/*", "*/*")) { u, n -> vm.video = u; vm.videoName = n }
        PickRow("الملف", vm.videoName, if (vm.video == null) "اختيار فيديو أو ملف صوتي" else "تغيير الملف", pickAny)
        InfoCard("بيشتغل مع أي صيغة فيها مسار صوتي (mp4، mkv، avi، mov، ts، flv، 3gp، وأي ملف صوتي).")
        InfoCard("الصيغة المختارة: ${setup.spoken()}. يُحفظ في Music/Montajee.")
        ChoiceGroup("صيغة الصوت", listOf("mp3", "m4a", "wav"), setup.format, {
            when (it) { "mp3" -> "MP3، بيشتغل في أي حاجة"; "wav" -> "WAV، جودة كاملة وحجم أكبر"; else -> "M4A، أصغر حجم بنفس الجودة" }
        }) { f -> upd(setup.copy(format = f)) }
        if (setup.format != "wav") {
            ChoiceGroup(
                "معدل البت", listOf(64, 96, 128, 192, 256), setup.bitrateKbps,
                { "$it كيلوبت في الثانية" + if (it >= 192) "، جودة عالية" else if (it <= 96) "، حجم صغير" else "" },
            ) { b -> upd(setup.copy(bitrateKbps = b)) }
        }
        ChoiceGroup(
            "معدل العينة", listOf(44100, 48000), setup.sampleRate,
            { if (it == 44100) "٤٤٫١ كيلوهرتز، المعتاد" else "٤٨ كيلوهرتز، أعلى دقة" },
        ) { r -> upd(setup.copy(sampleRate = r)) }
        PrimaryButton("بدء استخراج الصوت", enabled = vm.video != null) {
            val p = ConvertParams(
                setup.format,
                if (setup.format == "wav") 1411 else setup.bitrateKbps,
                setup.sampleRate,
                false,
            )
            startJob(vm, ctx, Job.ConvertAudio(vm.video!!, p, "Montajee"), Screen.ExtractAudio)
        }
    }
}

// ---------------- final export ----------------

private data class ResOpt(val label: String, val shortSide: Int)
private data class QOpt(val label: String, val bpp: Float)
private data class FpsOpt(val label: String, val fps: Int)
private data class CodecOpt(val label: String, val mime: String?)

@Composable
fun ExportScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var title by remember { mutableStateOf("فيديو منتاجي") }
    var details by remember { mutableStateOf("") }
    // Reading the file's properties touches storage: keep it off the UI thread so the screen never
    // freezes when it opens.
    val info by produceState<VideoInfo?>(null, vm.video) {
        value = vm.video?.let { withContext(Dispatchers.IO) { readVideoInfo(ctx, it) } }
    }
    val resOpts = listOf(ResOpt("الدقة الأصلية", 0), ResOpt("480p", 480), ResOpt("720p (HD)", 720), ResOpt("1080p (Full HD)", 1080),
        ResOpt("1440p (2K)", 1440), ResOpt("2160p (4K)", 2160), ResOpt("4320p (8K)", 4320))
    val qOpts = listOf(QOpt("اقتصادية (حجم أصغر)", 0.05f), QOpt("متوازنة", 0.09f), QOpt("عالية", 0.14f), QOpt("أعلى جودة", 0.20f))
    val fpsOpts = listOf(FpsOpt("الأصلي", 0), FpsOpt("24 إطار/ث", 24), FpsOpt("30 إطار/ث", 30), FpsOpt("60 إطار/ث", 60))
    val codecOpts = listOf(CodecOpt("تلقائي (الأنسب لجهازك)", null), CodecOpt("H.264 (أعلى توافق)", Caps.AVC), CodecOpt("H.265 (حجم أصغر)", Caps.HEVC))
    var res by remember { mutableStateOf(resOpts[0]) }
    var q by remember { mutableStateOf(qOpts[2]) }
    var fps by remember { mutableStateOf(fpsOpts[0]) }
    var codec by remember { mutableStateOf(codecOpts[0]) }

    fun dims(o: ResOpt): Pair<Int, Int>? {
        val i = info ?: return null
        if (o.shortSide == 0) return i.width to i.height
        val s = o.shortSide.toFloat() / i.shortSide
        return ((i.width * s).toInt() / 2 * 2) to ((i.height * s).toInt() / 2 * 2)
    }
    // Which sizes and formats this device can encode is worked out once, in the background,
    // whenever the video or the frame rate changes. Asking the codec list inside the layout, as it
    // used to, froze the screen while the export details were being typed.
    var support by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var supportReady by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    LaunchedEffect(info, fps.fps) {
        val i = info
        supportReady = false
        if (i == null) { support = emptyMap(); return@LaunchedEffect }
        val f = if (fps.fps > 0) fps.fps else i.fps
        support = withContext(Dispatchers.Default) {
            val m = HashMap<String, Boolean>()
            for (o in resOpts) {
                val d = dims(o) ?: continue
                for (mime in listOf(Caps.AVC, Caps.HEVC)) {
                    m["$mime|${d.first}|${d.second}"] = Caps.encoderSupports(mime, d.first, d.second, f)
                }
            }
            m
        }
        supportReady = true
    }
    fun canEncode(mime: String, o: ResOpt): Boolean {
        val d = dims(o) ?: return false
        return support["$mime|${d.first}|${d.second}"] == true
    }
    fun mimeFor(o: ResOpt, c: CodecOpt): String? = when (c.mime) {
        null -> when {
            o.shortSide >= 1440 && canEncode(Caps.HEVC, o) -> Caps.HEVC
            canEncode(Caps.AVC, o) -> Caps.AVC
            canEncode(Caps.HEVC, o) -> Caps.HEVC
            else -> null
        }
        else -> if (canEncode(c.mime, o)) c.mime else null
    }
    val chosenMime = mimeFor(res, codec)
    val srcFps = info?.fps ?: 30

    Page("تصدير الفيديو النهائي", { vm.pop() }) {
        VideoInput(vm)
        OutlinedTextField(title, { title = it }, label = { Text("عنوان الفيديو") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(details, { details = it }, label = { Text("تفاصيل الفيديو") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
        if (info != null) InfoCard("الفيديو الحالي: ${info!!.width}×${info!!.height}، حوالي ${info!!.fps} إطار/ث، المدة ${spoken(info!!.durationMs)}.")
        ChoiceGroup("الدقة", resOpts, res, { o ->
            val d = dims(o)
            val up = info != null && o.shortSide > info!!.shortSide
            o.label + (d?.let { " (${it.first}×${it.second})" } ?: "") + (if (up) " - تكبير" else "") +
                (if (supportReady && info != null && mimeFor(o, codecOpts[0]) == null) " - غير مدعومة على جهازك" else "")
        }, enabledOf = { o -> info != null && (!supportReady || mimeFor(o, codecOpts[0]) != null) }) { res = it }
        if (info != null && res.shortSide > info!!.shortSide) InfoCard("تنبيه: التكبير إلى دقة أعلى من الفيديو الأصلي يزيد حجم الملف لكنه لا يضيف تفاصيل جديدة.")
        ChoiceGroup("الجودة", qOpts, q, { it.label }) { q = it }
        ChoiceGroup("معدل الإطارات", fpsOpts, fps, { o ->
            o.label + (if (o.fps > 0 && o.fps >= srcFps) " - أعلى من الأصلي" else "")
        }, enabledOf = { o -> o.fps == 0 || o.fps < srcFps }) { fps = it }
        ChoiceGroup("صيغة الضغط", codecOpts, codec, { o ->
            o.label + (if (supportReady && o.mime != null && mimeFor(res, o) == null) " - غير مدعومة بهذه الدقة" else "")
        }, enabledOf = { o -> o.mime == null || !supportReady || mimeFor(res, o) != null }) { codec = it }
        val d = dims(res)
        if (d != null && info != null && chosenMime != null) {
            val f = if (fps.fps in 1 until srcFps) fps.fps else srcFps
            val br = (d.first.toLong() * d.second * f * q.bpp * (if (chosenMime == Caps.HEVC) 0.65 else 1.0)).toLong().coerceIn(1_000_000L, 120_000_000L)
            val mb = br / 8 * (info!!.durationMs / 1000) / 1_000_000
            InfoCard("الصيغة: ${if (chosenMime == Caps.HEVC) "H.265" else "H.264"}، الحجم التقريبي ${mb} ميغابايت.")
        }
        InfoCard("يُحفظ في Movies/Montajee.")
        if (info != null && !supportReady) InfoCard("جارٍ فحص دعم جهازك للدقات والصيغ…")
        PrimaryButton("بدء التصدير", enabled = !starting && vm.video != null && info != null && supportReady && chosenMime != null) {
            // The button locks on the first tap so a double press cannot start two exports.
            starting = true
            startJob(vm, ctx, Job.Export(vm.video!!, title, details, res.shortSide, chosenMime!!, fps.fps, q.bpp), Screen.ExportSetup)
        }
    }
}

// ---------- مؤثرات صوتية على مناطق من الفيديو ----------

/** أنواع المؤثرات المتاحة على المنطقة، وكل واحد بيبني سلسلة مؤثرات كاملة. */
private val regionKinds = listOf(
    "صدى", "ريفيرب", "معادل", "كومبريسور", "تغيير طبقة", "فيبريتو", "دستورشن", "فلتر واطي", "تنظيف ضوضاء",
)

private fun regionFx(kind: String, strength: Float): StudioFx {
    val f = StudioFx()
    val s = strength.coerceIn(0f, 1f)
    when (kind) {
        "صدى" -> { f.echoOn = true; f.echoMs = 300f; f.echoFeedback = 0.35f; f.echoMix = s }
        "ريفيرب" -> { f.reverbOn = true; f.revRoom = 0.7f; f.revMix = s * 0.6f }
        "معادل" -> { f.eq[5] = 8f * s; f.eq[7] = 5f * s; f.eq[2] = -3f * s }
        "كومبريسور" -> { f.compOn = true; f.compMix = s; f.compThreshold = -24f; f.compRatio = 4f }
        "تغيير طبقة" -> { f.shiftOn = true; f.shiftSemitones = -5f * s }
        "فيبريتو" -> { f.vibratoOn = true; f.vibDepth = s }
        "دستورشن" -> { f.distOn = true; f.distMix = s * 0.5f }
        "فلتر واطي" -> { f.hpfOn = true; f.hpfHz = 60f + 340f * s }
        "تنظيف ضوضاء" -> { f.denoiseOn = true; f.denoiseStrength = s }
    }
    f.touch()
    return f
}

@Composable
fun FxRegionsScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val ps = rememberPState(vm.video)
    var start by remember { mutableLongStateOf(0L) }
    var end by remember { mutableLongStateOf(0L) }
    var kind by remember { mutableStateOf(regionKinds[0]) }
    var strength by remember { mutableFloatStateOf(0.5f) }
    val regions = remember { androidx.compose.runtime.mutableStateListOf<Job.Region>() }
    LaunchedEffect(ps?.dur) { if (ps != null && ps.dur > 0 && end == 0L) end = ps.dur }
    Page("مؤثرات صوتية على مناطق من الفيديو", { vm.pop() }) {
        VideoInput(vm)
        InfoCard("حدد المنطقة بأزرار البداية والنهاية، اختار المؤثر وقوته، وبعدين «أضف المنطقة». تقدر تضيف أكتر من منطقة، وكل منطقة بمؤثرها.")
        if (ps != null) {
            VideoSurface(ps)
            PlayerControls(ps)
            SectionTitle("المنطقة الحالية")
            Text("من ${spoken(start)} إلى ${spoken(end)}", style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            PrimaryButton("تحديد البداية من الموضع الحالي") {
                if (ps.pos < end - 100) start = ps.pos.coerceAtLeast(0)
            }
            SecondaryButton("البداية - ٠٫١ ثانية") { start = (start - 100).coerceAtLeast(0) }
            SecondaryButton("البداية + ٠٫١ ثانية") { if (start + 100 < end) start += 100 }
            PrimaryButton("تحديد النهاية من الموضع الحالي") {
                if (ps.pos > start + 100) end = if (ps.dur > 0) ps.pos.coerceAtMost(ps.dur) else ps.pos
            }
            SecondaryButton("النهاية - ٠٫١ ثانية") { if (end - 100 > start) end -= 100 }
            SecondaryButton("النهاية + ٠٫١ ثانية") {
                end = if (ps.dur > 0) (end + 100).coerceAtMost(ps.dur) else end + 100
            }
            SectionTitle("المؤثر")
            ChoiceGroup("نوع المؤثر", regionKinds, kind, { it }) { k -> kind = k }
            LabeledSlider("قوة المؤثر", strength, 0f..1f, 0.05f, ::pct) { strength = it }
            PrimaryButton("أضف المنطقة", enabled = end - start >= 100) {
                regions.add(Job.Region(start, end, regionFx(kind, strength)))
            }
        }
        if (regions.isNotEmpty()) {
            SectionTitle("المناطق المضافة")
            regions.forEachIndexed { i, r ->
                InfoCard("منطقة ${i + 1}: من ${spoken(r.startMs)} إلى ${spoken(r.endMs)}، المؤثر: ${r.fx.summary()}")
                SecondaryButton("معاينة منطقة ${i + 1} مع ثانيتين قبلها") {
                    val pl = ps ?: return@SecondaryButton
                    pl.seekTo((r.startMs - 2000).coerceAtLeast(0))
                    if (!pl.playing) pl.toggle()
                }
                SecondaryButton("حذف منطقة ${i + 1}") { regions.removeAt(i) }
            }
            PrimaryButton("تطبيق المؤثرات وحفظ النتيجة", enabled = vm.video != null) {
                startJob(vm, ctx, Job.FxRegions(vm.video!!, regions.toList()), Screen.FxRegions)
            }
        }
    }
}
