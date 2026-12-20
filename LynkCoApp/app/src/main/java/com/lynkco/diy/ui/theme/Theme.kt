package com.lynkco.diy.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Background = Color(0xFF0A0A0A)
val CardBg = Color(0xFF151515)
val CardBg2 = Color(0xFF1C1C1C)
val TextDim = Color(0xFF8A8A8A)
val Green = Color(0xFF3DDC97)
val Blue = Color(0xFF6AA9FF)
val Warn = Color(0xFFFFB86B)
val Danger = Color(0xFFFF6B6B)

private val Scheme = darkColorScheme(
    background = Background,
    surface = CardBg,
    onBackground = Color.White,
    onSurface = Color.White,
    primary = Color.White,
    secondary = Green,
)

@Composable
fun LynkTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = Typography(), content = content)
}
