package com.example.ui.theme

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Switches the launcher icon between the four crystal variants by enabling one
 * <activity-alias> and disabling the rest. Icons are the owner's original
 * crystal-*.jpg sources (drawable/ic_app_*.jpg); no image is redrawn.
 */
object AppIconManager {
    private const val PREFS = "hexshard_profile"
    private const val KEY = "app_icon"

    private val _current = MutableStateFlow(AppTheme.GRAPHITE)
    /** Selected launcher icon; in-app logos follow this so the menu matches. */
    val current: StateFlow<AppTheme> = _current.asStateFlow()

    // Component names come from the module namespace (com.example), NOT from
    // applicationId (com.ventaxiscorp.hexshard). The merged manifest declares
    // com.example.Launcher*; passing the applicationId-based name threw
    // IllegalArgumentException, which was swallowed and left the icon unchanged.
    private fun aliasName(theme: AppTheme): String = when (theme) {
        AppTheme.GRAPHITE -> "com.example.LauncherGraphite"
        AppTheme.BLUE -> "com.example.LauncherBlue"
        AppTheme.PURPLE -> "com.example.LauncherPurple"
        AppTheme.RED -> "com.example.LauncherRed"
    }

    /** Drawable resource of the owner's original crystal image for [theme]. */
    fun iconRes(theme: AppTheme): Int = when (theme) {
        AppTheme.GRAPHITE -> R.drawable.ic_app_graphite
        AppTheme.BLUE -> R.drawable.ic_app_blue
        AppTheme.PURPLE -> R.drawable.ic_app_purple
        AppTheme.RED -> R.drawable.ic_app_red
    }

    /** App icon choice, Graphite (white/grey crystal) by default. */
    fun saved(context: Context): AppTheme {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        val theme = AppTheme.entries.firstOrNull { it.id == id } ?: AppTheme.GRAPHITE
        _current.value = theme
        return theme
    }

    fun apply(context: Context, theme: AppTheme) {
        val pm = context.packageManager
        // Enable the chosen alias first, then disable the rest: the launcher must
        // never observe a moment with zero enabled MAIN/LAUNCHER aliases.
        val ordered = listOf(theme) + AppTheme.entries.filter { it != theme }
        for (t in ordered) {
            val cn = ComponentName(context.packageName, aliasName(t))
            val newState = if (t == theme) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            try {
                if (pm.getComponentEnabledSetting(cn) != newState) {
                    pm.setComponentEnabledSetting(cn, newState, PackageManager.DONT_KILL_APP)
                }
            } catch (e: Exception) {
                // Some OEM launchers block component toggles; keep the saved choice anyway.
                timber.log.Timber.w(e, "Launcher icon alias toggle failed: $cn")
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, theme.id)
            .apply()
        _current.value = theme
    }
}
