package com.montajee

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay

private fun isAccessibilityEnabled(ctx: Context): Boolean = try {
    val want = "${ctx.packageName}/${VolumeShortcutService::class.java.name}"
    val enabled = android.provider.Settings.Secure.getString(
        ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: ""
    enabled.split(':').any { it.equals(want, ignoreCase = true) }
} catch (_: Throwable) { false }

/** مقاسات الشاشة الممكنة للتسجيل، محسوبة من مقاس الشاشة الفعلي مع الحفاظ على النسبة. */
private fun screenSizes(ctx: Context): List<Pair<String, Pair<Int, Int>>> {
    val dm = ctx.resources.displayMetrics
    val w = dm.widthPixels
    val h = dm.heightPixels
    val list = ArrayList<Pair<String, Pair<Int, Int>>>()
    list.add("دقة الشاشة الأصلية" to (w to h))
    for (target in listOf(1080, 720, 480)) {
        val shortSide = minOf(w, h)
        if (target <= shortSide) {
            val scale = target.toDouble() / shortSide
            val nw = ((w * scale).toInt() / 2) * 2
            val nh = ((h * scale).toInt() / 2) * 2
            list.add("$target بكسل" to (nw to nh))
        }
    }
    return list
}

@Composable
fun ScreenRecordScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var opts by remember { mutableStateOf(ScreenRecPrefs.load(ctx)) }
    fun upd(o: ScreenRecOptions) { opts = o; ScreenRecPrefs.save(ctx, o) }
    val sizes = remember { screenSizes(ctx) }
    var counting by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    val speaker = remember { BlindSpeaker(ctx) }
    DisposableEffect(Unit) { onDispose { try { speaker.close() } catch (_: Throwable) { } } }
    LaunchedEffect(Unit) {
        while (true) { tick++; delay(1000) }
    }

    val projLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        if (res.resultCode == Activity.RESULT_OK && data != null) {
            ScreenRecordStarter.consentCode = res.resultCode
            ScreenRecordStarter.consentData = data
            val i = Intent(ctx, ScreenRecordService::class.java).apply {
                action = ScreenRecordService.ACTION_START
                putExtra("code", res.resultCode)
                putExtra("data", data)
                putExtra("w", opts.width); putExtra("h", opts.height)
                putExtra("orig", opts.original)
                putExtra("fps", opts.fps); putExtra("mbps", opts.bitrateMbps)
                putExtra("audio", opts.audio)
            }
            androidx.core.content.ContextCompat.startForegroundService(ctx, i)
            speaker.say("بدأ تسجيل الشاشة", true)
        } else {
            speaker.say("التسجيل ما بدأش لأن إذن تسجيل الشاشة مرفوض", true)
        }
    }

    Page("تسجيل الشاشة", { vm.pop() }) {
        InfoCard("الإعداد الحالي: ${opts.spoken()}.")
        SectionTitle("الدقة")
        ChoiceGroup("دقة التسجيل", sizes.map { it.first }, if (opts.original) sizes[0].first else sizes.firstOrNull { it.second.first == opts.width }?.first ?: sizes[0].first, { it }) { label ->
            val s = sizes.first { it.first == label }
            upd(opts.copy(width = s.second.first, height = s.second.second, original = label == sizes[0].first))
        }
        SectionTitle("معدل الإطارات")
        ChoiceGroup("معدل الإطارات", listOf(30, 60), opts.fps, { "$it إطار في الثانية" }) { f -> upd(opts.copy(fps = f)) }
        SectionTitle("جودة الصورة")
        ChoiceGroup("معدل البت", listOf(4, 8, 12, 20), opts.bitrateMbps, { "$it ميجابت في الثانية" }) { b -> upd(opts.copy(bitrateMbps = b)) }
        SectionTitle("الصوت")
        ChoiceGroup("الصوت", listOf("mic", "none"), opts.audio, {
            if (it == "mic") "المايك" else "من غير صوت"
        }) { a -> upd(opts.copy(audio = a)) }
        InfoCard("صوت الجهاز الداخلي مش متاح في النسخة دي (محتاج مسار تسجيل مختلف).")
        SectionTitle("قبل البدء")
        ChoiceGroup("عد تنازلي قبل البدء", listOf(0, 3, 5, 10), opts.countdown, {
            if (it == 0) "مقفول، يبدأ على طول" else "$it ثواني، بيظهر الرقم على الشاشة ويتقال بالصوت"
        }) { c -> upd(opts.copy(countdown = c)) }
        ChoiceGroup("اتجاه الشاشة", listOf("auto", "portrait", "landscape"), opts.orientation, {
            when (it) { "portrait" -> "عمودي"; "landscape" -> "أفقي"; else -> "تلقائي" }
        }) { o -> upd(opts.copy(orientation = o)) }

        SectionTitle("طرق بدء التسجيل من برّه التطبيق")
        val accOn = remember { isAccessibilityEnabled(ctx) }
        InfoCard(
            if (accOn) "اختصار أزرار الصوت: مفعّل."
            else "اختصار أزرار الصوت: محتاج تفعيل. اضغط الزرار اللي تحت واختار «منتاجي» من إعدادات إمكانية الوصول."
        )
        SecondaryButton(if (accOn) "إعدادات اختصار أزرار الصوت" else "فعّل اختصار أزرار الصوت") {
            try {
                ctx.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Throwable) { }
        }
        if (accOn) {
            val p = ctx.getSharedPreferences(VolumeShortcutService.PREFS, Context.MODE_PRIVATE)
            var keyBtn by remember { mutableStateOf(p.getString(VolumeShortcutService.K_BUTTON, "up") ?: "up") }
            var keyCount by remember { mutableIntStateOf(p.getInt(VolumeShortcutService.K_COUNT, 3)) }
            ChoiceGroup("زر الصوت", listOf("up", "down"), keyBtn, { if (it == "up") "رفع الصوت" else "خفض الصوت" }) { v ->
                keyBtn = v
                p.edit().putString(VolumeShortcutService.K_BUTTON, v).apply()
            }
            ChoiceGroup("عدد الضغطات", listOf(2, 3, 4, 5), keyCount, { "$it ضغطات متتالية" }) { v ->
                keyCount = v
                p.edit().putInt(VolumeShortcutService.K_COUNT, v).apply()
            }
            InfoCard("دوس ${keyCount} مرات على ${if (keyBtn == "up") "رفع" else "خفض"} الصوت خلال ثانية ونص لبدء أو إيقاف التسجيل.")
        }
        val canOverlay = ScreenBubble.canShow(ctx)
        InfoCard(if (canOverlay) "الفقاعة العايمة: مسموح بيها." else "الفقاعة العايمة: محتاجة إذن «الظهور فوق التطبيقات».")
        SecondaryButton(if (canOverlay) "إظهار الفقاعة العايمة" else "اسمح بالظهور فوق التطبيقات") {
            if (canOverlay) {
                ScreenBubble.show(ctx)
            } else {
                try {
                    ctx.startActivity(
                        Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${ctx.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Throwable) { }
            }
        }
        if (ScreenBubble.isShown()) {
            SecondaryButton("إخفاء الفقاعة العايمة") { ScreenBubble.hide(ctx) }
        }
        InfoCard("فيه كمان زرار «تسجيل الشاشة» في شريط الإعدادات السريع بتاع الموبايل (اسحب الشريط واضغط تعديل وضيفه).")

        if (ScreenRecordService.active) {
            val secs = ScreenRecordService.elapsedMs() / 1000
            Text(
                "جارٍ التسجيل: ${secs / 60}:${"%02d".format(secs % 60)}" + if (ScreenRecordService.paused) " (متوقف مؤقتًا)" else "",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            PrimaryButton(if (ScreenRecordService.paused) "استكمال التسجيل" else "إيقاف مؤقت") {
                val a = if (ScreenRecordService.paused) ScreenRecordService.ACTION_RESUME else ScreenRecordService.ACTION_PAUSE
                ctx.startService(Intent(ctx, ScreenRecordService::class.java).setAction(a))
                speaker.say(if (a == ScreenRecordService.ACTION_PAUSE) "اتوقف مؤقتًا" else "استكمل التسجيل", true)
            }
            PrimaryButton("إيقاف التسجيل وحفظه") {
                ctx.startService(Intent(ctx, ScreenRecordService::class.java).setAction(ScreenRecordService.ACTION_STOP))
                speaker.say("اتوقف التسجيل، والملف بيتحفظ في مجلد الأفلام، جوه مجلد منتاجي", true)
            }
            InfoCard("التسجيل بيكمل لو قفلت الشاشة أو خرجت من التطبيق. الإشعار فيه أزرار الإيقاف المؤقت والإيقاف.")
        } else {
            if (counting > 0) {
                Text(
                    "$counting",
                    style = MaterialTheme.typography.displayLarge,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive; contentDescription = "هيبدأ التسجيل بعد $counting" },
                )
                Text("هيبدأ التسجيل بعد $counting ثانية", style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            } else {
                PrimaryButton("ابدأ تسجيل الشاشة") {
                    when (opts.orientation) {
                        "portrait" -> (ctx as? Activity)?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        "landscape" -> (ctx as? Activity)?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        else -> (ctx as? Activity)?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                    if (opts.countdown <= 0) {
                        val mgr = ctx.getSystemService(MediaProjectionManager::class.java)
                        projLauncher.launch(mgr.createScreenCaptureIntent())
                    } else {
                        counting = opts.countdown
                    }
                }
            }
            InfoCard("هيظهر طلب إذن تسجيل الشاشة من أندرويد — لازم توافق عليه عشان التسجيل يبدأ. الملف بيتحفظ في مجلد الأفلام/منتاجي بامتداد mp4.")
        }
    }

    // العد التنازلي بره الصفحة عشان يشتغل حتى لو الشاشة اتغيرت
    LaunchedEffect(counting) {
        if (counting > 0) {
            speaker.say("$counting", true)
            delay(1000)
            counting -= 1
            if (counting == 0) {
                val mgr = ctx.getSystemService(MediaProjectionManager::class.java)
                projLauncher.launch(mgr.createScreenCaptureIntent())
            }
        }
    }
}

@Composable
fun InternalAudioScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var o by remember { mutableStateOf(InternalAudioPrefs.load(ctx)) }
    fun upd(x: InternalAudioOptions) { o = x; InternalAudioPrefs.save(ctx, x) }
    var counting by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    val speaker = remember { BlindSpeaker(ctx) }
    DisposableEffect(Unit) { onDispose { try { speaker.close() } catch (_: Throwable) { } } }
    LaunchedEffect(Unit) { while (true) { tick++; delay(1000) } }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        if (res.resultCode == Activity.RESULT_OK && data != null) {
            val i = Intent(ctx, InternalAudioService::class.java).apply {
                action = InternalAudioService.ACTION_START
                putExtra("code", res.resultCode); putExtra("data", data)
                putExtra("format", o.format); putExtra("bitrate", o.bitrateKbps)
                putExtra("rate", o.sampleRate); putExtra("mic", o.micToo)
            }
            androidx.core.content.ContextCompat.startForegroundService(ctx, i)
        } else speaker.say("التسجيل ما بدأش لأن إذن تسجيل الصوت مرفوض", true)
    }
    Page("تسجيل الصوت الداخلي", { vm.pop() }) {
        InfoCard("بيسجل صوت الجهاز اللي شغال (محاضرة، فيديو، أغنية) من غير فيديو. الإعداد: ${o.spoken()}.")
        ChoiceGroup("الصيغة", listOf("m4a", "wav"), o.format, {
            if (it == "wav") "WAV، جودة كاملة وحجم أكبر" else "M4A، حجم أصغر"
        }) { f -> upd(o.copy(format = f)) }
        if (o.format != "wav") {
            ChoiceGroup("معدل البت", listOf(64, 96, 128, 192, 256), o.bitrateKbps, { "$it كيلوبت في الثانية" }) { b -> upd(o.copy(bitrateKbps = b)) }
        }
        ChoiceGroup("معدل العينة", listOf(44100, 48000), o.sampleRate, {
            if (it == 44100) "٤٤٫١ كيلوهرتز" else "٤٨ كيلوهرتز"
        }) { r -> upd(o.copy(sampleRate = r)) }
        ChoiceGroup("عد تنازلي قبل البدء", listOf(0, 3, 5, 10), o.countdown, {
            if (it == 0) "مقفول، يبدأ على طول" else "$it ثواني، بيظهر ويتقال بالصوت"
        }) { c -> upd(o.copy(countdown = c)) }
        InfoCard("مهم: تطبيقات كتير بتمنع تسجيل صوتها، وساعتها التطبيق هيقولك «التطبيق اللي شغال مش بيسمح بتسجيل صوته» بعد ٣ ثواني.")
        if (InternalAudioService.active) {
            val secs = InternalAudioService.elapsedMs() / 1000
            Text("جارٍ التسجيل: ${secs / 60}:${"%02d".format(secs % 60)}" + if (InternalAudioService.paused) " (متوقف مؤقتًا)" else "",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            PrimaryButton(if (InternalAudioService.paused) "استكمال التسجيل" else "إيقاف مؤقت") {
                val a = if (InternalAudioService.paused) InternalAudioService.ACTION_RESUME else InternalAudioService.ACTION_PAUSE
                ctx.startService(Intent(ctx, InternalAudioService::class.java).setAction(a))
            }
            PrimaryButton("إيقاف التسجيل وحفظه") {
                ctx.startService(Intent(ctx, InternalAudioService::class.java).setAction(InternalAudioService.ACTION_STOP))
            }
        } else {
            if (counting > 0) {
                Text("$counting", style = MaterialTheme.typography.displayLarge,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
                Text("هيبدأ التسجيل بعد $counting ثانية", style = MaterialTheme.typography.headlineSmall)
            } else {
                PrimaryButton("ابدأ تسجيل الصوت الداخلي") {
                    if (o.countdown <= 0) {
                        val mgr = ctx.getSystemService(android.media.projection.MediaProjectionManager::class.java)
                        launcher.launch(mgr.createScreenCaptureIntent())
                    } else counting = o.countdown
                }
            }
            InfoCard("الملف بيتحفظ في Music/Montajee. محتاج توافق على إذن تسجيل الشاشة لأن أندرويد بيستخدمه لتسجيل صوت الجهاز.")
        }
    }
    LaunchedEffect(counting) {
        if (counting > 0) {
            speaker.say("$counting", true)
            delay(1000)
            counting -= 1
            if (counting == 0) {
                val mgr = ctx.getSystemService(android.media.projection.MediaProjectionManager::class.java)
                launcher.launch(mgr.createScreenCaptureIntent())
            }
        }
    }
}
