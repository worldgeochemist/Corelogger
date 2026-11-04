package com.coremag.logger.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Teal = Color(0xFF4FD8C4)
val Amber = Color(0xFFFF8F3D)
val Danger = Color(0xFFFF5D5D)
val Ok = Color(0xFF3CCB7F)

private val Dark = darkColorScheme(
    primary = Teal, onPrimary = Color(0xFF00201C),
    primaryContainer = Color(0xFF12403A), onPrimaryContainer = Color(0xFFB5F3E8),
    secondary = Amber, onSecondary = Color(0xFF2E1300),
    secondaryContainer = Color(0xFF4A2A10), onSecondaryContainer = Color(0xFFFFDCC4),
    tertiary = Color(0xFFB57BFF),
    background = Color(0xFF0F1517), onBackground = Color(0xFFE1E6E7),
    surface = Color(0xFF0F1517), onSurface = Color(0xFFE1E6E7),
    surfaceVariant = Color(0xFF263033), onSurfaceVariant = Color(0xFFB9C5C8),
    surfaceContainer = Color(0xFF172022), surfaceContainerHigh = Color(0xFF1E282B),
    surfaceContainerHighest = Color(0xFF263134), surfaceContainerLow = Color(0xFF141B1D),
    outline = Color(0xFF6F7C80), outlineVariant = Color(0xFF3A4548), error = Danger
)

private val Light = lightColorScheme(
    primary = Color(0xFF006B5F), onPrimary = Color.White,
    primaryContainer = Color(0xFFA3F2E2), onPrimaryContainer = Color(0xFF00201C),
    secondary = Color(0xFF9A4A00), secondaryContainer = Color(0xFFFFDCC4),
    tertiary = Color(0xFF6B4FA0),
    background = Color(0xFFF6FAF9), surface = Color(0xFFF6FAF9),
    surfaceContainer = Color(0xFFEAF0EF), surfaceContainerHigh = Color(0xFFE3EAE9),
    surfaceContainerHighest = Color(0xFFDDE4E3), surfaceContainerLow = Color(0xFFF0F5F4)
)

val Mono = FontFamily.Monospace

@Composable
fun CoreMagTheme(content: @Composable () -> Unit) {
    val base = Typography()
    val type = base.copy(
        displaySmall = base.displaySmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp)
    )
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = type, content = content)
}
