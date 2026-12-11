package com.example.miniproject.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.graphics.Color

/** Shared runtime palette used by legacy screens that predate Material colorScheme. */
object MoneeThemeState {
    var isDark: Boolean = false
}

// Dark palette: near-black with a very slight warm tint. Surfaces step up in small, neutral
// steps (page < card < raised), and yellow is kept for accents and buttons only, so there are
// no large muddy yellow-brown areas.
private val DarkBackground = Color(0xFF121110)   // page
private val DarkSurface = Color(0xFF1C1B18)      // cards, dialogs
private val DarkSurfaceHigh = Color(0xFF282723)  // raised / selected areas
private val DarkTint = Color(0xFF26241E)         // soft "yellow container": neutral, barely warm
private val DarkInk = Color(0xFFECE9E1)          // main text
private val DarkMuted = Color(0xFF9E9A8C)        // secondary text
private val DarkBorder = Color(0xFF353329)       // outlines
private val DarkOnYellow = Color(0xFF2D2D2D)     // text on yellow buttons

/** Text and icons drawn ON a yellow surface (buttons, selected chips): dark in BOTH modes. */
val MoneeOnYellow = Color(0xFF2D2D2D)

val MoneeYellow: Color get() = if (MoneeThemeState.isDark) Color(0xFFF2C94C) else Color(0xFFFBD24D)
val MoneeYellowSoft: Color get() = if (MoneeThemeState.isDark) DarkTint else Color(0xFFFFF3C4)
// Dialogs and menus use this colour: in dark mode they sit one step above the page
val MoneeCream: Color get() = if (MoneeThemeState.isDark) DarkSurface else Color(0xFFFFFBF2)
val MoneeInk: Color get() = if (MoneeThemeState.isDark) DarkInk else Color(0xFF2D2D2D)
val MoneeBorder: Color get() = if (MoneeThemeState.isDark) DarkBorder else Color(0xFFF3E7B5)
val MoneeMuted: Color get() = if (MoneeThemeState.isDark) DarkMuted else Color(0xFF7A7466)
val MoneeRed: Color get() = if (MoneeThemeState.isDark) Color(0xFFFF8A82) else Color(0xFFE5534B)
val MoneeGreen: Color get() = if (MoneeThemeState.isDark) Color(0xFF8FCB7F) else Color(0xFF6BAF5B)

enum class ThemeMode {
    LIGHT,
    DARK,
    SYSTEM,
}

data class ThemeController(
    val mode: ThemeMode,
    val setMode: (ThemeMode) -> Unit,
)

val LocalThemeController =
    staticCompositionLocalOf { ThemeController(ThemeMode.SYSTEM) {} }

private val MoneeLightColorScheme = lightColorScheme(
    primary = MoneeYellow,
    onPrimary = MoneeInk,
    primaryContainer = MoneeYellowSoft,
    onPrimaryContainer = MoneeInk,
    secondary = MoneeYellow,
    onSecondary = MoneeInk,
    secondaryContainer = MoneeYellowSoft,
    onSecondaryContainer = MoneeInk,
    tertiary = MoneeGreen,
    background = MoneeCream,
    onBackground = MoneeInk,
    surface = Color.White,
    onSurface = MoneeInk,
    surfaceVariant = MoneeYellowSoft,
    onSurfaceVariant = MoneeMuted,
    outline = MoneeBorder,
    outlineVariant = MoneeBorder,
    error = MoneeRed
)

private val MoneeDarkColorScheme = darkColorScheme(
    primary = Color(0xFFF2C94C),
    onPrimary = DarkOnYellow,
    // containers are dark neutral with yellow TEXT on them, not filled with yellow-brown
    primaryContainer = Color(0xFF2E2B1F),
    onPrimaryContainer = Color(0xFFFFE08A),
    secondary = Color(0xFFE0BE48),
    onSecondary = DarkOnYellow,
    secondaryContainer = DarkTint,
    onSecondaryContainer = DarkInk,
    tertiary = Color(0xFF8FCB7F),
    onTertiary = DarkOnYellow,
    background = DarkBackground,
    onBackground = DarkInk,
    surface = DarkSurface,
    onSurface = DarkInk,
    surfaceVariant = DarkSurfaceHigh,
    onSurfaceVariant = DarkMuted,
    surfaceContainerLowest = DarkBackground,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurface,
    surfaceContainerHigh = DarkSurfaceHigh,
    surfaceContainerHighest = DarkSurfaceHigh,
    outline = DarkBorder,
    outlineVariant = DarkBorder,
    error = Color(0xFFFF8A82),
    onError = DarkOnYellow,
)

@Composable
fun MiniProjectTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val useDarkTheme =
        when (themeMode) {
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
            ThemeMode.SYSTEM -> isSystemInDarkTheme()
        }
    MoneeThemeState.isDark = useDarkTheme
    MaterialTheme(
        colorScheme = if (useDarkTheme) MoneeDarkColorScheme else MoneeLightColorScheme,
        typography = Typography,
        content = content
    )
}
