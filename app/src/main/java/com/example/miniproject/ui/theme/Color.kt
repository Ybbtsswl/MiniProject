package com.example.miniproject.ui.theme

import androidx.compose.ui.graphics.Color

val MoneePrimary = Color(0xFFFFE566)
val MoneePrimaryLight = Color(0xFFFFF4B8)
val MoneeBackground: Color get() = if (MoneeThemeState.isDark) backgroundDark else Color(0xFFFFF9EA)
val MoneeSurface: Color get() = if (MoneeThemeState.isDark) surfaceDark else Color(0xFFFFFFFF)
val MoneeTextDark: Color get() = if (MoneeThemeState.isDark) onBackgroundDark else Color(0xFF2D2D2D)
val MoneeTextMedium: Color get() = if (MoneeThemeState.isDark) Color(0xFFCCCCCC) else Color(0xFF555555)
val MoneeTextLight: Color get() = if (MoneeThemeState.isDark) Color(0xFFAFAFAF) else Color(0xFF999999)
val MoneeInputBg: Color get() = if (MoneeThemeState.isDark) tertiaryDark else Color(0xFFF5F0E1)
val MoneeDivider: Color get() = if (MoneeThemeState.isDark) outlineDark else Color(0xFFF0E6CC)

val primaryLight = MoneePrimary
val onPrimaryLight = MoneeTextDark
val secondaryLight = MoneePrimaryLight
val onSecondaryLight = MoneeTextDark
val backgroundLight = MoneeBackground
val onBackgroundLight = MoneeTextDark
val surfaceLight = MoneeSurface
val onSurfaceLight = MoneeTextDark
val tertiaryLight = MoneeInputBg
val onTertiaryLight = MoneeTextDark
val outlineLight = MoneeDivider

val primaryDark = Color(0xFFFFD94D)
val onPrimaryDark = MoneeTextDark
val secondaryDark = Color(0xFFE5D280)
val onSecondaryDark = MoneeTextDark
val backgroundDark = Color(0xFF1A1A1A)
val onBackgroundDark = Color(0xFFF0F0F0)
val surfaceDark = Color(0xFF282828)
val onSurfaceDark = Color(0xFFF0F0F0)
val tertiaryDark = Color(0xFF383838)
val onTertiaryDark = Color(0xFFE0E0E0)
val outlineDark = Color(0xFF444444)
