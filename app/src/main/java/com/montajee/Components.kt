package com.montajee

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.background

private val nameCache = java.util.concurrent.ConcurrentHashMap<String, String>()

fun displayName(ctx: Context, uri: Uri): String {
    if (uri.scheme == "file") return uri.lastPathSegment ?: "ملف"
    // كاش بسيط: استعلام المزوّد بيتعمل مرة واحدة لكل ملف بدل كل إعادة رسم.
    nameCache[uri.toString()]?.let { return it }
    val n = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "ملف"
    } catch (e: Exception) { "ملف" }
    nameCache[uri.toString()] = n
    return n
}

fun fmtTime(ms: Long): String {
    val t = ms.coerceAtLeast(0)
    val m = t / 60000; val s = (t / 1000) % 60; val d = (t % 1000) / 100
    return String.format(Locale.US, "%02d:%02d.%d", m, s, d)
}

fun spoken(ms: Long): String {
    val t = ms.coerceAtLeast(0)
    val m = t / 60000; val s = (t / 1000) % 60; val d = (t % 1000) / 100
    val parts = ArrayList<String>()
    if (m > 0) parts.add("$m دقيقة")
    parts.add(if (d > 0) "$s.$d ثانية" else "$s ثانية")
    return parts.joinToString(" و")
}

@Composable
fun rememberMultiPicker(mimes: Array<String>, onPicked: (List<Uri>) -> Unit): () -> Unit {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val l = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        try {
            uris.forEach { try { ctx.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {} }
            if (uris.isNotEmpty()) onPicked(uris)
        } catch (t: Throwable) {
            CrashReporter.log(ctx, "pickerMulti", t)
        }
    }
    return { l.launch(mimes) }
}

/** Saved files the app itself produced, of the kind this picker accepts. */
private fun libraryFor(ctx: Context, mimes: Array<String>): List<ProjectEntry> {
    val want = when {
        mimes.any { it.startsWith("video") } -> "video"
        mimes.any { it.startsWith("audio") } -> "audio"
        else -> return emptyList()
    }
    return try { Projects.list(ctx).filter { it.kind == want && it.uri.isNotEmpty() } } catch (e: Exception) { emptyList() }
}

/**
 * Asks where the file should come from (the app's own saved files or the phone's file manager),
 * then opens the right picker filtered to the types this feature accepts. Every step is guarded so
 * a refused or unreadable file can never take the whole app down.
 */
@Composable
fun rememberPicker(mimes: Array<String>, onPicked: (Uri, String) -> Unit): () -> Unit {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var askSource by remember { mutableStateOf(false) }
    var showLibrary by remember { mutableStateOf(false) }
    var library by remember { mutableStateOf<List<ProjectEntry>>(emptyList()) }

    fun deliver(uri: Uri) {
        try {
            onPicked(uri, displayName(ctx, uri))
        } catch (t: Throwable) {
            CrashReporter.log(ctx, "pickerDeliver", t)
        }
    }

    val l = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        try {
            val uri = res.data?.data
            if (res.resultCode == android.app.Activity.RESULT_OK && uri != null) {
                try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                deliver(uri)
            }
        } catch (t: Throwable) {
            CrashReporter.log(ctx, "pickerResult", t)
        }
    }

    fun openSystem() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimes.first()
            putExtra(Intent.EXTRA_MIME_TYPES, mimes)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            l.launch(i)
        } catch (e: Exception) {
            try {
                l.launch(
                    Intent(Intent.ACTION_GET_CONTENT).apply {
                        type = mimes.first()
                        addCategory(Intent.CATEGORY_OPENABLE)
                        putExtra(Intent.EXTRA_MIME_TYPES, mimes)
                    }
                )
            } catch (_: Exception) {}
        }
    }

    if (askSource) {
        AlertDialog(
            onDismissRequest = { askSource = false },
            title = { Text("تختار الملف من فين؟") },
            text = { Text("تقدر تختار من ملفات منتاجي اللي حفظتها، أو من مدير ملفات الموبايل.") },
            confirmButton = {
                TextButton(onClick = { askSource = false; showLibrary = true }) { Text("ملفات منتاجي المحفوظة") }
            },
            dismissButton = {
                TextButton(onClick = { askSource = false; openSystem() }) { Text("مدير ملفات الموبايل") }
            },
        )
    }
    if (showLibrary) {
        AlertDialog(
            onDismissRequest = { showLibrary = false },
            title = { Text("ملفات منتاجي") },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    if (library.isEmpty()) {
                        Text("مفيش ملفات محفوظة من منتاجي من النوع ده.", style = MaterialTheme.typography.bodyMedium)
                    }
                    library.forEach { e ->
                        TextButton(onClick = { showLibrary = false; deliver(Uri.parse(e.uri)) }) {
                            Text(e.displayPath.substringAfterLast('/'), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showLibrary = false }) { Text("إغلاق") } },
        )
    }
    return {
        val saved = libraryFor(ctx, mimes)
        if (saved.isEmpty()) {
            openSystem()
        } else {
            library = saved
            askSource = true
        }
    }
}

@Composable
fun Page(title: String, onBack: (() -> Unit)?, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        if (title.isNotEmpty() || onBack != null) {
            Row(
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("رجوع", style = MaterialTheme.typography.labelLarge) }
                }
                if (title.isNotEmpty()) {
                    Text(
                        title, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) { content(); Spacer(Modifier.height(28.dp)) }
    }
}

@Composable
fun PrimaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = MaterialTheme.shapes.medium,
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            disabledContentColor = MaterialTheme.colorScheme.outline,
        ),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun SecondaryButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick, enabled = enabled,
        modifier = modifier.heightIn(min = 52.dp),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.5.dp, if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.75f) else MaterialTheme.colorScheme.outlineVariant),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() }.padding(top = 6.dp))
}

@Composable
fun InfoCard(text: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = MaterialTheme.shapes.small,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) { Text(text, Modifier.padding(horizontal = 16.dp, vertical = 14.dp), style = MaterialTheme.typography.bodyMedium) }
}

@Composable
fun PickRow(label: String, value: String?, buttonText: String, onPick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.medium,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(value ?: "لم يتم الاختيار بعد", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SecondaryButton(buttonText, onClick = onPick)
        }
    }
}

/** Slider with +/- buttons (easier for screen readers) and a spoken value. */
@Composable
fun LabeledSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float,
    format: (Float) -> String, onChange: (Float) -> Unit,
) {
    val steps = (((range.endInclusive - range.start) / step).roundToInt() - 1).coerceAtLeast(0)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("$label: ${format(value)}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics { })
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = { onChange((value - step).coerceIn(range.start, range.endInclusive)) },
                modifier = Modifier.heightIn(min = 56.dp).widthIn(min = 56.dp)
                    .semantics { contentDescription = "إنقاص $label، القيمة الحالية ${format(value)}" },
            ) { Text("−", style = MaterialTheme.typography.headlineSmall) }
            Slider(
                value = value.coerceIn(range.start, range.endInclusive), onValueChange = { onChange(it) },
                valueRange = range, steps = steps,
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp).semantics {
                    contentDescription = "$label، ${format(value)}"
                    stateDescription = format(value)
                    progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(range.start, range.endInclusive), range, steps)
                    setProgress { v -> onChange(v.coerceIn(range.start, range.endInclusive)); true }
                },
            )
            OutlinedButton(
                onClick = { onChange((value + step).coerceIn(range.start, range.endInclusive)) },
                modifier = Modifier.heightIn(min = 56.dp).widthIn(min = 56.dp)
                    .semantics { contentDescription = "زيادة $label، القيمة الحالية ${format(value)}" },
            ) { Text("+", style = MaterialTheme.typography.headlineSmall) }
        }
    }
}

@Composable
fun <T> ChoiceGroup(
    title: String, options: List<T>, selected: T, label: (T) -> String,
    enabledOf: (T) -> Boolean = { true }, onSelect: (T) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() }.padding(bottom = 4.dp))
        options.forEach { o ->
            val en = enabledOf(o)
            val isSel = o == selected
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    .selectable(selected = isSel, enabled = en, role = Role.RadioButton, onClick = { onSelect(o) })
                    .padding(vertical = 4.dp)
                    .semantics { stateDescription = if (isSel) "محدد" else "غير محدد" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = isSel, onClick = null, enabled = en)
                Text(
                    label(o), Modifier.padding(horizontal = 10.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (en) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    // mergeDescendants: قارئ الشاشة يرى الصف كعنصر واحد قابل للتشغيل، مش مفتاح بدون أكشن.
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .semantics(mergeDescendants = true) {
                stateDescription = if (checked) "مفعّل" else "متوقف"
                onClick(label = if (checked) "إيقاف $label" else "تشغيل $label") { onChange(!checked); true }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
