package io.github.ibralyam.sbhider

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.format.DateUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * Manager screen. One scrolling page: hero banner, runtime card, summary tiles, appearance,
 * device info and the app list. The whole page is one ListView, and everything above the apps
 * is its header, so there is a single scroll container.
 */
class MainActivity : Activity() {

    private enum class Filter { ALL, SELECTED, USER, SYSTEM }

    private class AppItem(
        val pkg: String,
        val label: String,
        val icon: Drawable,
        val launchable: Boolean,
        val system: Boolean,
    )

    private class RowHolder(
        val card: LinearLayout,
        val icon: ImageView,
        val title: TextView,
        val sub: TextView,
        val mark: FrameLayout,
        val tick: ImageView,
    )

    private companion object {
        const val REQ_EXPORT = 1001
        const val REQ_IMPORT = 1002
        const val REQ_BANNER = 1003
        const val REQ_LOGO = 1004
        const val MAX_BACKUP_BYTES = 1024 * 1024
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var ui: UiPrefs
    private lateinit var pal: Palette
    private lateinit var list: ListView
    private lateinit var appAdapter: AppAdapter

    private lateinit var countView: TextView
    private lateinit var heroStatus: TextView
    private lateinit var heroApps: TextView
    private lateinit var heroDelay: TextView
    private lateinit var statusHint: TextView
    private lateinit var rtConnTag: TextView
    private lateinit var rtConnText: TextView
    private lateinit var rtScopeTag: TextView
    private lateinit var rtScopeText: TextView
    private lateinit var rtMeta: TextView
    private lateinit var rtSync: TextView
    private lateinit var tileAutoSub: TextView
    private lateinit var tileNotchSub: TextView

    private val allApps = ArrayList<AppItem>()
    private val shown = ArrayList<AppItem>()
    private val selected = LinkedHashSet<String>()
    private val labels = HashMap<String, String>()
    private val chipViews = LinkedHashMap<Filter, TextView>()
    private val iconRows = LinkedHashMap<LauncherIcon, Pair<LinearLayout, FrameLayout>>()

    private var query = ""
    private var filter = Filter.ALL
    private var showAll = false
    private var prefsReadable = true
    private var syncing = false
    private var live: FrameworkInfo? = null
    private var snapshot: RootSnapshot? = null

    @Suppress("DEPRECATION", "WorldReadableFiles")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = UiPrefs(this)
        pal = ui.palette()

        // Never leave the device without a launcher icon.
        LauncherIcons.normalize(this)

        // MODE_WORLD_READABLE only works while the module is active in Vector.
        prefs = try {
            getSharedPreferences(Prefs.FILE, MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            prefsReadable = false
            getSharedPreferences(Prefs.FILE, MODE_PRIVATE)
        }
        selected.addAll(prefs.getStringSet(Prefs.KEY_TARGETS, emptySet()) ?: emptySet())
        live = RuntimeProbe.live()
        snapshot = ui.loadSnapshot()

        appAdapter = AppAdapter()
        setContentView(buildUi())
        loadApps()
    }

    // ---------------------------------------------------------------- small view helpers

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    private fun box(fill: Int, stroke: Int?, radiusDp: Int, strokeDp: Int = 1): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke != null) setStroke(dp(strokeDp).coerceAtLeast(1), stroke)
        }

    private fun circle(fill: Int, stroke: Int?, strokeDp: Int = 1): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            if (stroke != null) setStroke(dp(strokeDp).coerceAtLeast(1), stroke)
        }

    private fun label(
        value: CharSequence,
        sp: Float,
        color: Int = pal.text,
        bold: Boolean = false,
    ): TextView = TextView(this).apply {
        text = value
        textSize = sp
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private fun sectionLabel(value: String): TextView =
        label(value.uppercase(), 11f, pal.textDim, true).apply { letterSpacing = 0.12f }

    private fun params(
        width: Int,
        height: Int,
        weight: Float = 0f,
        left: Int = 0,
        top: Int = 0,
        right: Int = 0,
        bottom: Int = 0,
    ): LinearLayout.LayoutParams = LinearLayout.LayoutParams(width, height, weight).apply {
        setMargins(dp(left), dp(top), dp(right), dp(bottom))
    }

    private fun glyph(kind: Glyph.Kind, sizeDp: Int, color: Int = pal.text): ImageView =
        ImageView(this).apply {
            setImageDrawable(Glyph(kind, color))
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = box(pal.surface, pal.stroke, 20)
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    private fun outlineButton(text: String, onClick: () -> Unit): TextView =
        label(text, 13f, pal.text).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = box(Color.TRANSPARENT, pal.strokeStrong, 14)
            setOnClickListener { onClick() }
        }

    private fun tag(): TextView = label("", 9f, pal.textDim, true).apply {
        letterSpacing = 0.1f
        gravity = Gravity.CENTER
        setPadding(dp(6), dp(2), dp(6), dp(2))
        background = box(Color.TRANSPARENT, pal.stroke, 6)
    }

    private fun roundClip(view: View, radiusDp: Int) {
        val radius = dp(radiusDp).toFloat()
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, radius)
            }
        }
        view.clipToOutline = true
    }

    private fun tint(toggle: Switch) {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        toggle.thumbTintList = ColorStateList(states, intArrayOf(pal.accent, 0xFFB0B0B0.toInt()))
        toggle.trackTintList = ColorStateList(states, intArrayOf(withAlpha(pal.accent, 0x80), 0xFF3A3A3C.toInt()))
    }

    private fun tint(bar: SeekBar) {
        bar.progressTintList = ColorStateList.valueOf(pal.accent)
        bar.thumbTintList = ColorStateList.valueOf(pal.accent)
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()

    // ---------------------------------------------------------------- page

    private fun buildUi(): View {
        val header = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        header.addView(buildTopBar())
        header.addView(buildHero())
        header.addView(buildRuntimeCard())
        header.addView(buildTiles())
        header.addView(buildAppearanceCard())
        header.addView(buildInfoCard())
        header.addView(buildAppsHeader())

        list = ListView(this).apply {
            divider = null
            dividerHeight = 0
            clipToPadding = false
            selector = ColorDrawable(Color.TRANSPARENT)
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            // Keeps the search field focused while the list below it changes.
            descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            setItemsCanFocus(true)
            setPadding(dp(16), dp(8), dp(16), dp(24))
            addHeaderView(header, null, false)
            adapter = appAdapter
            setOnItemClickListener { parent, _, position, _ ->
                val item = parent.getItemAtPosition(position) as? AppItem ?: return@setOnItemClickListener
                toggle(item.pkg)
            }
            setOnItemLongClickListener { parent, _, position, _ ->
                val item = parent.getItemAtPosition(position) as? AppItem
                if (item != null) showOverrideDialog(item)
                item != null
            }
            setOnApplyWindowInsetsListener { view, insets ->
                val edges = systemInsets(insets)
                view.setPadding(dp(16) + edges[0], dp(8) + edges[1], dp(16) + edges[2], dp(24) + edges[3])
                insets
            }
        }

        refreshHero()
        refreshTiles()
        renderRuntime()
        return FrameLayout(this).apply {
            setBackgroundColor(pal.bg)
            addView(list, FrameLayout.LayoutParams(MATCH, MATCH))
        }
    }

    /** Returns left, top, right, bottom insets of the system bars and the display cutout. */
    private fun systemInsets(insets: WindowInsets): IntArray {
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return intArrayOf(bars.left, bars.top, bars.right, bars.bottom)
        }
        return legacyInsets(insets)
    }

    @Suppress("DEPRECATION")
    private fun legacyInsets(insets: WindowInsets): IntArray = intArrayOf(
        insets.systemWindowInsetLeft,
        insets.systemWindowInsetTop,
        insets.systemWindowInsetRight,
        insets.systemWindowInsetBottom,
    )

    // ---------------------------------------------------------------- top bar and hero

    private fun buildTopBar(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(14))
        }
        val logo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            val custom = ImageStore.load(ui.logoFile)
            if (custom != null) {
                setImageBitmap(custom)
                background = circle(Color.BLACK, pal.strokeStrong)
            } else {
                setImageDrawable(Glyph(Glyph.Kind.LOGO, pal.text))
                setPadding(dp(8), dp(8), dp(8), dp(8))
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = circle(pal.surface, pal.strokeStrong)
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setOval(0, 0, v.width, v.height)
                }
            }
            clipToOutline = true
        }
        row.addView(logo, params(dp(44), dp(44)))

        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(label(getString(R.string.app_name), 24f, pal.text, true))
        titles.addView(label(versionName(), 12f, pal.textDim))
        row.addView(titles, params(0, WRAP, 1f, left = 12))
        return row
    }

    @Suppress("DEPRECATION")
    private fun versionName(): String = try {
        "v" + packageManager.getPackageInfo(packageName, 0).versionName
    } catch (_: Throwable) {
        ""
    }

    private fun buildHero(): View {
        val frame = FrameLayout(this).apply {
            minimumHeight = dp(176)
            foreground = box(Color.TRANSPARENT, pal.strokeStrong, 24)
        }
        roundClip(frame, 24)

        val image = ImageView(this)
        val custom = ImageStore.load(ui.bannerFile)
        if (custom != null) {
            image.scaleType = ImageView.ScaleType.CENTER_CROP
            image.setImageBitmap(custom)
        } else {
            image.scaleType = ImageView.ScaleType.FIT_XY
            image.setImageDrawable(HeroDrawable(pal.accent, resources.displayMetrics.density))
        }
        frame.addView(image, FrameLayout.LayoutParams(MATCH, dp(176)))

        // Dark gradient so the chips stay readable on any banner.
        val scrim = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, 0xCC000000.toInt()),
            )
        }
        frame.addView(scrim, FrameLayout.LayoutParams(MATCH, dp(176)))

        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroStatus = heroChip()
        heroApps = heroChip()
        heroDelay = heroChip()
        chips.addView(heroStatus, params(WRAP, WRAP, right = 8))
        chips.addView(heroApps, params(WRAP, WRAP, right = 8))
        chips.addView(heroDelay, params(WRAP, WRAP))
        frame.addView(
            chips,
            FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START).apply {
                setMargins(dp(14), 0, dp(14), dp(14))
            },
        )

        val section = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        section.addView(frame, LinearLayout.LayoutParams(MATCH, dp(176)))
        statusHint = label("", 12f, pal.textDim).apply { setPadding(dp(4), dp(8), dp(4), dp(12)) }
        section.addView(statusHint)
        return section
    }

    private fun heroChip(): TextView = label("", 12f, pal.text, true).apply {
        setPadding(dp(10), dp(5), dp(10), dp(5))
        background = box(0xB3000000.toInt(), pal.strokeStrong, 12)
    }

    private fun refreshHero() {
        val active = live != null
        val dot = if (active) pal.accent else pal.textDim
        val word = getString(if (active) R.string.hero_active else R.string.hero_inactive)
        val text = SpannableString("●  $word")
        text.setSpan(ForegroundColorSpan(dot), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        heroStatus.text = text
        heroApps.text = getString(R.string.hero_apps, selected.size)
        heroDelay.text = getString(R.string.hero_delay, Config.from(prefs).autohideMs / 1000.0)
        statusHint.text = when {
            !active -> getString(R.string.status_inactive)
            !prefsReadable -> getString(R.string.status_unreadable)
            else -> getString(R.string.status_active)
        }
    }

    // ---------------------------------------------------------------- runtime card

    private fun buildRuntimeCard(): View {
        val card = card()
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(sectionLabel(getString(R.string.runtime_title)), params(0, WRAP, 1f))

        val edit = glyph(Glyph.Kind.EDIT, 20, pal.textDim).apply {
            contentDescription = getString(R.string.runtime_edit_title)
            setOnClickListener { showManualDialog() }
        }
        head.addView(edit, params(dp(20), dp(20), right = 14))

        rtSync = label(getString(R.string.runtime_sync), 12f, pal.accent, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = box(pal.accentSoft, null, 12)
            setOnClickListener { startSync() }
        }
        head.addView(rtSync)
        card.addView(head)

        // Thin accent line on the left, as the emphasis mark.
        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bar = View(this).apply { setBackgroundColor(pal.accent) }
        body.addView(bar, params(dp(2), MATCH, top = 12, bottom = 2))

        val lines = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rtConnTag = tag()
        rtConnText = label("", 14f, pal.text, true)
        rtScopeTag = tag()
        rtScopeText = label("", 13f, pal.text)
        rtMeta = label("", 11f, pal.textDim)
        lines.addView(runtimeLine(rtConnTag, rtConnText), params(MATCH, WRAP, top = 12))
        lines.addView(runtimeLine(rtScopeTag, rtScopeText), params(MATCH, WRAP, top = 10))
        lines.addView(rtMeta, params(WRAP, WRAP, top = 10))
        lines.addView(label(getString(R.string.runtime_explain), 11f, pal.textDim), params(WRAP, WRAP, top = 6))
        body.addView(lines, params(0, WRAP, 1f, left = 12))
        card.addView(body)

        return card.also { it.layoutParams = params(MATCH, WRAP, bottom = 12) }
    }

    private fun runtimeLine(tag: TextView, text: TextView): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(tag, params(dp(46), WRAP, top = 2))
        addView(text, params(0, WRAP, 1f, left = 8))
    }

    private fun labelOf(pkg: String): String = when {
        pkg == "android" -> getString(R.string.sf_label)
        else -> labels[pkg] ?: pkg
    }

    private fun namesOf(packages: Collection<String>): String {
        val names = packages.map { labelOf(it) }.sortedBy { it.lowercase() }
        if (names.size <= 3) return names.joinToString(", ")
        return getString(R.string.runtime_more_format, names.take(3).joinToString(", "), names.size - 3)
    }

    /** Fills the runtime card from the three sources: live hook, root sync, manual text. */
    private fun renderRuntime() {
        val snap = snapshot
        val info = live

        // Connection line.
        if (info == null) {
            rtConnTag.text = getString(R.string.tag_auto)
            rtConnText.text = getString(R.string.runtime_not_connected)
            rtConnText.setTextColor(pal.textDim)
        } else {
            val manual = ui.manualFramework
            val name: String?
            val tagRes: Int
            when {
                info.name != null -> { name = info.name; tagRes = R.string.tag_auto }
                snap?.frameworkName != null -> { name = snap.frameworkName; tagRes = R.string.tag_root }
                manual.isNotEmpty() -> { name = manual; tagRes = R.string.tag_manual }
                else -> { name = null; tagRes = R.string.tag_auto }
            }
            val version = info.version ?: snap?.frameworkVersion
            val code = info.versionCode ?: snap?.frameworkVersionCode
            var text = listOfNotNull(name, version).joinToString(" ")
            if (text.isEmpty()) text = getString(R.string.runtime_framework_unknown)
            if (code != null && name != null) text = getString(R.string.runtime_fw_with_code, text, code)
            val api = info.api
            if (api != null) text = getString(R.string.runtime_connected_api, text, api)
            rtConnTag.text = getString(tagRes)
            rtConnText.text = getString(R.string.runtime_connected, text)
            rtConnText.setTextColor(pal.text)
        }

        // Scope line.
        val config = Config.from(prefs)
        if (snap == null) {
            val manual = ui.manualScope
            if (manual.isNotEmpty()) {
                rtScopeTag.text = getString(R.string.tag_manual)
                rtScopeText.text = manual
            } else {
                rtScopeTag.text = getString(R.string.tag_root)
                rtScopeText.text = getString(R.string.runtime_scope_unsynced)
            }
            rtScopeText.setTextColor(pal.textDim)
        } else {
            val missing = selected.filter { it !in snap.scope }
            val frameworkMissing = config.systemWatchdog && "android" !in snap.scope
            val sb = StringBuilder()
            var warn = false
            when {
                snap.moduleEnabled == false -> {
                    sb.append(getString(R.string.runtime_scope_module_disabled))
                    warn = true
                }
                selected.isEmpty() -> sb.append(getString(R.string.runtime_scope_none_selected))
                missing.isEmpty() -> sb.append(getString(R.string.runtime_scope_full, namesOf(selected)))
                else -> {
                    sb.append(getString(R.string.runtime_scope_missing, namesOf(missing)))
                    warn = true
                }
            }
            if (frameworkMissing) {
                sb.append('\n').append(getString(R.string.runtime_scope_framework_missing))
                warn = true
            }
            rtScopeTag.text = getString(R.string.tag_root)
            rtScopeText.text = sb.toString()
            rtScopeText.setTextColor(if (warn) pal.accent else pal.text)
        }

        rtMeta.text = when {
            syncing -> getString(R.string.runtime_syncing)
            snap == null -> getString(R.string.runtime_never_synced)
            else -> getString(
                R.string.runtime_synced_at,
                DateUtils.getRelativeTimeSpanString(snap.timeMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
            )
        }
    }

    private fun startSync() {
        if (syncing) return
        syncing = true
        rtSync.alpha = 0.5f
        renderRuntime()
        val context = applicationContext
        Thread {
            val result = RuntimeProbe.rootSync(context)
            runOnUiThread {
                syncing = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                rtSync.alpha = 1f
                if (result == null) {
                    toast(R.string.runtime_sync_failed)
                } else {
                    ui.saveSnapshot(result)
                    snapshot = result
                    toast(R.string.runtime_sync_done)
                }
                renderRuntime()
            }
        }.start()
    }

    private fun showManualDialog() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        content.addView(label(getString(R.string.runtime_edit_framework), 12f, pal.textDim))
        val framework = EditText(this).apply {
            setSingleLine()
            setText(ui.manualFramework)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        content.addView(framework)
        content.addView(label(getString(R.string.runtime_edit_scope), 12f, pal.textDim).apply { setPadding(0, dp(12), 0, 0) })
        val scope = EditText(this).apply {
            setText(ui.manualScope)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
        }
        content.addView(scope)

        AlertDialog.Builder(this)
            .setTitle(R.string.runtime_edit_title)
            .setView(content)
            .setPositiveButton(R.string.save) { _, _ ->
                ui.manualFramework = framework.text.toString()
                ui.manualScope = scope.text.toString()
                renderRuntime()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---------------------------------------------------------------- tiles

    private fun buildTiles(): View {
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val first = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val second = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val auto = tile(Glyph.Kind.TIMER, R.string.tile_autohide, true) { showAutoHideDialog() }
        tileAutoSub = auto.second
        val notch = tile(Glyph.Kind.NOTCH, R.string.tile_notch, false) { showNotchDialog() }
        tileNotchSub = notch.second
        val backup = tile(Glyph.Kind.BACKUP, R.string.tile_backup, false) { showBackupDialog() }
        backup.second.text = getString(R.string.tile_backup_sub)
        val style = tile(Glyph.Kind.STYLE, R.string.tile_style, false) { toggleAppearance() }
        style.second.text = getString(R.string.tile_style_sub)

        first.addView(auto.first, params(0, WRAP, 1f, right = 6, bottom = 12))
        first.addView(notch.first, params(0, WRAP, 1f, left = 6, bottom = 12))
        second.addView(backup.first, params(0, WRAP, 1f, right = 6, bottom = 12))
        second.addView(style.first, params(0, WRAP, 1f, left = 6, bottom = 12))
        grid.addView(first)
        grid.addView(second)
        return grid
    }

    /** Returns the tile view and its subtitle, which the caller fills in. */
    private fun tile(kind: Glyph.Kind, titleRes: Int, primary: Boolean, onClick: () -> Unit): Pair<View, TextView> {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box(pal.surface, pal.stroke, 20)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setOnClickListener { onClick() }
        }
        val iconBox = FrameLayout(this).apply {
            background = box(if (primary) pal.accent else pal.surfaceHigh, if (primary) null else pal.stroke, 14)
        }
        val inner = glyph(kind, 22, if (primary) pal.onAccent else pal.text)
        iconBox.addView(inner, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        tile.addView(iconBox, params(dp(48), dp(48)))
        tile.addView(label(getString(titleRes), 15f, pal.text, true), params(WRAP, WRAP, top = 14))
        val sub = label("", 12f, pal.textDim)
        tile.addView(sub, params(WRAP, WRAP, top = 2))
        return Pair(tile, sub)
    }

    private fun refreshTiles() {
        val config = Config.from(prefs)
        val on = getString(R.string.on)
        val off = getString(R.string.off)
        tileAutoSub.text = getString(
            R.string.tile_autohide_sub,
            config.autohideMs / 1000.0,
            if (config.systemWatchdog) on else off,
        )
        tileNotchSub.text = getString(
            R.string.tile_notch_sub,
            if (config.forceCutout) on else off,
            if (config.keepCutoutPadding) on else off,
        )
        if (::heroDelay.isInitialized) {
            heroDelay.text = getString(R.string.hero_delay, config.autohideMs / 1000.0)
        }
    }

    // ---------------------------------------------------------------- appearance card

    private lateinit var appearanceBody: LinearLayout
    private lateinit var appearanceChevron: ImageView

    private fun buildAppearanceCard(): View {
        val card = card()
        val head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { toggleAppearance() }
        }
        head.addView(glyph(Glyph.Kind.STYLE, 20, pal.text), params(dp(20), dp(20), right = 12))
        head.addView(label(getString(R.string.style_title), 15f, pal.text, true), params(0, WRAP, 1f))
        appearanceChevron = glyph(Glyph.Kind.CHEVRON_DOWN, 20, pal.textDim)
        head.addView(appearanceChevron)
        card.addView(head)

        appearanceBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        buildAppearanceBody(appearanceBody)
        card.addView(appearanceBody)
        applyAppearanceOpen(ui.appearanceOpen)
        return card.also { it.layoutParams = params(MATCH, WRAP, bottom = 12) }
    }

    private fun toggleAppearance() {
        ui.appearanceOpen = !ui.appearanceOpen
        applyAppearanceOpen(ui.appearanceOpen)
    }

    private fun applyAppearanceOpen(open: Boolean) {
        appearanceBody.visibility = if (open) View.VISIBLE else View.GONE
        appearanceChevron.setImageDrawable(
            Glyph(if (open) Glyph.Kind.CHEVRON_UP else Glyph.Kind.CHEVRON_DOWN, pal.textDim),
        )
    }

    private fun buildAppearanceBody(body: LinearLayout) {
        // Accent presets.
        body.addView(sectionLabel(getString(R.string.style_accent)), params(WRAP, WRAP, top = 16, bottom = 8))
        val swatches = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (accent in Accents.all) {
            val chosen = accent.id == ui.accentId
            val swatch = View(this).apply {
                contentDescription = getString(accent.labelRes)
                background = circle(accent.color, if (chosen) pal.text else pal.stroke, if (chosen) 2 else 1)
                setOnClickListener {
                    if (accent.id != ui.accentId) {
                        ui.accentId = accent.id
                        recreate()
                    }
                }
            }
            swatches.addView(swatch, params(dp(34), dp(34), right = 10))
        }
        body.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(swatches)
        })

        // Surface preset.
        body.addView(sectionLabel(getString(R.string.style_base)), params(WRAP, WRAP, top = 16, bottom = 8))
        val bases = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bases.addView(baseChip(R.string.style_base_oled, false), params(WRAP, WRAP, right = 8))
        bases.addView(baseChip(R.string.style_base_graphite, true))
        body.addView(bases)

        // Banner.
        body.addView(sectionLabel(getString(R.string.style_banner)), params(WRAP, WRAP, top = 16, bottom = 8))
        val bannerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bannerRow.addView(outlineButton(getString(R.string.style_choose)) { pickImage(REQ_BANNER) }, params(WRAP, WRAP, right = 8))
        bannerRow.addView(outlineButton(getString(R.string.style_reset)) { resetImage(ui.bannerFile) })
        body.addView(bannerRow)

        // Logo.
        body.addView(sectionLabel(getString(R.string.style_logo)), params(WRAP, WRAP, top = 16, bottom = 8))
        val logoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        logoRow.addView(outlineButton(getString(R.string.style_choose)) { pickImage(REQ_LOGO) }, params(WRAP, WRAP, right = 8))
        logoRow.addView(outlineButton(getString(R.string.style_reset)) { resetImage(ui.logoFile) }, params(WRAP, WRAP, right = 8))
        logoRow.addView(outlineButton(getString(R.string.style_pin)) { pinLogoShortcut() })
        body.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(logoRow)
        })

        // Launcher icon variants.
        body.addView(sectionLabel(getString(R.string.style_launcher)), params(WRAP, WRAP, top = 16, bottom = 8))
        body.addView(iconRow(LauncherIcon.LIGHT, R.mipmap.ic_launcher_light, R.string.icon_light), params(MATCH, WRAP, bottom = 8))
        body.addView(iconRow(LauncherIcon.DARK, R.mipmap.ic_launcher_dark, R.string.icon_dark), params(MATCH, WRAP, bottom = 8))
        body.addView(iconRow(LauncherIcon.NONE, R.mipmap.ic_launcher_none, R.string.icon_none), params(MATCH, WRAP, bottom = 8))
        body.addView(label(getString(R.string.icon_limits), 11f, pal.textDim), params(WRAP, WRAP, top = 4))
        refreshIconRows()
    }

    private fun baseChip(labelRes: Int, graphite: Boolean): TextView {
        val active = ui.graphite == graphite
        return label(getString(labelRes), 13f, if (active) pal.onAccent else pal.text).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = if (active) box(pal.accent, null, 16) else box(Color.TRANSPARENT, pal.strokeStrong, 16)
            setOnClickListener {
                if (ui.graphite != graphite) {
                    ui.graphite = graphite
                    recreate()
                }
            }
        }
    }

    private fun iconRow(icon: LauncherIcon, drawableRes: Int, labelRes: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(12), dp(8))
        }
        val previewDrawable = getDrawable(drawableRes)
        val preview = ImageView(this).apply { setImageDrawable(previewDrawable) }
        row.addView(preview, params(dp(44), dp(44)))
        row.addView(label(getString(labelRes), 14f, pal.text), params(0, WRAP, 1f, left = 12))
        val mark = FrameLayout(this)
        row.addView(mark, params(dp(20), dp(20)))
        row.setOnClickListener {
            val ok = LauncherIcons.select(this, icon)
            toast(if (ok) R.string.icon_changed else R.string.icon_failed)
            refreshIconRows()
        }
        iconRows[icon] = Pair(row, mark)
        return row
    }

    private fun refreshIconRows() {
        val current = LauncherIcons.current(this)
        for ((icon, views) in iconRows) {
            val active = icon == current
            views.first.background = box(pal.surfaceHigh, if (active) pal.accent else pal.stroke, 14)
            views.second.background = if (active) circle(pal.accent, null) else circle(Color.TRANSPARENT, pal.strokeStrong)
        }
    }

    private fun pickImage(request: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
        launchPicker(intent, request)
    }

    private fun resetImage(file: java.io.File) {
        file.delete()
        recreate()
    }

    private fun handleBanner(uri: Uri) {
        Thread {
            val bitmap = ImageStore.decode(contentResolver, uri, 1280)
            val ok = bitmap != null && ImageStore.save(bitmap, ui.bannerFile, Bitmap.CompressFormat.JPEG)
            runOnUiThread { afterImage(ok) }
        }.start()
    }

    private fun handleLogo(uri: Uri) {
        Thread {
            val bitmap = ImageStore.decode(contentResolver, uri, 768)
            val square = bitmap?.let { ImageStore.squareCrop(it, 384) }
            val ok = square != null && ImageStore.save(square, ui.logoFile, Bitmap.CompressFormat.PNG)
            runOnUiThread { afterImage(ok) }
        }.start()
    }

    private fun afterImage(ok: Boolean) {
        if (isFinishing || isDestroyed) return
        if (ok) {
            toast(R.string.style_image_saved)
            recreate()
        } else {
            toast(R.string.style_image_failed)
        }
    }

    /**
     * Android cannot swap the launcher icon image at runtime, so a custom logo is offered as a
     * pinned home screen shortcut. That shortcut is a separate icon, not a replacement.
     */
    private fun pinLogoShortcut() {
        val logo = ImageStore.load(ui.logoFile)
        if (logo == null) {
            toast(R.string.style_pin_need_logo)
            return
        }
        val manager = getSystemService(ShortcutManager::class.java)
        if (manager == null || !manager.isRequestPinShortcutSupported) {
            toast(R.string.style_pin_unsupported)
            return
        }
        val intent = Intent(Intent.ACTION_MAIN).setClass(this, MainActivity::class.java)
        val info = ShortcutInfo.Builder(this, "custom_logo")
            .setShortLabel(getString(R.string.pin_shortcut_label))
            .setIcon(Icon.createWithAdaptiveBitmap(Bitmap.createScaledBitmap(logo, 432, 432, true)))
            .setIntent(intent)
            .build()
        if (manager.requestPinShortcut(info, null)) toast(R.string.style_pin_requested)
    }

    // ---------------------------------------------------------------- device info card

    private lateinit var infoBody: LinearLayout
    private lateinit var infoChevron: ImageView

    private fun buildInfoCard(): View {
        val card = card()
        val head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener {
                ui.infoOpen = !ui.infoOpen
                applyInfoOpen(ui.infoOpen)
            }
        }
        head.addView(glyph(Glyph.Kind.INFO, 20, pal.text), params(dp(20), dp(20), right = 12))
        head.addView(label(getString(R.string.info_title), 15f, pal.text, true), params(0, WRAP, 1f))
        infoChevron = glyph(Glyph.Kind.CHEVRON_DOWN, 20, pal.textDim)
        head.addView(infoChevron)
        card.addView(head)

        infoBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val entry = when (live?.entry) {
            "legacy" -> getString(R.string.info_entry_legacy)
            "modern" -> getString(R.string.info_entry_modern)
            else -> getString(R.string.info_entry_unknown)
        }
        val settings = getString(if (prefsReadable) R.string.info_settings_ok else R.string.info_settings_blocked)
        val rows = listOf(
            R.string.info_module to versionName(),
            R.string.info_android to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            R.string.info_device to "${Build.MANUFACTURER} ${Build.MODEL}",
            R.string.info_rom to Build.DISPLAY,
            R.string.info_entry to entry,
            R.string.info_settings to settings,
        )
        for ((key, value) in rows) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(label(getString(key), 12f, pal.textDim), params(dp(110), WRAP))
            row.addView(label(value, 12f, pal.text), params(0, WRAP, 1f))
            infoBody.addView(row, params(MATCH, WRAP, top = 10))
        }
        card.addView(infoBody)
        applyInfoOpen(ui.infoOpen)
        return card.also { it.layoutParams = params(MATCH, WRAP, bottom = 12) }
    }

    private fun applyInfoOpen(open: Boolean) {
        infoBody.visibility = if (open) View.VISIBLE else View.GONE
        infoChevron.setImageDrawable(
            Glyph(if (open) Glyph.Kind.CHEVRON_UP else Glyph.Kind.CHEVRON_DOWN, pal.textDim),
        )
    }

    // ---------------------------------------------------------------- apps header

    private fun buildAppsHeader(): View {
        val section = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        section.addView(label(getString(R.string.apps_title), 20f, pal.text, true), params(WRAP, WRAP, top = 8, bottom = 8))

        section.addView(
            Switch(this).apply {
                text = getString(R.string.show_all)
                setTextColor(pal.textDim)
                textSize = 13f
                isChecked = showAll
                tint(this)
                setOnCheckedChangeListener { _, on ->
                    showAll = on
                    applyFilter()
                }
            },
            params(MATCH, WRAP, bottom = 10),
        )

        section.addView(
            EditText(this).apply {
                hint = getString(R.string.search_hint)
                setHintTextColor(pal.textDim)
                setTextColor(pal.text)
                textSize = 14f
                setSingleLine()
                setPadding(dp(16), dp(12), dp(16), dp(12))
                background = box(pal.surface, pal.stroke, 16)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: Editable?) {
                        query = s?.toString()?.trim().orEmpty()
                        applyFilter()
                    }
                })
            },
            params(MATCH, WRAP, bottom = 8),
        )

        section.addView(buildChips())

        // Bulk actions. They only touch the apps that are currently shown.
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(outlineButton(getString(R.string.select_all)) { onSelectAll() }, params(0, WRAP, 1f, right = 6))
        actions.addView(outlineButton(getString(R.string.deselect_all)) { onDeselectAll() }, params(0, WRAP, 1f, left = 6))
        section.addView(actions, params(MATCH, WRAP, top = 4, bottom = 8))

        countView = label("", 12f, pal.textDim)
        section.addView(countView)
        section.addView(label(getString(R.string.hint_longpress), 11f, pal.textDim), params(WRAP, WRAP, top = 2, bottom = 10))
        return section
    }

    private fun buildChips(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val items = listOf(
            Filter.ALL to R.string.filter_all,
            Filter.SELECTED to R.string.filter_selected,
            Filter.USER to R.string.filter_user,
            Filter.SYSTEM to R.string.filter_system,
        )
        for ((value, labelRes) in items) {
            val chip = label(getString(labelRes), 13f, pal.text).apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener {
                    filter = value
                    refreshChips()
                    applyFilter()
                }
            }
            row.addView(chip, params(WRAP, WRAP, right = 8))
            chipViews[value] = chip
        }
        refreshChips()
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun refreshChips() {
        for ((value, chip) in chipViews) {
            val active = value == filter
            chip.background = if (active) box(pal.accent, null, 18) else box(Color.TRANSPARENT, pal.strokeStrong, 18)
            chip.setTextColor(if (active) pal.onAccent else pal.text)
        }
    }

    // ---------------------------------------------------------------- app list

    @Suppress("DEPRECATION")
    private fun installedApps(pm: PackageManager): List<ApplicationInfo> =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            pm.getInstalledApplications(0)
        }

    private fun loadApps() {
        Thread {
            val pm = packageManager
            val items = installedApps(pm)
                .filter { it.packageName != packageName }
                .map {
                    AppItem(
                        pkg = it.packageName,
                        label = it.loadLabel(pm).toString(),
                        icon = it.loadIcon(pm),
                        launchable = pm.getLaunchIntentForPackage(it.packageName) != null,
                        system = (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                    )
                }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allApps.clear()
                allApps.addAll(items)
                labels.clear()
                for (item in items) labels[item.pkg] = item.label
                applyFilter()
                renderRuntime()
            }
        }.start()
    }

    private fun applyFilter() {
        val needle = query.lowercase()
        val result = allApps
            .filter { app ->
                val visible = showAll || app.launchable || app.pkg in selected
                val byChip = when (filter) {
                    Filter.ALL -> true
                    Filter.SELECTED -> app.pkg in selected
                    Filter.USER -> !app.system
                    Filter.SYSTEM -> app.system
                }
                val bySearch = needle.isEmpty() ||
                    app.label.lowercase().contains(needle) ||
                    app.pkg.lowercase().contains(needle)
                visible && byChip && bySearch
            }
            .sortedWith(
                compareByDescending<AppItem> { it.pkg in selected }.thenBy { it.label.lowercase() },
            )
        shown.clear()
        shown.addAll(result)
        appAdapter.notifyDataSetChanged()
        onSelectionChanged()
    }

    private fun onSelectionChanged() {
        countView.text = getString(R.string.count_format, shown.size, selected.size)
        refreshHero()
        renderRuntime()
    }

    private fun saveSelection() {
        prefs.edit().putStringSet(Prefs.KEY_TARGETS, HashSet(selected)).apply()
    }

    private fun toggle(pkg: String) {
        if (!selected.add(pkg)) selected.remove(pkg)
        saveSelection()
        appAdapter.notifyDataSetChanged()
        onSelectionChanged()
    }

    private fun onSelectAll() {
        if (shown.isEmpty()) return
        if (shown.size <= 20) {
            setShownSelected(true)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.confirm_select_all_title)
            .setMessage(getString(R.string.confirm_select_all_message, shown.size))
            .setPositiveButton(R.string.select) { _, _ -> setShownSelected(true) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun onDeselectAll() {
        if (shown.isEmpty()) return
        setShownSelected(false)
    }

    /** Applies only to the rows that are shown now (current filter, chip and search). */
    private fun setShownSelected(on: Boolean) {
        val names = shown.map { it.pkg }
        if (on) selected.addAll(names) else selected.removeAll(names.toSet())
        saveSelection()
        applyFilter()
    }

    private inner class AppAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val root = convertView ?: buildRow()
            val holder = root.tag as RowHolder
            val item = shown[position]
            val on = item.pkg in selected

            holder.icon.setImageDrawable(item.icon)
            holder.title.text = item.label

            val tags = ArrayList<String>()
            tags.add(item.pkg)
            if (item.system) tags.add(getString(R.string.tag_system))
            if (hasOverride(item.pkg)) tags.add(getString(R.string.tag_custom))
            holder.sub.text = tags.joinToString(" · ")

            holder.card.background = if (on) box(pal.accentSoft, pal.accent, 16) else box(pal.surface, pal.stroke, 16)
            holder.mark.background = if (on) circle(pal.accent, null) else circle(Color.TRANSPARENT, pal.strokeStrong)
            holder.tick.visibility = if (on) View.VISIBLE else View.INVISIBLE
            return root
        }

        private fun buildRow(): View {
            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(14), dp(10))
            }
            val icon = ImageView(this@MainActivity)
            card.addView(icon, params(dp(40), dp(40)))

            val texts = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            val title = label("", 15f, pal.text, true).apply {
                setSingleLine()
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val sub = label("", 11f, pal.textDim).apply {
                setSingleLine()
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            }
            texts.addView(title)
            texts.addView(sub)
            card.addView(texts, params(0, WRAP, 1f, left = 12, right = 12))

            val mark = FrameLayout(this@MainActivity)
            val tick = glyph(Glyph.Kind.CHECK, 14, pal.onAccent)
            mark.addView(tick, FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
            card.addView(mark, params(dp(22), dp(22)))

            // ListView ignores margins on its rows, so the gap comes from this wrapper.
            val root = FrameLayout(this@MainActivity).apply { setPadding(0, 0, 0, dp(8)) }
            root.addView(card, FrameLayout.LayoutParams(MATCH, WRAP))
            root.tag = RowHolder(card, icon, title, sub, mark, tick)
            return root
        }
    }

    // ---------------------------------------------------------------- per-app notch options

    private fun hasOverride(pkg: String): Boolean =
        prefs.getInt(Prefs.OV_CUTOUT_PREFIX + pkg, Prefs.OV_FOLLOW) != Prefs.OV_FOLLOW ||
            prefs.getInt(Prefs.OV_PADDING_PREFIX + pkg, Prefs.OV_FOLLOW) != Prefs.OV_FOLLOW

    private fun overrideSpinner(key: String): Spinner {
        val labelsList = arrayOf(
            getString(R.string.ov_follow),
            getString(R.string.ov_on),
            getString(R.string.ov_off),
        )
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, labelsList)
        spinner.setSelection(prefs.getInt(key, Prefs.OV_FOLLOW).coerceIn(0, 2))
        return spinner
    }

    private fun showOverrideDialog(item: AppItem) {
        val cutoutKey = Prefs.OV_CUTOUT_PREFIX + item.pkg
        val paddingKey = Prefs.OV_PADDING_PREFIX + item.pkg

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        content.addView(TextView(this).apply { text = getString(R.string.ov_cutout_label) })
        val cutoutSpinner = overrideSpinner(cutoutKey)
        content.addView(cutoutSpinner)
        content.addView(
            TextView(this).apply {
                text = getString(R.string.ov_padding_label)
                setPadding(0, dp(12), 0, 0)
            },
        )
        val paddingSpinner = overrideSpinner(paddingKey)
        content.addView(paddingSpinner)
        content.addView(
            TextView(this).apply {
                textSize = 12f
                alpha = 0.7f
                text = getString(R.string.ov_note)
                setPadding(0, dp(12), 0, 0)
            },
        )

        AlertDialog.Builder(this)
            .setTitle(item.label)
            .setView(content)
            .setPositiveButton(R.string.save) { _, _ ->
                val editor = prefs.edit()
                writeOverride(editor, cutoutKey, cutoutSpinner.selectedItemPosition)
                writeOverride(editor, paddingKey, paddingSpinner.selectedItemPosition)
                editor.apply()
                appAdapter.notifyDataSetChanged()
            }
            .setNeutralButton(R.string.reset) { _, _ ->
                prefs.edit().remove(cutoutKey).remove(paddingKey).apply()
                appAdapter.notifyDataSetChanged()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun writeOverride(editor: SharedPreferences.Editor, key: String, mode: Int) {
        if (mode == Prefs.OV_FOLLOW) editor.remove(key) else editor.putInt(key, mode)
    }

    // ---------------------------------------------------------------- settings dialogs

    private fun settingSwitch(labelRes: Int, key: String, default: Boolean): Switch {
        val toggle = Switch(this)
        toggle.text = getString(labelRes)
        toggle.isChecked = prefs.getBoolean(key, default)
        tint(toggle)
        toggle.setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(key, on).apply() }
        return toggle
    }

    private fun dialogContent(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(12), dp(20), 0)
    }

    private fun showNotchDialog() {
        val content = dialogContent()
        content.addView(settingSwitch(R.string.setting_force_cutout, Prefs.KEY_FORCE_CUTOUT, true))
        content.addView(settingSwitch(R.string.setting_keep_padding, Prefs.KEY_KEEP_CUTOUT_PADDING, true))
        AlertDialog.Builder(this)
            .setTitle(R.string.notch_title)
            .setView(content)
            .setPositiveButton(R.string.ok, null)
            .setOnDismissListener { refreshTiles(); renderRuntime() }
            .show()
    }

    private fun showAutoHideDialog() {
        val content = dialogContent()
        content.addView(settingSwitch(R.string.setting_watchdog, Prefs.KEY_SYSTEM_WATCHDOG, true))

        val current = prefs.getLong(Prefs.KEY_AUTOHIDE_MS, Prefs.DEFAULT_AUTOHIDE_MS)
            .coerceIn(Prefs.MIN_AUTOHIDE_MS, Prefs.MAX_AUTOHIDE_MS)
        val delayLabel = TextView(this)
        delayLabel.setPadding(0, dp(16), 0, 0)
        val seek = SeekBar(this)
        tint(seek)
        seek.max = ((Prefs.MAX_AUTOHIDE_MS - Prefs.MIN_AUTOHIDE_MS) / Prefs.AUTOHIDE_STEP_MS).toInt()
        seek.progress = ((current - Prefs.MIN_AUTOHIDE_MS) / Prefs.AUTOHIDE_STEP_MS).toInt()

        fun delayFor(progress: Int): Long = Prefs.MIN_AUTOHIDE_MS + progress * Prefs.AUTOHIDE_STEP_MS
        delayLabel.text = getString(R.string.setting_delay_label, delayFor(seek.progress) / 1000.0)

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                delayLabel.text = getString(R.string.setting_delay_label, delayFor(progress) / 1000.0)
                if (fromUser) prefs.edit().putLong(Prefs.KEY_AUTOHIDE_MS, delayFor(progress)).apply()
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit

            override fun onStopTrackingTouch(bar: SeekBar) {
                prefs.edit().putLong(Prefs.KEY_AUTOHIDE_MS, delayFor(bar.progress)).apply()
            }
        })
        content.addView(delayLabel)
        content.addView(seek)
        content.addView(
            TextView(this).apply {
                textSize = 12f
                alpha = 0.7f
                text = getString(R.string.setting_delay_note)
                setPadding(0, dp(8), 0, 0)
            },
        )

        AlertDialog.Builder(this)
            .setTitle(R.string.autohide_title)
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton(R.string.ok, null)
            .setOnDismissListener { refreshTiles(); renderRuntime() }
            .show()
    }

    // ---------------------------------------------------------------- backup (Storage Access Framework)

    private fun showBackupDialog() {
        val items = arrayOf(getString(R.string.menu_export), getString(R.string.menu_import))
        AlertDialog.Builder(this)
            .setTitle(R.string.backup_title)
            .setItems(items) { _, which ->
                if (which == 0) startExport() else confirmImport()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun startExport() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, "sbhider-backup.json")
        launchPicker(intent, REQ_EXPORT)
    }

    private fun confirmImport() {
        AlertDialog.Builder(this)
            .setTitle(R.string.import_confirm_title)
            .setMessage(R.string.import_confirm_message)
            .setPositiveButton(R.string.continue_action) { _, _ ->
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                launchPicker(intent, REQ_IMPORT)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun launchPicker(intent: Intent, requestCode: Int) {
        try {
            startActivityForResult(intent, requestCode)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.err_no_file_picker, Toast.LENGTH_LONG).show()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT -> doExport(uri)
            REQ_IMPORT -> doImport(uri)
            REQ_BANNER -> handleBanner(uri)
            REQ_LOGO -> handleLogo(uri)
        }
    }

    private fun doExport(uri: Uri) {
        try {
            val json = BackupManager.export(prefs)
            val stream = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no output stream")
            stream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            Toast.makeText(this, R.string.backup_exported, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            Toast.makeText(this, R.string.backup_export_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun doImport(uri: Uri) {
        try {
            val stream = contentResolver.openInputStream(uri) ?: throw IOException("no input stream")
            val text = stream.use { String(readLimited(it), Charsets.UTF_8) }
            val count = BackupManager.importFrom(prefs, text)
            selected.clear()
            selected.addAll(prefs.getStringSet(Prefs.KEY_TARGETS, emptySet()) ?: emptySet())
            applyFilter()
            refreshTiles()
            Toast.makeText(this, getString(R.string.backup_imported, count), Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            Toast.makeText(this, R.string.backup_import_failed, Toast.LENGTH_LONG).show()
        }
    }

    /** Reads at most MAX_BACKUP_BYTES so a wrong file cannot exhaust memory. */
    private fun readLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > MAX_BACKUP_BYTES) throw IOException("file too large")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
