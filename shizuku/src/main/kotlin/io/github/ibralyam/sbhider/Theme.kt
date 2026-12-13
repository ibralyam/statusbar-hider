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

/** Look of the default banner. A custom image replaces it, but the device frame stays put. */
internal enum class BannerStyle(val id: String, val labelRes: Int) {
    WAVES("waves", R.string.banner_waves),
    GRID("grid", R.string.banner_grid),
    PLAIN("plain", R.string.banner_plain);

    companion object {
        fun fromId(id: String?): BannerStyle = values().firstOrNull { it.id == id } ?: WAVES
    }
}

/** Look of the floating bottom bar. */
internal enum class NavStyle(val id: String, val labelRes: Int) {
    SOLID("solid", R.string.nav_solid),
    GLASS("glass", R.string.nav_glass);

    companion object {
        fun fromId(id: String?): NavStyle = values().firstOrNull { it.id == id } ?: SOLID
    }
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

    /** Remembered open or closed state of collapsible cards, by key. */
    fun flag(key: String, default: Boolean): Boolean = sp.getBoolean("flag_$key", default)

    fun setFlag(key: String, value: Boolean) = sp.edit().putBoolean("flag_$key", value).apply()

    var haptics: Boolean
        get() = sp.getBoolean(K_HAPTICS, true)
        set(value) = sp.edit().putBoolean(K_HAPTICS, value).apply()

    var tab: Int
        get() = sp.getInt(K_TAB, 0)
        set(value) = sp.edit().putInt(K_TAB, value).apply()

    var bannerStyle: BannerStyle
        get() = BannerStyle.fromId(sp.getString(K_BANNER_STYLE, null))
        set(value) = sp.edit().putString(K_BANNER_STYLE, value.id).apply()

    /** Bottom bar look. Glass lets the page show through. */
    var navStyle: NavStyle
        get() = NavStyle.fromId(sp.getString(K_NAV_STYLE, null))
        set(value) = sp.edit().putString(K_NAV_STYLE, value.id).apply()

    /** Monospace font for technical text: device info, environment details, package names. */
    var mono: Boolean
        get() = sp.getBoolean(K_MONO, false)
        set(value) = sp.edit().putBoolean(K_MONO, value).apply()

    var showIcons: Boolean
        get() = sp.getBoolean(K_ICONS, true)
        set(value) = sp.edit().putBoolean(K_ICONS, value).apply()

    var showBadges: Boolean
        get() = sp.getBoolean(K_BADGES, true)
        set(value) = sp.edit().putBoolean(K_BADGES, value).apply()

    /** Tighter app rows. */
    var compact: Boolean
        get() = sp.getBoolean(K_COMPACT, false)
        set(value) = sp.edit().putBoolean(K_COMPACT, value).apply()

    /** Pull a page down from the top to refresh it and sync with root. */
    var pullRefresh: Boolean
        get() = sp.getBoolean(K_PULL, true)
        set(value) = sp.edit().putBoolean(K_PULL, value).apply()

    /** Language tag such as "id" or "zh", or empty to follow the system. */
    var language: String
        get() = sp.getString(K_LANG, "") ?: ""
        set(value) = sp.edit().putString(K_LANG, value).apply()

    /** Result of the last update check, so the sheet has something to show before a new check. */
    fun saveUpdate(u: UpdateInfo) {
        sp.edit().putString(K_UPD_TAG, u.latestTag).putString(K_UPD_URL, u.url)
            .putLong(K_UPD_TIME, u.checkedAt).apply()
    }

    fun loadUpdate(): UpdateInfo? {
        val time = sp.getLong(K_UPD_TIME, 0L)
        if (time == 0L) return null
        return UpdateInfo(sp.getString(K_UPD_TAG, null), sp.getString(K_UPD_URL, null), time)
    }

    var execMode: ExecMode
        get() = ExecMode.fromId(sp.getString(K_EXEC_MODE, null)).takeIf { it in Variant.modes } ?: Variant.defaultMode
        set(value) {
            if (value != execMode) sp.edit().remove(K_ROOT).remove(K_UID).apply()
            sp.edit().putString(K_EXEC_MODE, value.id).apply()
        }

    /** Uid the active backend runs commands as. Minus one until a probe has answered. */
    var execUid: Int
        get() = sp.getInt(K_UID, -1)
        set(value) = sp.edit().putInt(K_UID, value).apply()

    var adbPort: Int
        get() = sp.getInt(K_ADB_PORT, AdbExecutor.DEFAULT_PORT)
        set(value) = sp.edit().putInt(K_ADB_PORT, value.coerceIn(1024, 65535)).apply()

    /** Manual text shown when the framework name cannot be read. */
    var manualFramework: String
        get() = sp.getString(K_MAN_FW, "") ?: ""
        set(value) = sp.edit().putString(K_MAN_FW, value.trim()).apply()

    /** Manual text shown when the Vector scope has not been synced. */
    var manualScope: String
        get() = sp.getString(K_MAN_SCOPE, "") ?: ""
        set(value) = sp.edit().putString(K_MAN_SCOPE, value.trim()).apply()

    /**
     * Whether the root backend has actually answered. Set by every command that runs, so the
     * banner names the backend only after access was really granted. Unknown until the first run.
     */
    fun rootGranted(): Boolean = when (sp.getInt(K_ROOT, -1)) {
        1 -> true
        0 -> false
        else -> loadSnapshot() != null
    }

    fun markRoot(granted: Boolean) {
        val now = if (granted) 1 else 0
        if (sp.getInt(K_ROOT, -1) != now) sp.edit().putInt(K_ROOT, now).apply()
    }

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
        const val K_HAPTICS = "haptics"
        const val K_TAB = "tab"
        const val K_BANNER_STYLE = "banner_style"
        const val K_EXEC_MODE = "exec_mode"
        const val K_NAV_STYLE = "nav_style"
        const val K_MONO = "mono"
        const val K_ICONS = "show_icons"
        const val K_BADGES = "show_badges"
        const val K_COMPACT = "compact"
        const val K_LANG = "lang"
        const val K_PULL = "pull_refresh"
        const val K_ROOT = "root_granted"
        const val K_UID = "exec_uid"
        const val K_ADB_PORT = "adb_port"
        const val K_UPD_TAG = "upd_tag"
        const val K_UPD_URL = "upd_url"
        const val K_UPD_TIME = "upd_time"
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
