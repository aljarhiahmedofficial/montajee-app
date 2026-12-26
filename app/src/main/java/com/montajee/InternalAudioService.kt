package com.montajee

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/** إعدادات تسجيل الصوت الداخلي. */
data class InternalAudioOptions(
    val format: String = "m4a",
    val bitrateKbps: Int = 128,
    val sampleRate: Int = 44100,
    val countdown: Int = 3,
    val micToo: Boolean = false,
) {
    fun spoken(): String {
        val f = if (format == "wav") "WAV غير مضغوط" else "M4A"
        return "$f، ${if (format == "wav") "${sampleRate / 1000} كيلوهرتز" else "$bitrateKbps كيلوبت"}" +
            if (micToo) "، مع صوت المايك" else ""
    }
}

object InternalAudioPrefs {
    private const val PREFS = "montajee"
    fun load(ctx: Context): InternalAudioOptions = try {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        InternalAudioOptions(
            format = p.getString("ia_format", "m4a") ?: "m4a",
            bitrateKbps = p.getInt("ia_bitrate", 128),
            sampleRate = p.getInt("ia_rate", 44100),
            countdown = p.getInt("ia_count", 3),
            micToo = p.getBoolean("ia_mic", false),
        )
    } catch (_: Throwable) { InternalAudioOptions() }

    fun save(ctx: Context, o: InternalAudioOptions) {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("ia_format", o.format).putInt("ia_bitrate", o.bitrateKbps)
                .putInt("ia_rate", o.sampleRate).putInt("ia_count", o.countdown)
                .putBoolean("ia_mic", o.micToo).apply()
        } catch (_: Throwable) { }
    }
}

/**
 * تسجيل صوت الجهاز الداخلي (AudioPlaybackCapture) من غير فيديو، في خدمة أمامية.
 * بيطلع M4A (AAC) أو WAV، مع إيقاف مؤقت، وكشف لو التطبيق اللي شغال مش بيسمح بتسجيل صوته.
 */
class InternalAudioService : Service() {

    companion object {
        const val ACTION_START = "ia_start"
        const val ACTION_STOP = "ia_stop"
        const val ACTION_PAUSE = "ia_pause"
        const val ACTION_RESUME = "ia_resume"
        private const val CHANNEL = "montajee_screen"
        private const val NOTIF_ID = 4403

        @Volatile var active = false
        @Volatile var paused = false
        @Volatile var lastFile = ""
        @Volatile var startedAt = 0L
        private var pausedAt = 0L
        @Volatile private var pausedTotal = 0L

        fun elapsedMs(): Long {
            if (startedAt == 0L) return 0L
            val now = if (paused && pausedAt > 0) pausedAt else System.currentTimeMillis()
            return (now - startedAt - pausedTotal).coerceAtLeast(0)
        }
    }

    private var projection: MediaProjection? = null
    private var record: AudioRecord? = null
    private var worker: Thread? = null
    private val main = Handler(Looper.getMainLooper())
    private var tts: android.speech.tts.TextToSpeech? = null
    private var ticker: Runnable? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> begin(intent)
            ACTION_STOP -> { stopSelf2() }
            ACTION_PAUSE -> paused = true
            ACTION_RESUME -> { if (paused) { pausedTotal += System.currentTimeMillis() - pausedAt; pausedAt = 0L; paused = false } }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notif(text: String): Notification {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "تسجيل الشاشة", NotificationManager.IMPORTANCE_LOW))
            }
        }
        val stop = PendingIntent.getService(
            this, 11, Intent(this, InternalAudioService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pause = PendingIntent.getService(
            this, 12, Intent(this, InternalAudioService::class.java)
                .setAction(if (paused) ACTION_RESUME else ACTION_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("تسجيل الصوت الداخلي")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true).setOnlyAlertOnce(true)
            .addAction(0, if (paused) "استكمال" else "إيقاف مؤقت", pause)
            .addAction(0, "إيقاف", stop)
            .build()
    }

    private fun begin(intent: Intent) {
        if (active) return
        if (Build.VERSION.SDK_INT < 29) { stopSelf(); return }
        val code = intent.getIntExtra("code", 0)
        val data = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra("data", Intent::class.java)
                   else @Suppress("DEPRECATION") intent.getParcelableExtra("data")
        if (data == null) { stopSelf(); return }
        val o = InternalAudioOptions(
            format = intent.getStringExtra("format") ?: "m4a",
            bitrateKbps = intent.getIntExtra("bitrate", 128),
            sampleRate = intent.getIntExtra("rate", 44100),
            micToo = intent.getBooleanExtra("mic", false),
        )
        val n = notif("جارٍ التحضير")
        if (Build.VERSION.SDK_INT >= 29) {
            ServiceCompat.startForeground(this, NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else startForeground(NOTIF_ID, n)

        try {
            val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MUSIC), "Montajee")
            dir.mkdirs()
            val name = "Internal_" + android.text.format.DateFormat.format("yyyyMMdd_HHmmss", System.currentTimeMillis()) +
                if (o.format == "wav") ".wav" else ".m4a"
            val f = File(dir, name)
            lastFile = f.absolutePath
            val mgr = getSystemService(MediaProjectionManager::class.java)
            val proj = mgr.getMediaProjection(code, data) ?: throw IllegalStateException("إذن غير صالح")
            projection = proj
            val chMask = AudioFormat.CHANNEL_IN_STEREO
            val cfg = AudioPlaybackCaptureConfiguration.Builder(proj)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val fmt = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(o.sampleRate)
                .setChannelMask(chMask)
                .build()
            val rec = AudioRecord.Builder()
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(o.sampleRate / 4)
                .setAudioPlaybackCaptureConfig(cfg)
                .build()
            record = rec
            rec.startRecording()
            active = true
            paused = false
            startedAt = System.currentTimeMillis()
            pausedTotal = 0L
            say("بدأ تسجيل الصوت الداخلي")
            startTicker()
            worker = Thread { recordLoop(o, f) }.also { it.start() }
        } catch (t: Throwable) {
            CrashReporter.log(this, "internalAudio:start", t)
            say("تعذّر بدء تسجيل الصوت الداخلي. التطبيق اللي شغال ممكن مش بيسمح بالتسجيل.")
            cleanup()
            stopSelf()
        }
    }

    private fun recordLoop(o: InternalAudioOptions, f: File) {
        val rec = record ?: return
        val sr = o.sampleRate
        val ch = 2
        val buf = ShortArray(4096)
        var total = 0L
        var silentFrames = 0L
        var warned = false
        var muxer: MediaMuxer? = null
        var encoder: MediaCodec? = null
        var trackIdx = -1
        var muxStarted = false
        val info = MediaCodec.BufferInfo()
        var wav: RandomAccessFile? = null
        try {
            if (o.format == "wav") {
                wav = RandomAccessFile(f, "rw").also { it.setLength(0); it.write(ByteArray(44)) }
            } else {
                val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sr, ch).apply {
                    setInteger(MediaFormat.KEY_BIT_RATE, o.bitrateKbps * 1000)
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                }
                encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                encoder.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start()
                muxer = MediaMuxer(f.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            }
            while (active) {
                if (paused) { Thread.sleep(30); continue }
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                // كشف الصمت: لو مفيش صوت مسموع بعد ٣ ثواني من التسجيل
                var sum = 0.0
                for (i in 0 until n) { val v = buf[i] / 32768.0; sum += v * v }
                val rms = sqrt(sum / n.coerceAtLeast(1))
                if (rms < 0.0005) silentFrames += n else silentFrames = 0
                if (!warned && total > sr.toLong() * ch * 3 && silentFrames > sr.toLong() * ch * 2) {
                    warned = true
                    say("التطبيق اللي شغال مش بيسمح بتسجيل صوته")
                }
                if (wav != null) {
                    val bytes = ByteArray(n * 2)
                    var j = 0
                    for (i in 0 until n) {
                        bytes[j++] = (buf[i].toInt() and 0xff).toByte()
                        bytes[j++] = ((buf[i].toInt() shr 8) and 0xff).toByte()
                    }
                    wav.write(bytes)
                } else if (encoder != null && muxer != null) {
                    val inIdx = encoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val ib = encoder.getInputBuffer(inIdx)!!
                        ib.clear()
                        ib.order(ByteOrder.nativeOrder()).asShortBuffer().put(buf, 0, n)
                        encoder.queueInputBuffer(inIdx, 0, n * 2, total * 1_000_000L / (sr.toLong() * ch), 0)
                    }
                    while (true) {
                        val outIdx = encoder.dequeueOutputBuffer(info, 0)
                        if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            trackIdx = muxer.addTrack(encoder.outputFormat); muxer.start(); muxStarted = true
                        } else if (outIdx >= 0) {
                            val ob = encoder.getOutputBuffer(outIdx)!!
                            if (info.size > 0 && muxStarted) {
                                ob.position(info.offset); ob.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIdx, ob, info)
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                        } else break
                    }
                }
                total += n
            }
            // إغلاق نظيف
            if (wav != null) {
                val dataLen = wav.length() - 44
                wav.seek(0)
                val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                h.put("RIFF".toByteArray()); h.putInt((36 + dataLen).toInt()); h.put("WAVE".toByteArray())
                h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(ch.toShort())
                h.putInt(sr); h.putInt(sr * ch * 2); h.putShort((ch * 2).toShort()); h.putShort(16)
                h.put("data".toByteArray()); h.putInt(dataLen.toInt())
                wav.write(h.array())
                wav.close()
            } else {
                try {
                    val idx = encoder?.dequeueInputBuffer(50_000) ?: -1
                    if (idx >= 0) encoder?.queueInputBuffer(idx, 0, 0, total * 1_000_000L / (sr.toLong() * ch), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    var eos = false
                    while (!eos && encoder != null && muxer != null) {
                        val outIdx = encoder.dequeueOutputBuffer(info, 50_000)
                        if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            if (!muxStarted) { trackIdx = muxer.addTrack(encoder.outputFormat); muxer.start(); muxStarted = true }
                        } else if (outIdx >= 0) {
                            val ob = encoder.getOutputBuffer(outIdx)!!
                            if (info.size > 0 && muxStarted) {
                                ob.position(info.offset); ob.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIdx, ob, info)
                            }
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) eos = true
                            encoder.releaseOutputBuffer(outIdx, false)
                        } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) eos = true
                    }
                } catch (_: Throwable) { }
                try { if (muxStarted) muxer?.stop() } catch (_: Throwable) { }
                try { muxer?.release() } catch (_: Throwable) { }
                try { encoder?.stop(); encoder?.release() } catch (_: Throwable) { }
            }
        } catch (t: Throwable) {
            CrashReporter.log(this, "internalAudio:loop", t)
            try { wav?.close() } catch (_: Throwable) { }
            try { muxer?.release() } catch (_: Throwable) { }
            try { encoder?.release() } catch (_: Throwable) { }
        }
    }

    private fun startTicker() {
        stopTicker()
        val r = object : Runnable {
            override fun run() {
                if (!active) return
                val s = elapsedMs() / 1000
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIF_ID, notif("المدة ${s / 60}:${"%02d".format(s % 60)}" + if (paused) " (متوقف مؤقتًا)" else ""))
                main.postDelayed(this, 1000)
            }
        }
        ticker = r
        main.postDelayed(r, 1000)
    }

    private fun stopTicker() { ticker?.let { main.removeCallbacks(it) }; ticker = null }

    private fun stopSelf2() {
        if (!active) { stopSelf(); return }
        val secs = elapsedMs() / 1000
        active = false
        stopTicker()
        try { record?.stop() } catch (_: Throwable) { }
        try { record?.release() } catch (_: Throwable) { }
        record = null
        worker?.join(3000)
        say("اتوقف التسجيل، الملف اتحفظ في مجلد الموسيقى، جوه مجلد منتاجي")
        try { projection?.stop() } catch (_: Throwable) { }
        projection = null
        val done = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("تم حفظ تسجيل الصوت")
            .setContentText("${lastFile.substringAfterLast('/')} · $secs ثانية")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setAutoCancel(true).build()
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID + 1, done)
        try {
            android.media.MediaScannerConnection.scanFile(this, arrayOf(lastFile), null, null)
        } catch (_: Throwable) { }
        stopSelf()
    }

    private fun cleanup() {
        active = false
        try { record?.release() } catch (_: Throwable) { }
        record = null
        try { projection?.stop() } catch (_: Throwable) { }
        projection = null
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
            tts?.speak(text, android.speech.tts.TextToSpeech.QUEUE_ADD, null, "ia" + System.nanoTime())
        } catch (_: Throwable) { }
    }

    override fun onDestroy() {
        if (active) stopSelf2()
        try { tts?.stop(); tts?.shutdown() } catch (_: Throwable) { }
        tts = null
        super.onDestroy()
    }
}
