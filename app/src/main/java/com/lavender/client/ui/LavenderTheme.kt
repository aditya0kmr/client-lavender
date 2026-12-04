package com.lavender.client.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object LavenderPalette {
    val Stage = Color(0xFF090B10)
    val Surface = Color(0xFF141821)
    val SurfaceElevated = Color(0xFF1B2130)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFFCBD5E1)
    val AadyaChampagne = Color(0xFFE6C27A)
    val SentinelCrimson = Color(0xFFF43F5E)
    val VerifiedEmerald = Color(0xFF10B981)
    val BorderMuted = Color(0xFF283044)
}

private val LavenderColorScheme = darkColorScheme(
    primary = LavenderPalette.AadyaChampagne,
    secondary = LavenderPalette.VerifiedEmerald,
    error = LavenderPalette.SentinelCrimson,
    background = LavenderPalette.Stage,
    surface = LavenderPalette.Surface,
    onPrimary = LavenderPalette.Stage,
    onBackground = LavenderPalette.TextPrimary,
    onSurface = LavenderPalette.TextPrimary,
    onSurfaceVariant = LavenderPalette.TextSecondary,
)

@Composable
fun LavenderTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LavenderColorScheme,
        content = content,
    )
}
