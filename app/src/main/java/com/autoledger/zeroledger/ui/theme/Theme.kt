package com.autoledger.zeroledger.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * 零账配色：深靛蓝为主色，暖橙做强调。
 *
 * 金额与状态色沿用 Material 3 的语义色，避免各处硬编码导致明暗主题不一致。
 */
private val Light = lightColorScheme(
    primary = Color(0xFF30478F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE5FF),
    onPrimaryContainer = Color(0xFF142A5E),
    secondary = Color(0xFF4A6572),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE8EC),
    onSecondaryContainer = Color(0xFF243B45),
    tertiary = Color(0xFFB35D2A),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE2D0),
    onTertiaryContainer = Color(0xFF4A210C),
    surface = Color(0xFFFBFBFE),
    surfaceVariant = Color(0xFFEEF0F6),
    onSurface = Color(0xFF171B26),
    onSurfaceVariant = Color(0xFF565D6E),
    error = Color(0xFFC62828),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410E0B)
)

private val Dark = darkColorScheme(
    primary = Color(0xFFA9C0FF),
    onPrimary = Color(0xFF10203A),
    primaryContainer = Color(0xFF263D77),
    onPrimaryContainer = Color(0xFFDDE5FF),
    secondary = Color(0xFF9FBCC8),
    onSecondary = Color(0xFF10272F),
    secondaryContainer = Color(0xFF344E58),
    onSecondaryContainer = Color(0xFFDCE8EC),
    tertiary = Color(0xFFFFB589),
    onTertiary = Color(0xFF4A210C),
    tertiaryContainer = Color(0xFF603616),
    onTertiaryContainer = Color(0xFFFFE2D0),
    surface = Color(0xFF121417),
    surfaceVariant = Color(0xFF232731),
    onSurface = Color(0xFFECEEF4),
    onSurfaceVariant = Color(0xFFB4BAC8),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF410E0B),
    errorContainer = Color(0xFF5F1D1A),
    onErrorContainer = Color(0xFFFFDAD6)
)

@Composable
fun ZeroLedgerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        content = content
    )
}
