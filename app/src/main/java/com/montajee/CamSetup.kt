package com.montajee

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * إعدادات كاميرا الكفيف: الوضع (صورة أو فيديو)، الكاميرا، الدقة ومعدل الإطارات من اللي
 * الجهاز بيدعمه فعليًا، والفلاش. الإعداد بيتحفظ ويبقى الافتراضي في المرة الجاية.
 */
data class CamSetup(
    val mode: String = "photo",      // photo أو video
    val camera: String = "front",    // front أو back
    val videoW: Int = 1920,
    val videoH: Int = 1080,
    val videoFps: Int = 30,
    val photoW: Int = 0,             // 0 = أعلى دقة يدعمها الجهاز
    val photoH: Int = 0,
    val flash: String = "auto",      // auto أو off أو on
    /** التوجيه الصوتي أثناء تصوير الفيديو: مطفّي افتراضيًا عشان صوت التطبيق ما يتسجلش في الفيديو. */
    val videoGuide: Boolean = false,
    /** طريقة بدء التصوير: screen (دوس على الشاشة) أو volume (أزرار الصوت). */
    val startBy: String = "screen",
) {
    val modeLabel: String get() = if (mode == "video") "فيديو" else "صورة"
    val cameraLabel: String get() = if (camera == "front") "أمامية" else "خلفية"
    val flashLabel: String get() = when (flash) {
        "auto" -> "أوتوماتيك"
        "on" -> "شغال"
        else -> "مقفول"
    }
    fun spoken(): String {
        val size = if (mode == "video") "$videoW في $videoH، $videoFps إطار في الثانية"
                   else if (photoW > 0) "$photoW في $photoH" else "أعلى دقة متاحة"
        return "الوضع $modeLabel، الكاميرا $cameraLabel، الدقة $size، الفلاش $flashLabel"
    }
}

object CamPrefs {
    private const val PREFS = "montajee"
    private const val K_MODE = "cam_mode"
    private const val K_CAM = "cam_which"
    private const val K_VW = "cam_video_w"
    private const val K_VH = "cam_video_h"
    private const val K_FPS = "cam_fps"
    private const val K_PW = "cam_photo_w"
    private const val K_PH = "cam_photo_h"
    private const val K_FLASH = "cam_flash"
    private const val K_VGUIDE = "cam_vguide"
    private const val K_STARTBY = "cam_startby"

    fun load(ctx: Context): CamSetup = try {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        CamSetup(
            mode = p.getString(K_MODE, "photo") ?: "photo",
            camera = p.getString(K_CAM, "front") ?: "front",
            videoW = p.getInt(K_VW, 1920),
            videoH = p.getInt(K_VH, 1080),
            videoFps = p.getInt(K_FPS, 30),
            photoW = p.getInt(K_PW, 0),
            photoH = p.getInt(K_PH, 0),
            flash = p.getString(K_FLASH, "auto") ?: "auto",
            videoGuide = p.getBoolean(K_VGUIDE, false),
            startBy = p.getString(K_STARTBY, "screen") ?: "screen",
        )
    } catch (_: Throwable) { CamSetup() }

    fun save(ctx: Context, s: CamSetup) {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(K_MODE, s.mode).putString(K_CAM, s.camera)
                .putInt(K_VW, s.videoW).putInt(K_VH, s.videoH).putInt(K_FPS, s.videoFps)
                .putInt(K_PW, s.photoW).putInt(K_PH, s.photoH)
                .putString(K_FLASH, s.flash).putBoolean(K_VGUIDE, s.videoGuide).putString(K_STARTBY, s.startBy).apply()
        } catch (_: Throwable) { }
    }
}

/** شاشة إعدادات كاميرا الكفيف قبل التشغيل، بكل خيار وصفه وقيمته الحالية لقارئ الشاشة. */
@Composable
fun BlindCameraSetupScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var setup by remember { mutableStateOf(CamPrefs.load(ctx)) }
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    // الدقات بتتقرا من كاميرا الجهاز نفسه وقت فتح الشاشة
    val videoOpts = remember(setup.camera) { CamCaps.video(ctx, setup.camera == "back") }
    val photoOpts = remember(setup.camera) { CamCaps.photo(ctx, setup.camera == "back") }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        granted = res[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) vm.push(Screen.BlindCameraLive)
    }
    fun update(s: CamSetup) { setup = s; CamPrefs.save(ctx, s) }

    Page("كاميرا الكفيف", { vm.pop() }) {
        InfoCard("الإعداد الحالي: ${setup.spoken()}. التوجيه الصوتي بيشتغل في الوضعين، وكل حاجة بتتحسب على جهازك بدون إنترنت.")
        ChoiceGroup(
            "الوضع", listOf("photo", "video"), setup.mode,
            { if (it == "photo") "صورة ثابتة" else "فيديو بالصوت" },
        ) { m -> update(setup.copy(mode = m)) }
        ChoiceGroup(
            "الكاميرا", listOf("front", "back"), setup.camera,
            { if (it == "front") "الأمامية، بتصور نفسك" else "الخلفية، بتصور اللي قدامك" },
        ) { c ->
            val v = CamCaps.nearest(videoOpts, setup.videoW, setup.videoH)
            update(setup.copy(camera = c, videoW = v?.w ?: setup.videoW, videoH = v?.h ?: setup.videoH))
        }

        if (setup.mode == "video") {
            if (videoOpts.isNotEmpty()) {
                val current = CamCaps.nearest(videoOpts, setup.videoW, setup.videoH) ?: videoOpts.first()
                ChoiceGroup(
                    "دقة الفيديو ومعدل الإطارات", videoOpts, current, { o -> o.spoken() },
                ) { o -> update(setup.copy(videoW = o.w, videoH = o.h, videoFps = o.fps)) }
            } else {
                InfoCard("مقدرتش أقرأ دقات الفيديو من الجهاز، فهيشتغل على الدقة الافتراضية 1080p و30 إطار.")
            }
        } else {
            if (photoOpts.isNotEmpty()) {
                val current = if (setup.photoW > 0) CamCaps.nearest(photoOpts, setup.photoW, setup.photoH) ?: photoOpts.first()
                              else photoOpts.first()
                ChoiceGroup(
                    "دقة الصورة", photoOpts, current, { o -> "${o.name()}، ${o.w} في ${o.h}" },
                ) { o -> update(setup.copy(photoW = o.w, photoH = o.h)) }
            }
        }

        ChoiceGroup(
            "الفلاش", listOf("auto", "off", "on"), setup.flash,
            { f -> when (f) { "auto" -> "أوتوماتيك، بيشتغل لو المكان ضلمة"; "on" -> "شغال دايمًا"; else -> "مقفول" } },
        ) { f -> update(setup.copy(flash = f)) }

        ChoiceGroup(
            "طريقة بدء التصوير", listOf("screen", "volume"), setup.startBy,
            { if (it == "volume") "أزرار الصوت (فوق أو تحت)" else "الدوس على الشاشة" },
        ) { v -> update(setup.copy(startBy = v)) }
        if (setup.mode == "video") {
            SwitchRow("التوجيه الصوتي أثناء تصوير الفيديو", setup.videoGuide) { v ->
                update(setup.copy(videoGuide = v))
            }
            InfoCard(
                if (setup.videoGuide) "شغال: التطبيق هيوجهك بالكلام أثناء التصوير، وصوته هيتسجل في الفيديو. لو مش عايز صوته في الفيديو سيبه مقفول."
                else "مقفول: أثناء تصوير الفيديو التطبيق بيسكت خالص (مفيش توجيه ولا عدّ للوقت) عشان صوته ما يتسجلش. تقدر توقف التصوير بالكلام أو بالدوس على الشاشة."
            )
        }
        PrimaryButton(if (setup.mode == "video") "ابدأ تصوير الفيديو" else "افتح الكاميرا") {
            if (granted && ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                vm.push(Screen.BlindCameraLive)
            } else {
                ask.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
            }
        }
        if (!granted) {
            InfoCard("محتاجين إذن الكاميرا، وإذن المايك للتصوير بالصوت وفيديو فيه صوت. مفيش أي صورة أو تسجيل بيترفع لأي مكان.")
        }
    }
}
