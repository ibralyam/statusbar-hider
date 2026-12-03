package io.github.ibralyam.sbhider

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import java.io.File

/** One selectable accent color. [id] is what gets stored. */
internal class Accent(val id: String, val labelRes: Int, val color: Int)

internal object Accents {
    val all: List<Accent> = listOf(
        Accent("red", R.string.accent_red, 0xFFE5383B.toInt()),
        Accent("orange", R.string.accent_orange, 0xFFFF7A1A.toInt()),
        Accent("amber", R.string.accent_amber, 0xFFFFC247.toInt()),
        Accent("green", R.string.accent_green, 0xFF3DDC84.toInt()),
        Accent("cyan", R.string.accent_cyan, 0xFF2DD4FF.toInt()),
        Accent("violet", R.string.accent_violet, 0xFFA78BFA.toInt()),
        Accent("mono", R.string.accent_mono, 0xFFF2F2F2.toInt()),
    )

    fun byId(id: String?): Accent = all.firstOrNull { it.id == id } ?: all[0]
}

/** Colors used by the manager screen. Built once per screen from [UiPrefs]. */
internal class Palette(accent: Int, graphite: Boolean) {
    val bg: Int = Color.BLACK
    val surface: Int = if (graphite) 0xFF141416.toInt() else 0xFF080808.toInt()
    val surfaceHigh: Int = if (graphite) 0xFF1C1C1F.toInt() else 0xFF101010.toInt()

    /** Thin line-art borders: dark gray for cards, lighter gray for emphasis. */
    val stroke: Int = if (graphite) 0xFF303034.toInt() else 0xFF262626.toInt()
    val strokeStrong: Int = 0xFF6E6E73.toInt()

    val text: Int = 0xFFEDEDED.toInt()
    val textDim: Int = 0xFF8E8E93.toInt()
    val accent: Int = accent
    val accentSoft: Int = Color.argb(0x26, Color.red(accent), Color.green(accent), Color.blue(accent))
    val onAccent: Int = if (luminance(accent) > 0.55) Color.BLACK else Color.WHITE

    private fun luminance(color: Int): Double =
        (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0
}

/** What the last root sync read from the Vector installation. */
internal class RootSnapshot(
    val frameworkName: String?,
    val frameworkVersion: String?,
    val frameworkVersionCode: Long?,
    val moduleEnabled: Boolean?,
    val scope: Set<String>,
    val timeMs: Long,
)

/**
 * Private UI settings. Kept apart from the world-readable "config" file that the hooks read,
 * so the hooks never see theme or image data.
 */
internal class UiPrefs(private val context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("ui", Context.MODE_PRIVATE)

    val bannerFile: File get() = File(context.filesDir, "banner.jpg")
    val logoFile: File get() = File(context.filesDir, "logo.png")

    var accentId: String
        get() = sp.getString(K_ACCENT, null) ?: Accents.all[0].id
        set(value) = sp.edit().putString(K_ACCENT, value).apply()

    var graphite: Boolean
        get() = sp.getBoolean(K_GRAPHITE, false)
        set(value) = sp.edit().putBoolean(K_GRAPHITE, value).apply()

    var appearanceOpen: Boolean
        get() = sp.getBoolean(K_APPEARANCE_OPEN, false)
        set(value) = sp.edit().putBoolean(K_APPEARANCE_OPEN, value).apply()

    var infoOpen: Boolean
        get() = sp.getBoolean(K_INFO_OPEN, false)
        set(value) = sp.edit().putBoolean(K_INFO_OPEN, value).apply()

    /** Manual text shown when the framework name cannot be read. */
    var manualFramework: String
        get() = sp.getString(K_MAN_FW, "") ?: ""
        set(value) = sp.edit().putString(K_MAN_FW, value.trim()).apply()

    /** Manual text shown when the Vector scope has not been synced. */
    var manualScope: String
        get() = sp.getString(K_MAN_SCOPE, "") ?: ""
        set(value) = sp.edit().putString(K_MAN_SCOPE, value.trim()).apply()

    fun palette(): Palette = Palette(Accents.byId(accentId).color, graphite)

    fun saveSnapshot(s: RootSnapshot) {
        sp.edit()
            .putString(K_RT_NAME, s.frameworkName)
            .putString(K_RT_VERSION, s.frameworkVersion)
            .putLong(K_RT_CODE, s.frameworkVersionCode ?: -1L)
            .putInt(K_RT_ENABLED, when (s.moduleEnabled) { true -> 1; false -> 0; null -> -1 })
            .putStringSet(K_RT_SCOPE, HashSet(s.scope))
            .putLong(K_RT_TIME, s.timeMs)
            .apply()
    }

    fun loadSnapshot(): RootSnapshot? {
        val time = sp.getLong(K_RT_TIME, 0L)
        if (time == 0L) return null
        val code = sp.getLong(K_RT_CODE, -1L)
        return RootSnapshot(
            frameworkName = sp.getString(K_RT_NAME, null),
            frameworkVersion = sp.getString(K_RT_VERSION, null),
            frameworkVersionCode = if (code >= 0) code else null,
            moduleEnabled = when (sp.getInt(K_RT_ENABLED, -1)) { 1 -> true; 0 -> false; else -> null },
            scope = sp.getStringSet(K_RT_SCOPE, null)?.toSet() ?: emptySet(),
            timeMs = time,
        )
    }

    private companion object {
        const val K_ACCENT = "accent"
        const val K_GRAPHITE = "graphite"
        const val K_APPEARANCE_OPEN = "appearance_open"
        const val K_INFO_OPEN = "info_open"
        const val K_MAN_FW = "manual_framework"
        const val K_MAN_SCOPE = "manual_scope"
        const val K_RT_NAME = "rt_name"
        const val K_RT_VERSION = "rt_version"
        const val K_RT_CODE = "rt_code"
        const val K_RT_ENABLED = "rt_enabled"
        const val K_RT_SCOPE = "rt_scope"
        const val K_RT_TIME = "rt_time"
    }
}
