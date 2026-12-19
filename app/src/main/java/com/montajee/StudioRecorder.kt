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
    private var tts: android.speech.tts.TextToSpeech? = null
    @Volatile private var saidPerf = false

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
        // الصوت على ثريد بأولوية عالية، بعيد عن الواجهة والقرص.
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        val dir = File(cacheDir, "work").apply { mkdirs() }
        var file = File(dir, "studio_${System.currentTimeMillis()}.wav")
        while (true) {
            val fm = settings
            val setup0 = fm.setup
            // جهاز ضعيف: مونو ٤٤٫١ كيلوهرتز وسلسلة خفيفة، عشان الصوت ما يقطعش أثناء التسجيل.
            val weak = DevicePerf.isWeak()
            val setup = if (weak) setup0.copy(rate = 44100, channels = 1) else setup0
            rate = setup.rate.coerceIn(8000, 192000)
            val ch = if (setup.channels == 2) 2 else 1
            if (weak && !saidPerf) {
                saidPerf = true
                say("الجهاز ده اقتصادي، فهشغّل معاينة خفيفة عشان الصوت ما يقطعش. كل المؤثرات بتتطبق على التسجيل بعد ما تخلص.")
            }
            // 24 بت بيتسجل من المايك بالـfloat (أدق من 16 بت)، والـWAV بيتكتب 24 بت فعلاً.
            val bits = if (setup.format == "wav" && setup.bits == 24) 24 else 16
            val useFloat = bits == 24
            val enc = if (useFloat) AudioFormat.ENCODING_PCM_FLOAT else AudioFormat.ENCODING_PCM_16BIT
            val inMask = if (ch == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            val outMask = if (ch == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
            val minRec = AudioRecord.getMinBufferSize(rate, inMask, enc)
            if (minRec <= 0) {
                Bus.studio.value = StudioUi.Failed("إعدادات التسجيل دي مش مدعومة على هذا الجهاز. جرّب 48 كيلوهرتز مونو.")
                break
            }
            val rec = try {
                AudioRecord(MediaRecorder.AudioSource.MIC, rate, inMask, enc, max(minRec * 2, 16384))
            } catch (e: Exception) { null }
            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                Bus.studio.value = StudioUi.Failed("تعذّر فتح المايكروفون. قد يكون مستخدمًا في تطبيق آخر.")
                try { rec?.release() } catch (_: Exception) {}
                break
            }
            val minTrk = AudioTrack.getMinBufferSize(rate, outMask, AudioFormat.ENCODING_PCM_FLOAT)
            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(rate)
                            .setChannelMask(outMask).build()
                    )
                    // بافر أوسع للمونيتور عشان أي تعطّل لحظي ما يسمعش كقطع في الصوت
                    .setBufferSizeInBytes(max(minTrk * 2, 16384))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
            } catch (e: Exception) { null }

            // مسار المعاينة مخفف: المؤثرات الأساسية بس، وإزالة الضوضاء الطيفية بتتحسب بعد التسجيل
            // على الملف نفسه، فالصوت ما بيتقطعش أثناء الكلام.
            val chain = LiveChain(fm.fx, rate, ch, preview = true, light = weak)
            chain.onDegrade = { _, msg -> say(msg) }

            // كاتب الملف في ثريد منفصل: القرص ما بيوقفش الصوت ولا المونيتور.
            val queue = java.util.concurrent.ArrayBlockingQueue<ByteArray>(96)
            val written = java.util.concurrent.atomic.AtomicLong(0)
            val writer = thread {
                try {
                    RandomAccessFile(file, "rw").use { raf ->
                        raf.write(ByteArray(44))
                        while (true) {
                            val chunk = queue.take()
                            if (chunk.isEmpty()) break
                            raf.write(chunk)
                            written.addAndGet(chunk.size.toLong())
                        }
                        writeWavHeader(raf, rate, ch, bits, written.get())
                    }
                } catch (e: Exception) {
                    CrashReporter.log(this, "studioWriter", e)
                }
            }

            var frames = 0L
            var xruns = 0
            val peaks = ArrayList<Float>()
            val blockFrames = 512
            val floatBuf = FloatArray(blockFrames * ch)
            val shortBuf = ShortArray(blockFrames * ch)
            val wet = FloatArray(blockFrames * ch)
            val dry = FloatArray(blockFrames * ch)
            try {
                rec.startRecording()
                try { track?.play() } catch (_: Exception) {}
                var lastPost = 0L
                var chunkPeak = 0f
                while (running) {
                    val n = if (useFloat) rec.read(floatBuf, 0, floatBuf.size, AudioRecord.READ_BLOCKING)
                            else rec.read(shortBuf, 0, shortBuf.size)
                    if (n <= 0) continue
                    for (i in 0 until n) {
                        dry[i] = if (useFloat) floatBuf[i] else shortBuf[i] / 32768f
                        wet[i] = dry[i]
                    }
                    val fr = n / ch
                    chain.process(wet, fr)
                    if (!paused) {
                        // الخام (قبل المؤثرات) للقرص عشان المؤثرات تفضل قابلة للتغيير بعد التسجيل
                        val chunk = pcmBytes(dry, n, bits, fm.inputTrim)
                        if (!queue.offer(chunk)) xruns++   // القرص اتأخر: منرميش الصوت، بنعدّها
                        frames += fr
                        if (fm.fx.monitorOn && track != null) {
                            val m = fm.fx.monitorLevel.coerceIn(0f, 1f)
                            for (i in 0 until n) wet[i] *= m
                            try { track.write(wet, 0, n, AudioTrack.WRITE_BLOCKING) } catch (_: Exception) {}
                        }
                        for (i in 0 until n) { val a = abs(wet[i]); if (a > chunkPeak) chunkPeak = a }
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastPost > 70) {
                        lastPost = now
                        peaks.add(chunkPeak); chunkPeak = 0f
                        while (peaks.size > 600) peaks.removeAt(0)
                        Bus.studio.value = StudioUi.Recording(
                            elapsedMs = frames * 1000L / rate,
                            level = chunkPeak,
                            paused = paused,
                            peaks = peaks.toFloatArray(),
                            latencyMs = estimateLatency(minRec, minTrk, ch),
                        )
                    }
                }
                try { rec.stop() } catch (_: Exception) {}
            } catch (e: Exception) {
                CrashReporter.log(this, "studioRec", e)
                Bus.studio.value = StudioUi.Failed("تعذّر التسجيل (${e.javaClass.simpleName}).")
            } finally {
                try { rec.release() } catch (_: Exception) {}
                try { track?.stop(); track?.release() } catch (_: Exception) {}
                try { queue.offer(ByteArray(0)) } catch (_: Exception) {}
                try { writer.join(3000) } catch (_: Exception) {}
            }
            if (xruns > 0) CrashReporter.log(this, "studioXruns", Exception("xruns=$xruns"))
            if (restartRequested) {
                try { file.delete() } catch (_: Exception) {}
                restartRequested = false
                paused = false
                running = true
                file = File(dir, "studio_${System.currentTimeMillis()}.wav")
                continue
            }
            Bus.studio.value = if (written.get() > 0)
                StudioUi.Done(file.absolutePath, frames * 1000L / rate)
            else StudioUi.Failed("لم يُسجَّل أي صوت.")
            break
        }
        running = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** يحوّل عينات float لبايتات PCM 16 أو 24 بت (بدون أي تخصيص زيادة عن اللازم). */
    private fun pcmBytes(data: FloatArray, n: Int, bits: Int, trim: Float): ByteArray {
        val step = if (bits == 24) 3 else 2
        val bytes = ByteArray(n * step)
        var o = 0
        if (step == 3) {
            for (i in 0 until n) {
                val v = (data[i] * trim).coerceIn(-1f, 1f)
                val smp = (v * 8388607f).toInt()
                bytes[o] = (smp and 0xff).toByte()
                bytes[o + 1] = ((smp shr 8) and 0xff).toByte()
                bytes[o + 2] = ((smp shr 16) and 0xff).toByte()
                o += 3
            }
        } else {
            for (i in 0 until n) {
                val smp = (data[i] * trim * 32767f).toInt().coerceIn(-32768, 32767)
                bytes[o] = (smp and 0xff).toByte()
                bytes[o + 1] = ((smp shr 8) and 0xff).toByte()
                o += 2
            }
        }
        return bytes
    }

    private fun writeWavHeader(raf: RandomAccessFile, rate: Int, ch: Int, bits: Int, dataBytes: Long) {
        val blockAlign = ch * bits / 8
        val hdr = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        hdr.put("RIFF".toByteArray()); hdr.putInt((36 + dataBytes).toInt()); hdr.put("WAVE".toByteArray())
        hdr.put("fmt ".toByteArray()); hdr.putInt(16); hdr.putShort(1); hdr.putShort(ch.toShort())
        hdr.putInt(rate); hdr.putInt(rate * blockAlign); hdr.putShort(blockAlign.toShort()); hdr.putShort(bits.toShort())
        hdr.put("data".toByteArray()); hdr.putInt(dataBytes.toInt())
        raf.seek(0); raf.write(hdr.array())
    }

    private fun estimateLatency(recBuf: Int, trkBuf: Int, ch: Int): Int =
        ((recBuf + trkBuf) * 1000) / (rate * 2 * ch)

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

    override fun onDestroy() {
        running = false
        try { tts?.stop(); tts?.shutdown() } catch (_: Throwable) { }
        tts = null
        super.onDestroy()
    }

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

    /** إعلان صوتي قصير للمستخدم (تخفيف المؤثرات أو وضع الأداء) من غير ما يوقف التسجيل. */
    private fun say(text: String) {
        android.os.Handler(mainLooper).post {
            try {
                var t = tts
                if (t == null) {
                    t = android.speech.tts.TextToSpeech(applicationContext) { st ->
                        if (st == android.speech.tts.TextToSpeech.SUCCESS) {
                            try {
                                val r = tts?.setLanguage(java.util.Locale("ar", "EG"))
                                if (r == android.speech.tts.TextToSpeech.LANG_MISSING_DATA ||
                                    r == android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED) {
                                    tts?.setLanguage(java.util.Locale("ar"))
                                }
                            } catch (_: Throwable) { }
                        }
                    }
                    tts = t
                }
                t?.speak(text, android.speech.tts.TextToSpeech.QUEUE_ADD, null, "sr" + System.nanoTime())
            } catch (_: Throwable) { }
        }
    }
}

/** إعدادات بدء التسجيل: المؤثرات مشتركة بالمرجع حتى تُعدَّل أثناء التسجيل. */
class StudioSettings(
    val fx: StudioFx = StudioFx(),
    val inputTrim: Float = 1f,
    val setup: RecSetup = RecSetup(),
)

sealed interface StudioUi {
    data object Idle : StudioUi
    data class Recording(
        val elapsedMs: Long, val level: Float, val paused: Boolean,
        val peaks: FloatArray, val latencyMs: Int,
    ) : StudioUi
    data class Done(val dryPath: String, val durationMs: Long) : StudioUi
    data class Failed(val message: String) : StudioUi

}
