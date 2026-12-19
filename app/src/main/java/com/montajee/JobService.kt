package com.montajee

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.FileProvider
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.effect.Presentation
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class VideoInfo(val width: Int, val height: Int, val fps: Int, val durationMs: Long) {
    val shortSide get() = minOf(width, height)
}

fun readVideoInfo(ctx: Context, uri: Uri): VideoInfo? {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(ctx, uri)
        val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
        val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
        val fps = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull()?.toInt()?.takeIf { it in 5..240 } ?: 30
        val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        VideoInfo(w, h, fps, d)
    } catch (e: Exception) { null } finally { try { r.release() } catch (_: Exception) {} }
}

fun hasAudioTrack(ctx: Context, uri: Uri): Boolean? {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(ctx, uri)
        when (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)) {
            "yes" -> true
            "no" -> false
            else -> null
        }
    } catch (e: Exception) { null } finally { try { r.release() } catch (_: Exception) {} }
}

fun readDurationMs(ctx: Context, uri: Uri): Long {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(ctx, uri)
        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } catch (e: Exception) { 0L } finally { try { r.release() } catch (_: Exception) {} }
}

@OptIn(UnstableApi::class)
class JobService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    /** Runs every job away from the UI thread; it has its own Looper, which Media3 requires. */
    private var workerThread: HandlerThread? = null
    private var worker: Handler? = null
    private var transformer: Transformer? = null
    /** Looper the running Transformer was built on; every Media3 call has to come back to it. */
    @Volatile private var transformerLooper: Looper? = null
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    @Volatile private var noFgs = false
    private var outFile: File? = null
    private var polling = false
    private var lastProgress = -1
    @Volatile private var cancelled = false
    private var label = ""
    private var toolName = ""
    private var settingsText = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Nothing in here may escape: an exception on the main thread here would close the whole app
        // the moment processing starts.
        try {
            ensureChannel()
            when (intent?.action) {
                ACTION_RUN -> {
                    val job = Bus.pending
                    if (job == null) { stopSelf(); return START_NOT_STICKY }
                    Bus.pending = null
                    beginJob(job)
                }
                ACTION_CANCEL -> cancelJob()
                else -> stopSelf()
            }
        } catch (t: Throwable) {
            CrashReporter.log(this, "onStartCommand", t)
            try { Bus.job.value = JobUi.Failed("تعذّر بدء المعالجة. جرّب مرة أخرى.") } catch (_: Throwable) { }
            jobActive = false
            try { stopSelf() } catch (_: Throwable) { }
        }
        return START_NOT_STICKY
    }

    // ---------- job dispatch ----------

    private fun labelOf(job: Job) = when (job) {
        is Job.Mix -> "جارٍ دمج الخلفية الصوتية"
        is Job.VideoCut -> "جارٍ قص الفيديو"
        is Job.Silence -> "جارٍ إزالة الصمت"
        is Job.Export -> "جارٍ تصدير الفيديو النهائي"
        is Job.AudioFx -> "جارٍ تطبيق الصدى والترددات"
        is Job.AudioCut -> "جارٍ معالجة الصوت"
        is Job.SaveAudio -> "جارٍ حفظ الصوت"
        is Job.Merge -> "جارٍ دمج الفيديوهات"
        is Job.ConvertAudio -> "جارٍ تحويل الصيغة"
        is Job.EchoRange -> "جارٍ تطبيق الصدى"
        is Job.FxRegions -> "جارٍ تطبيق المؤثرات على المناطق"
        is Job.VideoDenoise -> "جارٍ إزالة الضوضاء من الفيديو"
        is Job.AudioDenoise -> "جارٍ إزالة الضوضاء من الصوت"
        is Job.ImageToVideo -> "جارٍ تحويل الصوت إلى فيديو"
        is Job.Speed -> "جارٍ تعديل سرعة الفيديو"
        is Job.ImagesToVideo -> "جارٍ إنشاء الفيديو من الصور"
        is Job.MuteRange -> if (job.method == 2) "جارٍ قص المقطع" else "جارٍ حذف الكلمة من الصوت"
        is Job.Captions -> "جارٍ طبع النص على الفيديو"
        is Job.Enhance -> "جارٍ تحسين الصوت"
        is Job.StudioSave -> "جارٍ تجهيز التسجيل بالمؤثرات"
        is Job.StudioRender -> "جارٍ معالجة التسجيل بالمؤثرات"
        is Job.AudioTool -> "جارٍ تنفيذ أداة الصوت"
    }

    private fun describe(job: Job): Pair<String, String> = when (job) {
        is Job.Export -> "تصدير الفيديو" to (if (job.shortSide == 0) "الدقة الأصلية" else "${job.shortSide}p")
        is Job.Merge -> "دمج الفيديوهات" to "${job.clips.size} مقاطع"
        is Job.Mix -> "خلفية صوتية" to ""
        is Job.VideoCut -> "قص الفيديو" to ""
        is Job.Silence -> "إزالة الصمت" to "${(job.strength * 100).toInt()}٪"
        is Job.VideoDenoise -> "إزالة ضوضاء الفيديو" to "${(job.params.strength * 100).toInt()}٪"
        is Job.AudioDenoise -> "إزالة ضوضاء الصوت" to "${(job.params.strength * 100).toInt()}٪"
        is Job.AudioFx -> "صدى وترددات" to ""
        is Job.AudioCut -> "قص الصوت" to ""
        is Job.ConvertAudio -> "تحويل الصيغة" to job.params.format.uppercase()
        is Job.ImageToVideo -> "صورة إلى فيديو" to "${job.width}×${job.height}"
        is Job.EchoRange -> "صدى على جزء" to ""
        is Job.FxRegions -> "مؤثرات صوتية على مناطق" to ""
        is Job.SaveAudio -> "حفظ الصوت" to ""
        is Job.Speed -> "تغيير السرعة" to "${job.rate}×"
        is Job.ImagesToVideo -> "فيديو من الصور" to "${job.images.size} صورة"
        is Job.MuteRange -> (if (job.method == 2) "قص مقطع" else "حذف كلمة") to "${(job.startMs / 1000)}-${(job.endMs / 1000)} ثانية"
        is Job.Captions -> "نص على الفيديو" to "${job.lines.size} سطر"
        is Job.Enhance -> "تحسين الصوت" to "${(job.params.strength * 100).toInt()}٪"
        is Job.StudioSave -> "تسجيل الاستوديو" to job.fx.summary()
        is Job.StudioRender -> "تسجيل الاستوديو" to job.fx.summary()
        is Job.AudioTool -> "تحرير الصوت" to toolLabel(job.params.kind)
    }

    /** Main-thread part of a job: labels, the progress state and the foreground notification. */
    private fun beginJob(job: Job) {
        cancelled = false
        label = labelOf(job)
        val (tn, st) = describe(job)
        toolName = tn
        settingsText = st
        Bus.fgsOk.value = true
        Bus.job.value = JobUi.Running(label, 0)
        val fgOk = skipFgs || goForeground(buildNotification(label, 0, true))
        if (!fgOk && startedAsFgs && !skipFgs) {
            // The system started us expecting a foreground notification. Staying without one makes
            // it kill the app after five seconds, so hand the job to a plain service start instead.
            skipFgs = true
            Bus.pending = job
            jobActive = false
            try { startService(Intent(this, JobService::class.java).setAction(ACTION_RUN)) } catch (e: Throwable) {
                CrashReporter.log(this, "fgsRestart", e)
            }
            stopSelf()
            return
        }
        noFgs = !fgOk
        if (noFgs) Bus.fgsOk.value = false
        // Opening the media, reading its metadata and driving the encoder all happen on a worker
        // thread with its own Looper. Doing that on the UI thread is what used to freeze the screen
        // right after the export details were entered and save was pressed.
        holdWakeLock()
        postJob { execute(job) }
    }

    /** A Looper thread for the job work; Media3 builds its Transformer on the calling thread. */
    private fun ensureWorker(): Handler {
        val w = worker
        val t = workerThread
        if (w != null && t != null && t.isAlive) return w
        val nt = HandlerThread("montajee-job").apply { start() }
        val nh = Handler(nt.looper)
        workerThread = nt
        worker = nh
        return nh
    }

    /** Runs work on the job thread: the one thread allowed to build and call the Transformer. */
    private fun postJob(block: () -> Unit) {
        ensureWorker().post {
            try {
                block()
            } catch (t: Throwable) {
                CrashReporter.log(this, "jobThread", t)
                fail("تعذّر إتمام المعالجة (${t.javaClass.simpleName}). جرّب ملفًا آخر أو أرسل تقرير الخطأ من الإعدادات.")
            }
        }
    }

    /** Keeps the CPU awake so encoding carries on when the screen turns off or the user leaves. */
    private fun holdWakeLock() {
        try {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(android.os.PowerManager::class.java) ?: return
            val wl = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "montajee:job")
            wl.setReferenceCounted(false)
            wl.acquire(60 * 60 * 1000L)
            wakeLock = wl
        } catch (t: Throwable) {
            CrashReporter.log(this, "wakelock", t)
        }
    }

    private fun releaseWakeLock() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Throwable) { }
        wakeLock = null
    }

    private fun execute(job: Job) {
        try {
            when (job) {
                is Job.Mix -> runMix(job)
                is Job.VideoCut -> runVideoCut(job.video, job.keep, Kind.VIDEO, "")
                is Job.Silence -> runSilence(job)
                is Job.Export -> runExport(job)
                is Job.AudioFx -> runAudioFx(job)
                is Job.AudioCut -> runAudioCut(job)
                is Job.SaveAudio -> runSaveAudio(job)
                is Job.VideoDenoise -> runVideoDenoise(job)
                is Job.AudioDenoise -> runAudioDenoise(job)
                is Job.ImageToVideo -> runImageToVideo(job)
                is Job.Merge -> runMerge(job)
                is Job.ConvertAudio -> runConvert(job)
                is Job.EchoRange -> runEchoRange(job)
                is Job.FxRegions -> runFxRegions(job)
                is Job.Speed -> runSpeed(job)
                is Job.ImagesToVideo -> runImagesToVideo(job)
                is Job.MuteRange -> runMuteRange(job)
                is Job.Captions -> runCaptions(job)
                is Job.Enhance -> runEnhance(job)
                is Job.StudioSave -> runStudioSave(job)
                is Job.StudioRender -> runStudioRender(job)
                is Job.AudioTool -> runAudioTool(job)
            }
        } catch (e: Throwable) {
            CrashReporter.log(this, "job:$label", e)
            fail("تعذّر إتمام المعالجة (${e.javaClass.simpleName}). جرّب ملفًا آخر أو أرسل تقرير الخطأ من الإعدادات.")
        }
    }

    private fun newOut(ext: String): File {
        val dir = File(cacheDir, "work").apply { mkdirs() }
        // keep the most recent few files only (inputs of the current chain may live here)
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(6)?.forEach { it.delete() }
        return File(dir, "montajee_${System.currentTimeMillis()}.$ext").also { outFile = it }
    }

    private fun intermediateEncoder(info: VideoInfo?): DefaultEncoderFactory {
        val px = (info?.let { it.width.toLong() * it.height } ?: 1920L * 1080L)
        val fps = info?.fps ?: 30
        val br = (px * fps * 0.16).toLong().coerceIn(4_000_000L, 80_000_000L).toInt()
        return DefaultEncoderFactory.Builder(this)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(br).build())
            .setEnableFallback(true).build()
    }

    // ---------- feature 1: music mix ----------

    private fun gain(g: Float): AudioProcessor {
        val p = ChannelMixingAudioProcessor()
        // Cover mono through 5.1 so videos with unusual channel layouts do not fail the mix.
        for (ch in 1..6) {
            try { p.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(ch, 2).scaleBy(g)) } catch (_: Exception) { }
        }
        return p
    }

    private fun runMix(j: Job.Mix) {
        val info = readVideoInfo(this, j.video)
        val musicDurUs = readDurationMs(this, j.music) * 1000L
        if (musicDurUs <= 0) { fail("تعذّر قراءة مدة ملف الموسيقى. جرّب ملفًا آخر."); return }
        val videoItem = EditedMediaItem.Builder(MediaItem.fromUri(j.video))
            .setEffects(Effects(listOf(gain(j.origVol)), emptyList())).build()
        val mb = EditedMediaItem.Builder(MediaItem.fromUri(j.music))
            .setRemoveVideo(true)
            .setEffects(Effects(listOf(gain(j.musicVol)), emptyList()))
        if (musicDurUs > 0) mb.setDurationUs(musicDurUs)
        val vs = EditedMediaItemSequence.Builder(videoItem).build()
        val ms = EditedMediaItemSequence.Builder(mb.build()).setIsLooping(true).build()
        val out = newOut("mp4")
        startTransformer(Composition.Builder(vs, ms).build(), out, intermediateEncoder(info), MimeTypes.VIDEO_H264) {
            Bus.job.value = JobUi.Done(out.absolutePath, Kind.VIDEO)
            finish("اكتمل الدمج", "افتح منتاجي لمعاينة النتيجة")
        }
    }

    // ---------- cutting ----------

    private fun clipped(uri: Uri, s: Seg, removeVideo: Boolean): EditedMediaItem {
        val mi = MediaItem.Builder().setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(s.startMs).setEndPositionMs(s.endMs).build()
            ).build()
        return EditedMediaItem.Builder(mi).setRemoveVideo(removeVideo).build()
    }

    private fun runVideoCut(video: Uri, keep: List<Seg>, kind: Kind, note: String) {
        val info = readVideoInfo(this, video)
        if (keep.isEmpty()) { fail("لا يوجد جزء متبقٍ بعد القص. عدّل الأقسام المحددة."); return }
        val items = keep.map { clipped(video, it, false) }
        val seq = EditedMediaItemSequence.Builder(items).build()
        val out = newOut("mp4")
        startTransformer(Composition.Builder(seq).build(), out, intermediateEncoder(info), MimeTypes.VIDEO_H264) {
            Bus.job.value = JobUi.Done(out.absolutePath, kind, note)
            finish("اكتمل القص", "افتح منتاجي لمعاينة النتيجة")
        }
    }

    private fun runSilence(j: Job.Silence) {
        val dur = readDurationMs(this, j.video)
        thread {
            val res = AudioAnalysis.analyze(this, j.video, true, { cancelled }) { p ->
                handler.post { if (!cancelled) {
                    Bus.job.value = JobUi.Running("جارٍ تحليل الصوت لاكتشاف الصمت", p)
                    notify(buildNotification("جارٍ تحليل الصوت لاكتشاف الصمت", p, false))
                } }
            }
            postJob {
                if (cancelled) return@postJob
                if (res == null) { fail("تعذّر تحليل الصوت. تأكد أن الفيديو يحتوي على مسار صوت."); return@postJob }
                val d = if (dur > 0) dur else res.durationMs
                val keep = AudioAnalysis.speechSegments(res, d, j.strength, j.minSilenceMs, j.padMs)
                val kept = keep.sumOf { it.endMs - it.startMs }
                val removed = d - kept
                if (keep.isEmpty()) { fail("الفيديو كله يبدو صامتًا بهذه الإعدادات. خفّف قوة الإزالة."); return@postJob }
                if (removed < 300) { fail("لم يُعثر على صمت يستحق الحذف. ارفع قوة الإزالة أو قلّل أقل مدة للصمت."); return@postJob }
                val gaps = keep.size - 1
                val note = "تم حذف ${removed / 1000} ثانية من الصمت (حوالي ${if (gaps < 0) 0 else gaps + 1} مقطع متبقٍ)."
                Bus.job.value = JobUi.Running(label, 0)
                try { runVideoCut(j.video, keep, Kind.VIDEO, note) } catch (e: Exception) { fail("تعذّر بدء القص (${e.javaClass.simpleName}).") }
            }
        }
    }

    // ---------- echo on one range ----------

    private fun runEchoRange(j: Job.EchoRange) {
        if (hasAudioTrack(this, j.video) == false) { fail("هذا الفيديو لا يحتوي على صوت."); return }
        val dur = readDurationMs(this, j.video)
        val s = j.startMs.coerceAtLeast(0)
        val e = if (dur > 0) j.endMs.coerceAtMost(dur) else j.endMs
        if (e - s < 100) { fail("المقطع المحدد قصير جدًا. وسّع البداية والنهاية."); return }
        val info = readVideoInfo(this, j.video)
        val items = ArrayList<EditedMediaItem>()
        if (s > 50) items.add(clipped(j.video, Seg(0, s), true))
        val mid = EditedMediaItem.Builder(
            MediaItem.Builder().setUri(j.video).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(s).setEndPositionMs(e).build()
            ).build()
        ).setRemoveVideo(true)
            .setEffects(Effects(listOf(FxProcessor(j.fx.copy(), true)), emptyList())).build()
        items.add(mid)
        if (dur > 0 && dur - e > 50) items.add(clipped(j.video, Seg(e, dur), true))
        val audioSeq = EditedMediaItemSequence.Builder(items).build()
        val videoSeq = EditedMediaItemSequence.Builder(EditedMediaItem.Builder(MediaItem.fromUri(j.video)).build()).build()
        val out = newOut("mp4")
        startTransformer(Composition.Builder(videoSeq, audioSeq).build(), out, intermediateEncoder(info), MimeTypes.VIDEO_H264) {
            Bus.job.value = JobUi.Done(out.absolutePath, Kind.VIDEO, "الصدى من ${s / 1000} إلى ${e / 1000} ثانية، وباقي الصوت كما هو.")
            finish("اكتمل الصدى", "افتح منتاجي لمعاينة النتيجة")
        }
    }

    // ---------- مؤثرات صوتية على مناطق من الفيديو ----------

    private fun runFxRegions(j: Job.FxRegions) {
        if (hasAudioTrack(this, j.video) == false) { fail("هذا الفيديو لا يحتوي على صوت."); return }
        val dur = readDurationMs(this, j.video)
        val regs = j.regions.filter { it.endMs - it.startMs >= 100 }.sortedBy { it.startMs }
        if (regs.isEmpty()) { fail("حدد منطقة واحدة على الأقل، ومدة كل منطقة ١٠٠ مللي ثانية على الأقل."); return }
        val info = readVideoInfo(this, j.video)
        val items = ArrayList<EditedMediaItem>()
        var pos = 0L
        for (r in regs) {
            val s = r.startMs.coerceAtLeast(pos)
            val e = if (dur > 0) r.endMs.coerceAtMost(dur) else r.endMs
            if (e - s < 100) continue
            if (s - pos > 50) items.add(clipped(j.video, Seg(pos, s), true))
            val mid = EditedMediaItem.Builder(
                MediaItem.Builder().setUri(j.video).setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(s).setEndPositionMs(e).build()
                ).build()
            ).setRemoveVideo(true)
                .setEffects(Effects(listOf(RangeFxProcessor(r.fx.copy(), e - s)), emptyList())).build()
            items.add(mid)
            pos = e
        }
        if (dur > 0 && dur - pos > 50) items.add(clipped(j.video, Seg(pos, dur), true))
        if (items.isEmpty()) { fail("المناطق المحددة خارج مدة الفيديو."); return }
        val audioSeq = EditedMediaItemSequence.Builder(items).build()
        val videoSeq = EditedMediaItemSequence.Builder(EditedMediaItem.Builder(MediaItem.fromUri(j.video)).build()).build()
        val out = newOut("mp4")
        startTransformer(Composition.Builder(videoSeq, audioSeq).build(), out, intermediateEncoder(info), MimeTypes.VIDEO_H264) {
            Bus.job.value = JobUi.Done(out.absolutePath, Kind.VIDEO, "${regs.size} منطقة بمؤثراتها، وباقي الصوت كما هو.")
            finish("اكتملت المؤثرات", "افتح منتاجي لمعاينة النتيجة")
        }
    }

    // ---------- audio enhancement ----------

    private fun runEnhance(j: Job.Enhance) {
        if (hasAudioTrack(this, j.uri) == false) { fail("هذا الملف لا يحتوي على صوت. اختر ملفًا فيه صوت."); return }
        val note = "المستوى رُفع إلى ${j.params.targetDb.toInt()} ديسيبل، مع تنقية الصوت وتوحيد حدته."
        if (j.isVideo) {
            val info = readVideoInfo(this, j.uri)
            val item = EditedMediaItem.Builder(MediaItem.fromUri(j.uri))
                .setEffects(Effects(listOf(EnhanceProcessor(j.params.copy())), emptyList())).build()
            val out = newOut("mp4")
            startTransformer(Composition.Builder(EditedMediaItemSequence.Builder(item).build()).build(), out, intermediateEncoder(info), MimeTypes.VIDEO_H264) {
                Bus.job.value = JobUi.Done(out.absolutePath, Kind.VIDEO, note)
                finish("اكتمل تحسين الصوت", "افتح منتاجي لمعاينة النتيجة")
            }
        } else {
            val item = EditedMediaItem.Builder(MediaItem.fromUri(j.uri)).setRemoveVideo(true)
                .setEffects(Effects(listOf(EnhanceProcessor(j.params.copy())), emptyList())).build()
            val out = newOut("m4a")
            startTransformer(Composition.Builder(EditedMediaItemSequence.Builder(item).build()).build(), out, audioEncoder(), null) {
                Bus.job.value = JobUi.Done(out.absolutePath, Kind.AUDIO, note)
                finish("اكتمل تحسين الصوت", "افتح منتاجي للاستماع إلى النتيجة")
            }
        }
    }

    // ---------- studio save ----------

    /** تسجيل خام: معدل العينة وعدد القنوات وعمق البت، والبيانات متشابكة. */
    class WavData(val rate: Int, val channels: Int, val bits: Int, val data: FloatArray)

    /** يقرأ WAV 16 أو 24 بت، أحادي أو ستيريو، كما يكتبه المسجل. */
    private fun readWav(f: File): WavData {
        var rate = 48000
        var ch = 1
        var bits = 16
        var res = FloatArray(0)
        RandomAccessFile(f, "r").use { raf ->
            val head = ByteArray(12)
            raf.readFully(head)
            while (raf.filePointer < raf.length() - 8) {
                val id = ByteArray(4); raf.readFully(id)
                val size = java.nio.ByteBuffer.wrap(ByteArray(4).also { raf.readFully(it) })
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).int
                val name = String(id)
                if (name == "fmt ") {
                    val bb = java.nio.ByteBuffer.wrap(ByteArray(size).also { raf.readFully(it) })
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    bb.short; ch = bb.short.toInt().coerceAtLeast(1); rate = bb.int; bb.int
                    bb.short; bits = bb.short.toInt().coerceAtLeast(16)
                } else if (name == "data") {
                    val len = minOf(size.toLong(), raf.length() - raf.filePointer).toInt()
                    val bytes = ByteArray(len); raf.readFully(bytes)
                    val step = if (bits >= 24) 3 else 2
                    val count = len / step
                    res = FloatArray(count)
                    for (i in 0 until count) {
                        val o = i * step
                        res[i] = if (step == 3) {
                            val v = (bytes[o].toInt() and 0xff) or ((bytes[o + 1].toInt() and 0xff) shl 8) or
                                (bytes[o + 2].toInt() shl 16)
                            v / 8388608f
                        } else {
                            (((bytes[o + 1].toInt() shl 8) or (bytes[o].toInt() and 0xff)).toShort()) / 32768f
                        }
                    }
                    return WavData(rate, ch, if (step == 3) 24 else 16, res)
                } else {
                    raf.seek(raf.filePointer + size)
                }
            }
        }
        return WavData(rate, ch, bits, res)
    }

    private fun writeWav(out: File, rate: Int, channels: Int, bits: Int, data: FloatArray) {
        val step = if (bits == 24) 3 else 2
        val dataBytes = data.size * step
        RandomAccessFile(out, "rw").use { raf ->
            val blockAlign = channels * step
            val hdr = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            hdr.put("RIFF".toByteArray()); hdr.putInt(36 + dataBytes); hdr.put("WAVE".toByteArray())
            hdr.put("fmt ".toByteArray()); hdr.putInt(16); hdr.putShort(1); hdr.putShort(channels.toShort())
            hdr.putInt(rate); hdr.putInt(rate * blockAlign); hdr.putShort(blockAlign.toShort()); hdr.putShort(bits.toShort())
            hdr.put("data".toByteArray()); hdr.putInt(dataBytes)
            raf.write(hdr.array())
            val bytes = ByteArray(dataBytes)
            var o = 0
            for (v0 in data) {
                val v = v0.coerceIn(-1f, 1f)
                if (step == 3) {
                    val smp = (v * 8388607f).toInt()
                    bytes[o] = (smp and 0xff).toByte(); bytes[o + 1] = ((smp shr 8) and 0xff).toByte()
                    bytes[o + 2] = ((smp shr 16) and 0xff).toByte()
                } else {
                    val smp = (v * 32767f).toInt().coerceIn(-32768, 32767)
                    bytes[o] = (smp and 0xff).toByte(); bytes[o + 1] = ((smp shr 8) and 0xff).toByte()
                }
                o += step
            }
            raf.write(bytes)
        }
    }

    /** يمرّر التسجيل الخام على سلسلة المؤثرات ويكتبه WAV بنفس معدل العينة والقنوات والعمق. */
    private fun renderStudio(src: File, fx: StudioFx, out: File): WavData {
        val wav = readWav(src)
        val ch = wav.channels.coerceAtLeast(1)
        val frames = wav.data.size / ch
        val tailFrames = (fx.tailMs() * wav.rate / 1000).toInt()
        val total = frames + tailFrames
        val buf = FloatArray(total * ch)
        System.arraycopy(wav.data, 0, buf, 0, wav.data.size)
        val chain = LiveChain(fx, wav.rate, ch)
        var k = 0
        while (k < total && !cancelled) {
            val n = minOf(4096, total - k)
            val block = FloatArray(n * ch)
            System.arraycopy(buf, k * ch, block, 0, n * ch)
            chain.process(block, n)
            System.arraycopy(block, 0, buf, k * ch, n * ch)
            k += n
        }
        writeWav(out, wav.rate, ch, wav.bits, buf)
        return WavData(wav.rate, ch, wav.bits, buf)
    }

    private fun runStudioSave(j: Job.StudioSave) {
        val src = File(j.dryPath)
        if (!src.exists()) { fail("ملف التسجيل غير موجود. سجّل من جديد."); return }
        val out = newOut("wav")
        thread {
            try {
                if (readWav(src).data.isEmpty()) { handler.post { fail("التسجيل فاضي. سجّل من جديد.") }; return@thread }
                val rendered = renderStudio(src, j.fx, out)
                if (cancelled) { handler.post { fail("تم إلغاء الحفظ.") }; return@thread }
                // لو المستخدم اختار M4A، بيتحوّل بعد المعالجة بنفس معدل العينة والقنوات.
                var toSave = out
                val p = j.params
                if (p != null) {
                    val conv = newOut(p.format)
                    AudioConvert.convert(this, Uri.fromFile(out), conv, p, { cancelled }) { }
                    toSave = conv
                }
                val ext = toSave.extension.ifEmpty { "wav" }
                val mime = when (ext) { "wav" -> "audio/x-wav"; "m4a", "mp4" -> "audio/mp4"; else -> "audio/mpeg" }
                val name = j.name.replace(Regex("[\\\\/:*?\"<>|\n\r]"), " ").trim().ifEmpty { "منتاجي" } +
                    "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + "." + ext
                val note = "${j.fx.summary()} · ${rendered.rate / 1000} كيلوهرتز · " +
                    (if (rendered.channels == 2) "ستيريو" else "مونو") + " · ${rendered.bits} بت"
                val (disp, uri) = saveToStore(toSave, Kind.AUDIO, name, mime, j.name, note)
                Projects.add(this, uri?.toString() ?: "", disp, Kind.AUDIO, "تسجيل الاستوديو", note)
                handler.post {
                    Bus.job.value = JobUi.Saved(disp, Kind.AUDIO, uri?.toString() ?: "")
                    finish("تم حفظ التسجيل", "المجلد: Music/Montajee")
                }
            } catch (e: Exception) {
                CrashReporter.log(this, "studioSave", e)
                handler.post { fail("تعذّر حفظ التسجيل (${e.javaClass.simpleName}).") }
            }
        }
    }

    /** يرندر التسجيل بالمؤثرات ويتركه في ملف مؤقت، ثم يمر على المعاينة والتصدير العاديين. */
    private fun runStudioRender(j: Job.StudioRender) {
        val src = File(j.dryPath)
        if (!src.exists()) { fail("ملف التسجيل غير موجود. سجّل من جديد."); return }
        val out = newOut("wav")
        thread {
            try {
                if (readWav(src).data.isEmpty()) { handler.post { fail("التسجيل فاضي. سجّل من جديد.") }; return@thread }
                renderStudio(src, j.fx, out)
                handler.post {
                    Bus.job.value = JobUi.Done(out.absolutePath, Kind.AUDIO, "التسجيل جاهز بالمؤثرات: ${j.fx.summary()}")
                    finish("تم تجهيز التسجيل", "افتح منتاجي للمعاينة أو التصدير")
                }
            } catch (e: Exception) {
                CrashReporter.log(this, "studioRender", e)
                handler.post { fail("تعذّر تجهيز التسجيل (${e.javaClass.simpleName}).") }
            }
        }
    }

    // ---------- audio editor tools ----------

    private fun toolLabel(kind: String): String = when (kind) {
        "delete" -> "حذف مقطع"; "trim" -> "قص"; "silence" -> "إدراج صمت"
        "fadein" -> "ظهور تدريجي"; "fadeout" -> "اختفاء تدريجي"
        "normalize" -> "تسوية المستوى"; "amplify" -> "تضخيم"
        "compress" -> "كومبريسور"; "eq" -> "معادل ١٠ ترددات"
        "pitch" -> "تغيير الطبقة"; "speed" -> "تغيير السرعة"; "tempo" -> "تغيير الإيقاع"
        "echo" -> "إيكو"; "reverb" -> "ريفيرب"; "vocoder" -> "فوكودر"
        "dererverb" -> "إزالة الريفيرب"; "clean" -> "منظف الصوت"
        "mono" -> "تحويل لمونو"; "stereo" -> "تحويل لستيريو"
        "muteL" -> "كتم اليسار"; "muteR" -> "كتم اليمين"
        "append" -> "إلحاق ملف"; "mix" -> "دمج مع ملف"
        else -> "تحرير الصوت"
    }

    /** يضمن ملف WAV للتحرير: لو الملف مش WAV بيتحوّل لنسخة WAV مؤقتة، والأصل مش بيتلمس. */
    private fun ensureWav(uri: Uri): File {
        val p = uri.path ?: ""
        if (uri.scheme == "file" && p.endsWith(".wav", true)) {
            val f = File(p)
            if (f.exists()) return f
        }
        val out = newOut("wav")
        AudioConvert.convert(this, uri, out, ConvertParams("wav", 1411, 44100, false), { cancelled }) { }
        return out
    }

    private fun runAudioTool(j: Job.AudioTool) {
        thread {
            try {
                val srcFile = ensureWav(Uri.parse(j.path))
                val src = WavIo.read(srcFile)
                if (src.frames == 0) { handler.post { fail("الملف فاضي أو مش مقروء. جرّب ملفًا آخر.") }; return@thread }
                val other = j.params.extraPath?.let { p ->
                    val f = File(p)
                    if (f.exists()) WavIo.read(f) else null
                }
                val result = AudioTools.apply(src, j.params, other)
                if (result.frames == 0) { handler.post { fail("النتيجة فاضية. عدّل التحديد وحاول تاني.") }; return@thread }
                val out = newOut("wav")
                WavIo.write(out, result)
                val note = "${toolLabel(j.params.kind)}. المدة الجديدة: ${result.durationMs() / 1000} ثانية."
                handler.post {
                    Bus.job.value = JobUi.Done(out.absolutePath, Kind.AUDIO, note)
                    finish("تم تعديل الصوت", "افتح منتاجي لمعاينة النتيجة")
                }
            } catch (e: Exception) {
                CrashReporter.log(this, "audioTool", e)
                handler.post { fail("تعذّر تنفيذ الأداة (${e.javaClass.simpleName}). جرّب ملفًا آخر.") }
            }
        }
    }

    // ---------- speed ----------
    private fun runSpeed(j: Job.Speed) {
        val info = readVideoInfo(this, j.video)
        val rate = j.rate.coerceIn(0.25f, 4f)
        val sonic = SonicAudioProcessor().apply { setSpeed(rate); setPitch(1f) }
        val item = EditedMediaItem.Builder(MediaItem.fromUri(j.video))
            .setEffects(Effects(listOf(sonic), listOf(SpeedChangeEffect(rate))))
            .build()
        val out = newOut("mp4")
        startTransformer(Composition.Builder(EditedMediaItemSequence.Builder(item).build()).build(), out, intermediateEncoder(info), MimeTypes.VIDEO_H264) {
            Bus.job.value = JobUi.Done(out.absolutePath, Kind.VIDEO, "السرعة ${rate}×، والصوت متزامن مع الصورة.")
            finish("اكتمل التعديل", "افتح منتاجي لمعاينة النتيجة")
        }
    }

    // ---------- video from images ----------

    private fun runImagesToVideo(j: Job.ImagesToVideo) {
        if (j.images.isEmpty()) { fail("اختر صورة واحدة على الأقل."); return }
        val perMs = j.perImageMs.coerceIn(500L, 20000L)
        val items = j.images.map { u ->
            EditedMediaItem.Builder(MediaItem.fromUri(u))
                .setDurationUs(perMs * 1000L)
                .setFrameRate(30)
                .setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(j.width, j.height, Presentation.LAYOUT_SCALE_TO_FIT))))
                .build()
        }
        val vs = EditedMediaItemSequence.Builder(items).build()
        val comp = if (j.audio != null) {
            val d = readDurationMs(this, j.audio) * 1000L
            val aud = EditedMediaItem.Builder(MediaItem.fromUri(j.audio)).setRemoveVideo(true)
            if (d > 0) aud.setDurationUs(d)
            val asq = EditedMediaItemSequence.Builder(aud.build()).setIsLooping(true).build()
            Composition.Builder(vs, asq).build()
        } else Composition.Builder(vs).build()
        val px = j.width.toLong() * j.height
        val br = (px * 30 * 0.16).toLong().coerceIn(2_000_000L, 60_000_000L).toInt()
        val enc = DefaultEncoderFactory.Builder(this)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(br).build())
            .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(192_000).build())
            .setEnableFallback(true).build()
        val out = newOut("mp4")
        startTransformer(comp, out, enc, MimeTypes.VIDEO_H264) {
            val secs = (perMs * j.images.size) / 1000
            Bus.job.value = JobUi.Done(out.absolutePath, Kind.VIDEO, "${j.images.size} صورة، حوالي $secs ثانية.")
            finish("اكتمل إنشاء الفيديو", "افتح منتاجي لمعاينة النتيجة")
        }
    }

    // ---------- forbidden word: silence, tone or cut ----------

    private fun runMuteRange(j: Job.MuteRange) {
        val dur = readDurationMs(this, j.video)
        val s = j.startMs.coerceAtLeast(0)
        val e = if (dur > 0) j.endMs.coerceAtMost(dur) else j.endMs
        if (e - s < 100) { fail("المقطع المحدد قصير جدًا. وسّع البداية والنهاية."); return }
        if (j.method == 2) {
            val keep = ArrayList<Seg>()
            if (s > 50) keep.add(Seg(0, s))
            if (dur > 0 && dur - e > 50) keep.add(Seg(e, dur))
            if (keep.isEmpty()) { fail("هذا الاختيار يحذف الفيديو كله. قلّل المقطع المحدد."); return }
            runVideoCut(j.video, keep, Kind.VIDEO, "حُذف المقطع من ${s / 1000} إلى ${e / 1000} ثانية.")
            return
        }
        if (hasAudioTrack(this, j.video) == false) { fail("هذا الفيديو لا يحتوي على صوت."); return }
        val info = readVideoInfo(this, j.video)
        val items = ArrayList<EditedMediaItem>()
        if (s > 50) items.add(clipped(j.video, Seg(0, s), true))
        val proc: AudioProcessor = if (j.method == 1) BeepProcessor(j.strength) else MuteProcessor(j.strength)
        val mid = EditedMediaItem.Builder(
            MediaItem.Builder().setUri(j.video).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(s).setEndPositionMs(e).build()
            ).build()
        ).setRemoveVideo(true).setEffects(Effects(listOf(proc), emptyList())).build()
        items.add(mid)
        if (dur > 0 && dur - e > 50) items.add(clipped(j.video, Seg(e, dur), true))
        val audioSeq = EditedMediaItemSequence.Builder(items).build()
        val videoSeq = EditedMediaItemSequence.Builder(EditedMediaItem.Builder(MediaItem.fromUri(j.video)).build()).build()
        val out = newOut("mp4")
        startTransformer(Composition.Builder(videoSeq, audioSeq).build(), out, intermediateEncoder(info), MimeTypes.VIDEO_H264) {
            val what = if (j.method == 1) "غُطّي المقطع بنغمة" else "أُسكت المقطع"
            Bus.job.value = JobUi.Done(out.absolutePath, Kind.VIDEO, "$what من ${s / 1000} إلى ${e / 1000} ثانية، وباقي الصوت كما هو.")
            finish("اكتمل الحذف", "افتح منتاجي لمعاينة النتيجة")
        }
    }

    // ---------- captions burned in ----------

    private fun runCaptions(j: Job.Captions) {
        if (j.lines.isEmpty()) { fail("أضف سطرًا واحدًا على الأقل."); return }
        val info = readVideoInfo(this, j.video)
        val h = info?.height ?: 1080
        val w = info?.width ?: 1920
        val px = (h * (j.sizePct.coerceIn(2f, 20f) / 100f)).toInt().coerceIn(12, maxOf(12, h / 3))
        val overlay = TimedCaptionOverlay(j.lines, j.color, px, w, j.anchorX, j.anchorY)
        val item = EditedMediaItem.Builder(MediaItem.fromUri(j.video))
            .setEffects(Effects(emptyList(), listOf(OverlayEffect(listOf<TextureOverlay>(overlay))))).build()
        val out = newOut("mp4")
        startTransformer(Composition.Builder(EditedMediaItemSequence.Builder(item).build()).build(), out, intermediateEncoder(info), MimeTypes.VIDEO_H264) {
            Bus.job.value = JobUi.Done(out.absolutePath, Kind.VIDEO, "${j.lines.size} سطرًا مطبوعًا على الفيديو.")
            finish("اكتمل طبع النص", "افتح منتاجي لمعاينة النتيجة")
        }
    }

    // ---------- format conversion ----------

    private fun runConvert(j: Job.ConvertAudio) {
        val out = newOut(j.params.format)
        thread {
            try {
                AudioConvert.convert(this, j.audio, out, j.params, { cancelled }) { p ->
                    handler.post { if (!cancelled) {
                        Bus.job.value = JobUi.Running(label, p)
                        notify(buildNotification(label, p, false))
                    } }
                }
                handler.post {
                    if (cancelled) return@post
                    val note = "${j.params.format.uppercase()} · ${j.params.bitrateKbps} kbps · ${j.params.sampleRate / 1000} كيلوهرتز · ${if (j.params.mono) "أحادي" else "ستيريو"}"
                    Bus.job.value = JobUi.Done(out.absolutePath, Kind.AUDIO, note)
                    finish("اكتمل التحويل", "افتح منتاجي للاستماع إلى النتيجة")
                }
            } catch (e: Throwable) {
                CrashReporter.log(this, "convert", e)
                handler.post { if (!cancelled) fail(e.message ?: "تعذّر تحويل الصيغة.") }
            }
        }
    }

    // ---------- merge ----------

    private fun runMerge(j: Job.Merge) {
        if (j.clips.size < 2) { fail("اختر مقطعين على الأقل."); return }
        val first = readVideoInfo(this, j.clips.first())
        val w = first?.width ?: 1920
        val h = first?.height ?: 1080
        var anyAudio = false
        var anySilent = false
        val items = j.clips.mapIndexed { idx, u ->
            val info = if (idx == 0) first else readVideoInfo(this, u)
            when (hasAudioTrack(this, u)) { false -> anySilent = true; true -> anyAudio = true; null -> anyAudio = true }
            val vfx = mutableListOf<Effect>()
            if (info != null && (info.width != w || info.height != h)) {
                vfx += Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT)
            }
            EditedMediaItem.Builder(MediaItem.fromUri(u)).setEffects(Effects(emptyList(), vfx)).build()
        }
        val cb = Composition.Builder(EditedMediaItemSequence.Builder(items).build())
        // A clip without sound would otherwise break the join; fill it with silence.
        if (anySilent && anyAudio) cb.experimentalSetForceAudioTrack(true)
        val out = newOut("mp4")
        startTransformer(cb.build(), out, intermediateEncoder(first), MimeTypes.VIDEO_H264) {
            Bus.job.value = JobUi.Done(out.absolutePath, Kind.VIDEO)
            finish("اكتمل الدمج", "افتح منتاجي لمعاينة النتيجة")
        }
    }

    // ---------- final export ----------

    private fun runExport(j: Job.Export) {
        val info = readVideoInfo(this, j.video)
        val fx = mutableListOf<Effect>()
        var w = info?.width ?: 1920; var h = info?.height ?: 1080
        if (info != null && j.shortSide > 0 && j.shortSide != info.shortSide) {
            fx += Presentation.createForShortSide(j.shortSide)
            val scale = j.shortSide.toFloat() / info.shortSide
            w = (info.width * scale).toInt(); h = (info.height * scale).toInt()
        }
        val srcFps = info?.fps ?: 30
        var fps = srcFps
        if (j.fps in 1 until srcFps) { fx += FrameDropEffect.createDefaultFrameDropEffect(j.fps.toFloat()); fps = j.fps }
        val hevc = j.mime == MimeTypes.VIDEO_H265
        val br = (w.toLong() * h * fps * j.bitsPerPixel * (if (hevc) 0.65 else 1.0)).toLong()
            .coerceIn(1_000_000L, 120_000_000L).toInt()
        val enc = DefaultEncoderFactory.Builder(this)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(br).build())
            .setEnableFallback(true).build()
        val item = EditedMediaItem.Builder(MediaItem.fromUri(j.video)).setEffects(Effects(emptyList(), fx)).build()
        val seq = EditedMediaItemSequence.Builder(item).build()
        val out = newOut("mp4")
        startTransformer(Composition.Builder(seq).build(), out, enc, j.mime) {
            notify(buildNotification("جارٍ حفظ الفيديو في المعرض", 0, true))
            Bus.job.value = JobUi.Running("جارٍ حفظ الفيديو في المعرض", 100)
            thread {
                try {
                    val safe = j.title.trim().replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), " ").trim().ifEmpty { "Montajee" }
                    val name = safe.take(60) + "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
                    val (disp, uri) = saveToStore(out, Kind.VIDEO, name, "video/mp4", j.title.trim(), j.details.trim())
                    Projects.add(this, uri?.toString() ?: "", disp, Kind.VIDEO, toolName, settingsText)
                    handler.post {
                        Bus.job.value = JobUi.Saved(disp, Kind.VIDEO, uri?.toString() ?: "")
                        finish("تم حفظ الفيديو", "المجلد: Movies/Montajee")
                    }
                } catch (e: Exception) {
                    handler.post { fail("تعذّر حفظ الفيديو (${e.javaClass.simpleName}).") }
                }
            }
        }
    }

    // ---------- audio ----------

    private fun audioEncoder() = DefaultEncoderFactory.Builder(this)
        .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(192_000).build())
        .build()

    private fun runVideoDenoise(j: Job.VideoDenoise) {
        if (hasAudioTrack(this, j.video) == false) { fail("هذا الفيديو لا يحتوي على صوت. اختر فيديو فيه مسار صوتي."); return }
        val info = readVideoInfo(this, j.video)
        val item = EditedMediaItem.Builder(MediaItem.fromUri(j.video))
            .setEffects(Effects(listOf(DenoiseProcessor(j.params.copy().also { it.enabled = true })), emptyList())).build()
        val out = newOut("mp4")
        startTransformer(Composition.Builder(EditedMediaItemSequence.Builder(item).build()).build(), out, intermediateEncoder(info), MimeTypes.VIDEO_H264) {
            Bus.job.value = JobUi.Done(out.absolutePath, Kind.VIDEO)
            finish("اكتملت إزالة الضوضاء", "افتح منتاجي لمعاينة النتيجة")
        }
    }

    private fun runAudioDenoise(j: Job.AudioDenoise) {
        if (hasAudioTrack(this, j.audio) == false) { fail("هذا الملف لا يحتوي على صوت. اختر ملفًا آخر."); return }
        val item = EditedMediaItem.Builder(MediaItem.fromUri(j.audio)).setRemoveVideo(true)
            .setEffects(Effects(listOf(DenoiseProcessor(j.params.copy().also { it.enabled = true })), emptyList())).build()
        val out = newOut("m4a")
        startTransformer(Composition.Builder(EditedMediaItemSequence.Builder(item).build()).build(), out, audioEncoder(), null) {
            Bus.job.value = JobUi.Done(out.absolutePath, Kind.AUDIO)
            finish("اكتملت إزالة الضوضاء", "افتح منتاجي للاستماع إلى النتيجة")
        }
    }

    private fun runImageToVideo(j: Job.ImageToVideo) {
        if (hasAudioTrack(this, j.audio) == false) { fail("هذا الملف لا يحتوي على صوت. اختر ملفًا آخر."); return }
        val durUs = readDurationMs(this, j.audio) * 1000L
        if (durUs <= 0) { fail("تعذّر قراءة مدة الملف الصوتي."); return }
        val img = EditedMediaItem.Builder(MediaItem.fromUri(j.image))
            .setDurationUs(durUs).setFrameRate(30)
            .setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(j.width, j.height, Presentation.LAYOUT_SCALE_TO_FIT))))
            .build()
        val aud = EditedMediaItem.Builder(MediaItem.fromUri(j.audio)).setRemoveVideo(true).setDurationUs(durUs).build()
        val vs = EditedMediaItemSequence.Builder(img).build()
        val asq = EditedMediaItemSequence.Builder(aud).build()
        val enc = DefaultEncoderFactory.Builder(this)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(6_000_000).build())
            .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(192_000).build())
            .setEnableFallback(true).build()
        val out = newOut("mp4")
        startTransformer(Composition.Builder(vs, asq).build(), out, enc, MimeTypes.VIDEO_H264) {
            Bus.job.value = JobUi.Done(out.absolutePath, Kind.VIDEO)
            finish("اكتمل إنشاء الفيديو", "افتح منتاجي لمعاينة النتيجة")
        }
    }

    private fun runAudioFx(j: Job.AudioFx) {
        if (hasAudioTrack(this, j.audio) == false) { fail("هذا الملف لا يحتوي على صوت. اختر ملفًا آخر."); return }
        val item = EditedMediaItem.Builder(MediaItem.fromUri(j.audio)).setRemoveVideo(true)
            .setEffects(Effects(listOf(FxProcessor(j.fx.copy(), true)), emptyList())).build()
        val out = newOut("m4a")
        startTransformer(Composition.Builder(EditedMediaItemSequence.Builder(item).build()).build(), out, audioEncoder(), null) {
            Bus.job.value = JobUi.Done(out.absolutePath, Kind.AUDIO)
            finish("اكتملت المعالجة", "افتح منتاجي للاستماع إلى النتيجة")
        }
    }

    private fun runAudioCut(j: Job.AudioCut) {
        if (hasAudioTrack(this, j.audio) == false) { fail("هذا الملف لا يحتوي على صوت. اختر ملفًا آخر."); return }
        val items = if (j.keep == null) {
            listOf(EditedMediaItem.Builder(MediaItem.fromUri(j.audio)).setRemoveVideo(true).build())
        } else {
            if (j.keep.isEmpty()) { fail("لا يوجد جزء متبقٍ بعد القص."); return }
            j.keep.map { clipped(j.audio, it, true) }
        }
        val out = newOut("m4a")
        startTransformer(Composition.Builder(EditedMediaItemSequence.Builder(items).build()).build(), out, audioEncoder(), null) {
            Bus.job.value = JobUi.Done(out.absolutePath, Kind.AUDIO)
            finish("اكتملت المعالجة", "افتح منتاجي للاستماع إلى النتيجة")
        }
    }

    private fun runSaveAudio(j: Job.SaveAudio) {
        val src = File(j.path)
        thread {
            try {
                // The save screen's format and quality are applied here, before anything is written.
                var toSave = src
                val p = j.params
                if (p != null) {
                    val out = newOut(p.format)
                    AudioConvert.convert(this, Uri.fromFile(src), out, p, { cancelled }) { }
                    toSave = out
                }
                val ext = toSave.extension.ifEmpty { "m4a" }
                val mime = when (ext) { "wav" -> "audio/x-wav"; "m4a", "mp4" -> "audio/mp4"; else -> "audio/mpeg" }
                val name = j.displayName.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), " ").trim().ifEmpty { "Montajee" } +
                    "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + "." + ext
                val (disp, uri) = saveToStore(toSave, Kind.AUDIO, name, mime, j.displayName, null)
                Projects.add(this, uri?.toString() ?: "", disp, Kind.AUDIO, toolName, settingsText)
                handler.post { Bus.job.value = JobUi.Saved(disp, Kind.AUDIO, uri?.toString() ?: ""); finish("تم حفظ الصوت", "المجلد: Music/Montajee") }
            } catch (e: Exception) {
                handler.post { fail("تعذّر حفظ الصوت (${e.javaClass.simpleName}).") }
            }
        }
    }

    // ---------- transformer plumbing ----------

    private fun startTransformer(
        composition: Composition, out: File, enc: DefaultEncoderFactory, videoMime: String?, onDone: () -> Unit,
    ) {
        // Media3 records the Looper of the thread that builds the Transformer and rejects every call
        // from any other thread. Keep that Looper and send every later call back to it.
        val appLooper = Looper.myLooper() ?: Looper.getMainLooper()
        val b = Transformer.Builder(this)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(enc)
        if (videoMime != null) b.setVideoMimeType(videoMime)
        val t = b.addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                polling = false
                if (!cancelled) onDone()
            }

            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                polling = false
                out.delete()
                if (!cancelled) fail("تعذّرت المعالجة (رمز ${exportException.errorCodeName}). جرّب ملفًا آخر أو دقة أقل.")
            }
        }).build()
        transformer = t
        transformerLooper = appLooper
        t.start(composition, out.absolutePath)
        startPolling(t, appLooper)
    }

    /**
     * Reads progress on the Transformer's own Looper. Asking from any other thread throws inside
     * Media3 ("Transformer is accessed on the wrong thread"), which used to close the app mid-export.
     */
    private fun startPolling(t: Transformer, looper: Looper) {
        polling = true
        lastProgress = -1
        val holder = ProgressHolder()
        val h = Handler(looper)
        var misses = 0
        val r = object : Runnable {
            override fun run() {
                if (!polling) return
                try {
                    if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        misses = 0
                        val p = holder.progress.coerceIn(0, 100)
                        if (p != lastProgress) {
                            lastProgress = p
                            Bus.job.value = JobUi.Running(label, p)
                            notify(buildNotification(label, p, false))
                        }
                    }
                } catch (e: Throwable) {
                    // A refused progress query must never take the app down mid-export.
                    misses++
                    CrashReporter.log(this@JobService, "progressPoll", e)
                    if (misses > 20) { polling = false; return }
                }
                try { h.postDelayed(this, 500) } catch (_: Throwable) { }
            }
        }
        h.post(r)
    }

    private fun cancelJob() {
        cancelled = true
        polling = false
        Bus.job.value = JobUi.Idle
        // cancel() is a Transformer call too, so it goes back to the thread that built it.
        val stop = Runnable {
            try { transformer?.cancel() } catch (_: Throwable) {}
            outFile?.delete()
            releaseWakeLock()
            jobActive = false
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) { }
            stopSelf()
        }
        val l = transformerLooper
        when {
            l != null && l != Looper.myLooper() -> Handler(l).post(stop)
            l != null -> stop.run()
            else -> {
                val w = worker
                if (w != null) w.post(stop) else stop.run()
            }
        }
    }

    private fun fail(msg: String) {
        jobActive = false
        releaseWakeLock()
        Bus.job.value = JobUi.Failed(msg)
        finish("تعذّرت المعالجة", "افتح منتاجي للتفاصيل")
    }

    private fun finish(title: String, text: String) {
        jobActive = false
        releaseWakeLock()
        val n = try { NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title).setContentText(text)
            .setAutoCancel(true).setContentIntent(openAppIntent()).build() } catch (_: Throwable) { null }
        if (n != null) try { getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID + 1, n) } catch (_: Throwable) { }
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) { }
        stopSelf()
    }

    // ---------- MediaStore ----------

    private fun saveToStore(src: File, kind: Kind, name: String, mime: String, title: String?, details: String?): Pair<String, Uri?> {
        val folder = if (kind == Kind.VIDEO) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_MUSIC
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Montajee")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                if (!title.isNullOrEmpty()) put(MediaStore.MediaColumns.TITLE, title)
                if (kind == Kind.VIDEO && !details.isNullOrEmpty()) put(MediaStore.Video.VideoColumns.DESCRIPTION, details)
            }
            val coll = if (kind == Kind.VIDEO) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val uri = contentResolver.insert(coll, cv) ?: error("insert failed")
            try {
                contentResolver.openOutputStream(uri)!!.use { os -> src.inputStream().use { it.copyTo(os) } }
                contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                contentResolver.delete(uri, null, null); throw e
            }
            return "$folder/Montajee/$name" to uri
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(folder), "Montajee").apply { mkdirs() }
            val dst = File(dir, name)
            src.inputStream().use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
            MediaScannerConnection.scanFile(this, arrayOf(dst.absolutePath), arrayOf(mime), null)
            val shareUri = try {
                FileProvider.getUriForFile(this, "com.montajee.fileprovider", dst)
            } catch (e: Exception) { null }
            return "$folder/Montajee/$name" to shareUri
        }
    }

    // ---------- notification ----------

    private fun ensureChannel() {
        try {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "تقدم المعالجة", NotificationManager.IMPORTANCE_LOW))
            }
        } catch (t: Throwable) {
            CrashReporter.log(this, "ensureChannel", t)
        }
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildNotification(title: String, progress: Int, indeterminate: Boolean): Notification {
        val ci = PendingIntent.getService(
            this, 1, Intent(this, JobService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(if (indeterminate) "يرجى الانتظار" else "$progress٪")
            .setProgress(100, progress, indeterminate)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .addAction(0, "إلغاء", ci)
            .build()
    }

    private fun goForeground(n: Notification): Boolean {
        var last: Throwable? = null
        if (Build.VERSION.SDK_INT >= 29) {
            // Try the declared type first, then no type at all. Some devices reject one or both.
            val types = if (Build.VERSION.SDK_INT >= 35)
                intArrayOf(0x00002000, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, 0)
            else intArrayOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, 0)
            for (t in types) {
                try { ServiceCompat.startForeground(this, NOTIF_ID, n, t); return true } catch (e: Throwable) { last = e }
            }
        } else {
            try { startForeground(NOTIF_ID, n); return true } catch (e: Throwable) { last = e }
        }
        last?.let { CrashReporter.log(this, "fgs:sdk" + Build.VERSION.SDK_INT, it) }
        return false
    }

    private fun notify(n: Notification) {
        if (noFgs) return
        try { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n) } catch (_: Throwable) { }
    }

    override fun onDestroy() {
        polling = false
        jobActive = false
        releaseWakeLock()
        workerThread?.quitSafely()
        workerThread = null
        worker = null
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "montajee_progress"
        const val NOTIF_ID = 4101
        const val ACTION_RUN = "com.montajee.RUN"
        const val ACTION_CANCEL = "com.montajee.CANCEL"
        /** True when the last start came from startForegroundService, which sets a five second deadline. */
        @Volatile private var startedAsFgs = false
        /** True once the device refused the foreground service, so the next run skips it. */
        @Volatile private var skipFgs = false

        /** True while a job is running, so a second tap on save cannot start a second render. */
        @Volatile private var jobActive = false

        fun start(ctx: Context, job: Job): Boolean {
            if (jobActive || Bus.job.value is JobUi.Running) return false
            jobActive = true
            Bus.pending = job
            Bus.job.value = JobUi.Running("جارٍ التحضير", 0)
            val intent = Intent(ctx, JobService::class.java).setAction(ACTION_RUN)
            skipFgs = false
            startedAsFgs = false
            // Start as a plain service first: the user is inside the app, so Android allows it and
            // it leaves no five second deadline if the device then refuses the foreground promotion.
            try {
                ctx.startService(intent)
            } catch (e: Throwable) {
                try {
                    ctx.startForegroundService(intent)
                    startedAsFgs = true
                } catch (e2: Throwable) {
                    CrashReporter.log(ctx, "startJob", e2)
                    Bus.pending = null
                    jobActive = false
                    Bus.job.value = JobUi.Failed("تعذّر بدء المعالجة. افتح التطبيق وحاول مرة أخرى.")
                    return false
                }
            }
            return true
        }

        fun cancel(ctx: Context) {
            ctx.startService(Intent(ctx, JobService::class.java).setAction(ACTION_CANCEL))
        }
    }
}
