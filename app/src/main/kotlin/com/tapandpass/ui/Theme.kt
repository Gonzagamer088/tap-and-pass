package com.tapandpass.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Ink = Color(0xFF1B2A6B)
private val Lime = Color(0xFFD9F24B)

private val Light = lightColorScheme(
    primary = Ink, onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE3FA), onPrimaryContainer = Ink,
    secondary = Color(0xFF55608F), onSecondary = Color.White,
    tertiary = Lime, onTertiary = Color(0xFF20260A),
    background = Color(0xFFF4F6FD), onBackground = Color(0xFF12183A),
    surface = Color(0xFFF4F6FD), onSurface = Color(0xFF12183A),
    surfaceVariant = Color(0xFFE4E8F7), onSurfaceVariant = Color(0xFF4A5378),
    secondaryContainer = Color(0xFFD3DAF3), outlineVariant = Color(0xFFB9C1DF),
    surfaceContainerHighest = Color(0xFFE4E8F7), surfaceContainer = Color.White, outline = Color(0xFF7A84AD), error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Lime, onPrimary = Color(0xFF20260A),
    primaryContainer = Color(0xFF2A3778), onPrimaryContainer = Color(0xFFE3E8FF),
    secondary = Color(0xFFB4BEEB), onSecondary = Color(0xFF12183A),
    tertiary = Lime, onTertiary = Color(0xFF20260A),
    background = Color(0xFF0C1026), onBackground = Color(0xFFE6E9F8),
    surface = Color(0xFF0C1026), onSurface = Color(0xFFE6E9F8),
    surfaceVariant = Color(0xFF1C2347), onSurfaceVariant = Color(0xFFB1B9D9),
    secondaryContainer = Color(0xFF2A3360), outlineVariant = Color(0xFF3D4776),
    surfaceContainerHighest = Color(0xFF1C2347), surfaceContainer = Color(0xFF161C3B), outline = Color(0xFF7F89B4), error = Color(0xFFFFB4AB),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
