package com.motarjama.cinema.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val CinemaBg = Color(0xFF050A0E)
val CinemaSurface = Color(0xFF0D161E)
val CinemaSurfaceHigh = Color(0xFF15222E)
val CinemaCyan = Color(0xFF22D3EE)
val CinemaYellow = Color(0xFFFACC15)
val CinemaEmerald = Color(0xFF22C55E)
val CinemaRed = Color(0xFFEF4444)
val CinemaText = Color(0xFFF1F5F9)
val CinemaMuted = Color(0xFF94A3B8)
val CinemaBorder = Color(0xFF1E2E3D)

private val CinemaColorScheme = darkColorScheme(
    primary = CinemaCyan,
    onPrimary = Color(0xFF03131A),
    secondary = CinemaYellow,
    onSecondary = Color(0xFF1A1400),
    background = CinemaBg,
    onBackground = CinemaText,
    surface = CinemaSurface,
    onSurface = CinemaText,
    surfaceVariant = CinemaSurfaceHigh,
    onSurfaceVariant = CinemaMuted,
    outline = CinemaBorder,
    error = CinemaRed,
    onError = Color.White,
)

@Composable
fun MotarjamaCinemaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CinemaColorScheme,
        content = content
    )
}
