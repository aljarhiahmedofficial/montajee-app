package com.montajee

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.RandomAccessFile
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max

class RecordService : Service() {

    @Volatile private var running = false
    @Volatile private var noFgs = false
    @Volatile private var paused = false
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val s = settings
                start(s)
            }
            ACTION_PAUSE -> paused = true
            ACTION_RESUME -> paused = false
            ACTION_STOP -> running = false
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start(s: RecSettings) {
        if (running) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Bus.rec.value = RecUi.Failed("إذن المايكروفون غير ممنوح.")
            stopSelf(); return
        }
        ensureChannel()
        val n = notification("جارٍ تسجيل الصوت")
        var fgOk = false
        if (Build.VERSION.SDK_INT >= 30) {
            for (t in intArrayOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, 0)) {
                try { ServiceCompat.startForeground(this, NOTIF_ID, n, t); fgOk = true; break } catch (_: Throwable) { }
            }
        } else {
            fgOk = try { startForeground(NOTIF_ID, n); true } catch (_: Throwable) { false }
        }
        noFgs = !fgOk
        if (!fgOk && startedAsFgs) {
            // Started with a foreground deadline and the device refused it: stop cleanly instead of
            // letting the system kill the app mid recording.
            Bus.rec.value = RecUi.Failed("تعذّر بدء التسجيل في الخلفية على هذا الجهاز.")
            try { stopSelf() } catch (_: Exception) {}
            return
        }

        val ch = if (s.stereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val chCount = if (s.stereo) 2 else 1
        val minBuf = AudioRecord.getMinBufferSize(s.sampleRate, ch, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) { Bus.rec.value = RecUi.Failed("إعدادات التسجيل غير مدعومة على هذا الجهاز."); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, s.sampleRate, ch, AudioFormat.ENCODING_PCM_16BIT, max(minBuf * 2, 8192))
        } catch (e: Exception) { null }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            Bus.rec.value = RecUi.Failed("تعذّر فتح المايكروفون. قد يكون مستخدمًا في تطبيق آخر.")
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return
        }
        var ns: NoiseSuppressor? = null
        var agc: AutomaticGainControl? = null
        try { if (s.noiseSuppress && NoiseSuppressor.isAvailable()) ns = NoiseSuppressor.create(rec.audioSessionId)?.also { it.enabled = true } } catch (_: Exception) {}
        try { if (s.agc && AutomaticGainControl.isAvailable()) agc = AutomaticGainControl.create(rec.audioSessionId)?.also { it.enabled = true } } catch (_: Exception) {}

        val dir = File(cacheDir, "work").apply { mkdirs() }
        val file = File(dir, "recording_${System.currentTimeMillis()}.wav")
        running = true; paused = false
        worker = thread {
            var totalBytes = 0L
            var elapsedFrames = 0L
            try {
                RandomAccessFile(file, "rw").use { raf ->
                    raf.write(ByteArray(44))
                    rec.startRecording()
                    val buf = ShortArray(2048 * chCount)
                    val bytes = ByteArray(buf.size * 2)
                    var lastPost = 0L
                    while (running) {
                        val n2 = rec.read(buf, 0, buf.size)
                        if (n2 <= 0) continue
                        var pk = 0
                        for (i in 0 until n2) {
                            var v = (buf[i] * s.gain).toInt()
                            if (v > 32767) v = 32767 else if (v < -32768) v = -32768
                            buf[i] = v.toShort()
                            pk = max(pk, abs(v))
                        }
                        if (!paused) {
                            for (i in 0 until n2) { bytes[2 * i] = (buf[i].toInt() and 0xff).toByte(); bytes[2 * i + 1] = (buf[i].toInt() shr 8).toByte() }
                            raf.write(bytes, 0, n2 * 2)
                            totalBytes += n2 * 2
                            elapsedFrames += n2 / chCount
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastPost > 80) {
                            lastPost = now
                            Bus.rec.value = RecUi.Recording(elapsedFrames * 1000L / s.sampleRate, pk / 32768f, paused)
                        }
                    }
                    try { rec.stop() } catch (_: Exception) {}
                    // WAV header
                    val hdr = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    hdr.put("RIFF".toByteArray()); hdr.putInt((36 + totalBytes).toInt()); hdr.put("WAVE".toByteArray())
                    hdr.put("fmt ".toByteArray()); hdr.putInt(16); hdr.putShort(1); hdr.putShort(chCount.toShort())
                    hdr.putInt(s.sampleRate); hdr.putInt(s.sampleRate * chCount * 2); hdr.putShort((chCount * 2).toShort()); hdr.putShort(16)
                    hdr.put("data".toByteArray()); hdr.putInt(totalBytes.toInt())
                    raf.seek(0); raf.write(hdr.array())
                }
                Bus.rec.value = if (totalBytes > 0) RecUi.Done(file.absolutePath, elapsedFrames * 1000L / s.sampleRate)
                else RecUi.Failed("لم يُسجَّل أي صوت.")
            } catch (e: Exception) {
                Bus.rec.value = RecUi.Failed("تعذّر التسجيل (${e.javaClass.simpleName}).")
            } finally {
                try { rec.release() } catch (_: Exception) {}
                try { ns?.release() } catch (_: Exception) {}
                try { agc?.release() } catch (_: Exception) {}
                running = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(JobService.CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(JobService.CHANNEL, "تقدم المعالجة", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(title: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, RecordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, JobService.CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title).setContentText("اضغط لفتح التطبيق")
            .setOngoing(true).setContentIntent(open)
            .addAction(0, "إيقاف التسجيل", stop).build()
    }

    override fun onDestroy() { running = false; super.onDestroy() }

    companion object {
        const val NOTIF_ID = 4102
        const val ACTION_START = "com.montajee.REC_START"
        const val ACTION_PAUSE = "com.montajee.REC_PAUSE"
        const val ACTION_RESUME = "com.montajee.REC_RESUME"
        const val ACTION_STOP = "com.montajee.REC_STOP"
        @Volatile var settings = RecSettings()
        @Volatile private var startedAsFgs = false

        fun start(ctx: Context, s: RecSettings) {
            settings = s
            Bus.rec.value = RecUi.Recording(0, 0f, false)
            val intent = Intent(ctx, RecordService::class.java).setAction(ACTION_START)
            startedAsFgs = false
            // Plain service start first: allowed while the user is in the app, and it does not put a
            // five second foreground deadline on us if this device refuses the notification.
            try {
                ctx.startService(intent)
            } catch (e: Exception) {
                try {
                    ctx.startForegroundService(intent)
                    startedAsFgs = true
                } catch (e2: Exception) {
                    Bus.rec.value = RecUi.Failed("تعذّر بدء التسجيل. افتح التطبيق وحاول مرة أخرى.")
                }
            }
        }
        fun pause(ctx: Context) { ctx.startService(Intent(ctx, RecordService::class.java).setAction(ACTION_PAUSE)) }
        fun resume(ctx: Context) { ctx.startService(Intent(ctx, RecordService::class.java).setAction(ACTION_RESUME)) }
        fun stop(ctx: Context) { ctx.startService(Intent(ctx, RecordService::class.java).setAction(ACTION_STOP)) }
    }
}
