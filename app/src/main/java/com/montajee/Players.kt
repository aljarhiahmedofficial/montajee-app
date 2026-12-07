package com.montajee

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

@Stable
class PState(val player: ExoPlayer) {
    var pos by mutableLongStateOf(0L)
    var dur by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    fun seekTo(ms: Long) { player.seekTo(ms.coerceIn(0, if (dur > 0) dur else Long.MAX_VALUE)); pos = ms }
    fun toggle() { if (player.isPlaying) player.pause() else { if (player.playbackState == Player.STATE_ENDED) player.seekTo(0); player.play() } }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun rememberPState(uri: Uri?, audioFx: (() -> Array<androidx.media3.common.audio.AudioProcessor>)? = null, stopAt: () -> Long = { -1L }): PState? {
    val ctx = LocalContext.current
    val ps = remember(uri) {
        if (uri == null) null else {
            val b = if (audioFx != null) {
                val rf = object : DefaultRenderersFactory(ctx) {
                    override fun buildAudioSink(context: android.content.Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                        DefaultAudioSink.Builder(context)
                            .setAudioProcessors(audioFx())
                            .build()
                }
                ExoPlayer.Builder(ctx, rf)
            } else ExoPlayer.Builder(ctx)
            try {
                val p = b.build()
                p.setMediaItem(MediaItem.fromUri(uri))
                p.prepare()
                PState(p)
            } catch (t: Throwable) {
                CrashReporter.log(ctx, "player", t)
                null
            }
        }
    }
    DisposableEffect(ps) { onDispose { ps?.player?.release() } }
    LaunchedEffect(ps) {
        if (ps == null) return@LaunchedEffect
        while (true) {
            ps.pos = ps.player.currentPosition
            val d = ps.player.duration
            ps.dur = if (d == C.TIME_UNSET) 0L else d
            ps.playing = ps.player.isPlaying
            val sa = stopAt()
            if (sa >= 0 && ps.player.isPlaying && ps.pos >= sa) ps.player.pause()
            delay(150)
        }
    }
    return ps
}

@Composable
fun VideoSurface(ps: PState) {
    Box(
        Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF1F2D2B))
            .clearAndSetSemantics { contentDescription = "شاشة عرض الفيديو" },
    ) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    player = ps.player
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
            },
            update = { it.player = ps.player },
            modifier = Modifier.fillMaxWidth().height(230.dp),
        )
    }
}

@Composable
fun PlayerControls(ps: PState, fine: Boolean = true) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "الموضع الحالي: ${fmtTime(ps.pos)} من ${fmtTime(ps.dur)}",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { contentDescription = "الموضع الحالي ${spoken(ps.pos)} من ${spoken(ps.dur)}" },
        )
        val maxV = if (ps.dur > 0) ps.dur.toFloat() else 1f
        Slider(
            value = ps.pos.toFloat().coerceIn(0f, maxV),
            onValueChange = { ps.seekTo(it.toLong()) },
            valueRange = 0f..maxV,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = "شريط موضع التشغيل"
                stateDescription = spoken(ps.pos)
            },
        )
        BigRow {
            ControlBtn(if (ps.playing) "إيقاف مؤقت" else "تشغيل") { ps.toggle() }
            ControlBtn("رجوع ٥ ثوانٍ") { ps.seekTo(ps.pos - 5000) }
            ControlBtn("تقديم ٥ ثوانٍ") { ps.seekTo(ps.pos + 5000) }
        }
        if (fine) BigRow {
            ControlBtn("رجوع ثانية") { ps.seekTo(ps.pos - 1000) }
            ControlBtn("تقديم ثانية") { ps.seekTo(ps.pos + 1000) }
            ControlBtn("رجوع ٠٫١ ثانية") { ps.seekTo(ps.pos - 100) }
            ControlBtn("تقديم ٠٫١ ثانية") { ps.seekTo(ps.pos + 100) }
        }
    }
}

@Composable
private fun BigRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.ControlBtn(text: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 6.dp),
        shape = MaterialTheme.shapes.small,
    ) { Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
}

/** Waveform with a shaded region. [regions] are in ms. */
@Composable
fun Waveform(peaks: FloatArray?, frameMs: Int, totalMs: Long, regions: List<Seg>, posMs: Long, description: String) {
    Canvas(
        Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(14.dp)).background(Color.White)
            .semantics { contentDescription = description },
    ) {
        val w = size.width; val h = size.height
        val total = if (totalMs > 0) totalMs.toFloat() else 1f
        for (r in regions) {
            val x0 = r.startMs / total * w; val x1 = r.endMs / total * w
            drawRect(Lavender.copy(alpha = 0.25f), Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(2f), h))
        }
        if (peaks != null && peaks.isNotEmpty()) {
            val cols = w.toInt().coerceAtLeast(1)
            for (c in 0 until cols) {
                val a = (c.toLong() * peaks.size / cols).toInt()
                val b = (((c + 1).toLong() * peaks.size / cols).toInt()).coerceAtLeast(a + 1).coerceAtMost(peaks.size)
                var m = 0f
                for (i in a until b) if (peaks[i] > m) m = peaks[i]
                val bh = (m * h * 0.95f).coerceAtLeast(2f)
                drawRect(Teal, Offset(c.toFloat(), (h - bh) / 2f), Size(1f, bh))
            }
        } else {
            drawRect(TealSoft, Offset(0f, h / 2f - 1f), Size(w, 2f))
        }
        val px = posMs / total * w
        drawRect(Color(0xFFB3261E), Offset(px, 0f), Size(3f, h))
    }
}
