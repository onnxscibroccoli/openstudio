package dev.openstudio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val Colors = darkColorScheme(
    primary = Brass,
    onPrimary = BrassInk,
    background = Ink,
    onBackground = Paper,
    surface = SurfaceInk,
    onSurface = Paper,
    surfaceVariant = Line,
    onSurfaceVariant = Muted,
    error = Rust,
    onError = BrassInk,
)

@Composable
fun OpenStudioTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}