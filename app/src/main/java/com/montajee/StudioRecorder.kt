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
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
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

/**
 * مسجل الاستوديو: يقرأ من المايك بمسار سريع، يمرر الصوت على [LiveChain]، يسمعه للمستخدم
 * في نفس اللحظة (مونيتور) ويكتب النسخة الخام على القرص حتى يمكن تغيير المؤثرات بعد التسجيل.
 */
class StudioRecorder : Service() {

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var restartRequested = false
    private var worker: Thread? = null
    @Volatile private var rate = 48000

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start()
            ACTION_PAUSE -> paused = true
            ACTION_RESUME -> paused = false
            ACTION_STOP -> running = false
            ACTION_CANCEL -> { restartRequested = true; running = false }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start() {
        if (running) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Bus.studio.value = StudioUi.Failed("إذن المايكروفون غير ممنوح. افتح الإعدادات واسمح للتطبيق بالميكروفون.")
            stopSelf(); return
        }
        ensureChannel()
        val n = notification("جارٍ التسجيل")
        var fgOk = false
        if (Build.VERSION.SDK_INT >= 30) {
            for (t in intArrayOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, 0)) {
                try { ServiceCompat.startForeground(this, NOTIF_ID, n, t); fgOk = true; break } catch (_: Throwable) { }
            }
        } else {
            fgOk = try { startForeground(NOTIF_ID, n); true } catch (_: Throwable) { false }
        }
        if (!fgOk && startedAsFgs) {
            Bus.studio.value = StudioUi.Failed("تعذّر بدء التسجيل في الخلفية على هذا الجهاز.")
            try { stopSelf() } catch (_: Exception) {}
            return
        }
        running = true; paused = false; restartRequested = false
        worker = thread { loop() }
    }

    private fun loop() {
        val dir = File(cacheDir, "work").apply { mkdirs() }
        var file = File(dir, "studio_${System.currentTimeMillis()}.wav")
        while (true) {
            val fm = settings
            rate = 48000
            val minRec = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minRec <= 0) { Bus.studio.value = StudioUi.Failed("إعدادات التسجيل غير مدعومة على هذا الجهاز."); break }
            val rec = try {
                AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    max(minRec, 4096))
            } catch (e: Exception) { null }
            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                Bus.studio.value = StudioUi.Failed("تعذّر فتح المايكروفون. قد يكون مستخدمًا في تطبيق آخر.")
                try { rec?.release() } catch (_: Exception) {}
                break
            }
            val minTrk = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                    )
                    .setBufferSizeInBytes(max(minTrk, 4096))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
            } catch (e: Exception) { null }
            val chain = LiveChain(fm.fx, rate, 1)
            var totalBytes = 0L
            var frames = 0L
            val peaks = ArrayList<Float>()
            try {
                RandomAccessFile(file, "rw").use { raf ->
                    raf.write(ByteArray(44))
                    rec.startRecording()
                    try { track?.play() } catch (_: Exception) {}
                    val buf = ShortArray(256)
                    val out = FloatArray(256)
                    var lastPost = 0L
                    var chunkPeak = 0f
                    var chunkCount = 0
                    while (running) {
                        val n = rec.read(buf, 0, buf.size)
                        if (n <= 0) continue
                        for (i in 0 until n) out[i] = buf[i] / 32768f
                        chain.process(out, n)
                        if (!paused) {
                            // خام على القرص
                            for (i in 0 until n) {
                                val v = (buf[i] * fm.inputTrim).toInt().coerceIn(-32768, 32767)
                                raf.write(v and 0xff); raf.write((v shr 8) and 0xff)
                            }
                            totalBytes += n * 2L
                            frames += n
                            // مونيتور بالمؤثرات
                            if (fm.fx.monitorOn && track != null) {
                                val m = fm.fx.monitorLevel.coerceIn(0f, 1f)
                                for (i in 0 until n) out[i] *= m
                                try { track.write(out, 0, n, AudioTrack.WRITE_BLOCKING) } catch (_: Exception) {}
                            }
                            for (i in 0 until n) { val a = abs(out[i]); if (a > chunkPeak) chunkPeak = a }
                            chunkCount += n
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastPost > 70) {
                            lastPost = now
                            peaks.add(chunkPeak); chunkPeak = 0f; chunkCount = 0
                            while (peaks.size > 600) peaks.removeAt(0)
                            Bus.studio.value = StudioUi.Recording(
                                elapsedMs = frames * 1000L / rate,
                                level = chunkPeak,
                                paused = paused,
                                peaks = peaks.toFloatArray(),
                                latencyMs = estimateLatency(minRec, minTrk),
                            )
                        }
                    }
                    try { rec.stop() } catch (_: Exception) {}
                    val hdr = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    hdr.put("RIFF".toByteArray()); hdr.putInt((36 + totalBytes).toInt()); hdr.put("WAVE".toByteArray())
                    hdr.put("fmt ".toByteArray()); hdr.putInt(16); hdr.putShort(1); hdr.putShort(1)
                    hdr.putInt(rate); hdr.putInt(rate * 2); hdr.putShort(2); hdr.putShort(16)
                    hdr.put("data".toByteArray()); hdr.putInt(totalBytes.toInt())
                    raf.seek(0); raf.write(hdr.array())
                }
                if (restartRequested) {
                    try { file.delete() } catch (_: Exception) {}
                    restartRequested = false
                    paused = false
                    running = true
                    file = File(dir, "studio_${System.currentTimeMillis()}.wav")
                    continue
                }
                Bus.studio.value = if (totalBytes > 0)
                    StudioUi.Done(file.absolutePath, frames * 1000L / rate)
                else StudioUi.Failed("لم يُسجَّل أي صوت.")
            } catch (e: Exception) {
                CrashReporter.log(this, "studioRec", e)
                Bus.studio.value = StudioUi.Failed("تعذّر التسجيل (${e.javaClass.simpleName}).")
            } finally {
                try { rec.release() } catch (_: Exception) {}
                try { track?.stop(); track?.release() } catch (_: Exception) {}
            }
            break
        }
        running = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun estimateLatency(recBuf: Int, trkBuf: Int): Int =
        ((recBuf + trkBuf) * 1000) / (rate * 2)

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
            this, 3, Intent(this, StudioRecorder::class.java).setAction(ACTION_STOP),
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
        const val NOTIF_ID = 4103
        const val ACTION_START = "com.montajee.ST_START"
        const val ACTION_PAUSE = "com.montajee.ST_PAUSE"
        const val ACTION_RESUME = "com.montajee.ST_RESUME"
        const val ACTION_STOP = "com.montajee.ST_STOP"
        const val ACTION_CANCEL = "com.montajee.ST_CANCEL"
        @Volatile var settings = StudioSettings()
        @Volatile private var startedAsFgs = false

        fun start(ctx: Context, s: StudioSettings) {
            settings = s
            Bus.studio.value = StudioUi.Recording(0, 0f, false, FloatArray(0), 0)
            val i = Intent(ctx, StudioRecorder::class.java).setAction(ACTION_START)
            startedAsFgs = false
            try { ctx.startService(i) } catch (e: Exception) {
                try { ctx.startForegroundService(i); startedAsFgs = true } catch (e2: Exception) {
                    Bus.studio.value = StudioUi.Failed("تعذّر بدء التسجيل. افتح التطبيق وحاول مرة أخرى.")
                }
            }
        }
        private fun cmd(ctx: Context, action: String) {
            try { ctx.startService(Intent(ctx, StudioRecorder::class.java).setAction(action)) } catch (_: Exception) {}
        }
        fun pause(ctx: Context) = cmd(ctx, ACTION_PAUSE)
        fun resume(ctx: Context) = cmd(ctx, ACTION_RESUME)
        fun stop(ctx: Context) = cmd(ctx, ACTION_STOP)
        fun cancel(ctx: Context) = cmd(ctx, ACTION_CANCEL)
    }
}

/** إعدادات بدء التسجيل: المؤثرات مشتركة بالمرجع حتى تُعدَّل أثناء التسجيل. */
class StudioSettings(val fx: StudioFx = StudioFx(), val inputTrim: Float = 1f)

sealed interface StudioUi {
    data object Idle : StudioUi
    data class Recording(
        val elapsedMs: Long, val level: Float, val paused: Boolean,
        val peaks: FloatArray, val latencyMs: Int,
    ) : StudioUi
    data class Done(val dryPath: String, val durationMs: Long) : StudioUi
    data class Failed(val message: String) : StudioUi
}
