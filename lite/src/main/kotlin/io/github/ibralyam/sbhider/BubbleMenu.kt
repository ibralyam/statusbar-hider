package io.github.ibralyam.sbhider

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow

/** One row of the bubble menu: a title, a short dim line under it, and what it does. */
internal class MenuRow(val title: String, val hint: String, val action: () -> Unit)

/**
 * A small dark card that drops down under a button, like a speech bubble. It closes on a tap
 * outside, on Back, when a row is chosen, and when the screen stops.
 */
internal class BubbleMenu(private val ui: Ui) {

    private var popup: PopupWindow? = null

    val isShowing: Boolean get() = popup?.isShowing == true

    fun show(anchor: View, rows: List<MenuRow>, alignEnd: Boolean = true) {
        dismiss()
        val card = LinearLayout(ui.context).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.box(ui.pal.surfaceHigh, ui.pal.strokeStrong, 20)
            setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6))
            minimumWidth = ui.dp(if (rows.all { it.hint.isEmpty() }) 190 else 236)
        }
        for ((index, row) in rows.withIndex()) {
            if (index > 0) {
                val line = View(ui.context).apply { setBackgroundColor(ui.pal.stroke) }
                card.addView(line, ui.params(ViewGroup.LayoutParams.MATCH_PARENT, 1, left = 12, right = 12))
            }
            val item = LinearLayout(ui.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(14), ui.dp(13), ui.dp(14), ui.dp(13))
                isClickable = true
                setOnClickListener {
                    ui.haptic(it)
                    dismiss()
                    row.action()
                }
            }
            item.addView(ui.label(row.title, 15f, ui.pal.text, true))
            if (row.hint.isNotEmpty()) {
                item.addView(
                    ui.label(row.hint, 11.5f, ui.pal.textDim),
                    ui.params(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = 2),
                )
            }
            card.addView(item)
        }

        // The wrapper leaves room around the card for the shadow.
        val wrapper = FrameLayout(ui.context).apply { setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(12)) }
        wrapper.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val window = PopupWindow(wrapper, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.isOutsideTouchable = true
        window.elevation = ui.dp(14).toFloat()
        window.setOnDismissListener { if (popup === window) popup = null }
        popup = window
        window.showAsDropDown(anchor, 0, 0, if (alignEnd) Gravity.END else Gravity.START)

        // Grows out of the button corner on a short spring.
        wrapper.alpha = 0f
        wrapper.scaleX = 0.86f
        wrapper.scaleY = 0.86f
        wrapper.post {
            wrapper.pivotX = if (alignEnd) wrapper.width.toFloat() else 0f
            wrapper.pivotY = 0f
            wrapper.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(Motion.MEDIUM)
                .setInterpolator(Motion.spring).start()
        }
    }

    fun dismiss() {
        val window = popup
        popup = null
        try {
            window?.dismiss()
        } catch (_: Throwable) {
            // The window may already be gone.
        }
    }
}
