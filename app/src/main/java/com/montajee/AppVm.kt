package com.montajee

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import java.io.File

sealed interface Screen {
    data object Permissions : Screen
    data object Welcome : Screen
    data object Home : Screen
    data object VideoSection : Screen
    data object AudioSection : Screen
    data object MixSetup : Screen
    data object MergeVideos : Screen
    data object TrimMenu : Screen
    data object TrimRegions : Screen
    data object TrimNormal : Screen
    data object SilenceSetup : Screen
    data object VideoDenoiseSetup : Screen
    data object ExtractAudio : Screen
    data object ExportSetup : Screen
    data object FxSetup : Screen
    data object AudioTrim : Screen
    data object Recorder : Screen
    data object AudioDenoiseSetup : Screen
    data object ConvertAudio : Screen
    data object EchoRange : Screen
    data object ImageToVideoSetup : Screen
    data object Progress : Screen
    data object VideoPreview : Screen
    data object AudioPreview : Screen
    data object Settings : Screen
    data object About : Screen
    data object Projects : Screen
}

class AppVm : ViewModel() {
    val stack = mutableStateListOf<Screen>()

    var video by mutableStateOf<Uri?>(null)
    var videoName by mutableStateOf<String?>(null)
    var audio by mutableStateOf<Uri?>(null)
    var audioName by mutableStateOf<String?>(null)
    var music by mutableStateOf<Uri?>(null)
    var musicName by mutableStateOf<String?>(null)
    var mergeClips by mutableStateOf<List<Uri>>(emptyList())
    var image by mutableStateOf<Uri?>(null)
    var imageName by mutableStateOf<String?>(null)

    var musicVol by mutableStateOf(0.3f)
    var origVol by mutableStateOf(1.0f)

    var resultPath by mutableStateOf<String?>(null)
    var resultKind by mutableStateOf(Kind.VIDEO)
    var resultNote by mutableStateOf("")
    var retry: Screen? = null

    val fx = FxParams()
    var fxTick by mutableIntStateOf(0)
    val dnVideo = DenoiseParams()
    val dnAudio = DenoiseParams()
    var dnTick by mutableIntStateOf(0)

    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun replaceTop(s: Screen) { if (stack.isNotEmpty()) stack[stack.lastIndex] = s else stack.add(s) }
    fun goHome() { stack.clear(); stack.add(Screen.Home) }
    fun goTo(vararg path: Screen) { stack.clear(); stack.addAll(path) }

    fun adoptResultAsVideo() {
        val p = resultPath ?: return
        video = Uri.fromFile(File(p)); videoName = "نتيجة العملية السابقة"
    }
    fun adoptResultAsAudio() {
        val p = resultPath ?: return
        audio = Uri.fromFile(File(p)); audioName = "نتيجة العملية السابقة"
    }
    var updateInfo by mutableStateOf<UpdateInfo?>(null)
    var updateDownloading by mutableStateOf(false)
    var updateProgress by mutableIntStateOf(0)
    var updateChecking by mutableStateOf(false)
    var updateStatus by mutableStateOf("")
    private var updateFile: java.io.File? = null

    fun checkUpdate(ctx: android.content.Context, force: Boolean) {
        if (updateChecking || updateDownloading) return
        updateChecking = true
        if (force) updateStatus = ""
        Updater.check(ctx, force) { info, wasForced ->
            updateChecking = false
            if (info == null) {
                if (wasForced) updateStatus = "أنت على أحدث إصدار من منتاجي."
            } else if (wasForced || Updater.skipped(ctx) != info.version) {
                updateStatus = ""
                updateInfo = info
            }
        }
    }

    fun startUpdate(ctx: android.content.Context) {
        val info = updateInfo ?: return
        val existing = updateFile
        if (existing != null && existing.exists()) {
            if (Updater.canInstall(ctx)) {
                Updater.install(ctx, existing)
            } else {
                updateStatus = "لإكمال التثبيت: فعّل السماح بتثبيت التطبيقات في الإعدادات التي ستُفتح الآن، ثم ارجع واضغط «تحديث الآن»."
                Updater.openInstallSettings(ctx)
            }
            return
        }
        updateDownloading = true
        updateProgress = 0
        updateStatus = ""
        Updater.download(ctx, info, onProgress = { p -> updateProgress = p }, onDone = { file ->
            updateDownloading = false
            updateFile = file
            if (file == null) {
                updateStatus = "تعذر تنزيل التحديث. تحقق من اتصالك بالإنترنت وحاول مرة أخرى."
            } else if (Updater.canInstall(ctx)) {
                Updater.install(ctx, file)
            } else {
                updateStatus = "لإكمال التثبيت: فعّل السماح بتثبيت التطبيقات في الإعدادات التي ستُفتح الآن، ثم ارجع واضغط «تحديث الآن»."
                Updater.openInstallSettings(ctx)
            }
        })
    }

    fun laterUpdate(ctx: android.content.Context) {
        updateInfo?.let { Updater.skip(ctx, it.version) }
        updateInfo = null
    }

    fun startOver() {
        video = null; videoName = null; audio = null; audioName = null
        music = null; musicName = null; image = null; imageName = null
        resultPath = null; resultNote = ""
    }
}
