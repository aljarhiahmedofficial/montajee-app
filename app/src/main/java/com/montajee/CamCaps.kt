package com.montajee

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaRecorder
import android.util.Size

/**
 * يقرأ الدقات ومعدلات الإطارات المدعومة فعليًا من كاميرا الجهاز نفسه
 * (مش قائمة ثابتة)، ومرتبة من الأعلى للأقل.
 */
object CamCaps {

    data class Opt(val w: Int, val h: Int, val fps: Int) {
        val label: String
            get() = if (fps > 0) "$w×$h، $fps إطار في الثانية" else "$w×$h"
        fun name(): String = when {
            w >= 3840 -> "4K UHD"
            w >= 2560 -> "2K"
            w >= 1920 -> "1080p"
            w >= 1280 -> "720p"
            w >= 854 -> "480p"
            else -> "دقة صغيرة"
        }
        fun spoken(): String = "${name()}، $w في $h" + if (fps > 0) "، $fps إطار في الثانية" else ""
    }

    private fun cameraId(ctx: Context, back: Boolean): String? = try {
        val cm = ctx.getSystemService(CameraManager::class.java) ?: return null
        val want = if (back) CameraCharacteristics.LENS_FACING_BACK else CameraCharacteristics.LENS_FACING_FRONT
        cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == want
        } ?: cm.cameraIdList.firstOrNull()
    } catch (_: Throwable) { null }

    private fun map(ctx: Context, back: Boolean) = try {
        val id = cameraId(ctx, back) ?: return null
        val cm = ctx.getSystemService(CameraManager::class.java) ?: return null
        cm.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
    } catch (_: Throwable) { null }

    /** دقات الفيديو المدعومة مع أعلى معدل إطارات لكل دقة. */
    fun video(ctx: Context, back: Boolean): List<Opt> = try {
        val m = map(ctx, back) ?: return emptyList()
        val sizes = m.getOutputSizes(MediaRecorder::class.java) ?: emptyArray<Size>()
        // أعلى معدل إطارات بيدعمه الجهاز فعلاً، من نطاقات الكاميرا نفسها
        val maxAe = try {
            val id = cameraId(ctx, back)
            val ch = if (id != null) ctx.getSystemService(CameraManager::class.java)?.getCameraCharacteristics(id) else null
            ch?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?.maxOfOrNull { it.upper } ?: 30
        } catch (_: Throwable) { 30 }
        sizes.asSequence()
            .filter { it.width >= 640 && it.height >= 480 && it.width <= 4096 && it.height <= 4096 }
            .map { s ->
                val dur = try { m.getOutputMinFrameDuration(MediaRecorder::class.java, s) } catch (_: Throwable) { 0L }
                val byDur = if (dur > 0) (1_000_000_000.0 / dur).toInt().coerceIn(1, 240) else 0
                val fps = if (byDur > 0) minOf(byDur, maxAe) else maxAe
                Opt(s.width, s.height, snapFps(fps))
            }
            .distinctBy { it.w to it.h }
            .sortedWith(compareByDescending<Opt> { it.w.toLong() * it.h }.thenByDescending { it.fps })
            .take(8)
            .toList()
    } catch (_: Throwable) { emptyList() }

    /** دقات الصور (JPEG) المدعومة، من الأعلى للأقل. */
    fun photo(ctx: Context, back: Boolean): List<Opt> = try {
        val m = map(ctx, back) ?: return emptyList()
        val sizes = m.getOutputSizes(ImageFormat.JPEG) ?: emptyArray<Size>()
        sizes.asSequence()
            .filter { it.width >= 640 && it.height >= 480 }
            .map { Opt(it.width, it.height, 0) }
            .distinctBy { it.w to it.h }
            .sortedByDescending { it.w.toLong() * it.h }
            .take(8)
            .toList()
    } catch (_: Throwable) { emptyList() }

    /** يقرّب المعدل لأقرب معدل معروف عشان القائمة تبقى مفهومة. */
    private fun snapFps(fps: Int): Int {
        val known = intArrayOf(24, 25, 30, 48, 50, 60, 90, 120, 240)
        var best = 30
        var diff = Int.MAX_VALUE
        for (k in known) {
            val d = kotlin.math.abs(k - fps)
            if (d < diff) { diff = d; best = k }
        }
        return if (diff <= 6) best else fps
    }

    /** أقرب دقة من القائمة لدقة محفوظة، عشان اختيار قديم ما يبوّظش الشاشة على جهاز تاني. */
    fun nearest(list: List<Opt>, w: Int, h: Int): Opt? {
        if (list.isEmpty()) return null
        return list.minByOrNull { kotlin.math.abs(it.w.toLong() * it.h - w.toLong() * h) }
    }
}
