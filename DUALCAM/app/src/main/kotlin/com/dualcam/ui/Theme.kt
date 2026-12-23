package com.dualcam.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

object Palette {
    val ink = Color(0xFF08090B)
    val charcoal = Color(0xFF121418)
    val raised = Color(0xFF1B1E23)
    val glass = Color(0xC2101216)
    val line = Color(0x1FFFFFFF)
    val text = Color(0xFFF4F1EA)
    val dim = Color(0xFFA3A5AC)
    /** Tungsten: selection and the word to be spoken. */
    val amber = Color(0xFFF2B544)
    /** Tally light: only for recording. */
    val tally = Color(0xFFFF3B30)
    val good = Color(0xFF6BD68F)
}

private val base = TextStyle(color = Palette.text, letterSpacing = 0.sp)

private val typography = Typography(
    displaySmall = base.copy(fontSize = 38.sp, lineHeight = 42.sp, fontWeight = FontWeight.Light, letterSpacing = 0.22.em),
    headlineSmall = base.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Medium),
    titleLarge = base.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium),
    titleMedium = base.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
    bodyLarge = base.copy(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = base.copy(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = base.copy(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = base.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelMedium = base.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = base.copy(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
)

/** Digits of equal width, so a running timer does not wobble. */
val timecodeStyle = base.copy(fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum", letterSpacing = 0.04.em)

@Composable
fun DualCamTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Palette.amber, onPrimary = Palette.ink, primaryContainer = Color(0xFF3A2E14), onPrimaryContainer = Palette.amber,
        secondary = Palette.text, onSecondary = Palette.ink, secondaryContainer = Palette.raised, onSecondaryContainer = Palette.text,
        background = Palette.ink, onBackground = Palette.text, surface = Palette.charcoal, onSurface = Palette.text,
        surfaceVariant = Palette.raised, onSurfaceVariant = Palette.dim, surfaceContainer = Palette.charcoal, surfaceContainerHigh = Palette.raised,
        surfaceContainerHighest = Palette.raised, surfaceContainerLow = Palette.charcoal, outline = Color(0xFF3A3D44), outlineVariant = Color(0xFF26292F),
        error = Palette.tally, onError = Color.White,
    ),
    typography = typography,
    shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp)),
    content = content,
)
