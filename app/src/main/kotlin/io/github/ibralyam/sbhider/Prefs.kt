package io.github.ibralyam.sbhider

import android.content.SharedPreferences

/** Keys and defaults shared by the manager screen (writes) and the hooks (read). */
object Prefs {
    const val MODULE_PKG = "io.github.ibralyam.sbhider"
    const val FILE = "config"

    /** Set<String>: package names of the target apps. */
    const val KEY_TARGETS = "targets"

    /** Boolean: force the display cutout mode so content extends into the notch area (L1). */
    const val KEY_FORCE_CUTOUT = "force_cutout"

    /** Boolean: keep top padding equal to the notch height while the status bar is hidden (L5). */
    const val KEY_KEEP_CUTOUT_PADDING = "keep_cutout_padding"

    /** Boolean: enable the auto-hide watchdog in system_server (L6). */
    const val KEY_SYSTEM_WATCHDOG = "system_watchdog"

    /** Long (ms): how long a transient status bar stays visible before the watchdog hides it. */
    const val KEY_AUTOHIDE_MS = "autohide_ms"
    const val DEFAULT_AUTOHIDE_MS = 3000L
    const val MIN_AUTOHIDE_MS = 1000L
    const val MAX_AUTOHIDE_MS = 10000L
    const val AUTOHIDE_STEP_MS = 500L

    /** Per-app overrides are stored as Int under "<prefix><package>". */
    const val OV_CUTOUT_PREFIX = "ov_cutout:"
    const val OV_PADDING_PREFIX = "ov_pad:"

    const val OV_FOLLOW = 0
    const val OV_ON = 1
    const val OV_OFF = 2
}

/** Immutable snapshot of the module settings. */
class Config(
    val targets: Set<String>,
    val forceCutout: Boolean,
    val keepCutoutPadding: Boolean,
    val systemWatchdog: Boolean,
    val autohideMs: Long,
    private val cutoutOverrides: Map<String, Int>,
    private val paddingOverrides: Map<String, Int>,
) {
    fun forceCutoutFor(pkg: String): Boolean = resolve(cutoutOverrides[pkg], forceCutout)

    fun cutoutPaddingFor(pkg: String): Boolean = resolve(paddingOverrides[pkg], keepCutoutPadding)

    fun cutoutOverride(pkg: String): Int = cutoutOverrides[pkg] ?: Prefs.OV_FOLLOW

    fun paddingOverride(pkg: String): Int = paddingOverrides[pkg] ?: Prefs.OV_FOLLOW

    fun overridePackages(): Set<String> = cutoutOverrides.keys + paddingOverrides.keys

    private fun resolve(override: Int?, global: Boolean): Boolean = when (override) {
        Prefs.OV_ON -> true
        Prefs.OV_OFF -> false
        else -> global
    }

    companion object {
        val EMPTY = Config(
            targets = emptySet(),
            forceCutout = true,
            keepCutoutPadding = true,
            systemWatchdog = true,
            autohideMs = Prefs.DEFAULT_AUTOHIDE_MS,
            cutoutOverrides = emptyMap(),
            paddingOverrides = emptyMap(),
        )

        /** Reads every value defensively. A wrong type or a broken file never throws. */
        fun from(sp: SharedPreferences): Config {
            val targets: Set<String> = try {
                sp.getStringSet(Prefs.KEY_TARGETS, null)?.toSet() ?: emptySet()
            } catch (_: Throwable) {
                emptySet()
            }

            fun bool(key: String, default: Boolean): Boolean =
                try {
                    sp.getBoolean(key, default)
                } catch (_: Throwable) {
                    default
                }

            val rawDelay: Long = try {
                sp.getLong(Prefs.KEY_AUTOHIDE_MS, Prefs.DEFAULT_AUTOHIDE_MS)
            } catch (_: Throwable) {
                Prefs.DEFAULT_AUTOHIDE_MS
            }

            val all: Map<String, *> = try {
                sp.all
            } catch (_: Throwable) {
                emptyMap<String, Any?>()
            }
            val cutout = HashMap<String, Int>()
            val padding = HashMap<String, Int>()
            for ((key, value) in all) {
                val mode = value as? Int ?: continue
                if (mode != Prefs.OV_ON && mode != Prefs.OV_OFF) continue
                if (key.startsWith(Prefs.OV_CUTOUT_PREFIX)) {
                    cutout[key.removePrefix(Prefs.OV_CUTOUT_PREFIX)] = mode
                } else if (key.startsWith(Prefs.OV_PADDING_PREFIX)) {
                    padding[key.removePrefix(Prefs.OV_PADDING_PREFIX)] = mode
                }
            }

            return Config(
                targets = targets,
                forceCutout = bool(Prefs.KEY_FORCE_CUTOUT, true),
                keepCutoutPadding = bool(Prefs.KEY_KEEP_CUTOUT_PADDING, true),
                systemWatchdog = bool(Prefs.KEY_SYSTEM_WATCHDOG, true),
                autohideMs = rawDelay.coerceIn(Prefs.MIN_AUTOHIDE_MS, Prefs.MAX_AUTOHIDE_MS),
                cutoutOverrides = cutout,
                paddingOverrides = padding,
            )
        }
    }
}

/** Hooked by the module so the manager screen can tell that the module is active. */
object ModuleState {
    @JvmStatic
    fun isActive(): Boolean = false

    /** Hooked too. Returns [FrameworkInfo.encode] of the framework that loaded the module. */
    @JvmStatic
    fun frameworkRaw(): String = ""
}
