package dev.openstudio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Ink = Color(0xFF121410)
private val Paper = Color(0xFFEDE8DC)
private val Brass = Color(0xFFD6A03A)
private val Muted = Color(0xFFA39E90)
private val Surface = Color(0xFF1C2018)
private val Line = Color(0xFF34392E)
private val Rust = Color(0xFFC45C3E)

private val Colors = darkColorScheme(
    primary = Brass,
    onPrimary = Color(0xFF1A1408),
    background = Ink,
    onBackground = Paper,
    surface = Surface,
    onSurface = Paper,
    surfaceVariant = Line,
    onSurfaceVariant = Muted,
    error = Rust,
    onError = Color(0xFF1A1408),
)

@Composable
fun OpenStudioTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}
