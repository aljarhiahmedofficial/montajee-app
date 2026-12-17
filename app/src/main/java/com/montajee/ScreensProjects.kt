package com.montajee

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private fun openFile(ctx: Context, e: ProjectEntry) {
    val mime = if (e.kind == "video") "video/*" else "audio/*"
    try {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(e.uri), mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(i)
    } catch (ex: Exception) {
        try {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(e.uri), "*/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (_: Exception) {}
    }
}

private fun adopt(vm: AppVm, e: ProjectEntry) {
    val u = Uri.parse(e.uri)
    if (e.kind == "video") { vm.video = u; vm.videoName = e.displayPath.substringAfterLast('/') }
    else { vm.audio = u; vm.audioName = e.displayPath.substringAfterLast('/') }
}

@Composable
fun ProjectsScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf<List<ProjectEntry>>(emptyList()) }
    // The list is read from disk off the UI thread, so opening the screen never stalls it.
    LaunchedEffect(Unit) { items = withContext(Dispatchers.IO) { Projects.list(ctx) } }
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<ProjectEntry?>(null) }
    Page("المشاريع", { vm.pop() }) {
        if (items.isEmpty()) InfoCard("لا توجد مشاريع بعد. كل ملف تحفظه من التطبيق سيظهر هنا.")
        items.forEach { e ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    e.poster?.let { p ->
                        val bmp = remember(p) { BitmapFactory.decodeFile(p)?.asImageBitmap() }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = "صورة من المشروع",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(12.dp)),
                            )
                        }
                    }
                    Text(if (e.kind == "video") "فيديو" else "صوت", style = MaterialTheme.typography.titleLarge)
                    Text(e.tool, style = MaterialTheme.typography.titleMedium)
                    if (e.settings.isNotEmpty()) Text(e.settings, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(Projects.dateText(e.date), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { contentDescription = "التاريخ ${Projects.dateText(e.date)}" })
                    PrimaryButton("فتح") { openFile(ctx, e) }
                    SecondaryButton("متابعة بأداة أخرى") {
                        adopt(vm, e)
                        vm.goTo(Screen.Home, if (e.kind == "video") Screen.VideoSection else Screen.AudioSection)
                    }
                    if (e.kind == "video") {
                        SecondaryButton("إعادة التصدير") {
                            adopt(vm, e)
                            vm.goTo(Screen.Home, Screen.VideoSection, Screen.ExportSetup)
                        }
                    }
                    SecondaryButton("حذف") { confirm = e }
                }
            }
        }
    }
    confirm?.let { e ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("حذف المشروع؟") },
            text = { Text("سيُحذف السجل، ويمكن حذف الملف نفسه من الجهاز. لا يمكن التراجع.") },
            confirmButton = {
                TextButton(onClick = {
                    Projects.remove(ctx, e, true)
                    scope.launch { items = withContext(Dispatchers.IO) { Projects.list(ctx) } }
                    confirm = null
                }) { Text("حذف السجل والملف") }
            },
            dismissButton = {
                Column {
                    TextButton(onClick = {
                        Projects.remove(ctx, e, false)
                        scope.launch { items = withContext(Dispatchers.IO) { Projects.list(ctx) } }
                        confirm = null
                    }) { Text("حذف السجل فقط") }
                    TextButton(onClick = { confirm = null }) { Text("إلغاء") }
                }
            },
        )
    }
}
