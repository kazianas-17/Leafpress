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
    LEAFPRESS_SIGNATURE("Leafpress Signature", "Botanical forest & sage"),
    INDIGO_PULSE("Indigo Pulse", "Vibrant cobalt & indigo"),
    CRIMSON_CORAL("Crimson Coral", "Warm coral & rose"),
    AMBER_SUNSET("Amber Sunset", "Golden amber & terracotta"),
    OCEAN_TEAL("Ocean Teal", "Deep cyan & teal"),
    AMETHYST_VIOLET("Amethyst Violet", "Rich plum & violet")
}

data class ThemeSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val usePureBlack: Boolean = false,
    val useDynamicColor: Boolean = false,
    val palette: AppColorPalette = AppColorPalette.LEAFPRESS_SIGNATURE
) {
    val isDynamicColorSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
}
