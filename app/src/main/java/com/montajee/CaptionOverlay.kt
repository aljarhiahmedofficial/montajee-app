package com.montajee

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.annotation.OptIn
import androidx.media3.common.OverlaySettings
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.StaticOverlaySettings

/**
 * Draws the caption line that belongs to the frame's moment on top of the video. The bitmap is
 * rendered here (so colour, size and line wrapping are exact) and cached per line.
 */
@OptIn(UnstableApi::class)
class TimedCaptionOverlay(
    private val lines: List<CaptionLine>,
    private val color: Int,
    private val textHeightPx: Int,
    private val frameWidth: Int,
    anchorX: Float,
    anchorY: Float,
) : BitmapOverlay() {

    private val settings: OverlaySettings = StaticOverlaySettings.Builder()
        .setOverlayFrameAnchor(anchorX, anchorY)
        .setScale(1f, 1f)
        .build()

    private var lastText: String? = null
    private var lastBitmap: Bitmap? = null
    private val blank: Bitmap by lazy { Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888) }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val ms = presentationTimeUs / 1000L
        val line = lines.firstOrNull { ms >= it.startMs && ms < it.endMs } ?: return blank
        if (line.text == lastText) lastBitmap?.let { return it }
        val bm = render(line.text)
        lastText = line.text
        lastBitmap = bm
        return bm
    }

    private fun render(text: String): Bitmap {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = textHeightPx.toFloat()
            isFakeBoldText = true
        }
        val maxW = (frameWidth * 0.9f).toInt().coerceAtLeast(textHeightPx * 4)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
        val padH = (textHeightPx * 0.35f).toInt()
        val padV = (textHeightPx * 0.22f).toInt()
        val w = (layout.width + padH * 2).coerceAtLeast(2)
        val h = (layout.height + padV * 2).coerceAtLeast(2)
        val bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bm)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.argb(150, 0, 0, 0) }
        val r = textHeightPx * 0.22f
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, bg)
        c.translate(padH.toFloat(), padV.toFloat())
        layout.draw(c)
        return bm
    }
}
