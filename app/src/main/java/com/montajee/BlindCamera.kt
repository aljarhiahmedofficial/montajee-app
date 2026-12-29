package com.montajee

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.Image
import android.media.MediaActionSound
import android.media.MediaScannerConnection
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * كاميرا الكفيف: توجيه صوتي كامل بدون شاشة.
 *
 * كل الحساب بيحصل على الجهاز: كشف الوش وكشف النص من ML Kit بنماذج مدمجة (بدون إنترنت وبدون مفاتيح)،
 * والكلام بالعربي عبر محرك الصوت الموجود على الجهاز. مفيش أي رفع لأي صورة أو صوت لأي سيرفر.
 */
@OptIn(ExperimentalGetImage::class)
class BlindCameraEngine(
    private val ctx: Context,
    private val owner: LifecycleOwner,
    private val setup: CamSetup,
    private val onStatus: (String) -> Unit,
    private val onShot: (String, Uri?) -> Unit,
    private val onRecording: (Boolean) -> Unit = {},
    /** بيتنادى لو الكاميرا مش متاحة، عشان الشاشة تعرض رسالة وزرار «حاول تاني» من غير كراش. */
    private val onCameraFailed: (String) -> Unit = {},
) {
    private val main = Handler(Looper.getMainLooper())
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val speaker = BlindSpeaker(ctx)
    private val tone = try { ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 70) } catch (_: Throwable) { null }
    private val shutter = try { MediaActionSound() } catch (_: Throwable) { null }

    private var provider: ProcessCameraProvider? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var camera: androidx.camera.core.Camera? = null
    private var recording: Recording? = null
    private var recordingStartedAt = 0L
    private var videoTicker: Runnable? = null
    private var analysis: ImageAnalysis? = null
    private var preview: Preview? = null
    private var surfaceProvider: Preview.SurfaceProvider? = null
    private var started = false
    private var front = setup.camera != "back"
    private var busy = false
    private var lastSpoken = ""
    private var lastSpokenAt = 0L
    private var lastCentered = false
    private var lastTextAt = 0L
    private var textSeen = false
    private var stt: SpeechRecognizer? = null
    private var listening = false
    private var speakUntil = 0L
    // حالة التعرّف الصوتي: أجهزة كتير بتمنع تطبيقين من استخدام المايك مع بعض، فبنحاول
    // كام مرة وبعدها بنقول للمستخدم يستخدم الدوس على الشاشة ونكمّل تصوير عادي.
    private var sttFail = 0
    private var sttNextAt = 0L
    private var sttFallback = false
    private var sttUnavailable = false
    /** آخر سبب فشل للكاميرا، وبيتعرض في الشاشة مع زرار «حاول تاني». */
    @Volatile var cameraError: String? = null
        private set

    private val faceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .setMinFaceSize(0.06f)
            .build()
    )
    private val latinText: TextRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    // ---------- دورة الحياة ----------

    fun start(sp: Preview.SurfaceProvider) {
        if (started) return
        started = true
        surfaceProvider = sp
        speak("كاميرا الكفيف. وجّه الموبايل ناحية اللي عايز تصوره. هقولك تتحرك فين. تقدر تقول صور، أو تدوس في أي مكان على الشاشة.", flush = true)
        startSensors()
        startListening()
        bindCamera()
    }

    fun stop() {
        started = false
        stopVideo()
        stopListening()
        try { sensorManager?.unregisterListener(sensorListener) } catch (_: Throwable) { }
        try { provider?.unbindAll() } catch (_: Throwable) { }
        try { analysis?.clearAnalyzer() } catch (_: Throwable) { }
        analysisExecutor.shutdownNow()
        try { speaker.close() } catch (_: Throwable) { }
        try { tone?.release() } catch (_: Throwable) { }
        try { shutter?.release() } catch (_: Throwable) { }
        try { faceDetector.close() } catch (_: Throwable) { }
        try { latinText.close() } catch (_: Throwable) { }
    }

    private fun bindCamera() {
        val sp = surfaceProvider ?: return
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val pv = Preview.Builder().build().also { it.setSurfaceProvider(sp) }
                val capB = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                if (setup.photoW > 0 && setup.photoH > 0) {
                    try { capB.setTargetResolution(Size(setup.photoW, setup.photoH)) } catch (_: Throwable) { }
                }
                val cap = capB.build()
                val an = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetResolution(Size(640, 480))
                    .build()
                an.setAnalyzer(analysisExecutor) { proxy -> analyse(proxy) }
                cap.flashMode = when (setup.flash) {
                    "on" -> ImageCapture.FLASH_MODE_ON
                    "off" -> ImageCapture.FLASH_MODE_OFF
                    else -> ImageCapture.FLASH_MODE_AUTO
                }
                p.unbindAll()
                // لازم نتأكد إن فيه كاميرا فعلية قبل الربط، وإلا CameraX بيرمي IllegalArgumentException
                // («No available camera can be found») والتطبيق بيقع على أجهزة زي OPPO A16.
                val sel = pickSelector(p)
                if (sel == null) {
                    cameraError = "مفيش كاميرا متاحة على الجهاز، أو في تطبيق تاني شغّال بيها."
                    speak("مفيش كاميرا متاحة على الجهاز، أو في تطبيق تاني شغّال بيها. اقفل التطبيقات التانية وجرب تاني.", flush = true)
                    status("مفيش كاميرا متاحة")
                    main.post { try { onCameraFailed(cameraError!!) } catch (_: Throwable) { } }
                    return@addListener
                }
                val video = if (setup.mode == "video") {
                    val q = qualityFor(setup.videoW, setup.videoH)
                    val rec = Recorder.Builder()
                        .setQualitySelector(QualitySelector.from(q, FallbackStrategy.lowerQualityOrHigherThan(q)))
                        .build()
                    val vcb = VideoCapture.Builder(rec)
                    if (setup.videoFps > 0) {
                        // لازم المعدل يكون مدعوم فعلاً للدقة المختارة، وإلا التسجيل بيفشل على الجهاز.
                        try { vcb.setTargetFrameRate(android.util.Range(setup.videoFps, setup.videoFps)) } catch (_: Throwable) { }
                    }
                    vcb.build()
                } else null
                val cam = try {
                    if (video != null) p.bindToLifecycle(owner, sel, pv, video, an)
                    else p.bindToLifecycle(owner, sel, pv, cap, an)
                } catch (e: IllegalArgumentException) {
                    // الكاميرا اتشغلت من تطبيق تاني أو اتسحبت في اللحظة الأخيرة
                    cameraError = "الكاميرا مستخدمة في تطبيق تاني، اقفله وجرب تاني."
                    speak("الكاميرا مستخدمة في تطبيق تاني، اقفله وجرب تاني.", flush = true)
                    status("الكاميرا مستخدمة")
                    main.post { try { onCameraFailed(cameraError!!) } catch (_: Throwable) { } }
                    return@addListener
                } catch (e: androidx.camera.core.CameraUnavailableException) {
                    cameraError = "الكاميرا مش متاحة دلوقتي. اقفل أي تطبيق بيستخدمها وجرب تاني."
                    speak(cameraError!!, flush = true)
                    main.post { try { onCameraFailed(cameraError!!) } catch (_: Throwable) { } }
                    return@addListener
                }
                videoCapture = video
                camera = cam
                if (setup.mode == "video" && setup.flash == "on") {
                    try { cam.cameraControl.enableTorch(true) } catch (_: Throwable) { }
                }
                preview = pv
                imageCapture = cap
                analysis = an
                status(if (front) "الكاميرا الأمامية شغالة" else "الكاميرا الخلفية شغالة")
            } catch (t: Throwable) {
                CrashReporter.log(ctx, "blindCamera:bind", t)
                cameraError = if (t is IllegalArgumentException) "مفيش كاميرا متاحة على الجهاز، أو في تطبيق تاني شغّال بيها."
                              else "مش قادر أشغّل الكاميرا. اقفل الشاشة وافتحها تاني، أو أعد تشغيل التطبيق."
                speak(cameraError!!, flush = true)
                status("تعذّر تشغيل الكاميرا")
                main.post { try { onCameraFailed(cameraError!!) } catch (_: Throwable) { } }
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    /** أقرب دقة يدعمها المسجّل للدقة اللي المستخدم اختارها (بدل خريطة ثابتة بتغلط مع 2K). */
    private fun qualityFor(w: Int, h: Int): Quality = when {
        w >= 3000 || h >= 2000 -> Quality.UHD
        w >= 1700 || h >= 1000 -> Quality.FHD
        w >= 1100 || h >= 700 -> Quality.HD
        else -> Quality.SD
    }

    private fun selector(): CameraSelector =
        if (setup.camera == "back") CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA

    /** كاميرا مضمونة: الاتجاه المختار، وبعده التاني، وبعده أي كاميرا موجودة. */
    private fun pickSelector(p: ProcessCameraProvider): CameraSelector? {
        val wanted = selector()
        val other = if (setup.camera == "back") CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val candidates = ArrayList<CameraSelector>()
        candidates.add(wanted)
        candidates.add(other)
        candidates.add(CameraSelector.DEFAULT_BACK_CAMERA)
        candidates.add(CameraSelector.DEFAULT_FRONT_CAMERA)
        for (c in candidates) {
            try { if (p.hasCamera(c)) return c } catch (_: Throwable) { }
        }
        // آخر حل: أي كاميرا متاحة على الجهاز
        return try {
            val info = p.availableCameraInfos.firstOrNull() ?: return null
            CameraSelector.Builder().addCameraFilter { listOf(info) }.build()
        } catch (_: Throwable) { null }
    }

    /** يعيد المحاولة بعد ما المستخدم يقفل التطبيق اللي شاغل الكاميرا. */
    fun retryCamera() {
        cameraError = null
        status("بحاول أشغّل الكاميرا تاني")
        try { provider?.unbindAll() } catch (_: Throwable) { }
        bindCamera()
    }

    fun switchCamera() {
        if (recording != null) {
            speak("مش هينفع أبدّل الكاميرا والتسجيل شغال. أوقف التصوير الأول.", flush = true)
            return
        }
        front = !front
        speak(if (front) "الكاميرا الأمامية" else "الكاميرا الخلفية", flush = true)
        status(if (front) "الكاميرا الأمامية" else "الكاميرا الخلفية")
        bindCamera()
    }

    // ---------- الكلام ----------

    /** بنسكّت قارئ الشاشة نفسه (Jieshuo) وقت التصوير عشان صوته ما يتسجلش في الفيديو. */
    private fun hushNarrator() {
        try {
            val am = ctx.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            am?.interrupt()
        } catch (_: Throwable) { }
    }

    /** أثناء تصوير الفيديو بنسكت تمامًا (إلا لو المستخدم شغّل التوجيه بنفسه) عشان صوت التطبيق ما يتسجلش. */
    private fun quietNow(): Boolean = setup.mode == "video" && recording != null && !setup.videoGuide

    private fun speak(text: String, flush: Boolean = false) {
        if (text.isBlank()) return
        if (quietNow()) { status(text); hushNarrator(); return }
        speakUntil = System.currentTimeMillis() + 900L + text.length * 70L
        if (flush) stopListening()
        speaker.say(text, flush)
        status(text)
    }

    private fun status(text: String) {
        main.post { try { onStatus(text) } catch (_: Throwable) { } }
    }

    /** يقول التوجيه مرة واحدة، ومش بيكرره إلا لو الرسالة اتغيرت أو عدّت فترة. */
    private fun guide(text: String) {
        if (quietNow()) return
        val now = System.currentTimeMillis()
        if (text == lastSpoken && now - lastSpokenAt < 4000) return
        lastSpoken = text
        lastSpokenAt = now
        speak(text, flush = true)
    }

    // ---------- التحليل ----------

    private fun analyse(proxy: ImageProxy) {
        val media: Image? = proxy.image
        if (media == null || media.format != ImageFormat.YUV_420_888) {
            try { proxy.close() } catch (_: Throwable) { }
            return
        }
        val rotation = proxy.imageInfo.rotationDegrees
        val uprightW = if (rotation % 180 == 0) proxy.width else proxy.height
        val uprightH = if (rotation % 180 == 0) proxy.height else proxy.width
        val luma = averageLuma(media)
        val edges = edgeRatio(media)
        val img = try { InputImage.fromMediaImage(media, rotation) } catch (t: Throwable) {
            CrashReporter.log(ctx, "blindCamera:input", t)
            try { proxy.close() } catch (_: Throwable) { }
            return
        }
        faceDetector.process(img)
            .addOnSuccessListener { faces -> onFaces(faces, uprightW, uprightH, luma, edges) }
            .addOnFailureListener { e -> CrashReporter.log(ctx, "blindCamera:face", e) }
            .addOnCompleteListener {
                val due = System.currentTimeMillis() - lastTextAt > 2500
                if (!due) {
                    try { proxy.close() } catch (_: Throwable) { }
                } else {
                    lastTextAt = System.currentTimeMillis()
                    latinText.process(img)
                        .addOnSuccessListener { res -> onText(res.text.orEmpty()) }
                        .addOnFailureListener { e -> CrashReporter.log(ctx, "blindCamera:text", e) }
                        .addOnCompleteListener { try { proxy.close() } catch (_: Throwable) { } }
                }
            }
    }

    private fun averageLuma(media: Image): Int = try {
        val plane = media.planes[0]
        val buf = plane.buffer
        var sum = 0L
        var n = 0
        var i = 0
        val step = 24
        while (i < buf.limit()) {
            sum += (buf.get(i).toInt() and 0xff)
            n++
            i += step
        }
        if (n == 0) 0 else (sum / n).toInt()
    } catch (_: Throwable) { 0 }

    private fun onText(text: String) {
        val clean = text.trim()
        if (clean.length < 3) return
        if (System.currentTimeMillis() - lastSpokenAt < 2200) return
        if (textSeen && System.currentTimeMillis() - lastSpokenAt < 6000) return
        textSeen = true
        guide("فيه كلام قدامك. قرّب الموبايل من الورقة أو اللافتة شوية عشان الكلام يبان.")
    }

    /** نسبة الحواف القوية في الصورة: بتفرّق بين ورقة/لافتة فيها كتابة وبين مشهد عادي. */
    private fun edgeRatio(media: Image): Float = try {
        val buf = media.planes[0].buffer
        val stride = 24
        var strong = 0
        var n = 0
        var prev = -1
        var i = 0
        while (i < buf.limit()) {
            val v = buf.get(i).toInt() and 0xff
            if (prev >= 0) {
                if (abs(v - prev) > 26) strong++
                n++
            }
            prev = v
            i += stride
        }
        if (n == 0) 0f else strong.toFloat() / n
    } catch (_: Throwable) { 0f }

    private fun onFaces(faces: List<Face>, w: Int, h: Int, luma: Int, edges: Float) {
        if (busy) return
        if (faces.isEmpty()) {
            lastCentered = false
            if (luma in 1..44) guide("الإضاءة ضعيفة. دوّر ناحية نور.")
            else if (edges > 0.30f && luma > 70) guide("شكل قدامك ورقة أو لافتة فيها كتابة. قرّب الموبايل منها.")
            else guide("مفيش وش قدامي. خلّي الكاميرا في مستوى وشك.")
            return
        }
        val face = faces.maxByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height() } ?: return
        val box = face.boundingBox
        val fx = box.centerX().toFloat() / w.toFloat()
        val fy = box.centerY().toFloat() / h.toFloat()
        val fh = box.height().toFloat() / h.toFloat()
        val dx = fx - 0.5f
        val dy = fy - 0.5f
        val eulerY = face.headEulerAngleY
        val eulerZ = face.headEulerAngleZ

        if (abs(eulerY) > 22f) {
            guide(if (eulerY > 0) "لف وشك ناحية الكاميرا، انت مايل بعيد عنها." else "لف وشك ناحية الكاميرا، انت مايل بعيد عنها.")
            lastCentered = false
            return
        }
        if (abs(eulerZ) > 14f) {
            guide(if (eulerZ > 0) "عدّل راسك شوية، خليها مفرودة." else "عدّل راسك شوية، خليها مفرودة.")
            lastCentered = false
            return
        }
        if (fh < 0.20f) {
            guide("قرّب الموبايل شوية من وشك.")
            lastCentered = false
            return
        }
        if (fh > 0.72f) {
            guide("ابعد الموبايل شوية عن وشك.")
            lastCentered = false
            return
        }
        if (abs(dx) > 0.13f) {
            // الوش اللي بيبان على شمال الكادر معناه إن الشخص واقف على يمينه، فالتصحيح لشماله هو.
            guide(if (dx < 0) "تحرك شمال شوية." else "تحرك يمين شوية.")
            lastCentered = false
            return
        }
        if (abs(dy) > 0.15f) {
            guide(if (dy < 0) "ارفع الموبايل لفوق شوية." else "نزّل الموبايل لتحت شوية.")
            lastCentered = false
            return
        }
        if (!lastCentered) {
            lastCentered = true
            success()
            speak("تمام، ثابت كده. دوس في أي مكان أو قول صور.", flush = true)
            return
        }
    }

    private fun success() {
        try { tone?.startTone(ToneGenerator.TONE_PROP_ACK, 220) } catch (_: Throwable) { }
        try {
            val v = ctx.getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= 26) v?.vibrate(VibrationEffect.createOneShot(140, VibrationEffect.DEFAULT_AMPLITUDE))
            else @Suppress("DEPRECATION") v?.vibrate(140)
        } catch (_: Throwable) { }
    }

    // ---------- الأفق ----------

    private var sensorManager: SensorManager? = null
    private var accel: Sensor? = null
    private val sensorListener = object : SensorEventListener {
        private var lastTiltAt = 0L
        override fun onSensorChanged(e: SensorEvent) {
            try {
                val x = e.values[0]
                val y = e.values[1]
                val z = e.values[2]
                val now = System.currentTimeMillis()
                if (now - lastTiltAt < 3000) return
                if (z > 4.5f) { lastTiltAt = now; guide("الموبايل مايل على جنبه. ارفعه قدامك."); return }
                val roll = Math.toDegrees(atan2(x.toDouble(), y.toDouble())).toFloat()
                if (abs(roll) > 9f) {
                    lastTiltAt = now
                    guide(if (roll > 0) "ميل بسيط يمين. عدّل الموبايل." else "ميل بسيط شمال. عدّل الموبايل.")
                }
            } catch (_: Throwable) { }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) { }
    }

    private fun startSensors() {
        try {
            val sm = ctx.getSystemService(SensorManager::class.java)
            sensorManager = sm
            accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            accel?.let { sm?.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_NORMAL) }
        } catch (t: Throwable) { CrashReporter.log(ctx, "blindCamera:sensor", t) }
    }

    // ---------- التصوير ----------

    fun capture() {
        if (setup.mode == "video") { if (isRecording()) stopVideo() else startVideo(); return }
        val cap = imageCapture
        if (cap == null) {
            speak("الكاميرا لسه ما اشتغلتش. استنى لحظة وجرّب تاني.", flush = true)
            return
        }
        if (busy) return
        busy = true
        try { shutter?.play(MediaActionSound.SHUTTER_CLICK) } catch (_: Throwable) { }
        speak("لحظة…", flush = true)
        val name = "Montajee_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg"
        val dir = File(ctx.cacheDir, "shots").apply { mkdirs() }
        val tmp = File(dir, name)
        val options = ImageCapture.OutputFileOptions.Builder(tmp).build()
        cap.takePicture(options, ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                busy = false
                try {
                    val saved = saveToGallery(tmp, name)
                    try { tmp.delete() } catch (_: Throwable) { }
                    success()
                    speak("اتصورت. الصورة اتحفظت في معرض الصور، مجلد منتاجي.", flush = true)
                    lastSpoken = ""
                    onShot(saved, null)
                } catch (t: Throwable) {
                    CrashReporter.log(ctx, "blindCamera:save", t)
                    speak("الصورة اتصورت بس مش اتخزنت في المعرض. جرّب تاني.", flush = true)
                }
            }

            override fun onError(e: ImageCaptureException) {
                busy = false
                CrashReporter.log(ctx, "blindCamera:capture", e)
                speak("التصوير ماحصلش. جرّب تاني.", flush = true)
            }
        })
    }

    /** يحفظ الصورة في معرض الصور داخل مجلد Montajee، ويرجّع اسم المكان للتأكيد. */
    // ---------- الفيديو ----------

    fun startVideo() {
        val vc = videoCapture
        if (vc == null) { speak("تصوير الفيديو مش جاهز. اقفل الشاشة وافتحها تاني.", flush = true); return }
        if (recording != null) return
        val name = "Montajee_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
        try {
            val pending = if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Montajee")
                }
                vc.output.prepareRecording(
                    ctx,
                    MediaStoreOutputOptions.Builder(ctx.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                        .setContentValues(values).build()
                )
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Montajee")
                dir.mkdirs()
                vc.output.prepareRecording(ctx, FileOutputOptions.Builder(File(dir, name)).build())
            }
            val canAudio = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            val ready = if (canAudio) pending.withAudioEnabled() else pending
            recordingStartedAt = System.currentTimeMillis()
            recording = ready.start(ContextCompat.getMainExecutor(ctx)) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> {
                        main.post { try { onRecording(true) } catch (_: Throwable) { } }
                        // إعلان واحد بس عند البدء، وبعد كده سكوت كامل (التطبيق وقارئ الشاشة) أثناء التصوير.
                        main.post { try { onStatus("بدأ التصوير") } catch (_: Throwable) { } }
                        speaker.say("بدأ التصوير.", true)
                        if (!setup.videoGuide) main.postDelayed({ hushNarrator() }, 1200)
                        startTicker()
                        // لو التعرّف الصوتي كان فشل قبل بدء التسجيل، بنطمّن المستخدم بالبديل.
                        if (sttFallback) main.postDelayed({
                            if (recording != null) speak("التصوير شغال، استخدم الدوس على الشاشة عشان توقف.", flush = false)
                        }, 1200)
                    }
                    is VideoRecordEvent.Finalize -> {
                        stopTicker()
                        recording = null
                        resumeStt()
                        main.post { try { onRecording(false) } catch (_: Throwable) { } }
                        val secs = ((System.currentTimeMillis() - recordingStartedAt) / 1000).toInt()
                        if (event.hasError()) {
                            speak("التصوير وقف بمشكلة. جرّب تاني.", flush = true)
                        } else {
                            success()
                            speak("اتحفظ الفيديو، مدته $secs ثانية، في مجلد الأفلام، جوه مجلد منتاجي، باسم $name", flush = true)
                            onShot("Movies/Montajee/$name", null)
                        }
                    }
                    else -> Unit
                }
            }
        } catch (t: Throwable) {
            CrashReporter.log(ctx, "blindCamera:video", t)
            speak("تعذّر بدء تصوير الفيديو. جرّب تاني.", flush = true)
        }
    }

    fun stopVideo() {
        try { recording?.stop() } catch (_: Throwable) { }
    }

    fun isRecording(): Boolean = recording != null

    private fun startTicker() {
        stopTicker()
        val r = object : Runnable {
            override fun run() {
                if (recording == null) return
                if (quietNow()) { main.postDelayed(this, 10_000); return }
                val secs = ((System.currentTimeMillis() - recordingStartedAt) / 1000).toInt()
                if (secs > 0) speak("$secs ثانية", flush = false)
                main.postDelayed(this, 10_000)
            }
        }
        videoTicker = r
        main.postDelayed(r, 10_000)
    }

    private fun stopTicker() {
        videoTicker?.let { main.removeCallbacks(it) }
        videoTicker = null
    }

    private fun saveToGallery(src: File, name: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Montajee")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("insert failed")
            ctx.contentResolver.openOutputStream(uri).use { out ->
                src.inputStream().use { it.copyTo(out!!) }
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            ctx.contentResolver.update(uri, values, null, null)
            return "Pictures/Montajee/$name"
        }
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Montajee")
        dir.mkdirs()
        val dst = File(dir, name)
        FileOutputStream(dst).use { out -> src.inputStream().use { it.copyTo(out) } }
        MediaScannerConnection.scanFile(ctx, arrayOf(dst.absolutePath), arrayOf("image/jpeg"), null)
        return "Pictures/Montajee/$name"
    }

    // ---------- التصوير بالصوت ----------

    private fun startListening() {
        if (!started || listening || sttFallback || sttUnavailable) return
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            sttUnavailable = true
            status("التعرّف الصوتي مش متاح على الجهاز. دوس في أي مكان على الشاشة عشان تصور.")
            return
        }
        val wait = sttNextAt - System.currentTimeMillis()
        if (wait > 0) {
            main.postDelayed({ if (started) startListening() }, wait.coerceAtMost(5000))
            return
        }
        main.post {
            try {
                if (stt == null) {
                    stt = SpeechRecognizer.createSpeechRecognizer(ctx).also { r ->
                        r.setRecognitionListener(object : RecognitionListener {
                            override fun onReadyForSpeech(params: android.os.Bundle?) { }
                            override fun onBeginningOfSpeech() { }
                            override fun onRmsChanged(rmsdB: Float) { }
                            override fun onBufferReceived(buffer: ByteArray?) { }
                            override fun onEndOfSpeech() { }
                            override fun onError(error: Int) {
                                listening = false
                                onSttError(error)
                            }

                            override fun onResults(results: android.os.Bundle?) {
                                listening = false
                                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                                val said = list.joinToString(" ").trim()
                                if (said.isNotEmpty()) handleCommand(said)
                                if (started) main.postDelayed({ startListening() }, 700)
                            }

                            override fun onPartialResults(partialResults: android.os.Bundle?) { }
                            override fun onEvent(eventType: Int, params: android.os.Bundle?) { }
                        })
                    }
                }
                if (System.currentTimeMillis() < speakUntil) {
                    main.postDelayed({ if (started) startListening() }, 700)
                    return@post
                }
                val intent = android.content.Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                }
                stt?.startListening(intent)
                listening = true
            } catch (t: Throwable) {
                CrashReporter.log(ctx, "blindCamera:stt", t)
                listening = false
            }
        }
    }

    private fun stopListening() {
        main.post {
            try { if (listening) stt?.cancel() } catch (_: Throwable) { }
            listening = false
            // لازم نرجع نستمع بعد ما الكلام يخلص، وإلا الأوامر الصوتية بتقف بعد أول توجيه.
            if (started && !sttFallback && !sttUnavailable) {
                main.postDelayed({ if (started) startListening() }, 700)
            }
        }
    }

    /**
     * لو المايك مشغول (التسجيل أو الكاميرا شايلة المايك) أو التعرّف فشل أكتر من مرة،
     * بنبلّغ المستخدم بالبديل مرة واحدة ونكمّل التصوير عادي من غير أي كراش.
     */
    private fun onSttError(error: Int) {
        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
            sttUnavailable = true
            status("محتاجين إذن المايك عشان أوامر الصوت. دوس في أي مكان على الشاشة.")
            return
        }
        val micBusy = error == SpeechRecognizer.ERROR_AUDIO ||
            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
            error == SpeechRecognizer.ERROR_CLIENT ||
            error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED ||
            error == SpeechRecognizer.ERROR_NETWORK ||
            error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
        if (micBusy) {
            sttFail++
            if (sttFail >= 3) { enterSttFallback(); return }
            sttNextAt = System.currentTimeMillis() + 800L * sttFail
        } else {
            sttFail = 0
            sttNextAt = System.currentTimeMillis() + 900L
        }
        if (started) {
            val d = (sttNextAt - System.currentTimeMillis()).coerceAtLeast(300)
            main.postDelayed({ if (started) startListening() }, d)
        }
    }

    private fun enterSttFallback() {
        if (sttFallback) return
        sttFallback = true
        try { stt?.cancel() } catch (_: Throwable) { }
        listening = false
        val msg = if (setup.mode == "video" && recording != null) "التصوير شغال، استخدم الدوس على الشاشة عشان توقف."
                  else "التعرّف الصوتي مش شغال دلوقتي، استخدم الدوس على الشاشة."
        speak(msg, flush = true)
    }

    /** بعد ما التسجيل يخلص المايك بيرجع، فبنرجّع الأوامر الصوتية تاني. */
    private fun resumeStt() {
        sttFallback = false
        sttFail = 0
        sttNextAt = 0L
        if (started) main.postDelayed({ if (started) startListening() }, 900)
    }

    private fun handleCommand(said: String) {
        val t = said.replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
        when {
            t.contains("قف") || t.contains("اوقف") || t.contains("وقف") || t.contains("ستوب") ||
                t.contains("خلص") || t.contains("انته") ->
                if (setup.mode == "video" && recording != null) stopVideo() else Unit
            t.contains("صور") || t.contains("التقط") || t.contains("التقاط") || t.contains("خذ") || t.contains("التقطها") ->
                capture()
            t.contains("ابدأ") || t.contains("سجل") || t.contains("ابدا") ->
                if (setup.mode == "video" && recording == null) startVideo() else Unit
            t.contains("خلفي") || t.contains("ورا") || t.contains("خلف") -> if (front) switchCamera()
            t.contains("امام") || t.contains("قدام") || t.contains("سيلفي") -> if (!front) switchCamera()
        }
    }
}

/** خطاف لأزرار الصوت: الشاشة بتسجله وهو شغال، والنشاط الرئيسي بينده عليه. */
object CameraKeys {
    @Volatile var onVolume: (() -> Unit)? = null
}

/** كلام عربي بسيط فوق محرك الصوت الموجود على الجهاز، مع طابور ومستمع لايقاف/استكمال التعرّف. */
class BlindSpeaker(ctx: Context) {
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile var arabic = true
        private set
    private val queued = ArrayList<String>()

    init {
        try {
            tts = TextToSpeech(ctx.applicationContext) { state ->
                try {
                    if (state == TextToSpeech.SUCCESS) {
                        val t = tts
                        if (t != null) {
                            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) { }
                                override fun onDone(utteranceId: String?) { }
                                @Deprecated("Deprecated in Java")
                                override fun onError(utteranceId: String?) { }
                            })
                            var r = t.setLanguage(Locale("ar", "EG"))
                            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                                r = t.setLanguage(Locale("ar"))
                                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) arabic = false
                            }
                            // بنسيب معدل الكلام والنبرة زي ما المستخدم ظابطهم في محرك الصوت بتاعه
                            ready = true
                            synchronized(queued) {
                                val copy = ArrayList(queued)
                                queued.clear()
                                copy.forEach { say(it, false) }
                            }
                        }
                    }
                } catch (_: Throwable) { }
            }
        } catch (_: Throwable) {
            ready = false
        }
    }

    fun say(text: String, flush: Boolean) {
        try {
            val t = tts
            if (!ready || t == null) {
                // الكلام اللي بيتقال قبل ما المحرك يجهز بيتخزن ويتقال أول ما يجهز.
                synchronized(queued) { if (queued.size < 4) queued.add(text) }
                return
            }
            t.speak(text, if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "m" + System.nanoTime())
        } catch (_: Throwable) { }
    }

    fun close() {
        try { tts?.stop() } catch (_: Throwable) { }
        try { tts?.shutdown() } catch (_: Throwable) { }
        tts = null
        ready = false
    }
}

@Composable
fun BlindCameraLiveScreen(activity: ComponentActivity) {
    CameraSurface(activity)
}

@Composable
private fun CameraSurface(activity: ComponentActivity) {
    val ctx = LocalContext.current
    val setup = remember { CamPrefs.load(ctx) }
    var status by remember { mutableStateOf("جارٍ تشغيل الكاميرا") }
    var shotName by remember { mutableStateOf("") }
    var frontCamera by remember { mutableStateOf(setup.camera != "back") }
    var recording by remember { mutableStateOf(false) }
    var camErr by remember { mutableStateOf("") }
    val holder = remember { arrayOfNulls<BlindCameraEngine>(1) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize().clickable {
                try { holder[0]?.capture() } catch (_: Throwable) { }
            },
            factory = { c ->
                PreviewView(c).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    contentDescription = "شاشة الكاميرا. دوس في أي مكان لالتقاط صورة، أو قول: صور."
                    val e = BlindCameraEngine(
                        ctx = ctx,
                        owner = activity,
                        setup = setup,
                        onStatus = { msg -> status = msg },
                        onShot = { name, _ -> shotName = name },
                        onRecording = { rec -> recording = rec },
                        onCameraFailed = { msg -> camErr = msg },
                    )
                    holder[0] = e
                    e.start(surfaceProvider)
                }
            },
            onRelease = { },
        )
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xCC000000)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "كاميرا الكفيف",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Text(
                    status,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (shotName.isNotEmpty()) {
                    Text("آخر صورة: $shotName", style = MaterialTheme.typography.bodySmall, color = Color(0xFFB9E4C9))
                }
                if (camErr.isNotEmpty()) {
                    Text(camErr, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFFFB4AB),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
                    BigDarkButton("حاول تاني", Modifier.fillMaxWidth()) {
                        camErr = ""
                        try { holder[0]?.retryCamera() } catch (_: Throwable) { }
                    }
                }
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    when {
                        setup.mode == "video" && setup.startBy == "volume" -> "دوس زر الصوت فوق أو تحت عشان تبدأ أو توقف التصوير، أو دوس على الشاشة."
                        setup.mode == "video" -> "دوس في أي مكان عشان تبدأ أو توقف التصوير، أو قول «ابدأ» و«قف»."
                        setup.startBy == "volume" -> "دوس زر الصوت فوق أو تحت عشان تصور، أو دوس على الشاشة."
                        else -> "دوس في أي مكان على الشاشة عشان تصور، أو قول «صور»."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xCC000000)).padding(10.dp),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BigDarkButton(
                        if (setup.mode == "video") (if (recording) "إيقاف التصوير" else "ابدأ التصوير") else "تصوير",
                        Modifier.weight(1f),
                    ) { try { holder[0]?.capture() } catch (_: Throwable) { } }
                    BigDarkButton(if (frontCamera) "الكاميرا الخلفية" else "الكاميرا الأمامية", Modifier.weight(1f)) {
                        frontCamera = !frontCamera
                        try { holder[0]?.switchCamera() } catch (_: Throwable) { }
                    }
                }
                BigDarkButton("رجوع", Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    activity.onBackPressedDispatcher.onBackPressed()
                }
            }
        }
    }
    DisposableEffect(Unit) {
        if (setup.startBy == "volume") {
            CameraKeys.onVolume = { try { holder[0]?.capture() } catch (_: Throwable) { } }
        }
        onDispose {
            CameraKeys.onVolume = null
            try { holder[0]?.stop() } catch (_: Throwable) { }
        }
    }
}

@Composable
private fun BigDarkButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xE6141A22))
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = Color.White, textAlign = TextAlign.Center)
    }
}
