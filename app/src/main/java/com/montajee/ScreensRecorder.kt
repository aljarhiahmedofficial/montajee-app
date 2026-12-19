package com.montajee

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.io.File

/**
 * شاشة التسجيل نفسها: زر التسجيل/الإيقاف أول عنصر فوق، وتحته المؤقت، وبعده إعدادات التسجيل،
 * وفي الآخر الحفظ والإلغاء. أول ما الشاشة تفتح التركيز بيروح على زر التسجيل عشان Jieshuo يبدأ منه.
 */
@Composable
fun RecorderActiveScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val st by Bus.studio.collectAsState()
    val fx = vm.studioFx
    var dryPath by remember { mutableStateOf<String?>(null) }
    var dryDur by remember { mutableLongStateOf(0L) }
    var name by remember { mutableStateOf("تسجيل صوتي") }
    val recFocus = remember { FocusRequester() }
    val setup = RecPrefs.load(ctx)

    LaunchedEffect(Unit) {
        try { recFocus.requestFocus() } catch (_: Throwable) { }
    }
    LaunchedEffect(st) {
        val d = st
        if (d is StudioUi.Done) {
            dryPath = d.dryPath
            dryDur = d.durationMs
            Bus.studio.value = StudioUi.Idle
        }
    }
    val rec = st as? StudioUi.Recording
    val failed = st as? StudioUi.Failed

    Page("التسجيل", { if (rec == null) vm.pop() }) {
        // 1) زر التسجيل أو الإيقاف: أول عنصر في الشاشة ومكانه ثابت
        if (rec != null) {
            BigRecButton(
                text = if (rec.paused) "استئناف التسجيل" else "إيقاف التسجيل",
                desc = if (rec.paused) "زر استئناف التسجيل. المدة الحالية ${fmtTime(rec.elapsedMs)}"
                       else "زر إيقاف التسجيل. المدة الحالية ${fmtTime(rec.elapsedMs)}",
                focus = recFocus,
            ) {
                if (rec.paused) StudioRecorder.resume(ctx) else StudioRecorder.stop(ctx)
            }
        } else {
            BigRecButton(
                text = "ابدأ التسجيل",
                desc = "زر التسجيل. يبدأ التسجيل بالإعدادات المختارة",
                focus = recFocus,
            ) { vm.pop() }
        }

        // 2) المؤقت
        Text(
            if (rec != null) "المدة: ${fmtTime(rec.elapsedMs)}" else if (dryPath != null) "اتوقف التسجيل، المدة ${spoken(dryDur)}" else "جاهز للتسجيل",
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (rec != null) {
            Text(
                if (rec.paused) "التسجيل متوقف مؤقتًا" else "جارٍ التسجيل بالمؤثرات",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (failed != null) {
            Text(failed.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
        }

        // 3) إعدادات التسجيل (ثابتة أثناء التسجيل)
        SectionTitle("إعدادات التسجيل")
        InfoCard("الإعدادات: ${setup.spoken()}. بتتظبط من شاشة الاستوديو قبل التسجيل.")
        if (rec != null) InfoCard("المؤثرات الحالية: ${fx.summary()}")

        // 4) الحفظ أو الإلغاء في الآخر
        if (rec == null) {
            if (dryPath != null) {
                SectionTitle("اتوقف التسجيل")
                InfoCard("المدة ${spoken(dryDur)}. تحب تحفظ التسجيل ولا تلغيه؟")
                PrimaryButton("حفظ التسجيل") {
                    val p = if (setup.format == "m4a") ConvertParams("m4a", setup.bitrateKbps, setup.rate, setup.channels == 1) else null
                    vm.comparePath = dryPath
                    startJob(vm, ctx, Job.StudioSave(dryPath!!, fx.copy(), name.ifBlank { "تسجيل صوتي" }, false, p), Screen.Recorder)
                }
                SecondaryButton("معاينة قبل الحفظ") {
                    vm.comparePath = dryPath
                    startJob(vm, ctx, Job.StudioRender(dryPath!!, fx.copy()), Screen.Recorder)
                }
                SecondaryButton("إلغاء التسجيل") {
                    try { File(dryPath!!).delete() } catch (_: Throwable) { }
                    dryPath = null; dryDur = 0L
                    Bus.studio.value = StudioUi.Idle
                }
            } else {
                SecondaryButton("رجوع للاستوديو") { vm.pop() }
            }
        } else {
            SecondaryButton("إلغاء وإعادة من الأول") { StudioRecorder.cancel(ctx) }
        }
    }
}

@Composable
private fun BigRecButton(text: String, desc: String, focus: FocusRequester, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth()
            .heightIn(min = 104.dp)
            .focusRequester(focus)
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.primary)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = desc }
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onPrimary, textAlign = TextAlign.Center,
        )
    }
}
