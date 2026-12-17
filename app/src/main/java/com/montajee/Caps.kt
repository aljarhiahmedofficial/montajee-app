package com.montajee

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

object Caps {
    const val AVC = MediaFormat.MIMETYPE_VIDEO_AVC
    const val HEVC = MediaFormat.MIMETYPE_VIDEO_HEVC

    /**
     * Reading the device's codec list is a slow system call, and it used to run on the UI thread
     * for every option on every redraw, which froze the screen while the export details were being
     * typed. The encoder list is read once and each answer is remembered.
     */
    @Volatile private var encoders: Array<MediaCodecInfo>? = null
    private val answers = ConcurrentHashMap<String, Boolean>()

    private fun encoderList(): Array<MediaCodecInfo> {
        encoders?.let { return it }
        synchronized(this) {
            encoders?.let { return it }
            val list = try {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }.toTypedArray()
            } catch (e: Exception) {
                emptyArray()
            }
            encoders = list
            return list
        }
    }

    /** Does any encoder for [mime] support w x h (landscape-normalised) at [fps]? Answers are cached. */
    fun encoderSupports(mime: String, w: Int, h: Int, fps: Int): Boolean {
        if (w <= 0 || h <= 0) return false
        val lw = max(w, h)
        val lh = min(w, h)
        val key = "$mime|$lw|$lh|$fps"
        answers[key]?.let { return it }
        val ok = try {
            encoderList().any { info ->
                info.supportedTypes.any { it.equals(mime, true) } && try {
                    val vc = info.getCapabilitiesForType(mime).videoCapabilities
                    vc.isSizeSupported(lw, lh) && (fps <= 0 || vc.areSizeAndRateSupported(lw, lh, fps.toDouble()))
                } catch (e: Exception) {
                    false
                }
            }
        } catch (e: Exception) {
            false
        }
        answers[key] = ok
        return ok
    }
}
