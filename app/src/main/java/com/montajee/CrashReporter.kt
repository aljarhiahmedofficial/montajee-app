package com.montajee

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashReporter {
    private const val NAME = "montajee-crash.txt"
    @Volatile var lastScreen: String = "غير معروف"

    fun init(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { write(app, "انهيار غير متوقع", t.name, e) } catch (_: Throwable) { }
            previous?.uncaughtException(t, e)
        }
    }

    fun file(ctx: Context): File {
        val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        return File(dir, NAME)
    }

    fun hasReport(ctx: Context): Boolean = try { file(ctx).exists() && file(ctx).length() > 0 } catch (e: Exception) { false }

    fun clear(ctx: Context) { try { file(ctx).delete() } catch (_: Exception) { } }

    fun log(ctx: Context, where: String, t: Throwable) {
        try { write(ctx.applicationContext, where, Thread.currentThread().name, t) } catch (_: Throwable) { }
    }

    private fun write(ctx: Context, where: String, thread: String, t: Throwable) {
        val f = file(ctx)
        val sb = StringBuilder()
        if (f.exists()) { try { sb.append(f.readText()) } catch (_: Exception) { } }
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val version = try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            "${pi.versionName} (${if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()})"
        } catch (e: Exception) { "?" }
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
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        sb.append(sw.toString())
        sb.append("\n")
        f.writeText(sb.toString())
    }

    fun share(ctx: Context) {
        val f = file(ctx)
        if (!f.exists()) return
        try {
            val uri = FileProvider.getUriForFile(ctx, "com.montajee.fileprovider", f)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "تقرير خطأ من منتاجي")
                putExtra(Intent.EXTRA_TEXT, "تقرير خطأ من تطبيق منتاجي (${Build.MANUFACTURER} ${Build.MODEL}).")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(send, "إرسال تقرير الخطأ"))
        } catch (_: Exception) { }
    }

    fun summary(ctx: Context): String {
        val f = file(ctx)
        if (!f.exists()) return ""
        return try { f.readLines().take(8).joinToString("\n") } catch (e: Exception) { "" }
    }
}
