package com.montajee

import android.net.Uri
import android.os.Bundle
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
    data object FxRegions : Screen
    data object ScreenRecord : Screen
    data object InternalAudio : Screen
    data object ImageToVideoSetup : Screen
    data object Progress : Screen
    data object VideoPreview : Screen
    data object AudioPreview : Screen
    data object AudioExport : Screen
    data object Settings : Screen
    data object About : Screen
    data object Projects : Screen
    data object SpeedChange : Screen
    data object ImagesToVideo : Screen
    data object BannedWords : Screen
    data object Captions : Screen
    data object EnhanceVideo : Screen
    data object EnhanceAudio : Screen
    data object AudioTools : Screen
    data object FxAdvanced : Screen
    data object BlindCamera : Screen
    data object BlindCameraLive : Screen
    data object RecorderActive : Screen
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
    /** المسار الخام (قبل المؤثرات) عشان المستخدم يقارن الأصل بالنسخة المنظفة في المعاينة. */
    var comparePath by mutableStateOf<String?>(null)
    var retry: Screen? = null

    val fx = FxParams()
    val studioFx = StudioFx()
    val toolParams = ToolParams()
    var studioTick by mutableIntStateOf(0)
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

    /**
     * Keeps the open screen and the chosen files across process death. While the system file
     * picker is in front, a low-memory device can reclaim the app; without this the user came back
     * to the home screen with everything lost.
     */
    fun saveTo(b: Bundle) {
        b.putStringArrayList("stack", ArrayList(stack.map { screenName(it) }))
        b.putString("video", video?.toString()); b.putString("videoName", videoName)
        b.putString("audio", audio?.toString()); b.putString("audioName", audioName)
        b.putString("music", music?.toString()); b.putString("musicName", musicName)
        b.putString("image", image?.toString()); b.putString("imageName", imageName)
        b.putString("resultPath", resultPath); b.putString("resultNote", resultNote)
        b.putString("resultKind", resultKind.name)
        b.putStringArrayList("mergeClips", ArrayList(mergeClips.map { it.toString() }))
        b.putStringArrayList("images", ArrayList(images.map { it.toString() }))
    }

    /** Restores a saved session, but only in a fresh process (never over live state). */
    fun restoreFrom(b: Bundle?) {
        if (b == null || stack.size > 1) return
        val names = b.getStringArrayList("stack") ?: return
        var screens = names.mapNotNull { screenByName(it) }
        // Never restore into the progress screen: with no job running it would sit on "preparing"
        // forever, and after a crash it would put the app straight back where it died.
        if (screens.lastOrNull() == Screen.Progress && Bus.job.value !is JobUi.Running) {
            screens = screens.dropLast(1).ifEmpty { listOf(Screen.Home) }
        }
        if (screens.isNotEmpty()) { stack.clear(); stack.addAll(screens) }
        video = b.getString("video")?.let { Uri.parse(it) }; videoName = b.getString("videoName")
        audio = b.getString("audio")?.let { Uri.parse(it) }; audioName = b.getString("audioName")
        music = b.getString("music")?.let { Uri.parse(it) }; musicName = b.getString("musicName")
        image = b.getString("image")?.let { Uri.parse(it) }; imageName = b.getString("imageName")
        resultPath = b.getString("resultPath"); resultNote = b.getString("resultNote") ?: ""
        resultKind = runCatching { Kind.valueOf(b.getString("resultKind") ?: "VIDEO") }.getOrDefault(Kind.VIDEO)
        mergeClips = b.getStringArrayList("mergeClips")?.map { Uri.parse(it) } ?: emptyList()
        images = b.getStringArrayList("images")?.map { Uri.parse(it) } ?: emptyList()
    }

    fun screenName(s: Screen): String = when (s) {
        Screen.Permissions -> "Permissions"; Screen.Welcome -> "Welcome"; Screen.Home -> "Home"
        Screen.VideoSection -> "VideoSection"; Screen.AudioSection -> "AudioSection"
        Screen.MixSetup -> "MixSetup"; Screen.MergeVideos -> "MergeVideos"
        Screen.TrimMenu -> "TrimMenu"; Screen.TrimRegions -> "TrimRegions"; Screen.TrimNormal -> "TrimNormal"
        Screen.SilenceSetup -> "SilenceSetup"; Screen.VideoDenoiseSetup -> "VideoDenoiseSetup"
        Screen.ExtractAudio -> "ExtractAudio"; Screen.ExportSetup -> "ExportSetup"
        Screen.FxSetup -> "FxSetup"; Screen.AudioTrim -> "AudioTrim"; Screen.Recorder -> "Recorder"
        Screen.AudioDenoiseSetup -> "AudioDenoiseSetup"; Screen.ConvertAudio -> "ConvertAudio"
        Screen.EchoRange -> "EchoRange"; Screen.FxRegions -> "FxRegions"; Screen.ScreenRecord -> "ScreenRecord"; Screen.InternalAudio -> "InternalAudio"; Screen.ImageToVideoSetup -> "ImageToVideoSetup"
        Screen.Progress -> "Progress"; Screen.VideoPreview -> "VideoPreview"; Screen.AudioPreview -> "AudioPreview"
        Screen.AudioExport -> "AudioExport"
        Screen.Settings -> "Settings"; Screen.About -> "About"; Screen.Projects -> "Projects"
        Screen.SpeedChange -> "SpeedChange"; Screen.ImagesToVideo -> "ImagesToVideo"
        Screen.BannedWords -> "BannedWords"; Screen.Captions -> "Captions"
        Screen.EnhanceVideo -> "EnhanceVideo"; Screen.EnhanceAudio -> "EnhanceAudio"
        Screen.AudioTools -> "AudioTools"; Screen.FxAdvanced -> "FxAdvanced"
        Screen.BlindCamera -> "BlindCamera"
        Screen.BlindCameraLive -> "BlindCameraLive"
        Screen.RecorderActive -> "RecorderActive"
    }

    fun screenByName(n: String): Screen? = when (n) {
        "Permissions" -> Screen.Permissions; "Welcome" -> Screen.Welcome; "Home" -> Screen.Home
        "VideoSection" -> Screen.VideoSection; "AudioSection" -> Screen.AudioSection
        "MixSetup" -> Screen.MixSetup; "MergeVideos" -> Screen.MergeVideos
        "TrimMenu" -> Screen.TrimMenu; "TrimRegions" -> Screen.TrimRegions; "TrimNormal" -> Screen.TrimNormal
        "SilenceSetup" -> Screen.SilenceSetup; "VideoDenoiseSetup" -> Screen.VideoDenoiseSetup
        "ExtractAudio" -> Screen.ExtractAudio; "ExportSetup" -> Screen.ExportSetup
        "FxSetup" -> Screen.FxSetup; "AudioTrim" -> Screen.AudioTrim; "Recorder" -> Screen.Recorder
        "AudioDenoiseSetup" -> Screen.AudioDenoiseSetup; "ConvertAudio" -> Screen.ConvertAudio
        "EchoRange" -> Screen.EchoRange; "FxRegions" -> Screen.FxRegions; "ScreenRecord" -> Screen.ScreenRecord; "InternalAudio" -> Screen.InternalAudio; "ImageToVideoSetup" -> Screen.ImageToVideoSetup
        "Progress" -> Screen.Progress; "VideoPreview" -> Screen.VideoPreview; "AudioPreview" -> Screen.AudioPreview
        "AudioExport" -> Screen.AudioExport
        "Settings" -> Screen.Settings; "About" -> Screen.About; "Projects" -> Screen.Projects
        "SpeedChange" -> Screen.SpeedChange; "ImagesToVideo" -> Screen.ImagesToVideo
        "BannedWords" -> Screen.BannedWords; "Captions" -> Screen.Captions
        "EnhanceVideo" -> Screen.EnhanceVideo; "EnhanceAudio" -> Screen.EnhanceAudio
        "AudioTools" -> Screen.AudioTools; "FxAdvanced" -> Screen.FxAdvanced
        "BlindCamera" -> Screen.BlindCamera
        "BlindCameraLive" -> Screen.BlindCameraLive
        "RecorderActive" -> Screen.RecorderActive
        else -> null
    }

    fun startOver() {
        video = null; videoName = null; audio = null; audioName = null
        music = null; musicName = null; image = null; imageName = null
        resultPath = null; resultNote = ""
    }
}
