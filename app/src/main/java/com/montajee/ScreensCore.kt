package com.montajee

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import java.io.File
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember

@Composable
fun PermissionsScreen(vm: AppVm) {
    val needs = buildList {
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.replaceTop(Screen.Welcome)
    }
    LaunchedEffect(Unit) { if (needs.isEmpty()) vm.replaceTop(Screen.Welcome) }
    Page("الأذونات المطلوبة", null) {
        LogoMark(88.dp, Modifier.align(Alignment.CenterHorizontally))
        Text("يحتاج منتاجي إلى أذونات بسيطة فقط ليعمل بالشكل الصحيح:", style = MaterialTheme.typography.bodyLarge)
        if (Build.VERSION.SDK_INT >= 33) InfoCard("الإشعارات: لعرض تقدم المعالجة والتصدير أثناء عمل التطبيق في الخلفية.")
        if (Build.VERSION.SDK_INT <= 28) InfoCard("التخزين: لحفظ الفيديو والصوت النهائي في مجلد Montajee على جهازك.")
        InfoCard("اختيار الملفات يتم من خلال منتقي ملفات النظام، فلا حاجة لإذن الوصول إلى كل ملفاتك. وسيُطلب إذن المايكروفون فقط عند أول تسجيل صوتي.")
        PrimaryButton("متابعة وطلب الأذونات") { launcher.launch(needs.toTypedArray()) }
    }
}

@Composable
fun WelcomeScreen(vm: AppVm, activity: ComponentActivity) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.height(24.dp))
        LogoMark(132.dp)
        Spacer(Modifier.height(20.dp))
        BrandName()
        Spacer(Modifier.height(24.dp))
        Text("أهلًا بك في منتاجي", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(10.dp))
        Text(
            "مساحتك الهادئة والاحترافية لمونتاج الفيديو ومعالجة الصوت، بخطوات واضحة ونتائج بجودة عالية.",
            style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Text("تم تطوير التطبيق بواسطة الجارحي", style = MaterialTheme.typography.titleMedium,
            color = Lavender, textAlign = TextAlign.Center)
        Spacer(Modifier.height(32.dp))
        PrimaryButton("الدخول") {
            activity.getSharedPreferences("montajee", Context.MODE_PRIVATE).edit().putBoolean("onboarded", true).apply()
            vm.goHome()
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { vm.push(Screen.About) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("حول التطبيق", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun SectionCard(title: String, desc: String = "", onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.large,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(role = Role.Button, onClick = onClick),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            if (desc.isNotEmpty()) Text(desc, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun HomeScreen(vm: AppVm) {
    Page("", null) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LogoMark(96.dp)
            BrandName(large = false)
        }
        Spacer(Modifier.height(4.dp))
        SectionCard("منتج الفيديو") { vm.push(Screen.VideoSection) }
        SectionCard("منتج الصوت") { vm.push(Screen.AudioSection) }
        SectionCard("كاميرا الكفيف", "توجيه صوتي للتصوير بدون شاشة") { vm.push(Screen.BlindCamera) }
        SectionCard("المشاريع") { vm.push(Screen.Projects) }
        SectionCard("الإعدادات") { vm.push(Screen.Settings) }
    }
}

@Composable
fun VideoSectionScreen(vm: AppVm) {
    Page("منتج الفيديو", { vm.pop() }) {
        if (vm.video != null) InfoCard("الفيديو الحالي: ${vm.videoName}")
        SectionCard("إضافة خلفية صوتية", "موسيقى مع الفيديو") { vm.push(Screen.MixSetup) }
        SectionCard("قص الفيديو", "أجزاء أو مقطع محدد") { vm.push(Screen.TrimMenu) }
        SectionCard("دمج الفيديوهات", "مقاطع متعددة في ملف واحد") { vm.push(Screen.MergeVideos) }
        SectionCard("إزالة الصمت", "حذف فترات الهدوء") { vm.push(Screen.SilenceSetup) }
        SectionCard("مؤثرات صوتية على مناطق من الفيديو", "كل المؤثرات على مقاطع تحددها: صدى، ريفيرب، معادل، كومبريسور، تغيير طبقة، فيبريتو، دستورشن، فلتر، وتنظيف ضوضاء") { vm.push(Screen.FxRegions) }
        SectionCard("صدى على جزء من الصوت", "صدى أو ريفرب لمقطع محدد") { vm.push(Screen.EchoRange) }
        SectionCard("إزالة الضوضاء من الفيديو", "تنظيف صوت الفيديو") { vm.push(Screen.VideoDenoiseSetup) }
        SectionCard("استخراج الصوت من الفيديو", "ملف صوتي مستقل") { vm.push(Screen.ExtractAudio) }
        SectionCard("تحسين صوت الفيديو", "رفع الصوت وتنقيته") { vm.push(Screen.EnhanceVideo) }
        SectionCard("حذف الكلمات المحظورة", "كتم أو قص كلمة من الصوت") { vm.push(Screen.BannedWords) }
        SectionCard("تسريع الفيديو وتبطيئه", "سرعة مع صوت متزامن") { vm.push(Screen.SpeedChange) }
        SectionCard("إنشاء فيديو من الصور", "صور متتابعة مع موسيقى") { vm.push(Screen.ImagesToVideo) }
        SectionCard("شرح الفيديو", "نص مكتوب على الفيديو") { vm.push(Screen.Captions) }
        SectionCard("تصدير الفيديو النهائي", "العنوان والجودة والدقة") { vm.push(Screen.ExportSetup) }
    }
}

@Composable
fun AudioSectionScreen(vm: AppVm) {
    Page("منتج الصوت", { vm.pop() }) {
        if (vm.audio != null) InfoCard("الملف الصوتي الحالي: ${vm.audioName}")
        SectionCard("مؤثرات الصوت", "أوتوتيون وإيكو وأدوات تحرير") { vm.push(Screen.FxSetup) }
        SectionCard("قص الصوت", "موجة مرئية وعلامات") { vm.push(Screen.AudioTrim) }
        SectionCard("الاستوديو", "تسجيل بمؤثرات حية") { vm.push(Screen.Recorder) }
        SectionCard("تحسين الصوت", "رفع الصوت وتنقيته") { vm.push(Screen.EnhanceAudio) }
        SectionCard("إزالة الضوضاء من الصوت", "تنظيف الصوت") { vm.push(Screen.AudioDenoiseSetup) }
        SectionCard("أدوات تحرير الصوت", "قص، فيد، تسوية، طبقة، دمج وأكثر") { vm.push(Screen.AudioTools) }
        SectionCard("تحويل صيغة الصوت", "MP3، WAV، M4A") { vm.push(Screen.ConvertAudio) }
        SectionCard("تحويل الصوت إلى فيديو", "صورة ثابتة مع صوت") { vm.push(Screen.ImageToVideoSetup) }
    }
}

fun startJob(vm: AppVm, ctx: Context, job: Job, retry: Screen) {
    vm.retry = retry
    val started = try {
        JobService.start(ctx, job)
    } catch (e: Throwable) {
        CrashReporter.log(ctx, "startJob", e)
        Bus.job.value = JobUi.Failed("تعذّر بدء المعالجة (${e.javaClass.simpleName}). أرسل تقرير الخطأ من الإعدادات.")
        false
    }
    // A second tap while a job is still starting is ignored on purpose; the running job's progress
    // screen is shown instead of a second render being queued.
    if (started || Bus.job.value is JobUi.Running) vm.push(Screen.Progress)
}

@Composable
fun ProgressScreen(vm: AppVm, activity: ComponentActivity) {
    val st by Bus.job.collectAsState()
    LaunchedEffect(st) {
        // Moving on from the progress screen must never throw: an exception in this effect would
        // close the app right where the user is watching his export.
        try {
            when (val s = st) {
                is JobUi.Done -> {
                    vm.resultPath = s.path; vm.resultKind = s.kind; vm.resultNote = s.note
                    // النتيجة بتبقى هي الملف الحالي، فأي أداة تانية تشتغل على التعديل مش على الأصل.
                    if (s.kind == Kind.VIDEO) vm.adoptResultAsVideo() else vm.adoptResultAsAudio()
                    vm.replaceTop(if (s.kind == Kind.VIDEO) Screen.VideoPreview else Screen.AudioPreview)
                }
                JobUi.Idle -> vm.pop()
                else -> {}
            }
        } catch (t: Throwable) {
            CrashReporter.log(activity, "progressNav", t)
        }
    }
    val ctx = LocalContext.current
    Page("المعالجة", null) {
        when (val s = st) {
            is JobUi.Running -> {
                Text(s.label, style = MaterialTheme.typography.titleLarge)
                LinearProgressIndicator(
                    progress = { s.progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(6.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
                Text("نسبة الإنجاز: ${s.progress}٪", style = MaterialTheme.typography.titleMedium)
                val bucket = (s.progress / 25) * 25
                Text("تقدم المعالجة تقريبًا: $bucket٪", modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val fgsOk by Bus.fgsOk.collectAsState()
                if (fgsOk) {
                    InfoCard("يمكنك الخروج من التطبيق، وستستمر المعالجة في الخلفية مع إشعار يعرض التقدم.")
                    SecondaryButton("المتابعة في الخلفية") { activity.moveTaskToBack(true) }
                } else {
                    InfoCard("جهازك لا يسمح بالمعالجة في الخلفية، لذلك تعمل المعالجة الآن ما دام التطبيق مفتوحًا. اترك التطبيق مفتوحًا حتى تنتهي.")
                }
                PrimaryButton("إلغاء المعالجة") { JobService.cancel(ctx) }
            }
            is JobUi.Failed -> {
                Text(s.message, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
                val back = vm.retry
                if (back != null) {
                    PrimaryButton("المحاولة مرة أخرى") {
                        Bus.job.value = JobUi.Idle
                        vm.goTo(Screen.Home, if (back in videoScreens) Screen.VideoSection else Screen.AudioSection, back)
                    }
                }
                SecondaryButton("رجوع") { Bus.job.value = JobUi.Idle }
            }
            is JobUi.Saved -> {
                Text("تم الحفظ بنجاح", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                InfoCard("المكان: ${s.displayPath}")
                PrimaryButton("بدء مونتاج آخر") { vm.startOver(); vm.goTo(Screen.Home, if (s.kind == Kind.VIDEO) Screen.VideoSection else Screen.AudioSection) }
                SecondaryButton("العودة إلى الرئيسية") { vm.startOver(); vm.goHome() }
            }
            else -> Text("جارٍ التحضير…", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
fun VideoPreviewScreen(vm: AppVm) {
    val path = vm.resultPath
    val ps = rememberPState(path?.let { File(it).toUri() })
    Page("معاينة النتيجة", { vm.pop() }) {
        if (ps != null) { VideoSurface(ps); PlayerControls(ps, fine = false) }
        if (vm.resultNote.isNotEmpty()) InfoCard(vm.resultNote)
        PrimaryButton("تصدير نهائي") { vm.adoptResultAsVideo(); vm.push(Screen.ExportSetup) }
        SecondaryButton("إعادة الإنشاء") { vm.retry?.let { vm.goTo(Screen.Home, if (it in videoScreens) Screen.VideoSection else Screen.AudioSection, it) } ?: vm.pop() }
        SecondaryButton("تطبيق ميزة أخرى على النتيجة") { vm.adoptResultAsVideo(); vm.goTo(Screen.Home, Screen.VideoSection) }
        SecondaryButton("بدء مونتاج آخر") { vm.startOver(); vm.goTo(Screen.Home, Screen.VideoSection) }
        SecondaryButton("إلغاء والعودة إلى الرئيسية") { vm.goHome() }
    }
}

val videoScreens = setOf(Screen.EchoRange, Screen.FxRegions, Screen.MergeVideos, Screen.MixSetup, Screen.TrimRegions, Screen.TrimNormal, Screen.SilenceSetup, Screen.VideoDenoiseSetup, Screen.ExtractAudio, Screen.ExportSetup)

@Composable
fun AudioPreviewScreen(vm: AppVm) {
    val path = vm.resultPath
    // المقارنة: الأصل الخام (قبل المؤثرات) والنسخة المعالجة. الافتراضي إنه يسمع المعالجة.
    var original by remember { mutableStateOf(false) }
    val playing = if (original && vm.comparePath != null) vm.comparePath else path
    val ps = rememberPState(playing?.let { File(it).toUri() })
    val ctx = LocalContext.current
    Page("معاينة الصوت", { vm.pop() }) {
        if (ps != null) PlayerControls(ps, fine = false)
        if (vm.comparePath != null) {
            InfoCard(
                if (original) "بتسمع الأصل دلوقتي: فيه الضوضاء زي ما اتسجلت."
                else "بتسمع النسخة المعالجة: فيها المؤثرات وإزالة الضوضاء."
            )
            SecondaryButton(
                if (original) "اسمع بعد التنظيف والمؤثرات" else "اسمع الأصل قبل التنظيف"
            ) { original = !original }
        }
        if (vm.resultNote.isNotEmpty()) InfoCard(vm.resultNote)
        PrimaryButton("حفظ في المعرض (مجلد Music/Montajee)") { vm.push(Screen.AudioExport) }
        if (path != null && path.endsWith(".wav")) {
            SecondaryButton("تحويل إلى M4A بحجم أصغر") {
                startJob(vm, ctx, Job.AudioCut(File(path).toUri(), null), Screen.AudioSection)
            }
        }
        SecondaryButton("أدوات تحرير الصوت على النتيجة") { vm.adoptResultAsAudio(); vm.push(Screen.AudioTools) }
        SecondaryButton("تحويل هذا الصوت إلى فيديو بصورة") { vm.adoptResultAsAudio(); vm.push(Screen.ImageToVideoSetup) }
        SecondaryButton("تطبيق ميزة أخرى على النتيجة") { vm.adoptResultAsAudio(); vm.goTo(Screen.Home, Screen.AudioSection) }
        SecondaryButton("إعادة الإنشاء") { vm.retry?.let { vm.goTo(Screen.Home, if (it in videoScreens) Screen.VideoSection else Screen.AudioSection, it) } ?: vm.pop() }
        SecondaryButton("بدء عملية أخرى") { vm.startOver(); vm.goTo(Screen.Home, Screen.AudioSection) }
        SecondaryButton("إلغاء والعودة إلى الرئيسية") { vm.goHome() }
    }
}


/** The save details screen every audio save goes through before anything is written to the gallery. */
@Composable
fun AudioExportScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val path = vm.resultPath
    var title by remember { mutableStateOf("منتاجي") }
    var artist by remember { mutableStateOf("") }
    var album by remember { mutableStateOf("") }
    val formats = listOf("m4a", "mp3", "wav")
    var format by remember { mutableStateOf("m4a") }
    val bitrates = listOf(96, 128, 192, 256, 320)
    var bitrate by remember { mutableStateOf(192) }
    Page("حفظ الصوت في المعرض", { vm.pop() }) {
        if (path == null) {
            InfoCard("مفيش ملف جاهز للحفظ. ارجع لمعاينة الصوت الأول.")
        } else {
            androidx.compose.material3.OutlinedTextField(
                title, { title = it }, label = { Text("اسم الملف") },
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "اسم الملف، بيتكتب جوه الملف نفسه كعنوان. القيمة الحالية: ${title.ifBlank { "فاضي" }}"
                }, singleLine = true,
            )
            androidx.compose.material3.OutlinedTextField(
                artist, { artist = it }, label = { Text("اسم الفنان (اختياري)") },
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "اسم الفنان، بيتكتب جوه الملف. القيمة الحالية: ${artist.ifBlank { "فاضي" }}"
                }, singleLine = true,
            )
            androidx.compose.material3.OutlinedTextField(
                album, { album = it }, label = { Text("الألبوم أو التفاصيل (اختياري)") },
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "الألبوم أو التفاصيل، بيتكتب جوه الملف. القيمة الحالية: ${album.ifBlank { "فاضي" }}"
                }, singleLine = true,
            )
            ChoiceGroup("الصيغة", formats, format, { it.uppercase() }) { format = it }
            if (format != "wav") ChoiceGroup("الجودة", bitrates, bitrate, { "$it كيلوبت/ثانية" }) { bitrate = it }
            InfoCard("البيانات اللي بتكتبها هنا بتتكتب جوه ملف MP3 نفسه (عنوان وفنان وألبوم)، مش في اسم الملف بس. يُحفظ في Music/Montajee.")
            PrimaryButton("حفظ نهائي") {
                val same = path.endsWith("." + format)
                val params = if (same) null else ConvertParams(format, if (format == "wav") 1411 else bitrate, 44100, false)
                val base = title.trim().ifEmpty { "منتاجي" }
                val withArtist = if (artist.isBlank()) base else "${artist.trim()} - $base"
                val full = if (album.isBlank()) withArtist else "$withArtist (${album.trim()})"
                startJob(vm, ctx, Job.SaveAudio(path, full, params, title.trim(), artist.trim(), album.trim()), Screen.AudioExport)
            }
        }
    }
}

@Composable
fun AboutScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val licence = remember {
        try { ctx.resources.openRawResource(R.raw.lame_lgpl).bufferedReader().use { it.readText() } } catch (e: Exception) { "" }
    }
    Page("حول التطبيق", { vm.pop() }) {
        InfoCard("منتاجي")
        InfoCard("تم تطوير التطبيق بواسطة الجارحي")
    }
}

@Composable
fun SettingsScreen(vm: AppVm) {
    val ctx = LocalContext.current
    Page("الإعدادات", { vm.pop() }) {
        InfoCard("منتاجي — التطبيق جاهز للاستخدام")
        SectionCard("تحقق من التحديث", "معرفة إن كان هناك إصدار أحدث من منتاجي وتنزيله") {
            vm.checkUpdate(ctx, true)
        }
        if (vm.updateChecking) {
            Text("جارٍ التحقق من التحديث…", style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (vm.updateStatus.isNotEmpty()) {
            Text(vm.updateStatus, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        InfoCard("التطبيق يتحقق من التحديثات من هنا وعند الفتح. لن يزعجك أي تنبيه بعد اختيار «لاحقًا» لنفس الإصدار.")
        SectionCard("إرجاع الإعدادات الافتراضية", "يرجّع كل شرائط المسجل وإعدادات التسجيل والكاميرا لأصلها") {
            FxStore.resetAll(ctx)
            StudioPresets.clearAll(vm.studioFx)
            vm.studioFx.touch()
            vm.studioTick++
        }
        SectionCard("تواصل معنا") {
            val wa = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://wa.me/201007923815"))
            try {
                ctx.startActivity(wa)
            } catch (e: Exception) {
                try { ctx.startActivity(android.content.Intent.createChooser(wa, "فتح الرابط")) } catch (_: Exception) {}
            }
        }
        // One item only, and it never shows the report itself: it opens WhatsApp with the text
        // already written in the message box. Nothing about the report is displayed in the app.
        if (CrashReporter.hasReport(ctx)) {
            SectionCard("إرسال تقرير الخطأ", "يفتح واتساب والرسالة جاهزة — مش بيتبعت لوحده") {
                CrashReporter.share(ctx)
            }
        }
    }
}
