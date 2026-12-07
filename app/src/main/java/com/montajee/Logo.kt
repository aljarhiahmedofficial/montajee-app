package com.montajee

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The Montajee mark: a soft squircle with a play triangle and a three-bar sound wave. */
@Composable
fun LogoMark(size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size).semantics { contentDescription = "شعار منتاجي" }) {
        val s = this.size.minDimension
        drawRoundRect(Teal, Offset.Zero, Size(s, s), CornerRadius(s * 0.28f))
        drawCircle(Lavender.copy(alpha = 0.55f), s * 0.2f, Offset(s * 0.76f, s * 0.24f))
        val tri = Path().apply {
            moveTo(s * 0.34f, s * 0.22f)
            lineTo(s * 0.34f, s * 0.58f)
            lineTo(s * 0.66f, s * 0.40f)
            close()
        }
        drawPath(tri, Color.White)
        val barW = s * 0.085f
        val heights = floatArrayOf(0.12f, 0.2f, 0.12f, 0.17f, 0.09f)
        val gap = s * 0.045f
        val total = heights.size * barW + (heights.size - 1) * gap
        var x = (s - total) / 2f
        for (h in heights) {
            val bh = s * h
            drawRoundRect(TealSoft, Offset(x, s * 0.78f - bh / 2f), Size(barW, bh), CornerRadius(barW / 2f))
            x += barW + gap
        }
    }
}

@Composable
fun BrandName(modifier: Modifier = Modifier, large: Boolean = true) {
    Column(modifier.clearAndSetSemantics { contentDescription = "منتاجي" }, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "منتاجي",
            fontSize = if (large) 48.sp else 30.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Teal,
            textAlign = TextAlign.Center,
        )
        Box(
            Modifier.width(if (large) 72.dp else 44.dp).height(if (large) 6.dp else 4.dp)
                .clip(RoundedCornerShape(50)).background(Lavender)
        )
    }
}
