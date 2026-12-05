package io.github.ibralyam.sbhider

import android.animation.ObjectAnimator
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import java.util.Locale

private val AMBER = 0xFFE3A53B.toInt()

/** Hero banner with the live timer, the two environment cards, the four tiles and device info. */
internal class HomePage(private val s: Session) : Page {

    private val ui = s.ui
    private val pal = s.pal
    private val activity = s.activity
    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    private val scroll = ScrollView(activity)
    private val content = LinearLayout(activity)
    override val view: View get() = scroll

    private lateinit var frame: DeviceFrameView
    private lateinit var badgeDot: View
    private lateinit var badgeText: TextView
    private lateinit var timerText: TextView
    private lateinit var timerCaption: TextView
    private lateinit var chipApps: TextView
    private lateinit var chipDelay: TextView
    private lateinit var chipBackend: TextView

    private lateinit var fwTag: TextView
    private lateinit var fwTitle: TextView
    private lateinit var fwSub: TextView
    private lateinit var scopeTag: TextView
    private lateinit var scopeTitle: TextView
    private lateinit var scopeSub: TextView
    private lateinit var syncGlyph: ImageView

    private lateinit var tileAutoSub: TextView
    private lateinit var tileNotchSub: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var started = false
    private var visible = false
    private var pulse: ObjectAnimator? = null

    private val tick = object : Runnable {
        override fun run() {
            updateTimerText()
            if (isRunning()) handler.postDelayed(this, 1000L - SystemClock.elapsedRealtime() % 1000L)
        }
    }

    init {
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipToPadding = false
        content.orientation = LinearLayout.VERTICAL
        scroll.addView(content, ViewGroup.LayoutParams(match, wrap))

        content.addView(buildHero(), ui.params(match, wrap, top = 4, bottom = 12))
        content.addView(buildEnvCards(), ui.params(match, wrap, bottom = 12))
        content.addView(buildTiles())
        content.addView(buildInfoCard(), ui.params(match, wrap, bottom = 12))
        refreshHero()
        refreshEnv()
        refreshTiles()
        applyInsets(0, 0, 0, 0)
    }

    override fun applyInsets(left: Int, top: Int, right: Int, bottom: Int) {
        scroll.setPadding(ui.dp(16) + left, top, ui.dp(16) + right, bottom)
    }

    // ------------------------------------------------------------ lifecycle and timer

    override fun onStart() {
        started = true
        syncTimer()
    }

    override fun onStop() {
        started = false
        syncTimer()
    }

    override fun onDestroy() {
        started = false
        handler.removeCallbacksAndMessages(null)
        stopPulse()
    }

    override fun onVisible(visible: Boolean) {
        this.visible = visible
        syncTimer()
    }

    override fun onSelectionChanged() {
        refreshHero()
        refreshEnv()
        refreshTiles()
    }

    /** The timer only runs while the module is active, the screen is on and this tab is shown. */
    private fun isRunning(): Boolean = started && visible && s.live != null

    private fun syncTimer() {
        handler.removeCallbacks(tick)
        if (isRunning()) {
            updateTimerText()
            handler.postDelayed(tick, 1000L - SystemClock.elapsedRealtime() % 1000L)
            startPulse()
        } else {
            stopPulse()
            updateTimerText()
        }
    }

    /** Counts from boot, because the hooks load at boot. */
    private fun updateTimerText() {
        if (s.live == null) {
            timerText.text = activity.getString(R.string.timer_idle)
            return
        }
        val total = SystemClock.elapsedRealtime() / 1000L
        timerText.text = String.format(
            Locale.US, "%02dh %02dm %02ds", total / 3600L, (total % 3600L) / 60L, total % 60L,
        )
    }

    private fun startPulse() {
        if (pulse?.isRunning == true) return
        pulse = ObjectAnimator.ofFloat(badgeDot, View.ALPHA, 1f, 0.25f).apply {
            duration = 900
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        if (::badgeDot.isInitialized) badgeDot.alpha = 1f
    }

    // ------------------------------------------------------------ hero

    private fun buildHero(): View {
        val heroH = ui.dp(188)
        val hero = FrameLayout(activity).apply {
            foreground = ui.box(Color.TRANSPARENT, pal.strokeStrong, 24)
        }
        ui.roundClip(hero, 24)

        val image = ImageView(activity)
        val custom = ImageStore.load(s.uiPrefs.bannerFile)
        if (custom != null) {
            image.scaleType = ImageView.ScaleType.CENTER_CROP
            image.setImageBitmap(custom)
        } else {
            image.scaleType = ImageView.ScaleType.FIT_XY
            image.setImageDrawable(
                HeroDrawable(pal.accent, activity.resources.displayMetrics.density, s.uiPrefs.bannerStyle),
            )
        }
        hero.addView(image, FrameLayout.LayoutParams(match, heroH))

        // Dark on the text side, clear on the device side. Same for every banner.
        val scrim = View(activity).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xE6000000.toInt(), 0x99000000.toInt(), Color.TRANSPARENT),
            )
        }
        hero.addView(scrim, FrameLayout.LayoutParams(match, heroH))

        // The device frame has fixed size and gravity, so a banner change never moves it.
        frame = DeviceFrameView(activity, s.profile, pal.accent)
        hero.addView(
            frame,
            FrameLayout.LayoutParams(ui.dp(92), ui.dp(156), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                rightMargin = ui.dp(22)
            },
        )

        val left = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val badge = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(10), ui.dp(5), ui.dp(12), ui.dp(5))
            background = ui.box(0xB3000000.toInt(), pal.strokeStrong, 14)
        }
        badgeDot = View(activity)
        badge.addView(badgeDot, ui.params(ui.dp(8), ui.dp(8), right = 8))
        badgeText = ui.label("", 12f, pal.text, true).apply { letterSpacing = 0.1f }
        badge.addView(badgeText)
        left.addView(badge, ui.params(wrap, wrap))

        timerText = ui.label("", 24f, pal.text, true).apply { fontFeatureSettings = "tnum" }
        left.addView(timerText, ui.params(wrap, wrap, top = 14))
        timerCaption = ui.label("", 11f, pal.textDim)
        left.addView(timerCaption, ui.params(wrap, wrap, top = 2))
        val device = ui.label(deviceName(), 12f, pal.text).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        left.addView(device, ui.params(wrap, wrap, top = 10))
        hero.addView(
            left,
            FrameLayout.LayoutParams(wrap, wrap, Gravity.START or Gravity.CENTER_VERTICAL).apply {
                leftMargin = ui.dp(18)
                bottomMargin = ui.dp(22)
                rightMargin = ui.dp(124)
            },
        )

        val chips = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        chipApps = heroChip()
        chipDelay = heroChip()
        chipBackend = heroChip()
        chips.addView(chipApps, ui.params(wrap, wrap, right = 6))
        chips.addView(chipDelay, ui.params(wrap, wrap, right = 6))
        chips.addView(chipBackend)
        hero.addView(
            chips,
            FrameLayout.LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.START).apply {
                leftMargin = ui.dp(18)
                bottomMargin = ui.dp(14)
            },
        )

        // The whole banner is a shortcut to Appearance, and it morphs into that sheet.
        hero.isClickable = true
        hero.contentDescription = activity.getString(R.string.style_title)
        hero.setOnClickListener {
            ui.haptic(it)
            activity.openStyle(it, 24, null)
        }
        chipApps.setOnClickListener { ui.haptic(it); activity.openApps() }
        chipDelay.setOnClickListener { ui.haptic(it); showAutoHideDialog(it) }
        chipBackend.setOnClickListener { ui.haptic(it); activity.openStyle(it, 10, StylePage.SEC_BEHAVIOR) }

        val box = FrameLayout(activity)
        box.addView(hero, FrameLayout.LayoutParams(match, heroH))
        return box.also { it.layoutParams = ViewGroup.LayoutParams(match, heroH) }
    }

    private fun deviceName(): String {
        val p = s.profile
        return if (p.maker.isBlank() || p.name.startsWith(p.maker, ignoreCase = true)) p.name else "${p.maker} ${p.name}"
    }

    private fun heroChip(): TextView = ui.label("", 11f, pal.text, true).apply {
        setPadding(ui.dp(9), ui.dp(4), ui.dp(9), ui.dp(4))
        background = ui.box(0xB3000000.toInt(), pal.stroke, 10)
    }

    private fun refreshHero() {
        val active = s.live != null
        frame.active = active
        badgeDot.background = ui.circle(if (active) pal.accent else pal.textDim, null)
        badgeText.text = activity.getString(if (active) R.string.hero_active else R.string.hero_inactive)
        badgeText.setTextColor(if (active) pal.text else pal.textDim)
        timerText.setTextColor(if (active) pal.text else pal.textDim)
        timerCaption.text = activity.getString(if (active) R.string.timer_caption_active else R.string.timer_caption_idle)
        chipApps.text = activity.getString(R.string.hero_apps, s.selected.size)
        chipDelay.text = activity.getString(R.string.hero_delay, s.config().autohideMs / 1000.0)
        chipBackend.text = Environment.modeLabel(activity, s.controller.mode)
        updateTimerText()
    }

    // ------------------------------------------------------------ environment cards

    private fun buildEnvCards(): View {
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }

        val fw = envCard(R.string.env_framework) { showEnvDialog(it) }
        fwTag = fw.tag
        fwTitle = fw.title
        fwSub = fw.sub
        row.addView(fw.view, ui.params(0, match, 1f, right = 6))

        val scope = envCard(R.string.env_scope) { showEnvDialog(it) }
        scopeTag = scope.tag
        scopeTitle = scope.title
        scopeSub = scope.sub
        syncGlyph = ui.glyph(Glyph.Kind.SYNC, 18, pal.accent).apply {
            contentDescription = activity.getString(R.string.runtime_sync)
            setPadding(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(2))
            setOnClickListener {
                ui.haptic(it)
                s.syncRuntime { syncGlyph.alpha = if (s.syncing) 0.4f else 1f }
            }
        }
        scope.header.addView(syncGlyph, ui.params(ui.dp(22), ui.dp(22), left = 6))
        row.addView(scope.view, ui.params(0, match, 1f, left = 6))
        return row
    }

    private class EnvCard(
        val view: LinearLayout,
        val header: LinearLayout,
        val tag: TextView,
        val title: TextView,
        val sub: TextView,
    )

    private fun envCard(labelRes: Int, onClick: (View) -> Unit): EnvCard {
        val card = ui.card().apply {
            minimumHeight = ui.dp(104)
            setOnClickListener {
                ui.haptic(it)
                onClick(it)
            }
        }
        val header = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ui.sectionLabel(activity.getString(labelRes)), ui.params(0, wrap, 1f))
        val tag = ui.tag()
        header.addView(tag)
        card.addView(header)
        val title = ui.label("", 16f, pal.text, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        card.addView(title, ui.params(match, wrap, top = 10))
        val sub = ui.label("", 11.5f, pal.textDim).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        card.addView(sub, ui.params(match, wrap, top = 2))
        return EnvCard(card, header, tag, title, sub)
    }

    private fun refreshEnv() {
        val e = Environment.build(s)
        fwTag.text = e.fwTag
        fwTitle.text = e.fwTitle
        fwTitle.setTextColor(if (e.connected) pal.text else pal.textDim)
        fwSub.text = e.fwSub
        scopeTag.text = e.scopeTag
        scopeTitle.text = e.scopeTitle
        // Red only when the module is off. A partial or unsynced scope is amber or neutral.
        scopeTitle.setTextColor(
            when {
                e.scopeSevere -> pal.accent
                e.scopeWarn -> AMBER
                else -> pal.text
            },
        )
        scopeSub.text = e.scopeSub
        syncGlyph.alpha = if (s.syncing) 0.4f else 1f
    }

    /** The long explanation lives here, so the cards on the page can stay short. */
    private fun showEnvDialog(source: View?) {
        val e = Environment.build(s)
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        for (line in e.details) {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(ui.tag(line.tag), ui.params(ui.dp(52), wrap, top = 2))
            row.addView(
                ui.label(line.text, 13.5f, if (line.warn) AMBER else pal.text),
                ui.params(0, wrap, 1f, left = 10),
            )
            body.addView(row, ui.params(match, wrap, bottom = 10))
        }
        body.addView(ui.label(e.meta, 11.5f, pal.textDim), ui.params(wrap, wrap, top = 2))
        body.addView(ui.label(activity.getString(R.string.runtime_explain), 12f, pal.textDim), ui.params(match, wrap, top = 10))
        body.addView(ui.label(activity.getString(R.string.env_timer_note), 12f, pal.textDim), ui.params(match, wrap, top = 8))

        s.dialog()
            .title(R.string.env_dialog_title)
            .view(body)
            .positive(R.string.runtime_sync) { s.syncRuntime { refreshEnv() } }
            .neutral(R.string.env_manual) { showManualDialog() }
            .negative(R.string.close)
            .from(source, 20)
            .show()
    }

    private fun showManualDialog() {
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        body.addView(ui.label(activity.getString(R.string.runtime_edit_framework), 12f, pal.textDim))
        val framework = EditText(activity).apply {
            setSingleLine()
            setText(s.uiPrefs.manualFramework)
            setTextColor(pal.text)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        body.addView(framework)
        body.addView(ui.label(activity.getString(R.string.runtime_edit_scope), 12f, pal.textDim), ui.params(wrap, wrap, top = 12))
        val scope = EditText(activity).apply {
            setText(s.uiPrefs.manualScope)
            setTextColor(pal.text)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
        }
        body.addView(scope)

        s.dialog()
            .title(R.string.runtime_edit_title)
            .view(body)
            .positive(R.string.save) {
                s.uiPrefs.manualFramework = framework.text.toString()
                s.uiPrefs.manualScope = scope.text.toString()
                refreshEnv()
            }
            .negative(R.string.cancel)
            .show()
    }

    // ------------------------------------------------------------ tiles

    private fun buildTiles(): View {
        val row = LinearLayout(activity)
        val auto = tile(Glyph.Kind.TIMER, R.string.tile_autohide, true) { showAutoHideDialog(it) }
        tileAutoSub = auto.second
        val notch = tile(Glyph.Kind.NOTCH, R.string.tile_notch, false) { showNotchDialog(it) }
        tileNotchSub = notch.second
        val backup = tile(Glyph.Kind.BACKUP, R.string.tile_backup, false) { showBackupDialog(it) }
        backup.second.text = activity.getString(R.string.tile_backup_sub)
        row.addView(auto.first, ui.params(0, match, 1f, right = 4, bottom = 12))
        row.addView(notch.first, ui.params(0, match, 1f, left = 4, right = 4, bottom = 12))
        row.addView(backup.first, ui.params(0, match, 1f, left = 4, bottom = 12))
        return row
    }

    /** Returns the tile and its subtitle view, which the caller fills in. */
    private fun tile(kind: Glyph.Kind, titleRes: Int, primary: Boolean, onClick: (View) -> Unit): Pair<View, TextView> {
        val tile = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.box(pal.surface, pal.stroke, 20)
            setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
            setOnClickListener {
                ui.haptic(it)
                onClick(it)
            }
        }
        val iconBox = FrameLayout(activity).apply {
            background = ui.box(if (primary) pal.accent else pal.surfaceHigh, if (primary) null else pal.stroke, 12)
        }
        iconBox.addView(
            ui.glyph(kind, 20, if (primary) pal.onAccent else pal.text),
            FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER),
        )
        tile.addView(iconBox, ui.params(ui.dp(40), ui.dp(40)))
        tile.addView(ui.label(activity.getString(titleRes), 14f, pal.text, true), ui.params(wrap, wrap, top = 12))
        val sub = ui.label("", 11f, pal.textDim).apply { maxLines = 2 }
        tile.addView(sub, ui.params(wrap, wrap, top = 2))
        return Pair(tile, sub)
    }

    private fun refreshTiles() {
        val config = s.config()
        val on = activity.getString(R.string.on)
        val off = activity.getString(R.string.off)
        tileAutoSub.text = activity.getString(
            R.string.tile_autohide_sub, config.autohideMs / 1000.0, if (config.systemWatchdog) on else off,
        )
        tileNotchSub.text = activity.getString(
            R.string.tile_notch_sub, if (config.forceCutout) on else off, if (config.keepCutoutPadding) on else off,
        )
    }

    private fun settingSwitch(labelRes: Int, key: String, default: Boolean): Switch {
        val toggle = Switch(activity)
        toggle.text = activity.getString(labelRes)
        toggle.setTextColor(pal.text)
        toggle.isChecked = s.prefs.getBoolean(key, default)
        ui.tint(toggle)
        toggle.setOnCheckedChangeListener { v, on ->
            ui.haptic(v, strong = true)
            s.prefs.edit().putBoolean(key, on).apply()
        }
        return toggle
    }

    private fun showNotchDialog(source: View?) {
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        body.addView(settingSwitch(R.string.setting_force_cutout, Prefs.KEY_FORCE_CUTOUT, true), ui.params(match, wrap, bottom = 8))
        body.addView(settingSwitch(R.string.setting_keep_padding, Prefs.KEY_KEEP_CUTOUT_PADDING, true))
        s.dialog().title(R.string.notch_title).view(body).positive(R.string.ok).from(source, 20)
            .onDismiss { refreshTiles(); refreshEnv(); refreshHero() }.show()
    }

    private fun showAutoHideDialog(source: View?) {
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        body.addView(settingSwitch(R.string.setting_watchdog, Prefs.KEY_SYSTEM_WATCHDOG, true))

        val current = s.prefs.getLong(Prefs.KEY_AUTOHIDE_MS, Prefs.DEFAULT_AUTOHIDE_MS)
            .coerceIn(Prefs.MIN_AUTOHIDE_MS, Prefs.MAX_AUTOHIDE_MS)
        val delayLabel = ui.label("", 14f, pal.text)
        val seek = SeekBar(activity)
        ui.tint(seek)
        seek.max = ((Prefs.MAX_AUTOHIDE_MS - Prefs.MIN_AUTOHIDE_MS) / Prefs.AUTOHIDE_STEP_MS).toInt()
        seek.progress = ((current - Prefs.MIN_AUTOHIDE_MS) / Prefs.AUTOHIDE_STEP_MS).toInt()

        fun delayFor(progress: Int): Long = Prefs.MIN_AUTOHIDE_MS + progress * Prefs.AUTOHIDE_STEP_MS
        delayLabel.text = activity.getString(R.string.setting_delay_label, delayFor(seek.progress) / 1000.0)

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                delayLabel.text = activity.getString(R.string.setting_delay_label, delayFor(progress) / 1000.0)
                if (fromUser) s.prefs.edit().putLong(Prefs.KEY_AUTOHIDE_MS, delayFor(progress)).apply()
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit

            override fun onStopTrackingTouch(bar: SeekBar) {
                s.prefs.edit().putLong(Prefs.KEY_AUTOHIDE_MS, delayFor(bar.progress)).apply()
            }
        })
        body.addView(delayLabel, ui.params(wrap, wrap, top = 16))
        body.addView(seek)
        body.addView(ui.label(activity.getString(R.string.setting_delay_note), 12f, pal.textDim), ui.params(wrap, wrap, top = 8))

        s.dialog().title(R.string.autohide_title).view(body).positive(R.string.ok).from(source, 20)
            .onDismiss { refreshTiles(); refreshEnv(); refreshHero() }.show()
    }

    private fun showBackupDialog(source: View?) {
        s.dialog()
            .title(R.string.backup_title)
            .items(listOf(activity.getString(R.string.menu_export), activity.getString(R.string.menu_import))) {
                if (it == 0) activity.startExport() else activity.confirmImport()
            }
            .negative(R.string.cancel)
            .from(source, 20)
            .show()
    }

    // ------------------------------------------------------------ device info

    @Suppress("DEPRECATION")
    private fun moduleVersion(): String = try {
        "v" + activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
    } catch (_: Throwable) {
        "?"
    }

    private fun buildInfoCard(): View {
        val entry = when (s.live?.entry) {
            "legacy" -> activity.getString(R.string.info_entry_legacy)
            "modern" -> activity.getString(R.string.info_entry_modern)
            else -> activity.getString(R.string.info_entry_unknown)
        }
        val settings = activity.getString(if (s.prefsReadable) R.string.info_settings_ok else R.string.info_settings_blocked)
        val cutout = when (s.profile.cutout) {
            CutoutShape.NONE -> activity.getString(R.string.cutout_none)
            CutoutShape.NOTCH -> activity.getString(R.string.cutout_notch)
            else -> activity.getString(R.string.cutout_punch)
        }
        val cells = listOf(
            R.string.info_module to moduleVersion(),
            R.string.info_android to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            R.string.info_device to deviceName(),
            R.string.info_rom to (Build.DISPLAY ?: "?"),
            R.string.info_entry to entry,
            R.string.info_settings to settings,
            R.string.info_backend to Environment.modeLabel(activity, s.controller.mode),
            R.string.info_display to String.format(Locale.US, "%.1f:1 · %s", s.profile.aspect, cutout),
        )

        val grid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        for (pair in cells.chunked(2)) {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for ((index, cell) in pair.withIndex()) {
                val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                box.addView(ui.label(activity.getString(cell.first).uppercase(), 10f, pal.textDim, true).apply { letterSpacing = 0.1f })
                box.addView(ui.label(cell.second, 13f, pal.text), ui.params(wrap, wrap, top = 2))
                row.addView(box, ui.params(0, wrap, 1f, left = if (index == 0) 0 else 8))
            }
            grid.addView(row, ui.params(match, wrap, top = 14))
        }
        return ui.collapsibleCard(Glyph.Kind.INFO, activity.getString(R.string.info_title), grid, "info", false)
    }
}
