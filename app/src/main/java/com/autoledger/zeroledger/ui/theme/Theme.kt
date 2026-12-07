package com.autoledger.zeroledger.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF3F6FDB),
    onPrimary = Color.White,
    secondary = Color(0xFF4A6572),
    surface = Color(0xFFFFFFFF),
    error = Color(0xFFC62828)
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8AB0F5),
    onPrimary = Color(0xFF10203A),
    surface = Color(0xFF121417),
    error = Color(0xFFFF8A80)
)

@Composable
fun ZeroLedgerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        content = content
    )
}
