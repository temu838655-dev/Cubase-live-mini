package com.cubaselive.mini.ui.theme

import android.graphics.Typeface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Design tokens of the studio look: OLED black, glass panels, one mint accent. */
object Studio {
    val Bg = Color(0xFF0D0E12)
    val Surface = Color(0xFF14161C)
    val SurfaceHigh = Color(0xFF1C1F27)
    val SurfaceTop = Color(0xFF232733)
    val Outline = Color(0x24FFFFFF)
    val OutlineStrong = Color(0x3DFFFFFF)

    val Accent = Color(0xFF3DF2C0)
    val AccentDim = Color(0xFF1B8C72)
    val Violet = Color(0xFF9B8CFF)
    val Warning = Color(0xFFFFC857)
    val Danger = Color(0xFFFF5C6C)

    val TextPrimary = Color(0xFFF2F4F8)
    val TextSecondary = Color(0xFF9AA3B2)
    val TextDisabled = Color(0xFF5A6272)

    val MeterGreen = Color(0xFF3DF2C0)
    val MeterYellow = Color(0xFFFFC857)
    val MeterRed = Color(0xFFFF5C6C)

    private val Condensed = FontFamily(Typeface.create("sans-serif-condensed", Typeface.NORMAL))
    private val CondensedBold = FontFamily(Typeface.create("sans-serif-condensed", Typeface.BOLD))

    val Title = TextStyle(fontFamily = CondensedBold, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = 1.sp, color = TextPrimary)
    val Heading = TextStyle(fontFamily = CondensedBold, fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = 1.6.sp, color = TextSecondary)
    val Body = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp, lineHeight = 20.sp, color = TextPrimary)
    val BodyDim = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 13.sp, lineHeight = 18.sp, color = TextSecondary)
    val Label = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 0.6.sp, color = TextSecondary)
    val Value = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, fontSize = 12.sp, color = TextPrimary)
    val BigValue = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = TextPrimary)
    val Button = TextStyle(fontFamily = CondensedBold, fontWeight = FontWeight.Bold, fontSize = 16.sp, letterSpacing = 1.sp)
}

/** True when Low-End Mode is on: no infinite animations, flat surfaces, slower meters. */
val LocalLowEnd = staticCompositionLocalOf { false }

private val StudioColors = darkColorScheme(
    primary = Studio.Accent,
    onPrimary = Studio.Bg,
    primaryContainer = Studio.AccentDim,
    onPrimaryContainer = Studio.TextPrimary,
    secondary = Studio.Violet,
    onSecondary = Studio.Bg,
    background = Studio.Bg,
    onBackground = Studio.TextPrimary,
    surface = Studio.Surface,
    onSurface = Studio.TextPrimary,
    surfaceVariant = Studio.SurfaceHigh,
    onSurfaceVariant = Studio.TextSecondary,
    surfaceContainer = Studio.SurfaceHigh,
    surfaceContainerHigh = Studio.SurfaceTop,
    error = Studio.Danger,
    onError = Studio.Bg,
    outline = Studio.OutlineStrong,
    outlineVariant = Studio.Outline,
)

@Composable
fun StudioTheme(lowEnd: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLowEnd provides lowEnd) {
        MaterialTheme(colorScheme = StudioColors, content = content)
    }
}
