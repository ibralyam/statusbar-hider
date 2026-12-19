package io.github.ibralyam.sbhider

import android.content.SharedPreferences
import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Export and import of the selected apps and all settings as one JSON document. */
internal object BackupManager {

    private const val FORMAT = "sbhider-backup"
    private const val VERSION = 1
    private val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)*$")

    fun export(prefs: SharedPreferences): String {
        val config = Config.from(prefs)
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", VERSION)

        val settings = JSONObject()
        settings.put(Prefs.KEY_FORCE_CUTOUT, config.forceCutout)
        settings.put(Prefs.KEY_KEEP_CUTOUT_PADDING, config.keepCutoutPadding)
        settings.put(Prefs.KEY_SYSTEM_WATCHDOG, config.systemWatchdog)
        settings.put(Prefs.KEY_AUTOHIDE_MS, config.autohideMs)
        settings.put(Prefs.KEY_NOTIF_REVEAL, config.notifReveal)
        settings.put(Prefs.KEY_NOTIF_IGNORE_ONGOING, config.notifIgnoreOngoing)
        settings.put(Prefs.KEY_NOTIF_COOLDOWN_S, (config.notifCooldownMs / 1000L).toInt())
        settings.put(Prefs.KEY_LOGGING, config.logging)
        settings.put(Prefs.KEY_TAP_REVEAL, config.tapReveal)
        root.put("settings", settings)

        root.put("targets", JSONArray(config.targets.sorted()))
        root.put("fullscreen", JSONArray(config.fullscreen.filter { it in config.targets }.sorted()))
        root.put("transparent", JSONArray(config.transparent.filter { it !in config.targets }.sorted()))
        root.put("edge", JSONArray(config.edge.filter { it in config.targets }.sorted()))

        val overrides = JSONObject()
        for (pkg in config.overridePackages().sorted()) {
            val entry = JSONObject()
            entry.put("cutout", config.cutoutOverride(pkg))
            entry.put("padding", config.paddingOverride(pkg))
            overrides.put(pkg, entry)
        }
        root.put("overrides", overrides)
        return root.toString(2)
    }

    /**
     * Replaces the current selection and settings with the backup content.
     * Returns the number of imported apps.
     * @throws IllegalArgumentException if the text is not a valid backup
     * @throws IOException if the preferences could not be written
     */
    fun importFrom(prefs: SharedPreferences, text: String): Int {
        val root = try {
            JSONObject(text)
        } catch (e: JSONException) {
            throw IllegalArgumentException("not a JSON document", e)
        }
        require(root.optString("format") == FORMAT) { "not an SBHider backup" }
        require(root.optInt("version", -1) in 1..VERSION) { "unsupported backup version" }

        val array = root.optJSONArray("targets") ?: throw IllegalArgumentException("targets missing")
        val targets = LinkedHashSet<String>()
        for (i in 0 until array.length()) {
            if (array.isNull(i)) continue
            val name = array.optString(i, "")
            if (PACKAGE_NAME.matches(name)) targets.add(name)
        }

        // Optional: backups made before 2.5.0 have no fullscreen list.
        val fullscreen = LinkedHashSet<String>()
        val fsArray = root.optJSONArray("fullscreen")
        if (fsArray != null) {
            for (i in 0 until fsArray.length()) {
                if (fsArray.isNull(i)) continue
                val name = fsArray.optString(i, "")
                if (name in targets) fullscreen.add(name)
            }
        }

        val edge = LinkedHashSet<String>()
        val edgeArray = root.optJSONArray("edge")
        if (edgeArray != null) {
            for (i in 0 until edgeArray.length()) {
                if (edgeArray.isNull(i)) continue
                val name = edgeArray.optString(i, "")
                if (name in targets) edge.add(name)
            }
        }

        val transparent = LinkedHashSet<String>()
        val transparentArray = root.optJSONArray("transparent")
        if (transparentArray != null) {
            for (i in 0 until transparentArray.length()) {
                if (transparentArray.isNull(i)) continue
                val name = transparentArray.optString(i, "")
                if (PACKAGE_NAME.matches(name) && name !in targets) transparent.add(name)
            }
        }

        val settings = root.optJSONObject("settings")
        val delay = (settings?.optLong(Prefs.KEY_AUTOHIDE_MS, Prefs.DEFAULT_AUTOHIDE_MS)
            ?: Prefs.DEFAULT_AUTOHIDE_MS).coerceIn(Prefs.MIN_AUTOHIDE_MS, Prefs.MAX_AUTOHIDE_MS)

        val editor = prefs.edit()
        for (key in prefs.all.keys) {
            if (key.startsWith(Prefs.OV_CUTOUT_PREFIX) || key.startsWith(Prefs.OV_PADDING_PREFIX)) {
                editor.remove(key)
            }
        }
        editor.putStringSet(Prefs.KEY_TARGETS, targets)
        editor.putStringSet(Prefs.KEY_FULLSCREEN, fullscreen)
        editor.putStringSet(Prefs.KEY_EDGE, edge)
        editor.putStringSet(Prefs.KEY_TRANSPARENT, transparent)
        editor.putBoolean(Prefs.KEY_FORCE_CUTOUT, settings?.optBoolean(Prefs.KEY_FORCE_CUTOUT, true) ?: true)
        editor.putBoolean(
            Prefs.KEY_KEEP_CUTOUT_PADDING,
            settings?.optBoolean(Prefs.KEY_KEEP_CUTOUT_PADDING, true) ?: true,
        )
        editor.putBoolean(
            Prefs.KEY_SYSTEM_WATCHDOG,
            settings?.optBoolean(Prefs.KEY_SYSTEM_WATCHDOG, true) ?: true,
        )
        editor.putLong(Prefs.KEY_AUTOHIDE_MS, delay)
        editor.putBoolean(Prefs.KEY_TAP_REVEAL, settings?.optBoolean(Prefs.KEY_TAP_REVEAL, true) ?: true)
        editor.putBoolean(Prefs.KEY_LOGGING, settings?.optBoolean(Prefs.KEY_LOGGING, true) ?: true)
        // Optional: backups made before 2.5.0 have no notification settings.
        editor.putBoolean(Prefs.KEY_NOTIF_REVEAL, settings?.optBoolean(Prefs.KEY_NOTIF_REVEAL, false) ?: false)
        editor.putBoolean(Prefs.KEY_NOTIF_IGNORE_ONGOING, settings?.optBoolean(Prefs.KEY_NOTIF_IGNORE_ONGOING, true) ?: true)
        editor.putInt(
            Prefs.KEY_NOTIF_COOLDOWN_S,
            (settings?.optInt(Prefs.KEY_NOTIF_COOLDOWN_S, Prefs.DEFAULT_NOTIF_COOLDOWN_S) ?: Prefs.DEFAULT_NOTIF_COOLDOWN_S)
                .coerceIn(0, Prefs.MAX_NOTIF_COOLDOWN_S),
        )

        val overrides = root.optJSONObject("overrides")
        if (overrides != null) {
            val names = overrides.keys()
            while (names.hasNext()) {
                val pkg = names.next()
                if (!PACKAGE_NAME.matches(pkg)) continue
                val entry = overrides.optJSONObject(pkg) ?: continue
                val cutout = entry.optInt("cutout", Prefs.OV_FOLLOW)
                val padding = entry.optInt("padding", Prefs.OV_FOLLOW)
                if (cutout == Prefs.OV_ON || cutout == Prefs.OV_OFF) {
                    editor.putInt(Prefs.OV_CUTOUT_PREFIX + pkg, cutout)
                }
                if (padding == Prefs.OV_ON || padding == Prefs.OV_OFF) {
                    editor.putInt(Prefs.OV_PADDING_PREFIX + pkg, padding)
                }
            }
        }

        if (!editor.commit()) throw IOException("could not write preferences")
        return targets.size
    }
}
