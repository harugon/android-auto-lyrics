package com.harugon.autolyrics.ui

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.harugon.autolyrics.core.storage.ThemeMode

/** 黒地に白文字を基本とする高コントラスト配色。 */
val HighContrastColors: ColorScheme = darkColorScheme(
    primary = Color(0xFFFFE04A),
    onPrimary = Color.Black,
    secondaryContainer = Color(0xFFFFE04A),
    onSecondaryContainer = Color.Black,
    background = Color.Black,
    onBackground = Color.White,
    surface = Color.Black,
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFE6E6E6),
    surfaceContainer = Color.Black,
    surfaceContainerLow = Color(0xFF101010),
    surfaceContainerHigh = Color(0xFF1C1C1C),
    surfaceContainerHighest = Color(0xFF242424),
    outline = Color.White,
    outlineVariant = Color(0xFFBDBDBD),
)

fun colorSchemeFor(context: Context, dark: Boolean): ColorScheme =
    if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

@Composable
fun AppTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val colors = when (mode) {
        ThemeMode.SYSTEM -> colorSchemeFor(context, systemDark)
        ThemeMode.LIGHT -> colorSchemeFor(context, dark = false)
        ThemeMode.DARK -> colorSchemeFor(context, dark = true)
        ThemeMode.HIGH_CONTRAST -> HighContrastColors
    }
    MaterialExpressiveTheme(colorScheme = colors, motionScheme = MotionScheme.expressive(), content = content)
}

fun ThemeMode.isDark(systemDark: Boolean) = when (this) {
    ThemeMode.SYSTEM -> systemDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK, ThemeMode.HIGH_CONTRAST -> true
}
