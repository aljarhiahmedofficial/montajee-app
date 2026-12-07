package com.montajee

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class UpdateInfo(val version: String, val notes: String, val apkUrl: String, val size: Long)

object Updater {
    private const val API = "https://api.github.com/repos/aljarhiahmedofficial/montajee-app/releases/latest"
    private const val PREFS = "montajee"
    private const val KEY_SKIP = "skipped_update"
    private val main = Handler(Looper.getMainLooper())

    fun installedVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"
    } catch (e: Exception) { "0" }

    private fun parts(v: String): List<Int> = v.trim()
        .removePrefix("v").removePrefix("V")
        .split('.', '-', '+')
        .mapNotNull { it.takeWhile { c -> c.isDigit() }.toIntOrNull() }

    fun isNewer(remote: String, local: String): Boolean {
        val a = parts(remote)
        val b = parts(local)
        if (a.isEmpty()) return false
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val x = if (i < a.size) a[i] else 0
            val y = if (i < b.size) b[i] else 0
            if (x != y) return x > y
        }
        return false
    }

    fun skipped(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SKIP, null)

    fun skip(ctx: Context, version: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SKIP, version).apply()
    }

    fun check(ctx: Context, force: Boolean, onResult: (UpdateInfo?, Boolean) -> Unit) {
        Thread {
            var info: UpdateInfo? = null
            try {
                val c = URL(API).openConnection() as HttpURLConnection
                c.connectTimeout = 8000
                c.readTimeout = 8000
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("User-Agent", "montajee-android")
                if (c.responseCode == 200) {
                    val body = c.inputStream.bufferedReader().use { it.readText() }
                    val o = JSONObject(body)
                    val tag = o.optString("tag_name", "")
                    if (tag.isNotBlank() && isNewer(tag, installedVersion(ctx))) {
                        val assets = o.optJSONArray("assets")
                        var url = ""
                        var size = 0L
                        if (assets != null) {
                            for (i in 0 until assets.length()) {
                                val a = assets.getJSONObject(i)
                                if (a.optString("name") == "montajee.apk") {
                                    url = a.optString("browser_download_url")
                                    size = a.optLong("size")
                                }
                            }
                        }
                        if (url.isNotBlank()) {
                            info = UpdateInfo(tag.removePrefix("v").removePrefix("V"), o.optString("body", ""), url, size)
                        }
                    }
                }
                c.disconnect()
            } catch (_: Throwable) {
            }
            main.post { onResult(info, force) }
        }.start()
    }

    fun download(ctx: Context, info: UpdateInfo, onProgress: (Int) -> Unit, onDone: (File?) -> Unit) {
        Thread {
            var out: File? = null
            try {
                val dir = File(ctx.cacheDir, "updates")
                dir.mkdirs()
                dir.listFiles()?.forEach { it.delete() }
                val f = File(dir, "montajee.apk")
                val c = URL(info.apkUrl).openConnection() as HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 30000
                c.instanceFollowRedirects = true
                c.setRequestProperty("User-Agent", "montajee-android")
                if (c.responseCode == 200) {
                    val total = if (info.size > 0) info.size else c.contentLengthLong
                    c.inputStream.use { input ->
                        f.outputStream().use { o ->
                            val buf = ByteArray(64 * 1024)
                            var read = 0L
                            var lastPct = -1
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n)
                                read += n
                                if (total > 0) {
                                    val pct = ((read * 100) / total).toInt().coerceIn(0, 100)
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        main.post { onProgress(pct) }
                                    }
                                }
                            }
                        }
                    }
                    out = f
                }
                c.disconnect()
            } catch (_: Throwable) {
                out = null
            }
            main.post { onDone(out) }
        }.start()
    }

    fun canInstall(ctx: Context): Boolean = try {
        ctx.packageManager.canRequestPackageInstalls()
    } catch (e: Exception) {
        true
    }

    fun openInstallSettings(ctx: Context) {
        try {
            val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (_: Exception) {
        }
    }

    fun install(ctx: Context, f: File) {
        try {
            val uri = FileProvider.getUriForFile(ctx, "com.montajee.fileprovider", f)
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(uri, "application/vnd.android.package-archive")
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (_: Exception) {
        }
    }
}

@Composable
fun UpdateOverlay(vm: AppVm, ctx: Context) {
    val info = vm.updateInfo ?: return
    AlertDialog(
        onDismissRequest = { },
        title = { Text("تحديث جديد متاح") },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                Text("الإصدار ${info.version}", style = MaterialTheme.typography.titleMedium)
                if (info.size > 0) {
                    val mb = String.format(Locale.US, "%.1f", info.size / 1048576.0)
                    Text("حجم التحديث: $mb ميجا", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
                if (vm.updateDownloading) {
                    Text(
                        "جارٍ تنزيل التحديث: ${vm.updateProgress}٪",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { vm.updateProgress / 100f },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                    )
                } else {
                    if (info.notes.isNotBlank()) {
                        Text(info.notes, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (vm.updateStatus.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(vm.updateStatus, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.startUpdate(ctx) }, enabled = !vm.updateDownloading) {
                Text("تحديث الآن")
            }
        },
        dismissButton = {
            TextButton(onClick = { vm.laterUpdate(ctx) }, enabled = !vm.updateDownloading) {
                Text("لاحقًا")
            }
        },
    )
}
