package com.nszconverter.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nszconverter.domain.model.ThemeMode

private val LightColors = lightColorScheme(
    primary = PeelDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDCC0),
    onPrimaryContainer = Color(0xFF2E1500),
    secondary = LeafCyanDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC6F1FA),
    onSecondaryContainer = Color(0xFF001F26),
    tertiary = Color(0xFF8A5A00),
    onTertiary = Color.White,
    error = LeafRedDeep,
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD8),
    onErrorContainer = Color(0xFF410006),
    background = Cream0,
    onBackground = Slate1,
    surface = Cream1,
    onSurface = Slate1,
    surfaceVariant = Cream2,
    onSurfaceVariant = Color(0xFF5E5448),
    surfaceContainerLowest = Cream1,
    surfaceContainerLow = Color(0xFFFFFBF5),
    surfaceContainer = Cream2,
    surfaceContainerHigh = Cream3,
    surfaceContainerHighest = Color(0xFFE2CDB1),
    outline = Color(0xFFB9A58C),
    outlineVariant = Cream3,
    surfaceTint = Cream1,         // no tint on raised surfaces (nav bar, menus)
)

private val DarkColors = darkColorScheme(
    primary = Peel,
    onPrimary = Color(0xFF2E1500),
    primaryContainer = Color(0xFF5A2A00),
    onPrimaryContainer = Color(0xFFFFDCC0),
    secondary = LeafCyan,
    onSecondary = Color(0xFF00222A),
    secondaryContainer = Color(0xFF00505F),
    onSecondaryContainer = Color(0xFFC6F1FA),
    tertiary = PeelLight,
    onTertiary = Color(0xFF2A1A00),
    error = LeafRed,
    onError = Color(0xFF3B0008),
    errorContainer = Color(0xFF68000F),
    onErrorContainer = Color(0xFFFFDAD8),
    background = Slate0,
    onBackground = Color(0xFFF1ECE6),
    surface = Slate1,
    onSurface = Color(0xFFF1ECE6),
    surfaceVariant = Slate2,
    onSurfaceVariant = Color(0xFFB8B0A6),
    surfaceContainerLowest = Slate0,
    surfaceContainerLow = Slate1,
    surfaceContainer = Slate2,
    surfaceContainerHigh = Slate3,
    surfaceContainerHighest = Color(0xFF393E49),
    outline = Slate4,
    outlineVariant = Slate3,
    surfaceTint = Slate1,         // no tint on raised surfaces (nav bar, menus)
)

/** Pill buttons, rounded tiles: easy thumb targets on a handheld. */
val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun NSZConverterTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (useDark) DarkColors else LightColors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}

/**
 * Clickable with a bright outline while it has focus, so d-pad / controller navigation on a
 * handheld always shows where you are (A / Enter clicks it). Use on tiles and rows.
 */
fun Modifier.handheldClickable(
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(20.dp),
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    this
        .border(BorderStroke(3.dp, if (focused) MaterialTheme.colorScheme.secondary else Color.Transparent), shape)
        .clip(shape)
        .clickable(interactionSource = source, indication = androidx.compose.foundation.LocalIndication.current, enabled = enabled, onClick = onClick)
}
