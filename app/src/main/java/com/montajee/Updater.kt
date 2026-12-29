package com.montajee

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

data class UpdateInfo(val version: String, val notes: String, val apkUrl: String, val size: Long)

object Updater {
    private const val API = "https://api.github.com/repos/aljarhiahmedofficial/montajee-app/releases/latest"
    private const val PREFS = "montajee"
    private const val KEY_SKIP = "skipped_update"
    private val main = Handler(Looper.getMainLooper())

    fun installedSizeMb(ctx: Context): Long = try {
        val dir = ctx.packageManager.getPackageInfo(ctx.packageName, 0).applicationInfo?.sourceDir
        if (dir.isNullOrBlank()) 0L else File(dir).length() / (1024 * 1024)
    } catch (_: Throwable) { 0L }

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
                    val assets = o.optJSONArray("assets")
                    var url = ""
                    var size = 0L
                    var buildUrl = ""
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val a = assets.getJSONObject(i)
                            when (a.optString("name")) {
                                "montajee.apk" -> {
                                    url = a.optString("browser_download_url")
                                    size = a.optLong("size")
                                }
                                "build.json" -> buildUrl = a.optString("browser_download_url")
                            }
                        }
                    }
                    // The build number decides, not the name: the app can stay "1.0" while the
                    // versionCode keeps climbing.
                    val remoteCode = if (buildUrl.startsWith("https://")) fetchVersionCode(buildUrl) else 0L
                    val newer = if (remoteCode > 0) remoteCode > installedCode(ctx)
                                else tag.isNotBlank() && isNewer(tag, installedVersion(ctx))
                    if (newer && url.isNotBlank() && url.startsWith("https://")) {
                        val shown = if (remoteCode > 0) "1.0" else tag.removePrefix("v").removePrefix("V")
                        info = UpdateInfo(shown, o.optString("body", ""), url, size)
                    }
                }
                c.disconnect()
            } catch (_: Throwable) {
            }
            main.post { onResult(info, force) }
        }.start()
    }

    /**
     * Downloads the APK, reporting (bytesRead, totalBytes) as it goes and then either the
     * finished file or an Arabic message saying why it failed.
     */
    fun download(
        ctx: Context,
        info: UpdateInfo,
        onProgress: (Long, Long) -> Unit,
        onDone: (File?, String?) -> Unit,
    ) {
        Thread {
            var out: File? = null
            var err: String? = null
            try {
                val dir = File(ctx.cacheDir, "updates")
                if (!dir.exists()) dir.mkdirs()
                dir.listFiles()?.forEach { runCatching { it.delete() } }
                val need = if (info.size > 0) info.size * 2 else 40L * 1048576L
                if (dir.usableSpace in 1 until need) {
                    err = "لا توجد مساحة كافية على الهاتف لتنزيل التحديث. افرغ بعض المساحة وحاول مرة أخرى."
                } else {
                    val f = File(dir, "montajee.apk")
                    var url = info.apkUrl
                    var conn: HttpURLConnection? = null
                    var hops = 0
                    var insecure = !url.startsWith("https://")
                    while (!insecure && hops < 6) {
                        val c = URL(url).openConnection() as HttpURLConnection
                        c.connectTimeout = 15000
                        c.readTimeout = 20000
                        c.instanceFollowRedirects = false
                        c.setRequestProperty("User-Agent", "montajee-android")
                        c.setRequestProperty("Accept", "application/octet-stream")
                        val code = c.responseCode
                        if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                            val loc = c.getHeaderField("Location")
                            c.disconnect()
                            if (loc.isNullOrBlank()) break
                            url = if (loc.startsWith("http")) loc else URL(URL(url), loc).toString()
                            if (!url.startsWith("https://")) insecure = true
                            hops++
                            continue
                        }
                        conn = c
                        break
                    }
                    val c = conn
                    if (insecure) {
                        err = "رابط التحديث ليس آمنًا (اتصال غير مشفّر)، لذلك أُلغي التنزيل."
                    } else if (c == null) {
                        err = "تعذر الوصول إلى ملف التحديث. تحقق من اتصالك بالإنترنت وحاول مرة أخرى."
                    } else if (c.responseCode != 200) {
                        c.disconnect()
                        err = "تعذر تنزيل التحديث من الخادم. حاول مرة أخرى بعد قليل."
                    } else {
                        val total = if (info.size > 0) info.size else c.contentLengthLong
                        main.post { onProgress(0L, if (total > 0) total else 0L) }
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
                                            val r = read
                                            main.post { onProgress(r, total) }
                                        }
                                    } else {
                                        val r = read
                                        main.post { onProgress(r, 0L) }
                                    }
                                }
                                o.flush()
                            }
                        }
                        c.disconnect()
                        val got = f.length()
                        if (got <= 0) {
                            err = "تعذر تنزيل التحديث. تحقق من اتصالك بالإنترنت وحاول مرة أخرى."
                        } else if (info.size > 0 && got != info.size) {
                            err = "لم يكتمل تنزيل التحديث. حاول مرة أخرى."
                        } else if (updateVersionCode(ctx, f) in 1..installedCode(ctx)) {
                            err = "الملف اللي نزل مش أحدث من النسخة المثبتة، فمش محتاج تحديث."
                        } else if (!isTrustedUpdate(ctx, f)) {
                            // The file must be signed by the same certificate as the installed app,
                            // otherwise a tampered download could be installed over the real app.
                            err = "توقيع ملف التحديث لا يطابق توقيع التطبيق المثبت، لذلك أُلغي التثبيت حماية لك. جرّب التنزيل مرة أخرى."
                        } else {
                            out = f
                        }
                        if (out == null) runCatching { f.delete() }
                    }
                }
            } catch (t: Throwable) {
                err = "تعذر تنزيل التحديث. تحقق من اتصالك بالإنترنت وحاول مرة أخرى."
            }
            val f = out
            val e = err
            main.post { onDone(f, e) }
        }.start()
    }

    private fun signerBytes(pi: android.content.pm.PackageInfo?): ByteArray? {
        if (pi == null) return null
        @Suppress("DEPRECATION")
        val legacy = pi.signatures
        val arr = if (Build.VERSION.SDK_INT >= 28) pi.signingInfo?.apkContentsSigners ?: legacy else legacy
        return arr?.firstOrNull()?.toByteArray()
    }

    /**
     * True when [apk] is the same app, signed by the same certificate as the installed copy, so a
     * tampered or foreign file can never be installed as an update.
     */
    fun installedCode(ctx: Context): Long = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    } catch (e: Exception) { 0L }

    /** The build number written inside a downloaded APK, or 0 when it cannot be read. */
    fun updateVersionCode(ctx: Context, apk: File): Long = try {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val a = pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: return 0L
        if (Build.VERSION.SDK_INT >= 28) a.longVersionCode else @Suppress("DEPRECATION") a.versionCode.toLong()
    } catch (e: Exception) { 0L }

    /** Reads the small build.json asset that carries the release's real versionCode. */
    private fun fetchVersionCode(url: String): Long = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "montajee-android")
        if (c.responseCode == 200) {
            val t = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            JSONObject(t).optLong("versionCode", 0L)
        } else {
            c.disconnect()
            0L
        }
    } catch (e: Throwable) { 0L }

    fun isTrustedUpdate(ctx: Context, apk: File): Boolean {
        return try {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archived = pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: return false
        if (archived.packageName != ctx.packageName) return false
        val mine = pm.getPackageInfo(ctx.packageName, flags)
        val theirs = signerBytes(archived) ?: return false
        val ours = signerBytes(mine) ?: return false
        MessageDigest.getInstance("SHA-256").digest(theirs)
            .contentEquals(MessageDigest.getInstance("SHA-256").digest(ours))
        } catch (e: Exception) {
            false
        }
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

private fun mb(v: Long): String = String.format(Locale.US, "%.1f", v / 1048576.0)

@Composable
fun UpdateOverlay(vm: AppVm, ctx: Context) {
    val info = vm.updateInfo ?: return
    if (vm.updateDownloading || vm.updateReady || vm.updateError.isNotBlank()) {
        UpdateScreen(vm, ctx, info)
        return
    }
    AlertDialog(
        onDismissRequest = { },
        title = { Text("تحديث جديد") },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                // من غير أي رقم إصدار: بس وصف التحديث والأحجام
                if (info.size > 0) {
                    Text("حجم التحديث: ${mb(info.size)} ميجا", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val installed = Updater.installedSizeMb(ctx)
                if (installed > 0) {
                    Text("حجم التطبيق المثبت: $installed ميجا", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
                if (info.notes.isNotBlank()) {
                    Text(info.notes, style = MaterialTheme.typography.bodyMedium)
                }
                if (vm.updateStatus.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(vm.updateStatus, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.startUpdate(ctx) }) { Text("تحديث الآن") }
        },
        dismissButton = {
            TextButton(onClick = { vm.laterUpdate(ctx) }) { Text("لاحقًا") }
        },
    )
}

@Composable
private fun UpdateScreen(vm: AppVm, ctx: Context, info: UpdateInfo) {
    val total = if (vm.updateTotal > 0) vm.updateTotal else info.size
    BackHandler(enabled = !vm.updateDownloading) { vm.closeUpdate() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                when {
                    vm.updateDownloading -> "جارٍ تنزيل التحديث"
                    vm.updateReady -> "تم تنزيل التحديث"
                    else -> "تعذر تنزيل التحديث"
                },
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
            )
            Text("الإصدار ${info.version}", style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (vm.updateDownloading) {
                Text("${vm.updateProgress}٪", style = MaterialTheme.typography.headlineLarge)
                LinearProgressIndicator(
                    progress = { vm.updateProgress / 100f },
                    modifier = Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)),
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
                if (total > 0) {
                    Text("${mb(vm.updateBytes)} من ${mb(total)} ميجا",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("${mb(vm.updateBytes)} ميجا", style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                InfoCard("اترك التطبيق مفتوحًا حتى ينتهي التنزيل.")
            }

            if (vm.updateReady) {
                InfoCard("اضغط «تثبيت الآن» ثم «تثبيت» في شاشة النظام. إن ظهرت رسالة السماح بالتثبيت من هذا المصدر، فعّلها ثم ارجع واضغط «تثبيت الآن» مرة أخرى.")
                PrimaryButton("تثبيت الآن") { vm.installUpdate(ctx) }
                SecondaryButton("إغلاق") { vm.closeUpdate() }
            }

            if (vm.updateError.isNotBlank()) {
                Text(vm.updateError, style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error)
                PrimaryButton("إعادة المحاولة") { vm.startUpdate(ctx) }
                SecondaryButton("إغلاق") { vm.closeUpdate() }
            }
        }
    }
}
