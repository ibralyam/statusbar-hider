package io.github.ibralyam.sbhider

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

internal class NavItem(val glyph: Glyph.Kind, val labelRes: Int)

/**
 * Floating rounded navigation bar. A pill indicator slides under the active item, the icon and
 * label fade to the accent color, and the icon pops slightly.
 */
internal class BottomNav(
    private val ui: Ui,
    private val items: List<NavItem>,
    private val onSelect: (Int) -> Unit,
) : FrameLayout(ui.context) {

    private class Cell(val view: LinearLayout, val icon: ImageView, val text: TextView) {
        var color = 0
        var tint: ValueAnimator? = null
    }

    private val bar = FrameLayout(ui.context)
    private val indicator = View(ui.context)
    private val row = LinearLayout(ui.context)
    private val cells = ArrayList<Cell>()
    private var selected = -1
    private var laidOut = false

    init {
        if (ui.prefs.navStyle == NavStyle.GLASS) {
            // Translucent capsule: page content shows through, no shadow to muddy it.
            bar.background = ui.box(ui.withAlpha(ui.pal.surfaceHigh, 0x70), ui.withAlpha(ui.pal.strokeStrong, 0xB0), 30)
        } else {
            bar.background = ui.box(ui.withAlpha(ui.pal.surface, 0xF5), ui.pal.strokeStrong, 30)
            bar.elevation = ui.dp(12).toFloat()
        }
        bar.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6))

        indicator.background = ui.box(ui.pal.accentSoft, ui.withAlpha(ui.pal.accent, 0x99), 24)
        bar.addView(indicator, LayoutParams(ui.dp(60), ui.dp(52)))

        row.orientation = LinearLayout.HORIZONTAL
        bar.addView(row, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        items.forEachIndexed { index, item ->
            val cell = buildCell(item)
            cell.view.setOnClickListener {
                if (index != selected) ui.haptic(it, strong = true)
                select(index, animate = true, notify = true)
            }
            row.addView(cell.view, LinearLayout.LayoutParams(0, ui.dp(52), 1f))
            cells.add(cell)
        }

        addView(bar, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // The indicator needs the real cell width, which is only known after layout.
        row.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft || !laidOut) {
                laidOut = true
                placeIndicator(animate = false)
            }
        }
    }

    private fun buildCell(item: NavItem): Cell {
        val view = LinearLayout(ui.context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val icon = ImageView(ui.context).apply {
            setImageDrawable(Glyph(item.glyph, 0xFFFFFFFF.toInt()))
            setColorFilter(ui.pal.textDim)
        }
        val text = ui.label(ui.context.getString(item.labelRes), 10.5f, ui.pal.textDim, true)
        view.addView(icon, LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)))
        view.addView(text, ui.params(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = 2))
        return Cell(view, icon, text).also { it.color = ui.pal.textDim }
    }

    /** Switches to [index]. [notify] is false when the caller already knows. */
    fun select(index: Int, animate: Boolean, notify: Boolean = false) {
        if (index == selected || index !in cells.indices) return
        val previous = selected
        selected = index
        if (previous >= 0) tintCell(cells[previous], active = false, animate = animate)
        tintCell(cells[index], active = true, animate = animate)
        placeIndicator(animate)
        if (notify) onSelect(index)
    }

    private fun tintCell(cell: Cell, active: Boolean, animate: Boolean) {
        val to = if (active) ui.pal.accent else ui.pal.textDim
        val scale = if (active) 1.12f else 1f
        cell.tint?.cancel()
        cell.tint = null
        fun paint(color: Int) {
            cell.color = color
            cell.icon.setColorFilter(color)
            cell.text.setTextColor(color)
        }
        if (!animate) {
            paint(to)
            cell.icon.scaleX = scale
            cell.icon.scaleY = scale
            return
        }
        // Start from the colour on screen now, so a quick second tap never flashes.
        cell.tint = ValueAnimator.ofObject(ArgbEvaluator(), cell.color, to).apply {
            duration = Motion.MEDIUM
            addUpdateListener { paint(it.animatedValue as Int) }
            start()
        }
        cell.icon.animate().scaleX(scale).scaleY(scale).setDuration(Motion.LONG).setInterpolator(Motion.spring).start()
    }

    /** Follows a swipe: the pill sits [fraction] of the way from cell [from] to cell [to]. */
    fun drag(from: Int, to: Int, fraction: Float) {
        if (row.width == 0 || from !in cells.indices || to !in cells.indices) return
        glide?.removeAllListeners()
        glide?.cancel()
        val cellWidth = row.width / items.size
        val l0 = (from * cellWidth + ui.dp(3)).toFloat()
        val l1 = (to * cellWidth + ui.dp(3)).toFloat()
        val w = cellWidth - ui.dp(6)
        val l = l0 + (l1 - l0) * fraction
        setEdges(l, l + w)
    }

    /** Puts the pill back on the selected cell, for a swipe that was let go early. */
    fun settle() = placeIndicator(animate = true)

    private var edgeL = 0f
    private var edgeR = 0f
    private var glide: ValueAnimator? = null

    private fun setEdges(left: Float, right: Float) {
        edgeL = left
        edgeR = right
        val width = (right - left).toInt().coerceAtLeast(1)
        val lp = indicator.layoutParams
        if (lp.width != width) {
            lp.width = width
            indicator.layoutParams = lp
        }
        indicator.translationX = left
    }

    /**
     * Moves the pill to the selected cell. The edge in the direction of travel leaves first and
     * the other follows on the same spring, so the pill stretches, glides and settles.
     */
    private fun placeIndicator(animate: Boolean) {
        if (selected < 0 || row.width == 0) return
        val cellWidth = row.width / items.size
        val toL = (selected * cellWidth + ui.dp(3)).toFloat()
        val toR = toL + cellWidth - ui.dp(6)
        // Start from where the pill is right now, so a quick second tap never jumps.
        val fromL = edgeL
        val fromR = edgeR
        glide?.removeAllListeners()
        glide?.cancel()
        if (!animate) {
            setEdges(toL, toR)
            return
        }
        val rightward = toL > fromL
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460L
            addUpdateListener {
                val f = it.animatedFraction
                val lead = Motion.springAt((f / 0.7f).coerceAtMost(1f))
                val trail = Motion.springAt(f)
                val l = fromL + (toL - fromL) * (if (rightward) trail else lead)
                val r = fromR + (toR - fromR) * (if (rightward) lead else trail)
                setEdges(l, r)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    // Whether it finished or was cut short, land exactly on the cell.
                    setEdges(toL, toR)
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        glide?.removeAllListeners()
        glide?.cancel()
        glide = null
        for (cell in cells) {
            cell.tint?.cancel()
            cell.tint = null
        }
        super.onDetachedFromWindow()
    }
}
