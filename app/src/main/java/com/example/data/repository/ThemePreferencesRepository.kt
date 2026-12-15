package com.example.data.repository

import android.content.Context
import android.os.Build
import com.example.domain.model.AppColorPalette
import com.example.domain.model.ThemeMode
import com.example.domain.model.ThemeSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists user Appearance & Theme customization settings locally via SharedPreferences
 * and exposes live updates through a StateFlow<ThemeSettings>.
 */
class ThemePreferencesRepository(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<ThemeSettings> = _settings.asStateFlow()

    private fun loadSettings(): ThemeSettings {
        val mode = prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name)
            ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM

        val pureBlack = prefs.getBoolean(KEY_PURE_BLACK, false)

        val dynamicColor = if (dynamicSupported) {
            prefs.getBoolean(KEY_DYNAMIC_COLOR, false)
        } else {
            false
        }

        val rawPalette = prefs.getString(KEY_PALETTE, AppColorPalette.LEAFPRESS_SIGNATURE.name)
        val palette = when (rawPalette) {
            "EMERALD_GROVE" -> AppColorPalette.LEAFPRESS_SIGNATURE
            null -> AppColorPalette.LEAFPRESS_SIGNATURE
            else -> runCatching { AppColorPalette.valueOf(rawPalette) }
                .getOrDefault(AppColorPalette.LEAFPRESS_SIGNATURE)
        }

        return ThemeSettings(
            themeMode = mode,
            usePureBlack = pureBlack,
            useDynamicColor = dynamicColor,
            palette = palette
        )
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
        _settings.value = _settings.value.copy(themeMode = mode)
    }

    fun setPureBlack(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PURE_BLACK, enabled).apply()
        _settings.value = _settings.value.copy(usePureBlack = enabled)
    }

    fun setDynamicColor(enabled: Boolean) {
        val effective = enabled && dynamicSupported
        prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, effective).apply()
        _settings.value = _settings.value.copy(useDynamicColor = effective)
    }

    /**
     * Selecting a built-in palette automatically disables Dynamic Color so the chosen
     * palette previews and applies immediately.
     */
    fun selectPalette(palette: AppColorPalette) {
        prefs.edit()
            .putString(KEY_PALETTE, palette.name)
            .putBoolean(KEY_DYNAMIC_COLOR, false)
            .apply()
        _settings.value = _settings.value.copy(
            palette = palette,
            useDynamicColor = false
        )
    }

    companion object {
        private const val PREFS_NAME = "folio_theme_prefs"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_PURE_BLACK = "use_pure_black"
        private const val KEY_DYNAMIC_COLOR = "use_dynamic_color"
        private const val KEY_PALETTE = "color_palette"
    }
}
