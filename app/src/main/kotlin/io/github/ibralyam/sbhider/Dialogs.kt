package io.github.ibralyam.sbhider

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.view.inputmethod.InputMethodManager
import android.widget.ScrollView
import android.widget.TextView

internal enum class DialogRole { POSITIVE, NEGATIVE, NEUTRAL }

internal class DialogButton(
    val label: CharSequence,
    val role: DialogRole,
    val keepOpen: Boolean,
    val action: (() -> Unit)?,
)

internal class DialogSpec {
    var title: CharSequence? = null
    var message: CharSequence? = null
    var content: View? = null
    var items: List<CharSequence>? = null
    var onItem: ((Int) -> Unit)? = null
    val buttons = ArrayList<DialogButton>()
    var onDismiss: (() -> Unit)? = null
}

/** A ScrollView that stops growing at [maxHeight], so tall dialog content scrolls. */
private class CappedScrollView(context: Context, private val maxHeight: Int) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(heightMeasureSpec)
        val limit = if (available > 0) minOf(maxHeight, available) else maxHeight
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
    }
}

/**
 * Dialogs drawn inside the activity instead of a separate window. That allows one consistent
 * open and close animation: the backdrop dims, the card scales up from 90 percent and fades in.
 * Closing reverses it. The back gesture closes the top dialog first.
 */
internal class DialogHost(private val ui: Ui, private val layer: FrameLayout) {

    private class Entry(val view: FrameLayout, val card: View, val backdrop: View, val spec: DialogSpec) {
        var closing = false
    }

    private val stack = ArrayList<Entry>()
    private var insets = intArrayOf(0, 0, 0, 0)

    val isOpen: Boolean get() = stack.any { !it.closing }

    /** Left, top, right and bottom space to keep clear. The bottom includes the keyboard. */
    fun setInsets(left: Int, top: Int, right: Int, bottom: Int) {
        insets = intArrayOf(left, top, right, bottom)
        for (entry in stack) applyInsets(entry)
    }

    /** The backdrop always fills the screen. Only the card keeps clear of the insets. */
    private fun applyInsets(entry: Entry) {
        val params = entry.card.layoutParams as? FrameLayout.LayoutParams ?: return
        params.setMargins(ui.dp(24) + insets[0], ui.dp(24) + insets[1], ui.dp(24) + insets[2], ui.dp(24) + insets[3])
        entry.card.layoutParams = params
    }

    fun show(spec: DialogSpec) {
        val metrics = ui.context.resources.displayMetrics
        val view = FrameLayout(ui.context).apply { isClickable = true }

        val backdrop = View(ui.context).apply { setBackgroundColor(0xCC000000.toInt()) }
        view.addView(backdrop, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val card = buildCard(spec, (metrics.heightPixels * 0.6f).toInt())
        val width = minOf(metrics.widthPixels - ui.dp(48), ui.dp(380))
        view.addView(card, FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        val entry = Entry(view, card, backdrop, spec)
        applyInsets(entry)
        backdrop.setOnClickListener { dismiss(entry) }
        card.isClickable = true

        stack.add(entry)
        layer.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        backdrop.alpha = 0f
        card.alpha = 0f
        card.scaleX = 0.9f
        card.scaleY = 0.9f
        card.translationY = ui.dp(10).toFloat()
        backdrop.animate().alpha(1f).setDuration(Motion.MEDIUM).setInterpolator(Motion.standard).start()
        card.animate().alpha(1f).setDuration(Motion.SHORT + 40).setInterpolator(Motion.standard).start()
        card.animate().scaleX(1f).scaleY(1f).translationY(0f)
            .setDuration(Motion.LONG).setInterpolator(Motion.enter).start()
    }

    /** Closes the top dialog. Returns false if none is open. */
    fun dismissTop(): Boolean {
        val top = stack.lastOrNull { !it.closing }
        if (top == null) return stack.isNotEmpty() // a close animation is still running
        dismiss(top)
        return true
    }

    fun dismissAll() {
        for (entry in stack.toList()) dismiss(entry)
    }

    private fun dismiss(entry: Entry) {
        if (entry.closing) return
        entry.closing = true
        hideKeyboard(entry.view)
        entry.backdrop.animate().alpha(0f).setDuration(Motion.SHORT + 20).setInterpolator(Motion.standard).start()
        entry.card.animate().alpha(0f).scaleX(0.95f).scaleY(0.95f)
            .setDuration(Motion.SHORT).setInterpolator(Motion.exit)
            .withEndAction {
                layer.removeView(entry.view)
                stack.remove(entry)
                entry.spec.onDismiss?.invoke()
            }
            .start()
    }

    private fun hideKeyboard(view: View) {
        try {
            view.clearFocus()
            val imm = ui.context.getSystemService(InputMethodManager::class.java)
            imm?.hideSoftInputFromWindow(view.windowToken, 0)
        } catch (_: Throwable) {
            // Cosmetic only.
        }
    }

    private fun buildCard(spec: DialogSpec, maxBodyHeight: Int): View {
        val card = LinearLayout(ui.context).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.box(ui.pal.surfaceHigh, ui.pal.strokeStrong, 24)
            setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(12))
            elevation = ui.dp(16).toFloat()
        }
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT

        spec.title?.let { card.addView(ui.label(it, 18f, ui.pal.text, true), ui.params(match, wrap, bottom = 8)) }
        spec.message?.let { card.addView(ui.label(it, 14f, ui.pal.textDim), ui.params(match, wrap, bottom = 8)) }

        val body = LinearLayout(ui.context).apply { orientation = LinearLayout.VERTICAL }
        spec.content?.let { body.addView(it) }
        spec.items?.forEachIndexed { index, text ->
            val row = ui.label(text, 15f, ui.pal.text).apply {
                setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
                background = ui.box(Color.TRANSPARENT, ui.pal.stroke, 14)
                setOnClickListener {
                    ui.haptic(it)
                    val owner = stack.lastOrNull { e -> e.spec === spec }
                    if (owner != null) dismiss(owner)
                    spec.onItem?.invoke(index)
                }
            }
            body.addView(row, ui.params(match, wrap, bottom = 8))
        }
        if (body.childCount > 0) {
            val scroll = CappedScrollView(ui.context, maxBodyHeight)
            scroll.isVerticalScrollBarEnabled = false
            scroll.addView(body)
            card.addView(scroll, ui.params(match, wrap))
        }

        if (spec.buttons.isNotEmpty()) {
            val row = LinearLayout(ui.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
            }
            // Neutral on the left, then negative, then positive on the right.
            val ordered = spec.buttons.sortedBy {
                when (it.role) {
                    DialogRole.NEUTRAL -> 0
                    DialogRole.NEGATIVE -> 1
                    DialogRole.POSITIVE -> 2
                }
            }
            for (button in ordered) {
                val positive = button.role == DialogRole.POSITIVE
                val view: TextView = ui.label(
                    button.label,
                    14f,
                    if (positive) ui.pal.accent else ui.pal.textDim,
                    positive,
                ).apply {
                    gravity = Gravity.CENTER
                    setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
                    setOnClickListener {
                        ui.haptic(it)
                        button.action?.invoke()
                        if (!button.keepOpen) {
                            val owner = stack.lastOrNull { e -> e.spec === spec }
                            if (owner != null) dismiss(owner)
                        }
                    }
                }
                if (button.role == DialogRole.NEUTRAL) {
                    row.addView(view)
                    row.addView(View(ui.context), LinearLayout.LayoutParams(0, 1, 1f))
                } else {
                    row.addView(view)
                }
            }
            card.addView(row, ui.params(match, wrap, top = 8))
        }
        return card
    }
}

/** Fluent builder with the same shape as AlertDialog.Builder, so call sites stay short. */
internal class DialogBuilder(private val host: DialogHost, private val context: Context) {
    private val spec = DialogSpec()

    fun title(res: Int) = apply { spec.title = context.getString(res) }

    fun title(text: CharSequence) = apply { spec.title = text }

    fun message(res: Int) = apply { spec.message = context.getString(res) }

    fun message(text: CharSequence) = apply { spec.message = text }

    fun view(view: View) = apply { spec.content = view }

    fun items(items: List<CharSequence>, onItem: (Int) -> Unit) = apply {
        spec.items = items
        spec.onItem = onItem
    }

    fun positive(res: Int, keepOpen: Boolean = false, action: (() -> Unit)? = null) = apply {
        spec.buttons.add(DialogButton(context.getString(res), DialogRole.POSITIVE, keepOpen, action))
    }

    fun negative(res: Int, action: (() -> Unit)? = null) = apply {
        spec.buttons.add(DialogButton(context.getString(res), DialogRole.NEGATIVE, false, action))
    }

    fun neutral(res: Int, keepOpen: Boolean = false, action: (() -> Unit)? = null) = apply {
        spec.buttons.add(DialogButton(context.getString(res), DialogRole.NEUTRAL, keepOpen, action))
    }

    fun onDismiss(action: () -> Unit) = apply { spec.onDismiss = action }

    fun show() = host.show(spec)
}
