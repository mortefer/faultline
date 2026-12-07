package com.mortefer.faultline.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

private val LightColors =
    lightColorScheme(
        primary = Color(0xFF2F5D8A),
        secondary = Color(0xFF55606E),
        tertiary = Color(0xFF8A5A2F),
    )

private val DarkColors =
    darkColorScheme(
        primary = Color(0xFF9CC4F2),
        secondary = Color(0xFFBCC7D6),
        tertiary = Color(0xFFF2BC8E),
    )

/** "No faults" green (Material 3 has no success colour): badge container / text, and icon tint. */
data class OkColors(
    val container: Color,
    val content: Color,
    val icon: Color,
)

val okColors: OkColors
    @Composable
    get() =
        if (isSystemInDarkTheme()) {
            OkColors(container = Color(0xFF1F4D2C), content = Color(0xFFB9F0C3), icon = Color(0xFF7BD88F))
        } else {
            OkColors(container = Color(0xFFCFEFD5), content = Color(0xFF0B3A19), icon = Color(0xFF2E7D32))
        }

/** Monospace style for codes, part numbers and the raw log. */
val CodeStyle = TextStyle(fontFamily = FontFamily.Monospace)

/** Material 3; follows the system light/dark setting and uses the wallpaper colours on Android 12+. */
@Composable
fun FaultlineTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors =
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                val context = LocalContext.current
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }

            dark -> {
                DarkColors
            }

            else -> {
                LightColors
            }
        }
    MaterialTheme(colorScheme = colors, typography = Typography(), content = content)
}
