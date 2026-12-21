package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.example.domain.model.AppColorPalette

data class PalettePreviewColors(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val container: Color
)

fun AppColorPalette.previewColors(isDark: Boolean): PalettePreviewColors = when (this) {
    AppColorPalette.INDIGO_PULSE -> if (isDark) {
        PalettePreviewColors(Color(0xFF9EB4FF), Color(0xFFB5C4FF), Color(0xFF64DFDF), Color(0xFF22367A))
    } else {
        PalettePreviewColors(Color(0xFF3951B5), Color(0xFF5A6494), Color(0xFF006D77), Color(0xFFDDE3FF))
    }
    AppColorPalette.LEAFPRESS_SIGNATURE -> if (isDark) {
        PalettePreviewColors(Color(0xFF76DC9F), Color(0xFFA8D5B9), Color(0xFF8CD3E8), Color(0xFF0D522F))
    } else {
        PalettePreviewColors(Color(0xFF146C3E), Color(0xFF476652), Color(0xFF1F657A), Color(0xFFC2F5D4))
    }
    AppColorPalette.CRIMSON_CORAL -> if (isDark) {
        PalettePreviewColors(Color(0xFFFFB2A8), Color(0xFFFFB5C4), Color(0xFFFFCA8A), Color(0xFF86211A))
    } else {
        PalettePreviewColors(Color(0xFFC4372E), Color(0xFF8C4858), Color(0xFF915915), Color(0xFFFFDAD5))
    }
    AppColorPalette.AMBER_SUNSET -> if (isDark) {
        PalettePreviewColors(Color(0xFFFFBE6E), Color(0xFFEBB996), Color(0xFF9ED49E), Color(0xFF6B3E00))
    } else {
        PalettePreviewColors(Color(0xFF9E5A00), Color(0xFF825236), Color(0xFF34693E), Color(0xFFFFDDB8))
    }
    AppColorPalette.OCEAN_TEAL -> if (isDark) {
        PalettePreviewColors(LeafpressPrimaryDark, LeafpressSecondaryDark, LeafpressTertiaryDark, LeafpressPrimaryContainerDark)
    } else {
        PalettePreviewColors(LeafpressPrimaryLight, LeafpressSecondaryLight, LeafpressTertiaryLight, LeafpressPrimaryContainerLight)
    }
    AppColorPalette.AMETHYST_VIOLET -> if (isDark) {
        PalettePreviewColors(Color(0xFFD8B8FF), Color(0xFFF3B0D4), Color(0xFF8CD5D0), Color(0xFF53288A))
    } else {
        PalettePreviewColors(Color(0xFF6E3FA8), Color(0xFF8C446E), Color(0xFF1B6A66), Color(0xFFEDDCFF))
    }
}

fun AppColorPalette.toColorScheme(isDark: Boolean): ColorScheme = when (this) {
    AppColorPalette.INDIGO_PULSE -> if (isDark) IndigoPulseDark else IndigoPulseLight
    AppColorPalette.LEAFPRESS_SIGNATURE -> if (isDark) LeafpressSignatureDark else LeafpressSignatureLight
    AppColorPalette.CRIMSON_CORAL -> if (isDark) CrimsonCoralDark else CrimsonCoralLight
    AppColorPalette.AMBER_SUNSET -> if (isDark) AmberSunsetDark else AmberSunsetLight
    AppColorPalette.OCEAN_TEAL -> if (isDark) OceanTealDark else OceanTealLight
    AppColorPalette.AMETHYST_VIOLET -> if (isDark) AmethystVioletDark else AmethystVioletLight
}

/**
 * Pure Black (AMOLED) override applied on top of any dark ColorScheme (Dynamic or Built-in).
 * Keeps floating toolbars and cards visually distinct with subtle near-black elevation steps.
 */
fun ColorScheme.withPureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0E0E11),
    surfaceContainer = Color(0xFF16161B),
    surfaceContainerHigh = Color(0xFF1F1F26),
    surfaceContainerHighest = Color(0xFF282832),
    surfaceVariant = Color(0xFF23232C)
)

// 1. Indigo Pulse
private val IndigoPulseLight = lightColorScheme(
    primary = Color(0xFF3951B5),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDDE3FF),
    onPrimaryContainer = Color(0xFF001453),
    secondary = Color(0xFF575E7B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE1FF),
    onSecondaryContainer = Color(0xFF141B35),
    tertiary = Color(0xFF006A72),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF9DF0F9),
    onTertiaryContainer = Color(0xFF002023),
    background = Color(0xFFFAF8FF),
    onBackground = Color(0xFF1A1B22),
    surface = Color(0xFFFAF8FF),
    onSurface = Color(0xFF1A1B22),
    surfaceVariant = Color(0xFFE3E1EE),
    onSurfaceVariant = Color(0xFF454652),
    outline = Color(0xFF767684),
    outlineVariant = Color(0xFFC6C5D3),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F2FA),
    surfaceContainer = Color(0xFFEDECF5),
    surfaceContainerHigh = Color(0xFFE7E6EF),
    surfaceContainerHighest = Color(0xFFE1E0EA)
)

private val IndigoPulseDark = darkColorScheme(
    primary = Color(0xFFB7C4FF),
    onPrimary = Color(0xFF06217E),
    primaryContainer = Color(0xFF20389B),
    onPrimaryContainer = Color(0xFFDDE3FF),
    secondary = Color(0xFFC0C5E8),
    onSecondary = Color(0xFF29304B),
    secondaryContainer = Color(0xFF404663),
    onSecondaryContainer = Color(0xFFDCE1FF),
    tertiary = Color(0xFF81D4DD),
    onTertiary = Color(0xFF00363B),
    tertiaryContainer = Color(0xFF004F56),
    onTertiaryContainer = Color(0xFF9DF0F9),
    background = Color(0xFF11131C),
    onBackground = Color(0xFFE3E2EC),
    surface = Color(0xFF11131C),
    onSurface = Color(0xFFE3E2EC),
    surfaceVariant = Color(0xFF454652),
    onSurfaceVariant = Color(0xFFC6C5D3),
    outline = Color(0xFF90909E),
    outlineVariant = Color(0xFF454652),
    surfaceContainerLowest = Color(0xFF0C0E16),
    surfaceContainerLow = Color(0xFF191B24),
    surfaceContainer = Color(0xFF1D1F29),
    surfaceContainerHigh = Color(0xFF282A34),
    surfaceContainerHighest = Color(0xFF333540)
)

// 2. Leafpress Signature (Default Botanical Theme)
private val LeafpressSignatureLight = lightColorScheme(
    primary = Color(0xFF146C3E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFA6F4C0),
    onPrimaryContainer = Color(0xFF00210F),
    secondary = Color(0xFF4C6353),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCFE9D5),
    onSecondaryContainer = Color(0xFF092013),
    tertiary = Color(0xFF24657A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFBBE9FF),
    onTertiaryContainer = Color(0xFF001F29),
    background = Color(0xFFF6FBF5),
    onBackground = Color(0xFF171D19),
    surface = Color(0xFFF6FBF5),
    onSurface = Color(0xFF171D19),
    surfaceVariant = Color(0xFFDCE5DD),
    onSurfaceVariant = Color(0xFF404942),
    outline = Color(0xFF707972),
    outlineVariant = Color(0xFFC0C9C1),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F5EF),
    surfaceContainer = Color(0xFFEAEFEA),
    surfaceContainerHigh = Color(0xFFE4EAE4),
    surfaceContainerHighest = Color(0xFFDFE4DE)
)

private val LeafpressSignatureDark = darkColorScheme(
    primary = Color(0xFF8AD8A5),
    onPrimary = Color(0xFF00391D),
    primaryContainer = Color(0xFF00522C),
    onPrimaryContainer = Color(0xFFA6F4C0),
    secondary = Color(0xFFB3CDB9),
    onSecondary = Color(0xFF1F3527),
    secondaryContainer = Color(0xFF354C3C),
    onSecondaryContainer = Color(0xFFCFE9D5),
    tertiary = Color(0xFF93CEE5),
    onTertiary = Color(0xFF003544),
    tertiaryContainer = Color(0xFF004D61),
    onTertiaryContainer = Color(0xFFBBE9FF),
    background = Color(0xFF0F1511),
    onBackground = Color(0xFFDFE4DE),
    surface = Color(0xFF0F1511),
    onSurface = Color(0xFFDFE4DE),
    surfaceVariant = Color(0xFF404942),
    onSurfaceVariant = Color(0xFFC0C9C1),
    outline = Color(0xFF8A938B),
    outlineVariant = Color(0xFF404942),
    surfaceContainerLowest = Color(0xFF0A100C),
    surfaceContainerLow = Color(0xFF171D19),
    surfaceContainer = Color(0xFF1B211D),
    surfaceContainerHigh = Color(0xFF252C27),
    surfaceContainerHighest = Color(0xFF303732)
)

// 3. Crimson Coral
private val CrimsonCoralLight = lightColorScheme(
    primary = Color(0xFFC1362D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDAD5),
    onPrimaryContainer = Color(0xFF410002),
    secondary = Color(0xFF7B544F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFDAD5),
    onSecondaryContainer = Color(0xFF2F1411),
    tertiary = Color(0xFF7D581B),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDEAD),
    onTertiaryContainer = Color(0xFF281800),
    background = Color(0xFFFFF8F7),
    onBackground = Color(0xFF231918),
    surface = Color(0xFFFFF8F7),
    onSurface = Color(0xFF231918),
    surfaceVariant = Color(0xFFF5DDDA),
    onSurfaceVariant = Color(0xFF534341),
    outline = Color(0xFF857370),
    outlineVariant = Color(0xFFD8C2BF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFF0EE),
    surfaceContainer = Color(0xFFFCEAE7),
    surfaceContainerHigh = Color(0xFFF6E4E1),
    surfaceContainerHighest = Color(0xFFF0DEDC)
)

private val CrimsonCoralDark = darkColorScheme(
    primary = Color(0xFFFFB4AA),
    onPrimary = Color(0xFF690005),
    primaryContainer = Color(0xFF93000B),
    onPrimaryContainer = Color(0xFFFFDAD5),
    secondary = Color(0xFFEBBAB4),
    onSecondary = Color(0xFF472723),
    secondaryContainer = Color(0xFF613D39),
    onSecondaryContainer = Color(0xFFFFDAD5),
    tertiary = Color(0xFFF1C078),
    onTertiary = Color(0xFF442B00),
    tertiaryContainer = Color(0xFF624004),
    onTertiaryContainer = Color(0xFFFFDEAD),
    background = Color(0xFF1A1110),
    onBackground = Color(0xFFF0DEDC),
    surface = Color(0xFF1A1110),
    onSurface = Color(0xFFF0DEDC),
    surfaceVariant = Color(0xFF534341),
    onSurfaceVariant = Color(0xFFD8C2BF),
    outline = Color(0xFFA08C8A),
    outlineVariant = Color(0xFF534341),
    surfaceContainerLowest = Color(0xFF140C0B),
    surfaceContainerLow = Color(0xFF231918),
    surfaceContainer = Color(0xFF271D1C),
    surfaceContainerHigh = Color(0xFF322726),
    surfaceContainerHighest = Color(0xFF3E3231)
)

// 4. Amber Sunset
private val AmberSunsetLight = lightColorScheme(
    primary = Color(0xFF9B5700),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDDB7),
    onPrimaryContainer = Color(0xFF331A00),
    secondary = Color(0xFF79573D),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFDCC3),
    onSecondaryContainer = Color(0xFF2D1604),
    tertiary = Color(0xFF416739),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC2EEB3),
    onTertiaryContainer = Color(0xFF042102),
    background = Color(0xFFFFF8F4),
    onBackground = Color(0xFF221A14),
    surface = Color(0xFFFFF8F4),
    onSurface = Color(0xFF221A14),
    surfaceVariant = Color(0xFFF3DFCE),
    onSurfaceVariant = Color(0xFF51443A),
    outline = Color(0xFF837468),
    outlineVariant = Color(0xFFD6C3B3),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFF1E6),
    surfaceContainer = Color(0xFFF9EBE0),
    surfaceContainerHigh = Color(0xFFF3E5DA),
    surfaceContainerHighest = Color(0xFFEDE0D4)
)

private val AmberSunsetDark = darkColorScheme(
    primary = Color(0xFFFFB963),
    onPrimary = Color(0xFF532C00),
    primaryContainer = Color(0xFF754100),
    onPrimaryContainer = Color(0xFFFFDDB7),
    secondary = Color(0xFFE9BE9E),
    onSecondary = Color(0xFF452A14),
    secondaryContainer = Color(0xFF5F4028),
    onSecondaryContainer = Color(0xFFFFDCC3),
    tertiary = Color(0xFFA7D299),
    onTertiary = Color(0xFF13380E),
    tertiaryContainer = Color(0xFF2A4F23),
    onTertiaryContainer = Color(0xFFC2EEB3),
    background = Color(0xFF19120C),
    onBackground = Color(0xFFEDE0D4),
    surface = Color(0xFF19120C),
    onSurface = Color(0xFFEDE0D4),
    surfaceVariant = Color(0xFF51443A),
    onSurfaceVariant = Color(0xFFD6C3B3),
    outline = Color(0xFF9F8E80),
    outlineVariant = Color(0xFF51443A),
    surfaceContainerLowest = Color(0xFF130D08),
    surfaceContainerLow = Color(0xFF221A14),
    surfaceContainer = Color(0xFF261E18),
    surfaceContainerHigh = Color(0xFF312822),
    surfaceContainerHighest = Color(0xFF3D332C)
)

// 5. Ocean Teal (Editorial Studio palette)
private val OceanTealLight = lightColorScheme(
    primary = LeafpressPrimaryLight,
    onPrimary = LeafpressOnPrimaryLight,
    primaryContainer = LeafpressPrimaryContainerLight,
    onPrimaryContainer = LeafpressOnPrimaryContainerLight,
    secondary = LeafpressSecondaryLight,
    onSecondary = LeafpressOnSecondaryLight,
    secondaryContainer = LeafpressSecondaryContainerLight,
    onSecondaryContainer = LeafpressOnSecondaryContainerLight,
    tertiary = LeafpressTertiaryLight,
    onTertiary = LeafpressOnTertiaryLight,
    tertiaryContainer = LeafpressTertiaryContainerLight,
    onTertiaryContainer = LeafpressOnTertiaryContainerLight,
    background = LeafpressBackgroundLight,
    onBackground = LeafpressOnBackgroundLight,
    surface = LeafpressSurfaceLight,
    onSurface = LeafpressOnSurfaceLight,
    surfaceVariant = LeafpressSurfaceVariantLight,
    onSurfaceVariant = LeafpressOnSurfaceVariantLight,
    outline = LeafpressOutlineLight,
    outlineVariant = LeafpressOutlineVariantLight,
    surfaceContainerLowest = LeafpressSurfaceContainerLowestLight,
    surfaceContainerLow = LeafpressSurfaceContainerLowLight,
    surfaceContainer = LeafpressSurfaceContainerLight,
    surfaceContainerHigh = LeafpressSurfaceContainerHighLight,
    surfaceContainerHighest = LeafpressSurfaceContainerHighestLight,
    error = LeafpressErrorLight,
    onError = LeafpressOnErrorLight,
    errorContainer = LeafpressErrorContainerLight,
    onErrorContainer = LeafpressOnErrorContainerLight
)

private val OceanTealDark = darkColorScheme(
    primary = LeafpressPrimaryDark,
    onPrimary = LeafpressOnPrimaryDark,
    primaryContainer = LeafpressPrimaryContainerDark,
    onPrimaryContainer = LeafpressOnPrimaryContainerDark,
    secondary = LeafpressSecondaryDark,
    onSecondary = LeafpressOnSecondaryDark,
    secondaryContainer = LeafpressSecondaryContainerDark,
    onSecondaryContainer = LeafpressOnSecondaryContainerDark,
    tertiary = LeafpressTertiaryDark,
    onTertiary = LeafpressOnTertiaryDark,
    tertiaryContainer = LeafpressTertiaryContainerDark,
    onTertiaryContainer = LeafpressOnTertiaryContainerDark,
    background = LeafpressBackgroundDark,
    onBackground = LeafpressOnBackgroundDark,
    surface = LeafpressSurfaceDark,
    onSurface = LeafpressOnSurfaceDark,
    surfaceVariant = LeafpressSurfaceVariantDark,
    onSurfaceVariant = LeafpressOnSurfaceVariantDark,
    outline = LeafpressOutlineDark,
    outlineVariant = LeafpressOutlineVariantDark,
    surfaceContainerLowest = LeafpressSurfaceContainerLowestDark,
    surfaceContainerLow = LeafpressSurfaceContainerLowDark,
    surfaceContainer = LeafpressSurfaceContainerDark,
    surfaceContainerHigh = LeafpressSurfaceContainerHighDark,
    surfaceContainerHighest = LeafpressSurfaceContainerHighestDark,
    error = LeafpressErrorDark,
    onError = LeafpressOnErrorDark,
    errorContainer = LeafpressErrorContainerDark,
    onErrorContainer = LeafpressOnErrorContainerDark
)

// 6. Amethyst Violet
private val AmethystVioletLight = lightColorScheme(
    primary = Color(0xFF6E3FA8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEDDCFF),
    onPrimaryContainer = Color(0xFF270058),
    secondary = Color(0xFF665A70),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEDDCF8),
    onSecondaryContainer = Color(0xFF21172A),
    tertiary = Color(0xFF834C66),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD8E7),
    onTertiaryContainer = Color(0xFF350A22),
    background = Color(0xFFFEF7FF),
    onBackground = Color(0xFF1D1A21),
    surface = Color(0xFFFEF7FF),
    onSurface = Color(0xFF1D1A21),
    surfaceVariant = Color(0xFFE8DFEE),
    onSurfaceVariant = Color(0xFF4A4450),
    outline = Color(0xFF7B7482),
    outlineVariant = Color(0xFFCCC3D2),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8F1FA),
    surfaceContainer = Color(0xFFF2EBF4),
    surfaceContainerHigh = Color(0xFFECE5EF),
    surfaceContainerHighest = Color(0xFFE7E0E9)
)

private val AmethystVioletDark = darkColorScheme(
    primary = Color(0xFFD8BAFF),
    onPrimary = Color(0xFF3E0877),
    primaryContainer = Color(0xFF56258F),
    onPrimaryContainer = Color(0xFFEDDCFF),
    secondary = Color(0xFFD0C1DC),
    onSecondary = Color(0xFF372C40),
    secondaryContainer = Color(0xFF4E4258),
    onSecondaryContainer = Color(0xFFEDDCF8),
    tertiary = Color(0xFFF5B2D0),
    onTertiary = Color(0xFF4E1F38),
    tertiaryContainer = Color(0xFF68354F),
    onTertiaryContainer = Color(0xFFFFD8E7),
    background = Color(0xFF151218),
    onBackground = Color(0xFFE7E0E9),
    surface = Color(0xFF151218),
    onSurface = Color(0xFFE7E0E9),
    surfaceVariant = Color(0xFF4A4450),
    onSurfaceVariant = Color(0xFFCCC3D2),
    outline = Color(0xFF958E9C),
    outlineVariant = Color(0xFF4A4450),
    surfaceContainerLowest = Color(0xFF100D13),
    surfaceContainerLow = Color(0xFF1D1A21),
    surfaceContainer = Color(0xFF211E25),
    surfaceContainerHigh = Color(0xFF2C2830),
    surfaceContainerHighest = Color(0xFF37333B)
)
