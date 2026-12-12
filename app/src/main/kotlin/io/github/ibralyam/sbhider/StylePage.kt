package io.github.ibralyam.sbhider

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Icon
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/**
 * Appearance sheet: colors, banner, logo, launcher icon and behavior. It opens from the hero
 * banner or a pill and morphs out of it. Changing the accent or surface recreates the activity,
 * so the sheet asks to be reopened afterwards.
 */
internal class StylePage(private val s: Session) {

    private val ui = s.ui
    private val pal = s.pal
    private val activity = s.activity
    private val prefs = s.uiPrefs
    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    private val iconRows = LinkedHashMap<LauncherIcon, Pair<LinearLayout, FrameLayout>>()

    /** Opens the sheet. [open] names a section to expand first, or null to keep the saved state. */
    fun show(source: View?, radiusDp: Int, open: String? = null) {
        iconRows.clear()
        if (open != null) prefs.setFlag(open, true)
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        content.addView(ui.collapsibleCard(Glyph.Kind.STYLE, activity.getString(R.string.style_colors), colorsBody(), SEC_COLORS, true), ui.params(match, wrap, bottom = 10))
        content.addView(ui.collapsibleCard(Glyph.Kind.HOME, activity.getString(R.string.style_banner_logo), bannerBody(), SEC_BANNER, false), ui.params(match, wrap, bottom = 10))
        content.addView(ui.collapsibleCard(Glyph.Kind.APPS, activity.getString(R.string.style_launcher), launcherBody(), SEC_LAUNCHER, false), ui.params(match, wrap, bottom = 10))
        content.addView(ui.collapsibleCard(Glyph.Kind.NOTCH, activity.getString(R.string.style_interface), interfaceBody(), SEC_INTERFACE, false), ui.params(match, wrap, bottom = 10))
        content.addView(ui.collapsibleCard(Glyph.Kind.TIMER, activity.getString(R.string.style_behavior), behaviorBody(), SEC_BEHAVIOR, false), ui.params(match, wrap, bottom = 4))
        s.dialog().title(R.string.style_title).view(content).tall().negative(R.string.close)
            .from(source, radiusDp).show()
    }

    private fun recreateKeepingSheet() {
        prefs.setFlag(FLAG_REOPEN, true)
        activity.recreate()
    }

    companion object {
        private const val REQ_SHIZUKU = 7101
        private const val REQ_NOTIF = 7102
        const val FLAG_REOPEN = "reopen_style"
        const val SEC_COLORS = "st_colors"
        const val SEC_BANNER = "st_banner"
        const val SEC_LAUNCHER = "st_launcher"
        const val SEC_BEHAVIOR = "st_behavior"
        const val SEC_INTERFACE = "st_interface"
    }

    // ------------------------------------------------------------ colors

    private fun colorsBody(): View {
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        body.addView(ui.sectionLabel(activity.getString(R.string.style_accent)), ui.params(wrap, wrap, top = 14, bottom = 8))
        val swatches = LinearLayout(activity)
        for (accent in Accents.all) {
            val chosen = accent.id == prefs.accentId
            val swatch = View(activity).apply {
                contentDescription = activity.getString(accent.labelRes)
                background = ui.circle(accent.color, if (chosen) pal.text else pal.stroke, if (chosen) 2 else 1)
                setOnClickListener {
                    if (accent.id != prefs.accentId) {
                        ui.haptic(it, strong = true)
                        prefs.accentId = accent.id
                        recreateKeepingSheet()
                    }
                }
            }
            swatches.addView(swatch, ui.params(ui.dp(34), ui.dp(34), right = 10))
        }
        body.addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(swatches)
        })

        body.addView(ui.sectionLabel(activity.getString(R.string.style_base)), ui.params(wrap, wrap, top = 16, bottom = 8))
        val bases = LinearLayout(activity)
        for ((res, graphite) in listOf(R.string.style_base_oled to false, R.string.style_base_graphite to true)) {
            val chip = ui.chip(activity.getString(res), prefs.graphite == graphite) {
                if (prefs.graphite != graphite) {
                    prefs.graphite = graphite
                    recreateKeepingSheet()
                }
            }
            bases.addView(chip, ui.params(wrap, wrap, right = 8))
        }
        body.addView(bases)
        return body
    }

    // ------------------------------------------------------------ banner and logo

    private fun bannerBody(): View {
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        body.addView(ui.sectionLabel(activity.getString(R.string.style_banner_style)), ui.params(wrap, wrap, top = 14, bottom = 8))
        val styles = LinearLayout(activity)
        for (style in BannerStyle.values()) {
            val chip = ui.chip(activity.getString(style.labelRes), prefs.bannerStyle == style) {
                if (prefs.bannerStyle != style) {
                    prefs.bannerStyle = style
                    recreateKeepingSheet()
                }
            }
            styles.addView(chip, ui.params(wrap, wrap, right = 8))
        }
        body.addView(styles)

        body.addView(ui.sectionLabel(activity.getString(R.string.style_banner)), ui.params(wrap, wrap, top = 16, bottom = 8))
        val bannerRow = LinearLayout(activity)
        bannerRow.addView(ui.outlineButton(activity.getString(R.string.style_choose)) { pickImage(MainActivity.REQ_BANNER) }, ui.params(wrap, wrap, right = 8))
        bannerRow.addView(ui.outlineButton(activity.getString(R.string.style_reset)) { resetImage(prefs.bannerFile) })
        body.addView(bannerRow)

        return body
    }

    private fun pickImage(request: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
        activity.launchPicker(intent, request)
    }

    private fun resetImage(file: java.io.File) {
        file.delete()
        recreateKeepingSheet()
    }

    fun handleBanner(uri: Uri) {
        s.background({
            val bitmap = ImageStore.decode(activity.contentResolver, uri, 1280)
            bitmap != null && ImageStore.save(bitmap, prefs.bannerFile, Bitmap.CompressFormat.JPEG)
        }) { afterImage(it.getOrDefault(false)) }
    }

    /** Logo menu in the top bar: opens the picker. The result arrives in [handleLogo]. */
    fun chooseLogo() = pickImage(MainActivity.REQ_LOGO)

    fun resetLogo() {
        prefs.logoFile.delete()
        activity.recreate()
    }

    fun handleLogo(uri: Uri) {
        s.background({
            val bitmap = ImageStore.decode(activity.contentResolver, uri, 768)
            val square = bitmap?.let { ImageStore.squareCrop(it, 384) }
            square != null && ImageStore.save(square, prefs.logoFile, Bitmap.CompressFormat.PNG)
        }) {
            if (it.getOrDefault(false)) {
                ui.toast(R.string.style_image_saved)
                activity.recreate()
            } else {
                ui.toast(R.string.style_image_failed)
            }
        }
    }

    private fun afterImage(ok: Boolean) {
        if (ok) {
            ui.toast(R.string.style_image_saved)
            recreateKeepingSheet()
        } else {
            ui.toast(R.string.style_image_failed)
        }
    }

    /**
     * Android cannot swap the launcher icon image at runtime, so a custom logo is offered as a
     * pinned home screen shortcut. That shortcut is a separate icon, not a replacement.
     */
    fun pinLogoShortcut() {
        val logo = ImageStore.load(prefs.logoFile)
        if (logo == null) {
            ui.toast(R.string.style_pin_need_logo)
            return
        }
        val manager = activity.getSystemService(ShortcutManager::class.java)
        if (manager == null || !manager.isRequestPinShortcutSupported) {
            ui.toast(R.string.style_pin_unsupported)
            return
        }
        val intent = Intent(Intent.ACTION_MAIN).setClass(activity, MainActivity::class.java)
        val info = ShortcutInfo.Builder(activity, "custom_logo")
            .setShortLabel(activity.getString(R.string.pin_shortcut_label))
            .setIcon(Icon.createWithAdaptiveBitmap(Bitmap.createScaledBitmap(logo, 432, 432, true)))
            .setIntent(intent)
            .build()
        if (manager.requestPinShortcut(info, null)) ui.toast(R.string.style_pin_requested)
    }

    // ------------------------------------------------------------ launcher icon

    private fun launcherBody(): View {
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        body.addView(iconRow(LauncherIcon.LIGHT, R.mipmap.ic_launcher_light, R.string.icon_light), ui.params(match, wrap, top = 14, bottom = 8))
        body.addView(iconRow(LauncherIcon.DARK, R.mipmap.ic_launcher_dark, R.string.icon_dark), ui.params(match, wrap, bottom = 8))
        body.addView(iconRow(LauncherIcon.NONE, R.mipmap.ic_launcher_none, R.string.icon_none), ui.params(match, wrap, bottom = 8))
        body.addView(ui.label(activity.getString(R.string.icon_limits), 11f, pal.textDim), ui.params(wrap, wrap, top = 4))
        refreshIconRows()
        return body
    }

    private fun iconRow(icon: LauncherIcon, drawableRes: Int, labelRes: Int): View {
        val row = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(10), ui.dp(8), ui.dp(12), ui.dp(8))
        }
        val preview = ImageView(activity).apply { setImageDrawable(activity.getDrawable(drawableRes)) }
        row.addView(preview, ui.params(ui.dp(44), ui.dp(44)))
        row.addView(ui.label(activity.getString(labelRes), 14f, pal.text), ui.params(0, wrap, 1f, left = 12))
        val mark = FrameLayout(activity)
        row.addView(mark, ui.params(ui.dp(20), ui.dp(20)))
        row.setOnClickListener {
            ui.haptic(it, strong = true)
            val ok = LauncherIcons.select(activity, icon)
            ui.toast(if (ok) R.string.icon_changed else R.string.icon_failed)
            refreshIconRows()
        }
        iconRows[icon] = Pair(row, mark)
        return row
    }

    private fun refreshIconRows() {
        val current = LauncherIcons.current(activity)
        for ((icon, views) in iconRows) {
            val active = icon == current
            views.first.background = ui.box(pal.surfaceHigh, if (active) pal.accent else pal.stroke, 14)
            views.second.background = if (active) ui.circle(pal.accent, null) else ui.circle(Color.TRANSPARENT, pal.strokeStrong)
        }
    }

    // ------------------------------------------------------------ interface

    private fun interfaceBody(): View {
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        body.addView(ui.sectionLabel(activity.getString(R.string.style_language)), ui.params(wrap, wrap, top = 14, bottom = 8))
        val langs = LinearLayout(activity)
        for (lang in Locales.all) {
            val label = if (lang.tag.isEmpty()) activity.getString(R.string.style_language_system) else lang.nativeName
            langs.addView(ui.chip(label, prefs.language == lang.tag) {
                if (prefs.language != lang.tag) {
                    prefs.language = lang.tag
                    recreateKeepingSheet()
                }
            }, ui.params(wrap, wrap, right = 8))
        }
        body.addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(langs)
        })

        body.addView(ui.sectionLabel(activity.getString(R.string.style_nav)), ui.params(wrap, wrap, top = 16, bottom = 8))
        val navs = LinearLayout(activity)
        for (style in NavStyle.values()) {
            navs.addView(ui.chip(activity.getString(style.labelRes), prefs.navStyle == style) {
                if (prefs.navStyle != style) {
                    prefs.navStyle = style
                    recreateKeepingSheet()
                }
            }, ui.params(wrap, wrap, right = 8))
        }
        body.addView(navs)

        fun toggle(label: Int, get: () -> Boolean, set: (Boolean) -> Unit, top: Int) {
            val sw = Switch(activity).apply {
                text = activity.getString(label)
                setTextColor(pal.text)
                isChecked = get()
                ui.tint(this)
                setOnCheckedChangeListener { v, on ->
                    if (on != get()) {
                        ui.haptic(v)
                        set(on)
                        recreateKeepingSheet()
                    }
                }
            }
            body.addView(sw, ui.params(match, wrap, top = top))
        }
        toggle(R.string.style_pull, { prefs.pullRefresh }, { prefs.pullRefresh = it }, 16)
        toggle(R.string.style_mono, { prefs.mono }, { prefs.mono = it }, 10)
        toggle(R.string.style_icons, { prefs.showIcons }, { prefs.showIcons = it }, 10)
        toggle(R.string.style_badges, { prefs.showBadges }, { prefs.showBadges = it }, 10)
        toggle(R.string.style_compact, { prefs.compact }, { prefs.compact = it }, 10)
        return body
    }

    // ------------------------------------------------------------ behavior

    private fun behaviorBody(): View {
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val haptics = Switch(activity).apply {
            text = activity.getString(R.string.style_haptics)
            setTextColor(pal.text)
            isChecked = prefs.haptics
            ui.tint(this)
            setOnCheckedChangeListener { v, on ->
                prefs.haptics = on
                if (on) ui.haptic(v, strong = true)
            }
        }
        body.addView(haptics, ui.params(match, wrap, top = 14))

        body.addView(ui.sectionLabel(activity.getString(R.string.style_backend)), ui.params(wrap, wrap, top = 16, bottom = 8))
        val chips = LinearLayout(activity)
        for (mode in Variant.modes) {
            val chip: TextView = ui.chip(Environment.modeLabel(activity, mode), prefs.execMode == mode) {
                if (prefs.execMode != mode) {
                    prefs.execMode = mode
                    if (mode == ExecMode.SHIZUKU) ShizukuExecutor.requestPermission(activity, REQ_SHIZUKU)
                    recreateKeepingSheet()
                }
            }
            chips.addView(chip, ui.params(wrap, wrap, right = 8))
        }
        body.addView(chips)
        body.addView(ui.label(activity.getString(R.string.style_backend_note), 11f, pal.textDim), ui.params(match, wrap, top = 8))
        if (Variant.isCommand) body.addView(commandBody(), ui.params(match, wrap))
        return body
    }

    private fun commandBody(): View {
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val engine = s.engine()
        box.addView(ui.sectionLabel(activity.getString(R.string.style_engine)), ui.params(wrap, wrap, top = 16, bottom = 8))
        box.addView(ui.label(Environment.engineChip(activity, s), 13f, pal.text))
        if (engine.tier == Tier.HOOK) {
            box.addView(ui.label(activity.getString(R.string.cmd_hook_note), 11f, pal.textDim), ui.params(match, wrap, top = 6))
            return box
        }
        val caps = engine.capabilities
        val state = CommandState(activity)
        val on = Switch(activity).apply {
            text = activity.getString(R.string.cmd_switch)
            setTextColor(pal.text)
            isChecked = state.enabled
            isEnabled = caps.hideStatusBar
            ui.tint(this)
            setOnCheckedChangeListener { v, checked ->
                ui.haptic(v, strong = true)
                if (checked) {
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
                    }
                    state.enabled = true
                    WatcherService.start(activity)
                } else {
                    Thread { WatcherService.stop(activity) }.start()
                }
            }
        }
        box.addView(on, ui.params(match, wrap, top = 10))
        val note = when {
            !caps.hideStatusBar -> R.string.cmd_unsupported
            !caps.verified -> R.string.cmd_unverified
            else -> R.string.cmd_note
        }
        box.addView(ui.label(activity.getString(note), 11f, pal.textDim), ui.params(match, wrap, top = 6))
        if (state.lastError.isNotEmpty()) {
            box.addView(ui.label(state.lastError, 11f, pal.textDim), ui.params(match, wrap, top = 4))
        }
        return box
    }
}
