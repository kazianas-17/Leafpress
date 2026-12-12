package com.example.domain.model

import android.os.Build

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

enum class AppColorPalette(
    val displayName: String,
    val subtitle: String
) {
    INDIGO_PULSE("Indigo Pulse", "Vibrant cobalt & indigo"),
    EMERALD_GROVE("Emerald Grove", "Fresh forest & mint"),
    CRIMSON_CORAL("Crimson Coral", "Warm coral & rose"),
    AMBER_SUNSET("Amber Sunset", "Golden amber & terracotta"),
    OCEAN_TEAL("Ocean Teal", "Deep cyan & teal"),
    AMETHYST_VIOLET("Amethyst Violet", "Rich plum & violet")
}

data class ThemeSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val usePureBlack: Boolean = false,
    val useDynamicColor: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
    val palette: AppColorPalette = AppColorPalette.OCEAN_TEAL
) {
    val isDynamicColorSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
}
