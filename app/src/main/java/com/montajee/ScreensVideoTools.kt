package com.montajee

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

// ---------------------------------------------------------------- speed

@Composable
fun SpeedScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var rate by remember { mutableFloatStateOf(1.5f) }
    val ps = rememberPState(vm.video)
    LaunchedEffect(rate, ps) { ps?.player?.setPlaybackSpeed(rate) }
    val presets = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f)
    Page("تسريع الفيديو وتبطيئه", { vm.pop() }) {
        VideoInput(vm)
        if (ps != null) {
            VideoSurface(ps)
            PlayerControls(ps, fine = false)
            Text(
                "المعاينة تعمل بالسرعة المختارة، والصوت يبقى بحدته الطبيعية.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LabeledSlider("السرعة", rate, 0.25f..4f, 0.05f, { rateText(it) }) { rate = it }
        ChoiceGroup("سرعات جاهزة", presets, rate, { rateText(it) }) { rate = it }
        InfoCard("أقل من ١× إبطاء، وأكثر من ١× تسريع. الصوت يتسارع مع الصورة دون أن يصبح حادًا أو غليظًا.")
        PrimaryButton("بدء التعديل", enabled = vm.video != null && rate != 1f) {
            startJob(vm, ctx, Job.Speed(vm.video!!, rate), Screen.SpeedChange)
        }
    }
}

fun rateText(v: Float): String {
    val s = if (v == v.toInt().toFloat()) v.toInt().toString() else String.format(Locale.US, "%.2f", v)
    return "$s×"
}

// ---------------------------------------------------------------- images to video

@Composable
fun ImagesToVideoScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val pick = rememberMultiPicker(arrayOf("image/*")) { uris ->
        vm.images = vm.images + uris.filter { u -> vm.images.none { it == u } }
    }
    val pickMusic = rememberPicker(arrayOf("audio/*")) { u, n -> vm.music = u; vm.musicName = n }
    var perSec by remember { mutableFloatStateOf(3f) }
    var withMusic by remember { mutableStateOf(false) }
    val sizes = listOf(
        "أفقي 1920×1080" to (1920 to 1080),
        "أفقي 1280×720" to (1280 to 720),
        "عمودي 1080×1920" to (1080 to 1920),
        "مربع 1080×1080" to (1080 to 1080),
    )
    var size by remember { mutableStateOf(sizes[0]) }
    val totalSec = vm.images.size * perSec
    Page("إنشاء فيديو من الصور", { vm.pop() }) {
        PrimaryButton(if (vm.images.isEmpty()) "اختيار الصور" else "إضافة صور أخرى") { pick() }
        vm.images.forEachIndexed { i, u ->
            Text("الصورة ${i + 1}: ${displayName(ctx, u)}", style = MaterialTheme.typography.bodyLarge)
            if (i > 0) SecondaryButton("تحريك الصورة ${i + 1} لأعلى") {
                val l = vm.images.toMutableList(); val x = l.removeAt(i); l.add(i - 1, x); vm.images = l
            }
            if (i < vm.images.lastIndex) SecondaryButton("تحريك الصورة ${i + 1} لأسفل") {
                val l = vm.images.toMutableList(); val x = l.removeAt(i); l.add(i + 1, x); vm.images = l
            }
            SecondaryButton("حذف الصورة ${i + 1}") { vm.images = vm.images.filterIndexed { j, _ -> j != i } }
        }
        LabeledSlider("مدة كل صورة", perSec, 1f..10f, 0.5f, { String.format(Locale.US, "%.1f ثانية", it) }) { perSec = it }
        ChoiceGroup("أبعاد الفيديو", sizes, size, { it.first }) { size = it }
        SwitchRow("إضافة موسيقى", withMusic) { withMusic = it }
        if (withMusic) PickRow("ملف الموسيقى", vm.musicName, if (vm.music == null) "اختيار ملف موسيقى" else "تغيير ملف الموسيقى", pickMusic)
        if (vm.images.isNotEmpty()) {
            InfoCard("${vm.images.size} صورة، مدة الفيديو حوالي ${String.format(Locale.US, "%.0f", totalSec)} ثانية. الصور تظهر كاملة بلا تشويه.")
        }
        PrimaryButton(
            "إنشاء الفيديو",
            enabled = vm.images.isNotEmpty() && (!withMusic || vm.music != null),
        ) {
            startJob(
                vm, ctx,
                Job.ImagesToVideo(vm.images, (perSec * 1000).toLong(), if (withMusic) vm.music else null, size.second.first, size.second.second),
                Screen.ImagesToVideo,
            )
        }
    }
}

// ---------------------------------------------------------------- forbidden words

object WordStore {
    private const val PREFS = "montajee"
    private const val KEY = "banned_words"

    fun load(ctx: Context): List<String> =
        (ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: "")
            .split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    fun save(ctx: Context, words: List<String>) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, words.joinToString("\n")).apply()
    }
}

@Composable
fun BannedWordsScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var words by remember { mutableStateOf(WordStore.load(ctx)) }
    var newWord by remember { mutableStateOf("") }
    var doneWords by remember { mutableStateOf(setOf<String>()) }
    var method by remember { mutableIntStateOf(0) }
    var strength by remember { mutableFloatStateOf(1f) }
    var start by remember { mutableLongStateOf(0L) }
    var end by remember { mutableLongStateOf(0L) }
    var status by remember { mutableStateOf("") }
    var gateOn by remember { mutableStateOf(true) }
    val gate = remember { RangeGateProcessor() }
    val ps = rememberPState(vm.video, audioFx = { arrayOf(gate) })
    LaunchedEffect(ps?.pos) { ps?.let { gate.nowMs = it.pos } }
    LaunchedEffect(start, end, method, strength, gateOn) {
        gate.startMs = start; gate.endMs = end; gate.method = method
        gate.strength = strength; gate.enabled = gateOn
    }
    val methods = listOf("كتم تام (صمت)", "غطاء بنغمة", "قص المقطع وحذفه")
    Page("حذف الكلمات المحظورة", { vm.pop() }) {
        VideoInput(vm)
        SectionTitle("قائمة الكلمات")
        OutlinedTextField(
            newWord, { newWord = it },
            label = { Text("الكلمة أو العبارة") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
        )
        SecondaryButton("إضافة إلى القائمة", enabled = newWord.trim().isNotEmpty()) {
            val w = newWord.trim()
            if (words.none { it == w }) {
                words = words + w
                WordStore.save(ctx, words)
                status = "أضيفت «$w» إلى القائمة."
            } else status = "«$w» موجودة في القائمة."
            newWord = ""
        }
        words.forEachIndexed { i, w ->
            Text(
                (if (doneWords.contains(w)) "تم" else "لم يتم") + " · $w",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.semantics { contentDescription = "$w، ${if (doneWords.contains(w)) "تم حذفها" else "لم تُحذف بعد"}" },
            )
            SecondaryButton(if (doneWords.contains(w)) "إرجاع «$w» إلى غير المنجز" else "تحديد «$w» كمنجزة") {
                doneWords = if (doneWords.contains(w)) doneWords - w else doneWords + w
            }
            SecondaryButton("حذف «$w» من القائمة") {
                words = words.filter { it != w }
                WordStore.save(ctx, words)
            }
        }
        if (words.isEmpty()) InfoCard("أضف الكلمات التي تريد إزالتها من الصوت لتتابعها واحدة واحدة.")

        SectionTitle("تحديد موضع الكلمة")
        if (ps != null) {
            VideoSurface(ps)
            PlayerControls(ps)
            SecondaryButton("تحديد البداية من الموضع الحالي") {
                start = ps.pos.coerceAtLeast(0)
                if (end <= start) end = (start + 800).coerceAtMost(if (ps.dur > 0) ps.dur else start + 800)
                status = "البداية عند ${spoken(start)}."
            }
            SecondaryButton("تحديد النهاية من الموضع الحالي") {
                if (ps.pos > start + 100) { end = ps.pos; status = "النهاية عند ${spoken(end)}." }
                else status = "حرّك الموضع بعد البداية أولًا."
            }
            SecondaryButton("رجوع نصف ثانية قبل البداية") { ps.seekTo(start - 500) }
            Text(
                "المقطع المحدد: من ${spoken(start)} إلى ${spoken(end)}، مدته ${spoken((end - start).coerceAtLeast(0))}.",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        SectionTitle("طريقة الحذف")
        ChoiceGroup("الطريقة", methods, methods[method], { it }) { method = methods.indexOf(it) }
        if (method != 2) {
            LabeledSlider("قوة الحذف", strength, 0.3f..1f, 0.05f, ::pct) { strength = it }
        }
        InfoCard(
            when (method) {
                1 -> "تُغطى الكلمة بنغمة مستمرة ويُخفض الصوت تحتها حتى لا تُفهم."
                2 -> "يُحذف المقطع بالكامل من الصورة والصوت، فيقصر الفيديو بمقدار مدته."
                else -> "يُسكت المقطع تمامًا، ويبقى طول الفيديو كما هو."
            }
        )

        SectionTitle("المعاينة قبل وبعد")
        SwitchRow("تطبيق الحذف في المعاينة", gateOn) { gateOn = it }
        SecondaryButton("تشغيل المقطع المحدد", enabled = end > start) {
            ps?.seekTo((start - 800).coerceAtLeast(0))
            ps?.player?.play()
        }
        Text(
            "شغّل المقطع مرة والمفتاح مفعّل، ثم أوقفه وشغّله مرة أخرى لسماع الفرق. الملف النهائي أدق من المعاينة.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
        PrimaryButton("حذف المقطع المحدد", enabled = vm.video != null && end - start >= 200) {
            startJob(vm, ctx, Job.MuteRange(vm.video!!, start, end, method, strength), Screen.BannedWords)
        }
    }
}

// ---------------------------------------------------------------- captions

private data class CapColor(val label: String, val argb: Int)
private data class CapPos(val label: String, val x: Float, val y: Float, val align: Alignment)

@Composable
fun CaptionsScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var draft by remember { mutableStateOf("") }
    var lineStart by remember { mutableLongStateOf(0L) }
    var lineEnd by remember { mutableLongStateOf(0L) }
    var status by remember { mutableStateOf("") }
    val colors = listOf(
        CapColor("أبيض", 0xFFFFFFFF.toInt()),
        CapColor("أصفر", 0xFFFFEB3B.toInt()),
        CapColor("أخضر", 0xFF69F0AE.toInt()),
        CapColor("سماوي", 0xFF40C4FF.toInt()),
        CapColor("وردي", 0xFFFF80AB.toInt()),
        CapColor("أسود", 0xFF000000.toInt()),
    )
    var color by remember { mutableStateOf(colors[0]) }
    var sizePct by remember { mutableFloatStateOf(6f) }
    val positions = listOf(
        CapPos("أعلى اليسار", -0.62f, 0.72f, Alignment.TopStart),
        CapPos("أعلى الوسط", 0f, 0.72f, Alignment.TopCenter),
        CapPos("أعلى اليمين", 0.62f, 0.72f, Alignment.TopEnd),
        CapPos("الوسط يسار", -0.62f, 0f, Alignment.CenterStart),
        CapPos("الوسط", 0f, 0f, Alignment.Center),
        CapPos("الوسط يمين", 0.62f, 0f, Alignment.CenterEnd),
        CapPos("أسفل اليسار", -0.62f, -0.72f, Alignment.BottomStart),
        CapPos("أسفل الوسط", 0f, -0.72f, Alignment.BottomCenter),
        CapPos("أسفل اليمين", 0.62f, -0.72f, Alignment.BottomEnd),
    )
    var pos by remember { mutableStateOf(positions[7]) }
    val ps = rememberPState(vm.video)
    Page("شرح الفيديو", { vm.pop() }) {
        VideoInput(vm)
        if (ps != null) {
            VideoSurface(ps)
            PlayerControls(ps)
        }
        SectionTitle("إضافة سطر")
        OutlinedTextField(
            draft, { draft = it },
            label = { Text("نص السطر") },
            modifier = Modifier.fillMaxWidth(), minLines = 2,
        )
        SecondaryButton("تحديد بداية السطر من الموضع الحالي") {
            lineStart = ps?.pos ?: 0L
            if (lineEnd <= lineStart) lineEnd = lineStart + 2500
            status = "بداية السطر عند ${spoken(lineStart)}."
        }
        SecondaryButton("تحديد نهاية السطر من الموضع الحالي") {
            val p = ps?.pos ?: 0L
            if (p > lineStart + 200) { lineEnd = p; status = "نهاية السطر عند ${spoken(lineEnd)}." }
            else status = "حرّك الموضع بعد بداية السطر أولًا."
        }
        Text(
            "السطر الحالي: من ${spoken(lineStart)} إلى ${spoken(lineEnd)}.",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        PrimaryButton("إضافة السطر", enabled = draft.trim().isNotEmpty() && lineEnd - lineStart >= 200) {
            vm.captionLines = (vm.captionLines + CaptionLine(draft.trim(), lineStart, lineEnd)).sortedBy { it.startMs }
            draft = ""
            status = "أُضيف السطر. عدد الأسطر الآن ${vm.captionLines.size}."
        }
        Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)

        if (vm.captionLines.isNotEmpty()) {
            SectionTitle("الأسطر")
            vm.captionLines.forEachIndexed { i, l ->
                Text("السطر ${i + 1}: ${l.text}", style = MaterialTheme.typography.bodyLarge)
                Text("من ${fmtTime(l.startMs)} إلى ${fmtTime(l.endMs)}", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                SecondaryButton("بداية السطر ${i + 1} من الموضع الحالي") {
                    val p = ps?.pos ?: return@SecondaryButton
                    if (p < l.endMs - 200) vm.captionLines = vm.captionLines.toMutableList().also { it[i] = l.copy(startMs = p) }
                }
                SecondaryButton("نهاية السطر ${i + 1} من الموضع الحالي") {
                    val p = ps?.pos ?: return@SecondaryButton
                    if (p > l.startMs + 200) vm.captionLines = vm.captionLines.toMutableList().also { it[i] = l.copy(endMs = p) }
                }
                SecondaryButton("حذف السطر ${i + 1}") {
                    vm.captionLines = vm.captionLines.filterIndexed { j, _ -> j != i }
                }
            }
        }

        SectionTitle("الشكل")
        ChoiceGroup("لون النص", colors, color, { it.label }) { color = it }
        LabeledSlider("حجم النص", sizePct, 3f..14f, 0.5f, { String.format(Locale.US, "%.1f٪ من ارتفاع الفيديو", it) }) { sizePct = it }
        ChoiceGroup("موضع النص", positions, pos, { it.label }) { pos = it }

        SectionTitle("معاينة")
        Box(
            Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF1F2D2B)).padding(10.dp),
            contentAlignment = pos.align,
        ) {
            Text(
                if (vm.captionLines.isEmpty()) "نص تجريبي" else vm.captionLines.first().text,
                color = Color(color.argb),
                fontWeight = FontWeight.Bold,
                fontSize = (sizePct / 100f * 170f).sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { contentDescription = "معاينة شكل النص" },
            )
        }
        InfoCard("النص يُطبع على الفيديو في الملف النهائي بنفس اللون والحجم والموضع.")
        PrimaryButton("طبع النص على الفيديو", enabled = vm.video != null && vm.captionLines.isNotEmpty()) {
            startJob(
                vm, ctx,
                Job.Captions(vm.video!!, vm.captionLines, color.argb, sizePct, pos.x, pos.y),
                Screen.Captions,
            )
        }
    }
}

// ---------------------------------------------------------------- audio enhancement

@Composable
fun EnhanceScreen(vm: AppVm, video: Boolean) {
    val ctx = LocalContext.current
    val p = remember { EnhanceParams() }
    var strength by remember { mutableFloatStateOf(0.6f) }
    var target by remember { mutableFloatStateOf(-18f) }
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(strength, target, on) {
        p.strength = strength
        p.targetDb = target
        p.enabled = on
    }
    val uri = if (video) vm.video else vm.audio
    val ps = rememberPState(uri, audioFx = { arrayOf(EnhanceProcessor(p)) })
    val targets = listOf(
        -20f to "هادئ (أأمن من التشويه)",
        -18f to "متوازن",
        -15f to "عالٍ",
    )
    Page(if (video) "تحسين صوت الفيديو" else "تحسين الصوت", { vm.pop() }) {
        if (video) VideoInput(vm) else AudioInput(vm)
        if (ps != null) {
            if (video) VideoSurface(ps)
            PlayerControls(ps, fine = false)
        }
        SwitchRow("تطبيق التحسين في المعاينة", on) { on = it }
        LabeledSlider("قوة التحسين", strength, 0.1f..1f, 0.05f, ::pct) { strength = it }
        ChoiceGroup("مستوى الصوت النهائي", targets, targets.firstOrNull { it.first == target } ?: targets[1], { it.second }) { target = it.first }
        InfoCard("يُرفع الصوت الخافت إلى المستوى المختار، ويُزال الطنين والهسيس، ويُوحَّد فرق الصوت بين الكلام القريب والبعيد. أوقف المفتاح واسمع نفس الموضع للمقارنة.")
        Text(
            "المعاينة تعمل بنفس المحرك المستخدم في الحفظ، لكن الملف النهائي أدق.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PrimaryButton("تحسين وحفظ النتيجة", enabled = uri != null) {
            startJob(vm, ctx, Job.Enhance(uri!!, video, p.copy()), if (video) Screen.EnhanceVideo else Screen.EnhanceAudio)
        }
    }
}
