package com.example.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.example.domain.model.ReaderComfortSettings
import com.example.domain.model.ReaderFontFamily
import com.example.domain.model.ReaderPaperTheme
import com.example.domain.model.TxtFontFamily
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Local offline persistence for Reading Comfort settings (Paper Theme, Brightness, EPUB typography,
 * Plain Text typography, and HTML adaptive theme CSS toggle).
 */
class ReaderPreferencesRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadInitialSettings())
    val settings: StateFlow<ReaderComfortSettings> = _settings.asStateFlow()

    private fun loadInitialSettings(): ReaderComfortSettings {
        val paperTheme = runCatching {
            ReaderPaperTheme.valueOf(prefs.getString(KEY_PAPER_THEME, ReaderPaperTheme.LIGHT.name)!!)
        }.getOrDefault(ReaderPaperTheme.LIGHT)

        val epubFont = runCatching {
            ReaderFontFamily.valueOf(prefs.getString(KEY_EPUB_FONT, ReaderFontFamily.SERIF.name)!!)
        }.getOrDefault(ReaderFontFamily.SERIF)

        val txtFont = runCatching {
            TxtFontFamily.valueOf(prefs.getString(KEY_TXT_FONT, TxtFontFamily.SANS.name)!!)
        }.getOrDefault(TxtFontFamily.SANS)

        return ReaderComfortSettings(
            paperTheme = paperTheme,
            brightness = prefs.getFloat(KEY_BRIGHTNESS, -1f),
            fontSizeSp = prefs.getFloat(KEY_EPUB_FONT_SIZE, 18f).coerceIn(14f, 28f),
            lineHeightMultiplier = prefs.getFloat(KEY_EPUB_LINE_HEIGHT, 1.65f).coerceIn(1.2f, 2.2f),
            epubFontFamily = epubFont,
            txtFontSizeSp = prefs.getFloat(KEY_TXT_FONT_SIZE, 16f).coerceIn(12f, 28f),
            txtLineHeightMultiplier = prefs.getFloat(KEY_TXT_LINE_HEIGHT, 1.55f).coerceIn(1.15f, 2.2f),
            txtFontFamily = txtFont,
            htmlApplyLeafpressTheme = prefs.getBoolean(KEY_HTML_LEAFPRESS_THEME, true)
        )
    }

    fun setPaperTheme(theme: ReaderPaperTheme) {
        prefs.edit().putString(KEY_PAPER_THEME, theme.name).apply()
        _settings.update { it.copy(paperTheme = theme) }
    }

    fun setBrightness(brightness: Float) {
        val clamped = if (brightness < 0f) -1f else brightness.coerceIn(0.05f, 1f)
        prefs.edit().putFloat(KEY_BRIGHTNESS, clamped).apply()
        _settings.update { it.copy(brightness = clamped) }
    }

    fun setEpubFontSize(sizeSp: Float) {
        val clamped = sizeSp.coerceIn(14f, 28f)
        prefs.edit().putFloat(KEY_EPUB_FONT_SIZE, clamped).apply()
        _settings.update { it.copy(fontSizeSp = clamped) }
    }

    fun setEpubLineHeight(multiplier: Float) {
        val clamped = multiplier.coerceIn(1.2f, 2.2f)
        prefs.edit().putFloat(KEY_EPUB_LINE_HEIGHT, clamped).apply()
        _settings.update { it.copy(lineHeightMultiplier = clamped) }
    }

    fun setEpubFontFamily(family: ReaderFontFamily) {
        prefs.edit().putString(KEY_EPUB_FONT, family.name).apply()
        _settings.update { it.copy(epubFontFamily = family) }
    }

    fun setTxtFontSize(sizeSp: Float) {
        val clamped = sizeSp.coerceIn(12f, 28f)
        prefs.edit().putFloat(KEY_TXT_FONT_SIZE, clamped).apply()
        _settings.update { it.copy(txtFontSizeSp = clamped) }
    }

    fun setTxtLineHeight(multiplier: Float) {
        val clamped = multiplier.coerceIn(1.15f, 2.2f)
        prefs.edit().putFloat(KEY_TXT_LINE_HEIGHT, clamped).apply()
        _settings.update { it.copy(txtLineHeightMultiplier = clamped) }
    }

    fun setTxtFontFamily(family: TxtFontFamily) {
        prefs.edit().putString(KEY_TXT_FONT, family.name).apply()
        _settings.update { it.copy(txtFontFamily = family) }
    }

    fun setHtmlApplyLeafpressTheme(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HTML_LEAFPRESS_THEME, enabled).apply()
        _settings.update { it.copy(htmlApplyLeafpressTheme = enabled) }
    }

    companion object {
        private const val PREFS_NAME = "folio_reader_comfort_prefs" // Legacy prefs name kept for existing installs
        private const val KEY_PAPER_THEME = "paper_theme"
        private const val KEY_BRIGHTNESS = "brightness"
        private const val KEY_EPUB_FONT_SIZE = "epub_font_size"
        private const val KEY_EPUB_LINE_HEIGHT = "epub_line_height"
        private const val KEY_EPUB_FONT = "epub_font_family"
        private const val KEY_TXT_FONT_SIZE = "txt_font_size"
        private const val KEY_TXT_LINE_HEIGHT = "txt_line_height"
        private const val KEY_TXT_FONT = "txt_font_family"
        private const val KEY_HTML_LEAFPRESS_THEME = "html_apply_folio_theme" // Legacy key kept for existing installs
    }
}
