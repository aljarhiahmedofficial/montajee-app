package com.montajee

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier

class MainActivity : ComponentActivity() {
    private val vm: AppVm by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        CrashReporter.init(this)
        if (vm.stack.isEmpty()) {
            val onboarded = getSharedPreferences("montajee", Context.MODE_PRIVATE).getBoolean("onboarded", false)
            vm.push(if (onboarded) Screen.Home else Screen.Permissions)
        }
        // Coming back from the system file picker after the process was reclaimed must not drop the
        // user back to the home screen with the chosen file gone.
        vm.restoreFrom(savedInstanceState)
        setContent {
            MontajeeTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    Root(vm, this@MainActivity)
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        try { vm.saveTo(outState) } catch (_: Throwable) { }
    }
}

@Composable
private fun Modifier_unused() {}

@Composable
fun Root(vm: AppVm, activity: ComponentActivity) {
    val top = vm.stack.lastOrNull() ?: Screen.Home
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { vm.checkUpdate(ctx, false) }
    CrashReporter.lastScreen = when (top) {
        Screen.Permissions -> "الأذونات"
        Screen.Welcome -> "الترحيب"
        Screen.Home -> "الرئيسية"
        Screen.VideoSection -> "منتج الفيديو"
        Screen.AudioSection -> "منتج الصوت"
        Screen.MixSetup -> "خلفية صوتية"
        Screen.MergeVideos -> "دمج الفيديوهات"
        Screen.TrimMenu -> "قائمة القص"
        Screen.TrimRegions -> "قص أجزاء"
        Screen.TrimNormal -> "قص عادي"
        Screen.SilenceSetup -> "إزالة الصمت"
        Screen.VideoDenoiseSetup -> "إزالة ضوضاء الفيديو"
        Screen.ExtractAudio -> "استخراج الصوت"
        Screen.ExportSetup -> "التصدير"
        Screen.FxSetup -> "صدى وترددات"
        Screen.AudioTrim -> "قص الصوت"
        Screen.Recorder -> "التسجيل"
        Screen.AudioDenoiseSetup -> "إزالة ضوضاء الصوت"
        Screen.ConvertAudio -> "تحويل صيغة الصوت"
        Screen.EchoRange -> "صدى على جزء من الصوت"
        Screen.ImageToVideoSetup -> "صوت إلى فيديو"
        Screen.Progress -> "المعالجة"
        Screen.VideoPreview -> "معاينة الفيديو"
        Screen.AudioPreview -> "معاينة الصوت"
        Screen.Settings -> "الإعدادات"
        Screen.About -> "حول التطبيق"
        Screen.Projects -> "المشاريع"
        Screen.SpeedChange -> "تسريع وتبطيء"
        Screen.ImagesToVideo -> "فيديو من الصور"
        Screen.BannedWords -> "حذف الكلمات المحظورة"
        Screen.Captions -> "شرح الفيديو"
        Screen.EnhanceVideo -> "تحسين صوت الفيديو"
        Screen.EnhanceAudio -> "تحسين الصوت"
    }
    BackHandler(enabled = vm.stack.size > 1) {
        if (top == Screen.Progress) activity.moveTaskToBack(true) else vm.pop()
    }
    // After a crash the report is already saved on the device; offer it in one tap on next launch
    // so the exact stack trace can come back from his phone instead of being guessed.
    val showCrash = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) { showCrash.value = CrashReporter.hasReport(ctx) }
    if (showCrash.value) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showCrash.value = false },
            title = { androidx.compose.material3.Text("حصل خطأ آخر مرة") },
            text = { androidx.compose.material3.Text("تقدر تبعت تقرير الخطأ للمطوّر عشان يتصلح بسرعة.") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { showCrash.value = false; CrashReporter.share(ctx) }) {
                    androidx.compose.material3.Text("إرسال التقرير")
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showCrash.value = false }) {
                    androidx.compose.material3.Text("لاحقًا")
                }
            },
        )
    }
    Box(Modifier.fillMaxSize()) {
    when (top) {
        Screen.Permissions -> PermissionsScreen(vm)
        Screen.Welcome -> WelcomeScreen(vm, activity)
        Screen.Home -> HomeScreen(vm)
        Screen.VideoSection -> VideoSectionScreen(vm)
        Screen.AudioSection -> AudioSectionScreen(vm)
        Screen.MixSetup -> MixScreen(vm)
        Screen.MergeVideos -> MergeScreen(vm)
        Screen.TrimMenu -> TrimMenuScreen(vm)
        Screen.TrimRegions -> TrimRegionsScreen(vm)
        Screen.TrimNormal -> TrimNormalScreen(vm)
        Screen.SilenceSetup -> SilenceScreen(vm)
        Screen.VideoDenoiseSetup -> VideoDenoiseScreen(vm)
        Screen.ExtractAudio -> ExtractAudioScreen(vm)
        Screen.ExportSetup -> ExportScreen(vm)
        Screen.FxSetup -> FxScreen(vm)
        Screen.AudioTrim -> AudioTrimScreen(vm)
        Screen.Recorder -> RecorderScreen(vm)
        Screen.AudioDenoiseSetup -> AudioDenoiseScreen(vm)
        Screen.ConvertAudio -> ConvertAudioScreen(vm)
        Screen.EchoRange -> EchoRangeScreen(vm)
        Screen.ImageToVideoSetup -> ImageToVideoScreen(vm)
        Screen.Progress -> ProgressScreen(vm, activity)
        Screen.VideoPreview -> VideoPreviewScreen(vm)
        Screen.AudioPreview -> AudioPreviewScreen(vm)
        Screen.Settings -> SettingsScreen(vm)
        Screen.About -> AboutScreen(vm)
        Screen.Projects -> ProjectsScreen(vm)
        Screen.SpeedChange -> SpeedScreen(vm)
        Screen.ImagesToVideo -> ImagesToVideoScreen(vm)
        Screen.BannedWords -> BannedWordsScreen(vm)
        Screen.Captions -> CaptionsScreen(vm)
        Screen.EnhanceVideo -> EnhanceScreen(vm, true)
        Screen.EnhanceAudio -> EnhanceScreen(vm, false)
    }
        UpdateOverlay(vm, ctx)
    }
}
