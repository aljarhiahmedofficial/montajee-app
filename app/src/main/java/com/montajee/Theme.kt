package com.montajee

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape

val Teal = Color(0xFF2A625E)
val TealSoft = Color(0xFFDDEEEA)
val Lavender = Color(0xFF5B5786)
val LavenderSoft = Color(0xFFEAE8F4)
val Ink = Color(0xFF1F2D2B)
val Paper = Color(0xFFF4F7F6)

private val Scheme = lightColorScheme(
    primary = Teal,
    onPrimary = Color.White,
    primaryContainer = TealSoft,
    onPrimaryContainer = Ink,
    secondary = Lavender,
    onSecondary = Color.White,
    secondaryContainer = LavenderSoft,
    onSecondaryContainer = Ink,
    background = Paper,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFE7F1EF),
    surfaceContainerHighest = Color(0xFFEDF4F2),
    outlineVariant = Color(0xFFD3E0DE),
    onSurfaceVariant = Color(0xFF3D4F4C),
    error = Color(0xFFB3261E),
    outline = Color(0xFF6F7F7C),
)

@Composable
fun MontajeeTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = Scheme,
            shapes = Shapes(
                small = RoundedCornerShape(12.dp),
                medium = RoundedCornerShape(18.dp),
                large = RoundedCornerShape(24.dp),
            ),
            typography = Typography(
                headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, lineHeight = 40.sp),
                headlineMedium = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 34.sp),
                titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp),
                titleMedium = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 26.sp),
                bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 27.sp),
                bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 24.sp),
                labelLarge = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
            ),
            content = content,
        )
    }
}
