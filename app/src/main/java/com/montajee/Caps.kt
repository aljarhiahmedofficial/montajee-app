package com.montajee

import android.media.MediaCodecList
import android.media.MediaFormat
import kotlin.math.max
import kotlin.math.min

object Caps {
    /** Does any hardware/software encoder for [mime] support w x h (landscape-normalised) at [fps]? */
    fun encoderSupports(mime: String, w: Int, h: Int, fps: Int): Boolean {
        val lw = max(w, h); val lh = min(w, h)
        return try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(mime, true) } && try {
                    val vc = info.getCapabilitiesForType(mime).videoCapabilities
                    vc.isSizeSupported(lw, lh) && (fps <= 0 || vc.areSizeAndRateSupported(lw, lh, fps.toDouble()))
                } catch (e: Exception) { false }
            }
        } catch (e: Exception) { false }
    }
    const val AVC = MediaFormat.MIMETYPE_VIDEO_AVC
    const val HEVC = MediaFormat.MIMETYPE_VIDEO_HEVC
}
