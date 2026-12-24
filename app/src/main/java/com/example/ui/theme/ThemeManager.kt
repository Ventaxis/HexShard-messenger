package com.example.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The current theme selection: which crystal theme + dark/light mode.
 * Persisted in plain SharedPreferences ("hexshard_profile"): a theme is not a
 * secret, and it must survive logout (`SecurePrefsManager.clear`).
 */
data class AppThemeState(
    val theme: AppTheme = AppTheme.BLUE,
    val dark: Boolean = true
) {
    fun palette(): HexPalette = theme.palette(dark)
    val key: String get() = "${theme.id}_$dark"
}

object ThemeManager {
    private const val PREFS_NAME = "hexshard_profile"
    private const val KEY_THEME = "app_theme"
    private const val KEY_DARK = "app_theme_dark"

    private val _state = MutableStateFlow(AppThemeState())
    val state: StateFlow<AppThemeState> = _state.asStateFlow()

    private var appContext: Context? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _state.value = AppThemeState(
            theme = AppTheme.fromId(prefs.getString(KEY_THEME, null)),
            dark = prefs.getBoolean(KEY_DARK, true)
        )
    }

    fun selectTheme(context: Context, theme: AppTheme) {
        if (_state.value.theme == theme) return
        _state.value = _state.value.copy(theme = theme)
        persist(context)
    }

    fun setDarkMode(context: Context, dark: Boolean) {
        if (_state.value.dark == dark) return
        _state.value = _state.value.copy(dark = dark)
        persist(context)
    }

    fun toggleDark() {
        val ctx = appContext ?: return
        setDarkMode(ctx, !_state.value.dark)
    }

    fun toggleDark(context: Context) {
        setDarkMode(context, !_state.value.dark)
    }

    private fun persist(context: Context) {
        val s = _state.value
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, s.theme.id)
            .putBoolean(KEY_DARK, s.dark)
            .apply()
    }
}
