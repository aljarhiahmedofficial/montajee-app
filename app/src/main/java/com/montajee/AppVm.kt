package com.montajee

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
    data object SpeedChange : Screen
    data object ImagesToVideo : Screen
    data object BannedWords : Screen
    data object Captions : Screen
    data object EnhanceVideo : Screen
    data object EnhanceAudio : Screen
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
    var images by mutableStateOf<List<Uri>>(emptyList())
    var captionLines by mutableStateOf<List<CaptionLine>>(emptyList())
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
    var updateBytes by mutableLongStateOf(0L)
    var updateTotal by mutableLongStateOf(0L)
    var updateReady by mutableStateOf(false)
    var updateError by mutableStateOf("")
    var updateChecking by mutableStateOf(false)
    var updateStatus by mutableStateOf("")
    private var updateFile: File? = null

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
        // The download screen shows on the same tap, before any network work starts.
        updateError = ""
        updateProgress = 0
        updateBytes = 0L
        updateTotal = info.size
        updateReady = false
        updateDownloading = true
        updateFile?.let { runCatching { it.delete() } }
        updateFile = null
        Updater.download(
            ctx, info,
            onProgress = { read, total ->
                updateBytes = read
                if (total > 0) updateTotal = total
                val t = if (total > 0) total else info.size
                updateProgress = if (t > 0) ((read * 100) / t).toInt().coerceIn(0, 100) else 0
            },
            onDone = { file, err ->
                updateDownloading = false
                updateFile = file
                updateReady = file != null
                if (file == null) {
                    updateError = err ?: "تعذر تنزيل التحديث. تحقق من اتصالك بالإنترنت وحاول مرة أخرى."
                } else {
                    updateProgress = 100
                    if (updateTotal > 0) updateBytes = updateTotal
                    if (Updater.canInstall(ctx)) Updater.install(ctx, file)
                }
            },
        )
    }

    fun installUpdate(ctx: android.content.Context) {
        val f = updateFile ?: return
        if (Updater.canInstall(ctx)) {
            Updater.install(ctx, f)
        } else {
            Updater.openInstallSettings(ctx)
        }
    }

    fun closeUpdate() {
        if (updateDownloading) return
        updateFile?.let { runCatching { it.delete() } }
        updateFile = null
        updateReady = false
        updateError = ""
        updateProgress = 0
        updateBytes = 0L
        updateInfo = null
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
