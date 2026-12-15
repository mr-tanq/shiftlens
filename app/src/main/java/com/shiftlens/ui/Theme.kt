package com.shiftlens.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.shiftlens.core.ShiftType
import com.shiftlens.service.ShiftColors

private val Light = lightColorScheme(
    primary = Color(0xFF2F66E0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FF),
    onPrimaryContainer = Color(0xFF0B2A6B),
    background = Color(0xFFF6F7FB),
    onBackground = Color(0xFF151923),
    surface = Color.White,
    onSurface = Color(0xFF151923),
    surfaceVariant = Color(0xFFEDEFF5),
    onSurfaceVariant = Color(0xFF5B6273),
    outline = Color(0xFFD5D9E3),
    outlineVariant = Color(0xFFE4E7EE),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8FB0FF),
    onPrimary = Color(0xFF0B2A6B),
    primaryContainer = Color(0xFF1C2F5C),
    onPrimaryContainer = Color(0xFFDCE6FF),
    background = Color(0xFF0E121B),
    onBackground = Color(0xFFE8EBF2),
    surface = Color(0xFF171C27),
    onSurface = Color(0xFFE8EBF2),
    surfaceVariant = Color(0xFF222837),
    onSurfaceVariant = Color(0xFFA3AABB),
    outline = Color(0xFF343B4D),
    outlineVariant = Color(0xFF2A3040),
)

@Composable
fun ShiftLensTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}

fun shiftFill(t: ShiftType): Color = Color(ShiftColors.fill(t))
fun shiftOnFill(t: ShiftType): Color = Color(ShiftColors.text(t))
