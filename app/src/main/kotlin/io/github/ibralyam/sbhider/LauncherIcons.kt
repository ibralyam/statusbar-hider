package io.github.ibralyam.sbhider

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/** The three launcher icon variants. Each one is an <activity-alias> in the manifest. */
internal enum class LauncherIcon(val alias: String, val enabledInManifest: Boolean) {
    LIGHT(".IconLight", false),
    DARK(".IconDark", true),
    NONE(".IconNone", false),
}

/**
 * Switches the launcher icon with PackageManager. Rules that keep the icon from ever vanishing:
 *  - the new alias is enabled first and verified, and only then are the others disabled;
 *  - [normalize] runs on every start and repairs "none enabled" or "more than one enabled".
 */
internal object LauncherIcons {

    private fun component(context: Context, icon: LauncherIcon) =
        ComponentName(context.packageName, context.packageName + icon.alias)

    fun isEnabled(context: Context, icon: LauncherIcon): Boolean =
        when (context.packageManager.getComponentEnabledSetting(component(context, icon))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> icon.enabledInManifest
            else -> false
        }

    /** The icon that is active now, or null if the state is broken. */
    fun current(context: Context): LauncherIcon? =
        LauncherIcon.values().firstOrNull { isEnabled(context, it) }

    /** Returns false and changes nothing else if the new alias could not be enabled. */
    fun select(context: Context, target: LauncherIcon): Boolean {
        val pm = context.packageManager
        try {
            pm.setComponentEnabledSetting(
                component(context, target),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        } catch (_: Throwable) {
            return false
        }
        if (!isEnabled(context, target)) return false
        for (other in LauncherIcon.values()) {
            if (other == target) continue
            try {
                pm.setComponentEnabledSetting(
                    component(context, other),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            } catch (_: Throwable) {
                // A stray extra icon is better than no icon.
            }
        }
        return true
    }

    /** Guarantees exactly one active alias. */
    fun normalize(context: Context) {
        val active = LauncherIcon.values().filter { isEnabled(context, it) }
        when {
            active.isEmpty() -> select(context, LauncherIcon.DARK)
            active.size > 1 -> select(context, active.first())
        }
    }
}
