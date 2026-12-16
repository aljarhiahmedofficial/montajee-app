package com.montajee

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashReporter {
    private const val NAME = "montajee-crash.txt"
    private const val MAX_BYTES = 256 * 1024
    @Volatile var lastScreen: String = "غير معروف"

    fun init(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            // Written here, in the dying thread, straight to the file and flushed to disk, so the
            // report survives the process going away a moment later.
            try { write(app, "انهيار غير متوقع", t?.name ?: "غير معروف", e) } catch (_: Throwable) { }
            previous?.uncaughtException(t, e)
        }
    }

    fun file(ctx: Context): File {
        val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        return File(dir, NAME)
    }

    fun hasReport(ctx: Context): Boolean = try { file(ctx).exists() && file(ctx).length() > 0 } catch (e: Exception) { false }

    fun clear(ctx: Context) { try { file(ctx).delete() } catch (_: Exception) { } }

    /** Never blocks the caller: the write happens on its own thread. */
    fun log(ctx: Context, where: String, t: Throwable) {
        val app = ctx.applicationContext
        val thread = Thread.currentThread().name
        try {
            Thread { try { write(app, where, thread, t) } catch (_: Throwable) { } }.start()
        } catch (_: Throwable) { }
    }

    private fun write(ctx: Context, where: String, thread: String, t: Throwable) {
        val f = file(ctx)
        if (f.exists() && f.length() > MAX_BYTES) { try { f.delete() } catch (_: Exception) { } }
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val version = try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            "${pi.versionName} (${if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()})"
        } catch (e: Exception) { "?" }
        val sb = StringBuilder()
        sb.append("\n===== تقرير خطأ جديد =====\n")
        sb.append("الوقت: $stamp\n")
        sb.append("الموضع: $where\n")
        sb.append("الشاشة الأخيرة: $lastScreen\n")
        sb.append("إصدار التطبيق: $version\n")
        sb.append("الجهاز: ${Build.MANUFACTURER} ${Build.MODEL}\n")
        sb.append("أندرويد: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
        sb.append("الخيط: $thread\n")
        sb.append("نوع الخطأ: ${t.javaClass.name}\n")
        sb.append("الرسالة: ${t.message ?: "-"}\n")
        sb.append("السبب: ${t.cause?.let { it.javaClass.name + ": " + (it.message ?: "-") } ?: "-"}\n")
        val sw = StringWriter()
        try { t.printStackTrace(PrintWriter(sw)) } catch (_: Throwable) { }
        sb.append("التفاصيل الكاملة:\n")
        sb.append(sw.toString())
        sb.append("\n")
        val bytes = sb.toString().toByteArray()
        FileOutputStream(f, true).use { out ->
            out.write(bytes)
            out.flush()
            try { out.fd.sync() } catch (_: Throwable) { }
        }
    }

    /** The newest report as text, ready to be typed into a chat. */
    fun reportText(ctx: Context, maxChars: Int = 3000): String {
        val f = file(ctx)
        val raw = try { if (f.exists()) f.readText() else "" } catch (e: Exception) { "" }
        val head = "تقرير خطأ من منتاجي ${Updater.installedVersion(ctx)} — ${Build.MANUFACTURER} ${Build.MODEL} — أندرويد ${Build.VERSION.RELEASE}\n"
        val text = head + raw.trim()
        return if (text.length > maxChars) text.take(maxChars) + "\n… (باقي التقرير في الملف)" else text
    }

    /**
     * Opens WhatsApp on the developer's number with the whole report already typed in the message
     * box; the user presses send. Falls back to WhatsApp itself, then to the normal share sheet.
     */
    fun share(ctx: Context) {
        val msg = reportText(ctx)
        try {
            val url = "https://wa.me/201007923815?text=" + URLEncoder.encode(msg, "UTF-8")
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: Exception) { }
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                setPackage("com.whatsapp")
                putExtra(Intent.EXTRA_TEXT, msg)
            }
            ctx.startActivity(Intent.createChooser(send, "إرسال تقرير الخطأ").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: Exception) { }
        try {
            val f = file(ctx)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                if (f.exists()) {
                    val uri = FileProvider.getUriForFile(ctx, "com.montajee.fileprovider", f)
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                putExtra(Intent.EXTRA_SUBJECT, "تقرير خطأ من منتاجي")
                putExtra(Intent.EXTRA_TEXT, msg)
            }
            ctx.startActivity(Intent.createChooser(send, "إرسال تقرير الخطأ").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { }
    }

    /** The newest report, cut to its most useful part: what failed and where. */
    fun summary(ctx: Context): String {
        val f = file(ctx)
        if (!f.exists()) return ""
        return try {
            val lines = f.readLines()
            val start = lines.indexOfLast { it.startsWith("=====") }.coerceAtLeast(0)
            lines.drop(start).take(16).joinToString("\n")
        } catch (e: Exception) { "" }
    }
}
