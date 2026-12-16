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

    /** The report lives in the app's own internal storage; it is never shown in the UI. */
    fun file(ctx: Context): File = File(ctx.filesDir, NAME)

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

    /** Keeps only the newest report out of the accumulated log. */
    private fun lastReport(raw: String): String {
        val marker = "===== تقرير خطأ جديد ====="
        val i = raw.lastIndexOf(marker)
        return if (i >= 0) raw.substring(i + marker.length).trim() else raw.trim()
    }

    /** Drops paths and addresses that could carry someone's personal details. */
    private fun scrub(text: String): String {
        var out = text
        out = out.replace(Regex("(?:/storage|/sdcard|/data|/mnt|/home|/Users)[^\\s\"'<>)]*"), "<مسار>")
        out = out.replace(Regex("content://[^\\s\"'<>)]*"), "<ملف>")
        out = out.replace(Regex("file://[^\\s\"'<>)]*"), "<ملف>")
        out = out.replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), "<بريد>")
        return out
    }

    /** The newest report only, complete, as text ready to be sent in a chat. */
    fun reportText(ctx: Context): String {
        val f = file(ctx)
        val raw = try { if (f.exists()) f.readText() else "" } catch (e: Exception) { "" }
        if (raw.isBlank()) return ""
        val head = "تقرير خطأ من منتاجي ${Updater.installedVersion(ctx)} — ${Build.MANUFACTURER} ${Build.MODEL} — أندرويد ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n"
        val text = head + scrub(lastReport(raw))
        val limit = 60000
        return if (text.length <= limit) text
               else text.take(limit) + "\n… التقرير أطول من حد الرسالة، وباقيه محفوظ في ملف التقرير على الجهاز."
    }

    /**
     * Sends the newest report to the developer on WhatsApp with the text already written in the
     * message box; the user presses send. Nothing diagnostic ever goes into a URL, so the report
     * cannot leave the app before the user acts. Falls back to WhatsApp without text, then to the
     * normal share sheet with the file.
     */
    fun share(ctx: Context) {
        val msg = reportText(ctx)
        if (msg.isBlank()) return
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                setPackage("com.whatsapp")
                putExtra(Intent.EXTRA_TEXT, msg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            // Straight into WhatsApp; if it is not installed this throws and the next route runs.
            ctx.startActivity(send)
            return
        } catch (_: Exception) { }
        try {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/201007923815")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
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
}
