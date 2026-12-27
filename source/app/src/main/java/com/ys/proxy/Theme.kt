package com.ys.proxy

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Typography

/**
 * Wear Material 3 theme for Mihomo Watch Proxy.
 *
 * The palette is anchored to the launcher artwork (deep navy, sky blue, violet and mint) and is
 * tuned for OLED watches: the window background stays pure black while surfaces step up in three
 * discreet blue-black tones. A static scheme is used on purpose; [dynamicColorScheme] can crash on
 * some Wear OS 3 devices.
 *
 * Typography and shape tokens intentionally stay at the Wear Material 3 library defaults. Those
 * defaults are already calibrated for round, small displays and large font scales.
 */

// OLED-friendly canvas and tonal surfaces.
private val EveningBackground = Color(0xFF000000)
private val EveningSurfaceLow = Color(0xFF0E141B)
private val EveningSurface = Color(0xFF151D27)
private val EveningSurfaceHigh = Color(0xFF202B37)

// Primary: the sky-blue highlight from the launcher icon.
private val SkyPrimary = Color(0xFF9CCFFF)
private val SkyPrimaryDim = Color(0xFF365C78)
private val SkyOnPrimary = Color(0xFF003353)
private val SkyPrimaryContainer = Color(0xFF16445F)
private val SkyOnPrimaryContainer = Color(0xFFCDE7FF)

// Secondary: the violet motion streak in the launcher icon.
private val VioletSecondary = Color(0xFFC9C4FF)
private val VioletSecondaryDim = Color(0xFF484375)
private val VioletOnSecondary = Color(0xFF2D2860)
private val VioletSecondaryContainer = Color(0xFF423D79)
private val VioletOnSecondaryContainer = Color(0xFFE5DFFF)

// Tertiary: the mint/teal flash in the launcher icon, also used for "running" states.
private val MintTertiary = Color(0xFF73E6C8)
private val MintTertiaryDim = Color(0xFF1F5A4D)
private val MintOnTertiary = Color(0xFF00382E)
private val MintTertiaryContainer = Color(0xFF124B41)
private val MintOnTertiaryContainer = Color(0xFFA9F5E2)

private val EveningOnSurface = Color(0xFFE5EEF7)
private val EveningOnSurfaceVariant = Color(0xFFBAC7D5)
private val EveningOutline = Color(0xFF8494A4)
private val EveningOutlineVariant = Color(0xFF3C4A58)

private val EveningError = Color(0xFFFFB4AB)
private val EveningErrorDim = Color(0xFF8C1D18)
private val EveningOnError = Color(0xFF690005)
private val EveningErrorContainer = Color(0xFF5C1B1B)
private val EveningOnErrorContainer = Color(0xFFFFDAD6)

private val MihomoColorScheme = ColorScheme(
    primary = SkyPrimary,
    primaryDim = SkyPrimaryDim,
    primaryContainer = SkyPrimaryContainer,
    onPrimary = SkyOnPrimary,
    onPrimaryContainer = SkyOnPrimaryContainer,
    secondary = VioletSecondary,
    secondaryDim = VioletSecondaryDim,
    secondaryContainer = VioletSecondaryContainer,
    onSecondary = VioletOnSecondary,
    onSecondaryContainer = VioletOnSecondaryContainer,
    tertiary = MintTertiary,
    tertiaryDim = MintTertiaryDim,
    tertiaryContainer = MintTertiaryContainer,
    onTertiary = MintOnTertiary,
    onTertiaryContainer = MintOnTertiaryContainer,
    surfaceContainerLow = EveningSurfaceLow,
    surfaceContainer = EveningSurface,
    surfaceContainerHigh = EveningSurfaceHigh,
    onSurface = EveningOnSurface,
    onSurfaceVariant = EveningOnSurfaceVariant,
    outline = EveningOutline,
    outlineVariant = EveningOutlineVariant,
    background = EveningBackground,
    onBackground = EveningOnSurface,
    error = EveningError,
    errorDim = EveningErrorDim,
    errorContainer = EveningErrorContainer,
    onError = EveningOnError,
    onErrorContainer = EveningOnErrorContainer,
)

@Composable
fun MihomoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MihomoColorScheme,
        typography = Typography(),
        content = content,
    )
}
