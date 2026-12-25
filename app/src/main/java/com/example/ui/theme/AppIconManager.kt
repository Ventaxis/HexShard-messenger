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

    /** Manifest default: only the Graphite alias ships enabled. */
    private fun manifestDefaultEnabled(theme: AppTheme): Boolean = theme == AppTheme.GRAPHITE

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

    /**
     * Effective enabled state: COMPONENT_ENABLED_STATE_DEFAULT means "follow the
     * manifest", which differs per alias (Graphite enabled, the other three
     * disabled). Comparing raw settings against DEFAULT caused redundant
     * setComponentEnabledSetting calls on every startup, which makes some OEM
     * launchers drop/rebuild the home-screen shortcut.
     */
    private fun isEffectivelyEnabled(pm: PackageManager, cn: ComponentName, defaultEnabled: Boolean): Boolean =
        when (pm.getComponentEnabledSetting(cn)) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
            else -> defaultEnabled
        }

    fun apply(context: Context, theme: AppTheme) {
        val pm = context.packageManager
        fun component(t: AppTheme) = ComponentName(context.packageName, aliasName(t))
        fun enabled(t: AppTheme) = isEffectivelyEnabled(pm, component(t), manifestDefaultEnabled(t))

        // 1. Enable the chosen alias first and VERIFY it is active before touching
        // any other alias. If enabling fails (OEM policy / PackageManager error),
        // return without disabling the current icon: a device that ended up with
        // zero enabled LAUNCHER aliases would lose the app icon completely.
        if (!enabled(theme)) {
            try {
                pm.setComponentEnabledSetting(
                    component(theme),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            } catch (e: Exception) {
                timber.log.Timber.w(e, "Cannot enable launcher alias ${component(theme)}; keeping current icon")
                return
            }
            if (!enabled(theme)) {
                timber.log.Timber.w("Launcher alias ${component(theme)} stayed disabled after toggle; keeping current icon")
                return
            }
        }

        // 2. Disable every other alias that is still effectively enabled. Skip
        // aliases already disabled (including manifest defaults) to avoid
        // needless PACKAGE_CHANGED broadcasts on every launch.
        for (t in AppTheme.entries) {
            if (t == theme || !enabled(t)) continue
            try {
                pm.setComponentEnabledSetting(
                    component(t),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            } catch (e: Exception) {
                timber.log.Timber.w(e, "Cannot disable launcher alias ${component(t)}")
            }
        }

        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, theme.id)
            .apply()
        _current.value = theme
    }
}
