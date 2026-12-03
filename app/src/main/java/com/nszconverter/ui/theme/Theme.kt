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
    primary = NeonRedDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFD9DC),
    onPrimaryContainer = Color(0xFF40000A),
    secondary = NeonBlueDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCDEFFF),
    onSecondaryContainer = Color(0xFF001E2C),
    tertiary = Color(0xFFB07800),
    error = ErrorRed40,
    background = Mist0,
    onBackground = Graphite1,
    surface = Mist1,
    onSurface = Graphite1,
    surfaceVariant = Mist2,
    onSurfaceVariant = Graphite4,
    surfaceContainer = Mist2,
    surfaceContainerHigh = Mist3,
    outline = Mist3,
    surfaceTint = Mist1,          // no red tint on raised surfaces (nav bar, menus)
)

private val DarkColors = darkColorScheme(
    primary = NeonRed,
    onPrimary = Color(0xFF2A0006),
    primaryContainer = Color(0xFF5C0E18),
    onPrimaryContainer = Color(0xFFFFDADD),
    secondary = NeonBlue,
    onSecondary = Color(0xFF00202D),
    secondaryContainer = Color(0xFF07455E),
    onSecondaryContainer = Color(0xFFCDEFFF),
    tertiary = Amber,
    error = ErrorRed80,
    background = Graphite0,
    onBackground = Color(0xFFE9EAEE),
    surface = Graphite1,
    onSurface = Color(0xFFE9EAEE),
    surfaceVariant = Graphite2,
    onSurfaceVariant = Color(0xFFA9AEBA),
    surfaceContainer = Graphite2,
    surfaceContainerHigh = Graphite3,
    surfaceContainerLow = Graphite1,
    outline = Graphite4,
    surfaceTint = Graphite1,      // no red tint on raised surfaces (nav bar, menus)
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
