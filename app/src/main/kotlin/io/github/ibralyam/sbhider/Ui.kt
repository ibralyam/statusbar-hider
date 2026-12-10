package io.github.ibralyam.sbhider

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Small view factory shared by every page, so styling lives in one place. */
internal class Ui(val context: Context, val pal: Palette, val prefs: UiPrefs) {

    private val density = context.resources.displayMetrics.density

    fun dp(value: Int): Int = (value * density).toInt()

    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    fun box(fill: Int, stroke: Int?, radiusDp: Int, strokeDp: Int = 1): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke != null) setStroke(dp(strokeDp).coerceAtLeast(1), stroke)
        }

    fun circle(fill: Int, stroke: Int?, strokeDp: Int = 1): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            if (stroke != null) setStroke(dp(strokeDp).coerceAtLeast(1), stroke)
        }

    fun label(value: CharSequence, sp: Float, color: Int = pal.text, bold: Boolean = false): TextView =
        TextView(context).apply {
            text = value
            textSize = sp
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

    /** Marks a text as technical (versions, packages, logs). It follows the monospace setting. */
    fun tech(view: TextView): TextView {
        if (prefs.mono) view.typeface = Typeface.MONOSPACE
        return view
    }

    fun sectionLabel(value: String): TextView =
        label(value.uppercase(), 11f, pal.textDim, true).apply { letterSpacing = 0.12f }

    fun params(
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

    fun glyph(kind: Glyph.Kind, sizeDp: Int, color: Int = pal.text): ImageView =
        ImageView(context).apply {
            setImageDrawable(Glyph(kind, color))
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }

    fun card(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = box(pal.surface, pal.stroke, 20)
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    fun outlineButton(text: String, onClick: () -> Unit): TextView =
        label(text, 13f, pal.text).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = box(Color.TRANSPARENT, pal.strokeStrong, 14)
            setOnClickListener {
                haptic(it)
                onClick()
            }
        }

    /** A rounded pill. Filled with the accent when [active]. */
    fun chip(text: String, active: Boolean, onClick: () -> Unit): TextView =
        label(text, 13f, if (active) pal.onAccent else pal.text).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = if (active) box(pal.accent, null, 18) else box(Color.TRANSPARENT, pal.strokeStrong, 18)
            setOnClickListener {
                haptic(it)
                onClick()
            }
        }

    /** Small outlined label such as AUTO, ROOT or MANUAL. */
    fun tag(text: String = ""): TextView = label(text, 9f, pal.textDim, true).apply {
        letterSpacing = 0.1f
        gravity = Gravity.CENTER
        setPadding(dp(6), dp(2), dp(6), dp(2))
        background = box(Color.TRANSPARENT, pal.stroke, 6)
    }

    fun roundClip(view: View, radiusDp: Int) {
        val radius = dp(radiusDp).toFloat()
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, radius)
            }
        }
        view.clipToOutline = true
    }

    fun tint(toggle: Switch) {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        toggle.thumbTintList = ColorStateList(states, intArrayOf(pal.accent, 0xFFB0B0B0.toInt()))
        toggle.trackTintList = ColorStateList(states, intArrayOf(withAlpha(pal.accent, 0x80), 0xFF3A3A3C.toInt()))
    }

    fun tint(bar: SeekBar) {
        bar.progressTintList = ColorStateList.valueOf(pal.accent)
        bar.thumbTintList = ColorStateList.valueOf(pal.accent)
    }

    /** Light tick on taps. Strong is for state changes such as selecting a tab. */
    fun haptic(view: View, strong: Boolean = false) {
        if (!prefs.haptics) return
        view.performHapticFeedback(
            if (strong) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.KEYBOARD_TAP,
        )
    }

    fun toast(res: Int) = Toast.makeText(context, res, Toast.LENGTH_SHORT).show()

    fun toast(text: CharSequence) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    /**
     * Card with a header row that expands and collapses [body] with an animation and a rotating
     * chevron. The open state is remembered under [key].
     */
    fun collapsibleCard(kind: Glyph.Kind, title: String, body: View, key: String, defaultOpen: Boolean): LinearLayout {
        val card = card()
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(glyph(kind, 20, pal.text), params(dp(20), dp(20), right = 12))
        head.addView(label(title, 15f, pal.text, true), params(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val chevron = glyph(Glyph.Kind.CHEVRON_DOWN, 20, pal.textDim)
        head.addView(chevron)
        card.addView(head)

        val open = prefs.flag(key, defaultOpen)
        card.addView(body)
        Motion.setExpanded(body, open, animate = false)
        chevron.rotation = if (open) 180f else 0f

        head.setOnClickListener {
            val next = !prefs.flag(key, defaultOpen)
            prefs.setFlag(key, next)
            haptic(it)
            Motion.setExpanded(body, next, animate = true)
            Motion.rotate(chevron, if (next) 180f else 0f)
        }
        return card
    }
}
