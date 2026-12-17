package com.montajee

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription

private class ToolDef(val kind: String, val name: String, val hint: String)

private val toolDefs = listOf(
    // ترتيب زي محرر Lexis: تحديد وقص وحذف، ثم إدراج، ثم فيد، ثم مستوى، ثم ترددات وضغط، ثم طبقة وإيقاع، ثم مؤثرات، ثم دمج، ثم قنوات
    ToolDef("trim", "قص (Trim)", "تحتفظ بالجزء المحدد بس وتشيل الباقي"),
    ToolDef("delete", "حذف مقطع (Delete)", "تحذف الجزء المحدد وتسيب الباقي"),
    ToolDef("silence", "إدراج صمت (Insert Silence)", "تحط فترة سكوت عند المكان المحدد"),
    ToolDef("fadein", "ظهور تدريجي (Fade In)", "الصوت يبدأ هادي ويقوى تدريجيًا"),
    ToolDef("fadeout", "اختفاء تدريجي (Fade Out)", "الصوت ينتهي هادي تدريجيًا"),
    ToolDef("normalize", "تسوية المستوى (Normalize)", "يرفع أعلى نقطة لمستوى محدد بدون تشويه"),
    ToolDef("amplify", "تضخيم (Amplify)", "يرفع أو يخفض مستوى الصوت كله بالديسيبل"),
    ToolDef("denoise", "إزالة الضوضاء (Noise Reduction)", "يشيل الضوضاء الخلفية من الكلام نفسه"),
    ToolDef("clean", "منظف الصوت (Voice Cleaner)", "تنقية الكلام ورفع وضوحه"),
    ToolDef("dererverb", "إزالة الريفيرب (Remove Reverb)", "يقلل صدى المكان من التسجيل"),
    ToolDef("eq", "معادل الترددات (Equalizer)", "١٠ أشرطة لكل نطاق ترددات"),
    ToolDef("compress", "كومبريسور (Compressor)", "يوحّد الفرق بين الصوت العالي والواطي"),
    ToolDef("pitch", "تغيير الطبقة (Pitch Shift)", "يغيّر الطبقة من غير ما تتغير السرعة"),
    ToolDef("tempo", "تغيير الإيقاع (Tempo)", "يسرّع أو يبطّئ مع الحفاظ على الطبقة"),
    ToolDef("speed", "تغيير السرعة (Speed)", "يسرّع أو يبطّئ والطبقة بتتغير معاه"),
    ToolDef("vocoder", "فوكودر (Vocoder)", "صوت إلكتروني معدني"),
    ToolDef("echo", "إيكو (Echo)", "صدى متكرر بزمن وتكرار وشدة"),
    ToolDef("reverb", "ريفيرب (Reverb)", "صدى مكان واسع بحجم وامتصاص وشدة"),
    ToolDef("mix", "دمج مع ملف (Mix)", "يخلط الملف مع ملف تاني بمستويين"),
    ToolDef("append", "إلحاق ملف (Import)", "يضيف ملف تاني بعد نهاية الملف"),
    ToolDef("mono", "تحويل لمونو (Mono)", "قناة واحدة"),
    ToolDef("stereo", "تحويل لستيريو (Stereo)", "قناتين"),
    ToolDef("muteL", "كتم القناة اليسرى (Mute L)", "يشيل صوت الشمال"),
    ToolDef("muteR", "كتم القناة اليمنى (Mute R)", "يشيل صوت اليمين"),
)

private fun durationMs(ctx: android.content.Context, uri: Uri): Long = try {
    val r = MediaMetadataRetriever()
    r.setDataSource(ctx, uri)
    val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    r.release()
    d
} catch (e: Exception) { 0L }

@Composable
fun AudioToolsScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val p = vm.toolParams
    var tick by remember { mutableIntStateOf(0) }
    var otherName by remember { mutableStateOf<String?>(null) }
    val dur = remember(vm.audio) { vm.audio?.let { durationMs(ctx, it) } ?: 0L }
    val durSec = (dur / 1000f).coerceAtLeast(1f)
    fun change(block: () -> Unit) { block(); tick++ }
    val pickOther = rememberPicker(arrayOf("audio/*")) { u, n ->
        p.extraPath = u.path ?: u.toString(); otherName = n; tick++
    }
    val needsRange = p.kind in setOf("trim", "delete", "silence")
    val needsOther = p.kind in setOf("mix", "append")

    Page("أدوات تحرير الصوت", { vm.pop() }) {
        AudioInput(vm)
        InfoCard("كل أداة بتشتغل على نسخة من الملف، والملف الأصلي مش بيتغير.")
        ChoiceGroup("الأداة", toolDefs, toolDefs.first { it.kind == p.kind }, { "${it.name}، ${it.hint}" }) { d ->
            change { p.kind = d.kind }
        }

        if (needsRange) {
            SectionTitle("المكان")
            LabeledSlider("من (ثانية)", p.startMs / 1000f, 0f..durSec, 0.1f, { "%.1f ثانية".format(it) }) { v ->
                change { p.startMs = (v * 1000).toLong().coerceAtMost(p.endMs.coerceAtLeast(100)) }
            }
            LabeledSlider("إلى (ثانية)", p.endMs / 1000f, 0f..durSec, 0.1f, { "%.1f ثانية".format(it) }) { v ->
                change { p.endMs = (v * 1000).toLong().coerceAtLeast(p.startMs + 100) }
            }
            Text("المدة المختارة: ${spoken((p.endMs - p.startMs).coerceAtLeast(0))}", style = MaterialTheme.typography.titleMedium)
        }

        when (p.kind) {
            "fadein", "fadeout" -> LabeledSlider("مدة التدرج (مللي ثانية)", p.a, 100f..5000f, 100f, { "${it.toInt()} ملّي ثانية" }) { v -> change { p.a = v } }
            "normalize" -> LabeledSlider("المستوى المستهدف", p.a, -12f..0f, 1f, { "${it.toInt()} ديسيبل" }) { v -> change { p.a = v } }
            "amplify" -> LabeledSlider("مقدار التضخيم", p.a, -12f..24f, 1f, { "${it.toInt()} ديسيبل" }) { v -> change { p.a = v } }
            "compress" -> {
                LabeledSlider("العتبة", p.a, -60f..0f, 1f, { "${it.toInt()} ديسيبل" }) { v -> change { p.a = v } }
                LabeledSlider("نسبة الضغط", p.b, 1f..20f, 1f, { "${it.toInt()} : 1" }) { v -> change { p.b = v } }
                LabeledSlider("سرعة الضغط", p.c, 1f..100f, 1f, { "${it.toInt()} ملّي ثانية" }) { v -> change { p.c = v } }
                LabeledSlider("تعويض الصوت", p.eq[0], 0f..24f, 1f, { "${it.toInt()} ديسيبل" }) { v -> change { p.eq[0] = v } }
            }
            "eq" -> {
                val names = arrayOf("٣١ هرتز", "٦٢ هرتز", "١٢٥ هرتز", "٢٥٠ هرتز", "٥٠٠ هرتز", "١ كيلو", "٢ كيلو", "٤ كيلو", "٨ كيلو", "١٦ كيلو")
                for (i in 0 until 10) LabeledSlider(names[i], p.eq[i], -12f..12f, 1f, { "${it.toInt()} ديسيبل" }) { v -> change { p.eq[i] = v } }
            }
            "pitch" -> LabeledSlider("الطبقة", p.a, -12f..12f, 1f, { "${it.toInt()} نصف نوتة" }) { v -> change { p.a = v } }
            "speed" -> LabeledSlider("السرعة", p.a, 0.25f..4f, 0.05f, { "%.2f×".format(it) }) { v -> change { p.a = v } }
            "tempo" -> LabeledSlider("الإيقاع", p.a, 0.25f..4f, 0.05f, { "%.2f×".format(it) }) { v -> change { p.a = v } }
            "echo" -> {
                LabeledSlider("زمن الإيكو", p.a, 40f..1000f, 10f, { "${it.toInt()} ملّي ثانية" }) { v -> change { p.a = v } }
                LabeledSlider("التكرار", p.b, 0f..0.85f, 0.05f, ::pct) { v -> change { p.b = v } }
                LabeledSlider("شدة الإيكو", p.c, 0f..1f, 0.05f, ::pct) { v -> change { p.c = v } }
            }
            "reverb" -> {
                LabeledSlider("حجم المكان", p.a, 0f..1f, 0.05f, ::pct) { v -> change { p.a = v } }
                LabeledSlider("امتصاص الحدة", p.b, 0f..1f, 0.05f, ::pct) { v -> change { p.b = v } }
                LabeledSlider("شدة الريفيرب", p.c, 0f..1f, 0.05f, ::pct) { v -> change { p.c = v } }
            }
            "vocoder" -> {
                LabeledSlider("نوتة الفوكودر", p.a, -12f..12f, 1f, { "${it.toInt()}" }) { v -> change { p.a = v } }
                LabeledSlider("شدة الفوكودر", p.b, 0f..1f, 0.05f, ::pct) { v -> change { p.b = v } }
            }
            "dererverb" -> LabeledSlider("قوة الإزالة", p.a, 0f..1f, 0.05f, ::pct) { v -> change { p.a = v } }
            "denoise" -> LabeledSlider("قوة إزالة الضوضاء", p.a, 0f..1f, 0.05f, ::pct) { v -> change { p.a = v } }
            "clean" -> LabeledSlider("قوة التنقية", p.a, 0f..1f, 0.05f, ::pct) { v -> change { p.a = v } }
            "mix" -> {
                PickRow("الملف التاني", otherName, if (otherName == null) "اختيار ملف صوتي" else "تغيير الملف", pickOther)
                LabeledSlider("مستوى الملف الحالي", p.a, -24f..12f, 1f, { "${it.toInt()} ديسيبل" }) { v -> change { p.a = v } }
                LabeledSlider("مستوى الملف التاني", p.b, -24f..12f, 1f, { "${it.toInt()} ديسيبل" }) { v -> change { p.b = v } }
            }
            "append" -> PickRow("الملف اللي هيتلحق", otherName, if (otherName == null) "اختيار ملف صوتي" else "تغيير الملف", pickOther)
        }

        if (p.kind == "silence") {
            InfoCard("الصمت هيتحط عند بداية المكان المحدد، ومدة الصمت = الفرق بين البداية والنهاية.")
        }
        PrimaryButton("تنفيذ", enabled = vm.audio != null && (!needsOther || otherName != null)) {
            startJob(vm, ctx, Job.AudioTool(vm.audio!!.toString(), p.copy()), Screen.AudioTools)
        }
    }
}
