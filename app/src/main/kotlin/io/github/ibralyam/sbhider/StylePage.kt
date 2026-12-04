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
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** Colors, banner, logo, launcher icon and behavior settings. */
internal class StylePage(private val s: Session) : Page {

    private val ui = s.ui
    private val pal = s.pal
    private val activity = s.activity
    private val prefs = s.uiPrefs
    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    private val scroll = ScrollView(activity)
    private val iconRows = LinkedHashMap<LauncherIcon, Pair<LinearLayout, FrameLayout>>()
    override val view: View get() = scroll

    init {
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipToPadding = false
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content, ViewGroup.LayoutParams(match, wrap))

        content.addView(ui.collapsibleCard(Glyph.Kind.STYLE, activity.getString(R.string.style_colors), colorsBody(), "st_colors", true), ui.params(match, wrap, top = 4, bottom = 12))
        content.addView(ui.collapsibleCard(Glyph.Kind.HOME, activity.getString(R.string.style_banner_logo), bannerBody(), "st_banner", false), ui.params(match, wrap, bottom = 12))
        content.addView(ui.collapsibleCard(Glyph.Kind.APPS, activity.getString(R.string.style_launcher), launcherBody(), "st_launcher", false), ui.params(match, wrap, bottom = 12))
        content.addView(ui.collapsibleCard(Glyph.Kind.TIMER, activity.getString(R.string.style_behavior), behaviorBody(), "st_behavior", false), ui.params(match, wrap, bottom = 12))
        applyInsets(0, 0, 0, 0)
    }

    override fun applyInsets(left: Int, top: Int, right: Int, bottom: Int) {
        scroll.setPadding(ui.dp(16) + left, top, ui.dp(16) + right, bottom)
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
                        activity.recreate()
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
                    activity.recreate()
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
                    activity.recreate()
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

        body.addView(ui.sectionLabel(activity.getString(R.string.style_logo)), ui.params(wrap, wrap, top = 16, bottom = 8))
        val logoRow = LinearLayout(activity)
        logoRow.addView(ui.outlineButton(activity.getString(R.string.style_choose)) { pickImage(MainActivity.REQ_LOGO) }, ui.params(wrap, wrap, right = 8))
        logoRow.addView(ui.outlineButton(activity.getString(R.string.style_reset)) { resetImage(prefs.logoFile) }, ui.params(wrap, wrap, right = 8))
        logoRow.addView(ui.outlineButton(activity.getString(R.string.style_pin)) { pinLogoShortcut() })
        body.addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(logoRow)
        })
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
        activity.recreate()
    }

    fun handleBanner(uri: Uri) {
        s.background({
            val bitmap = ImageStore.decode(activity.contentResolver, uri, 1280)
            bitmap != null && ImageStore.save(bitmap, prefs.bannerFile, Bitmap.CompressFormat.JPEG)
        }) { afterImage(it.getOrDefault(false)) }
    }

    fun handleLogo(uri: Uri) {
        s.background({
            val bitmap = ImageStore.decode(activity.contentResolver, uri, 768)
            val square = bitmap?.let { ImageStore.squareCrop(it, 384) }
            square != null && ImageStore.save(square, prefs.logoFile, Bitmap.CompressFormat.PNG)
        }) { afterImage(it.getOrDefault(false)) }
    }

    private fun afterImage(ok: Boolean) {
        if (ok) {
            ui.toast(R.string.style_image_saved)
            activity.recreate()
        } else {
            ui.toast(R.string.style_image_failed)
        }
    }

    /**
     * Android cannot swap the launcher icon image at runtime, so a custom logo is offered as a
     * pinned home screen shortcut. That shortcut is a separate icon, not a replacement.
     */
    private fun pinLogoShortcut() {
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
        for (mode in ExecMode.values()) {
            val label = Environment.modeLabel(activity, mode) +
                if (mode.implemented) "" else " · " + activity.getString(R.string.soon)
            val chip: TextView = ui.chip(label, prefs.execMode == mode) {
                if (mode.implemented && prefs.execMode != mode) {
                    prefs.execMode = mode
                    activity.recreate()
                } else if (!mode.implemented) {
                    ui.toast(R.string.style_backend_soon)
                }
            }
            if (!mode.implemented) chip.alpha = 0.45f
            chips.addView(chip, ui.params(wrap, wrap, right = 8))
        }
        body.addView(chips)
        body.addView(ui.label(activity.getString(R.string.style_backend_note), 11f, pal.textDim), ui.params(match, wrap, top = 8))
        return body
    }
}
