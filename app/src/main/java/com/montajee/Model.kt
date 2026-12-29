package com.montajee

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow

enum class Kind { VIDEO, AUDIO }

/** Time range in milliseconds (start inclusive, end exclusive). */
data class Seg(val startMs: Long, val endMs: Long)

/** Audio effect settings, shared live with the preview player and the export render. */
class FxParams {
    @Volatile var version = 0
    // 5-band EQ gains in dB: 60Hz shelf, 250Hz, 1kHz, 4kHz, 12kHz shelf
    val eq = FloatArray(5)
    @Volatile var echoOn = false
    @Volatile var echoDelayMs = 320f
    @Volatile var echoFeedback = 0.35f
    @Volatile var echoMix = 0.35f
    @Volatile var reverbOn = false
    @Volatile var reverbRoom = 0.5f
    @Volatile var reverbDamp = 0.5f
    @Volatile var reverbMix = 0.25f
    @Volatile var gainDb = 0f

    fun touch() { version++ }
    fun copy(): FxParams = FxParams().also {
        for (i in eq.indices) it.eq[i] = eq[i]
        it.echoOn = echoOn; it.echoDelayMs = echoDelayMs; it.echoFeedback = echoFeedback; it.echoMix = echoMix
        it.reverbOn = reverbOn; it.reverbRoom = reverbRoom; it.reverbDamp = reverbDamp; it.reverbMix = reverbMix
        it.gainDb = gainDb
    }
    fun tailMs(): Long {
        var t = 0L
        if (echoOn && echoMix > 0.01f) t = maxOf(t, (echoDelayMs * 6).toLong().coerceAtMost(4000L))
        if (reverbOn && reverbMix > 0.01f) t = maxOf(t, 2500L)
        return t
    }
}

sealed interface Job {
    data class Mix(val video: Uri, val music: Uri, val musicVol: Float, val origVol: Float) : Job
    /** Keep only [keep] ranges of the video (null = whole). */
    data class VideoCut(val video: Uri, val keep: List<Seg>) : Job
    data class Silence(val video: Uri, val strength: Float, val minSilenceMs: Int, val padMs: Int) : Job
    data class Export(
        val video: Uri, val title: String, val details: String,
        val shortSide: Int, val mime: String, val fps: Int, val bitsPerPixel: Float,
    ) : Job
    data class AudioFx(val audio: Uri, val fx: FxParams) : Job
    data class AudioCut(val audio: Uri, val keep: List<Seg>?) : Job
    data class VideoDenoise(val video: Uri, val params: DenoiseParams) : Job
    data class AudioDenoise(val audio: Uri, val params: DenoiseParams) : Job
    data class ImageToVideo(val image: Uri, val audio: Uri, val width: Int, val height: Int) : Job
    data class SaveAudio(
        val path: String, val displayName: String, val params: ConvertParams? = null,
        val title: String = "", val artist: String = "", val album: String = "",
    ) : Job
    /** Join several clips in order into one file, normalised to the first clip's size. */
    data class Merge(val clips: List<Uri>) : Job
    data class ConvertAudio(val audio: Uri, val params: ConvertParams, val name: String) : Job
    /** Echo/reverb on one marked range of a video's audio; the rest stays untouched. */
    data class EchoRange(val video: Uri, val startMs: Long, val endMs: Long, val fx: FxParams) : Job
    /** منطقة زمنية في الفيديو بمؤثر كامل (نفس سلسلة الاستوديو). */
    data class Region(val startMs: Long, val endMs: Long, val fx: StudioFx)
    data class FxRegions(val video: Uri, val regions: List<Region>) : Job
    /** Speed the whole video up or down, audio kept in sync and pitch preserved. */
    data class Speed(val video: Uri, val rate: Float) : Job
    /** Build a video from still images shown one after another, with optional music. */
    data class ImagesToVideo(val images: List<Uri>, val perImageMs: Long, val audio: Uri?, val width: Int, val height: Int) : Job
    /** Silence, mask with a tone, or cut one marked range (used for forbidden words). */
    data class MuteRange(val video: Uri, val startMs: Long, val endMs: Long, val method: Int, val strength: Float) : Job
    /** Loudness normalisation, noise/hum removal, EQ and compression for a video's audio or an audio file. */
    data class Enhance(val uri: Uri, val isVideo: Boolean, val params: EnhanceParams) : Job
    /** Burn timed text lines into the video. */
    data class Captions(val video: Uri, val lines: List<CaptionLine>, val color: Int, val sizePct: Float, val anchorX: Float, val anchorY: Float) : Job
    /** Render a studio recording (dry WAV) through the live effect chain and save it. */
    data class StudioSave(
        val dryPath: String, val fx: StudioFx, val name: String, val keepDry: Boolean = false,
        val params: ConvertParams? = null,
    ) : Job
    /** Render a studio recording through the effect chain only, so the normal preview/export path can follow. */
    data class StudioRender(val dryPath: String, val fx: StudioFx) : Job
    /** One audio-editor tool applied to a copy of the file (trim, fade, EQ, pitch, mix, ...). */
    data class AudioTool(val path: String, val params: ToolParams) : Job
}

/** One timed caption line. Times are milliseconds on the video timeline. */
data class CaptionLine(val text: String, val startMs: Long, val endMs: Long)

sealed interface JobUi {
    data object Idle : JobUi
    data class Running(val label: String, val progress: Int) : JobUi
    data class Done(val path: String, val kind: Kind, val note: String = "") : JobUi
    data class Saved(val displayPath: String, val kind: Kind, val uri: String = "") : JobUi
    data class Failed(val message: String) : JobUi
}

/** Process-wide bridge between the services and the UI (both run in the same process). */
object Bus {
    val job = MutableStateFlow<JobUi>(JobUi.Idle)
    /** false when the device refused a foreground service and the job runs only while the app is open. */
    val fgsOk = MutableStateFlow(true)
    @Volatile var pending: Job? = null

    val rec = MutableStateFlow<RecUi>(RecUi.Idle)
    val studio = MutableStateFlow<StudioUi>(StudioUi.Idle)
}

sealed interface RecUi {
    data object Idle : RecUi
    data class Recording(val elapsedMs: Long, val level: Float, val paused: Boolean) : RecUi
    data class Done(val path: String, val durationMs: Long) : RecUi
    data class Failed(val message: String) : RecUi
}

data class RecSettings(
    val sampleRate: Int = 44100,
    val stereo: Boolean = false,
    val gain: Float = 1f,
    val noiseSuppress: Boolean = true,
    val agc: Boolean = false,
)
