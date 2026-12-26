package com.montajee

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.io.File

/** إعدادات تسجيل الشاشة، بتتحفظ كافتراضي. */
data class ScreenRecOptions(
    val width: Int = 1080,
    val height: Int = 1920,
    val original: Boolean = false,
    val fps: Int = 30,
    val bitrateMbps: Int = 8,
    val audio: String = "mic",      // mic أو none
    val countdown: Int = 3,
    val showTouches: Boolean = true,
    val orientation: String = "auto",
) {
    fun spoken(): String {
        val res = if (original) "دقة الشاشة الأصلية" else "$width في $height"
        val a = if (audio == "mic") "بصوت المايك" else "من غير صوت"
        return "$res، $fps إطار في الثانية، ${bitrateMbps} ميجابت، $a، عد تنازلي $countdown ثانية"
    }
}

object ScreenRecPrefs {
    private const val PREFS = "montajee"
    fun load(ctx: Context): ScreenRecOptions = try {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        ScreenRecOptions(
            width = p.getInt("sr_w", 1080), height = p.getInt("sr_h", 1920),
            original = p.getBoolean("sr_orig", false),
            fps = p.getInt("sr_fps", 30), bitrateMbps = p.getInt("sr_mbps", 8),
            audio = p.getString("sr_audio", "mic") ?: "mic",
            countdown = p.getInt("sr_count", 3),
            showTouches = p.getBoolean("sr_touch", true),
            orientation = p.getString("sr_orient", "auto") ?: "auto",
        )
    } catch (_: Throwable) { ScreenRecOptions() }

    fun save(ctx: Context, o: ScreenRecOptions) {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt("sr_w", o.width).putInt("sr_h", o.height)
                .putBoolean("sr_orig", o.original)
                .putInt("sr_fps", o.fps).putInt("sr_mbps", o.bitrateMbps)
                .putString("sr_audio", o.audio)
                .putInt("sr_count", o.countdown)
                .putBoolean("sr_touch", o.showTouches)
                .putString("sr_orient", o.orientation).apply()
        } catch (_: Throwable) { }
    }
}

/**
 * تسجيل الشاشة: خدمة أمامية بنوع mediaProjection، بتسجل الفيديو بالصوت المطلوب
 * وتحفظه في Movies/Montajee. التسجيل شغال على خدمة منفصلة عشان يكمل لو المستخدم
 * قفل الشاشة أو خرج من التطبيق.
 */
class ScreenRecordService : Service() {

    companion object {
        const val ACTION_START = "sr_start"
        const val ACTION_STOP = "sr_stop"
        const val ACTION_PAUSE = "sr_pause"
        const val ACTION_RESUME = "sr_resume"
        private const val CHANNEL = "montajee_screen"
        private const val NOTIF_ID = 4402

        @Volatile var active = false
        @Volatile var paused = false
        @Volatile var startedAt = 0L
        @Volatile var pausedTotalMs = 0L
        private var pausedAt = 0L
        @Volatile var lastFile: String = ""

        fun elapsedMs(): Long {
            if (startedAt == 0L) return 0L
            val now = if (paused && pausedAt > 0) pausedAt else System.currentTimeMillis()
            return (now - startedAt - pausedTotalMs).coerceAtLeast(0)
        }
    }

    private var recorder: MediaRecorder? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private val main = Handler(Looper.getMainLooper())
    private var ticker: Runnable? = null
    private var tts: android.speech.tts.TextToSpeech? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> begin(intent)
            ACTION_STOP -> { stopRecording(); stopSelf() }
            ACTION_PAUSE -> pauseRecording()
            ACTION_RESUME -> resumeRecording()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "تسجيل الشاشة", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
    }

    private fun notif(text: String): Notification {
        ensureChannel()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ScreenRecordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pause = PendingIntent.getService(
            this, 2, Intent(this, ScreenRecordService::class.java)
                .setAction(if (paused) ACTION_RESUME else ACTION_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("تسجيل الشاشة")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, if (paused) "استكمال" else "إيقاف مؤقت", pause)
            .addAction(0, "إيقاف", stop)
            .build()
    }

    private fun begin(intent: Intent) {
        if (active) return
        val code = intent.getIntExtra("code", 0)
        val data = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra("data", Intent::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra("data")
        if (data == null) { stopSelf(); return }
        val o = ScreenRecOptions(
            width = intent.getIntExtra("w", 1080), height = intent.getIntExtra("h", 1920),
            original = intent.getBooleanExtra("orig", false),
            fps = intent.getIntExtra("fps", 30), bitrateMbps = intent.getIntExtra("mbps", 8),
            audio = intent.getStringExtra("audio") ?: "mic",
        )
        ensureChannel()
        val n = notif("جارٍ التحضير")
        if (Build.VERSION.SDK_INT >= 29) {
            ServiceCompat.startForeground(this, NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, n)
        }
        try {
            val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES), "Montajee")
            dir.mkdirs()
            val name = "Screen_" + android.text.format.DateFormat.format("yyyyMMdd_HHmmss", System.currentTimeMillis()) + ".mp4"
            val f = File(dir, name)
            lastFile = f.absolutePath
            val w = if (o.width % 2 == 0) o.width else o.width - 1
            val h = if (o.height % 2 == 0) o.height else o.height - 1
            val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            if (o.audio == "mic") rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setOutputFile(f.absolutePath)
            rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (o.audio == "mic") {
                rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                rec.setAudioSamplingRate(44100)
                rec.setAudioEncodingBitRate(128000)
                rec.setAudioChannels(1)
            }
            rec.setVideoSize(w, h)
            rec.setVideoFrameRate(o.fps)
            rec.setVideoEncodingBitRate(o.bitrateMbps * 1_000_000)
            rec.prepare()
            val mgr = getSystemService(MediaProjectionManager::class.java)
            val proj = mgr.getMediaProjection(code, data)
                ?: throw IllegalStateException("إذن تسجيل الشاشة مش صالح")
            val d = proj.createVirtualDisplay(
                "montajee-screen", w, h, resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                rec.surface, null, main
            )
            rec.start()
            say("بدأ تسجيل الشاشة")
            recorder = rec
            projection = proj
            display = d
            active = true
            paused = false
            startedAt = System.currentTimeMillis()
            pausedTotalMs = 0L
            startTicker()
        } catch (t: Throwable) {
            CrashReporter.log(this, "screenRecord:start", t)
            cleanup()
            stopSelf()
        }
    }

    private fun startTicker() {
        stopTicker()
        val r = object : Runnable {
            override fun run() {
                if (!active) return
                val s = elapsedMs() / 1000
                val nm = getSystemService(NotificationManager::class.java)
                nm.notify(NOTIF_ID, notif("المدة ${s / 60}:${"%02d".format(s % 60)}" + if (paused) " (متوقف مؤقتًا)" else ""))
                main.postDelayed(this, 1000)
            }
        }
        ticker = r
        main.postDelayed(r, 1000)
    }

    private fun stopTicker() {
        ticker?.let { main.removeCallbacks(it) }
        ticker = null
    }

    private fun pauseRecording() {
        if (!active || paused) return
        try { recorder?.pause() } catch (_: Throwable) { }
        paused = true
        pausedAt = System.currentTimeMillis()
    }

    private fun resumeRecording() {
        if (!active || !paused) return
        try { recorder?.resume() } catch (_: Throwable) { }
        if (pausedAt > 0) pausedTotalMs += System.currentTimeMillis() - pausedAt
        pausedAt = 0L
        paused = false
    }

    private fun stopRecording() {
        if (!active) return
        val secs = elapsedMs() / 1000
        say("اتوقف التسجيل، الملف اتحفظ في مجلد الأفلام، جوه مجلد منتاجي")
        active = false
        try { recorder?.stop() } catch (_: Throwable) { }
        cleanup()
        stopTicker()
        // إشعار أخير بيقول إن الملف اتحفظ وفين
        val nm = getSystemService(NotificationManager::class.java)
        val done = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("تم حفظ تسجيل الشاشة")
            .setContentText("${lastFile.substringAfterLast('/')} · ${secs} ثانية · مجلد الأفلام/منتاجي")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID + 1, done)
        try {
            android.media.MediaScannerConnection.scanFile(this, arrayOf(lastFile), arrayOf("video/mp4"), null)
        } catch (_: Throwable) { }
    }

    private fun say(text: String) {
        try {
            if (tts == null) {
                tts = android.speech.tts.TextToSpeech(applicationContext) { st ->
                    if (st == android.speech.tts.TextToSpeech.SUCCESS) {
                        try {
                            val r = tts?.setLanguage(java.util.Locale("ar", "EG"))
                            if (r == android.speech.tts.TextToSpeech.LANG_MISSING_DATA ||
                                r == android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED) tts?.setLanguage(java.util.Locale("ar"))
                        } catch (_: Throwable) { }
                    }
                }
            }
            tts?.speak(text, android.speech.tts.TextToSpeech.QUEUE_ADD, null, "sr" + System.nanoTime())
        } catch (_: Throwable) { }
    }

    private fun cleanup() {
        try { display?.release() } catch (_: Throwable) { }
        try { projection?.stop() } catch (_: Throwable) { }
        try { recorder?.reset() } catch (_: Throwable) { }
        try { recorder?.release() } catch (_: Throwable) { }
        display = null; projection = null; recorder = null
    }

    override fun onDestroy() {
        if (active) stopRecording()
        try { tts?.stop(); tts?.shutdown() } catch (_: Throwable) { }
        tts = null
        stopTicker()
        super.onDestroy()
    }
}
