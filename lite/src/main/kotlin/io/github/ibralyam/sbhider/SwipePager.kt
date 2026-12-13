package io.github.ibralyam.sbhider

import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.AbsSeekBar
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import kotlin.math.abs

/**
 * Holds the pages and turns a horizontal drag into swipe callbacks. It only decides when a drag
 * is a swipe and reports the finger. What moves, and where it settles, is up to the listener.
 *
 * A drag that starts on something that scrolls or slides sideways (chip rows, sliders) is left to
 * that view. A mostly vertical drag is left to the page, so scrolling and pull-to-refresh work.
 */
internal class SwipeHost(context: Context) : FrameLayout(context) {

    interface Listener {
        /** Return false to refuse this swipe (a sheet is open, for example). */
        fun onSwipeBegin(): Boolean

        fun onSwipeMove(dx: Float)

        fun onSwipeEnd(dx: Float, velocityX: Float, cancelled: Boolean)
    }

    var listener: Listener? = null

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var tracking = false
    private var dragging = false
    private var velocity: VelocityTracker? = null

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                dragging = false
                tracking = !startsOnSideways(this, e.x, e.y)
            }
            MotionEvent.ACTION_MOVE -> if (tracking && !dragging) {
                val dx = e.x - downX
                val dy = e.y - downY
                if (abs(dx) > slop * 1.5f && abs(dx) > abs(dy) * 1.4f) {
                    if (listener?.onSwipeBegin() == true) {
                        dragging = true
                        downX = e.x
                        velocity?.recycle()
                        velocity = VelocityTracker.obtain().also { it.addMovement(e) }
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                    tracking = false
                } else if (abs(dy) > slop) {
                    tracking = false
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> tracking = false
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!dragging) return false
        velocity?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> listener?.onSwipeMove(e.x - downX)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val tracker = velocity
                tracker?.computeCurrentVelocity(1000)
                val vx = tracker?.xVelocity ?: 0f
                tracker?.recycle()
                velocity = null
                dragging = false
                tracking = false
                listener?.onSwipeEnd(e.x - downX, vx, e.actionMasked == MotionEvent.ACTION_CANCEL)
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        velocity?.recycle()
        velocity = null
        super.onDetachedFromWindow()
    }

    /** True when the topmost view under the finger scrolls or slides sideways. */
    private fun startsOnSideways(group: ViewGroup, x: Float, y: Float): Boolean {
        for (i in group.childCount - 1 downTo 0) {
            val child: View = group.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            val cx = x + group.scrollX - child.left
            val cy = y + group.scrollY - child.top
            if (cx < 0 || cy < 0 || cx >= child.width || cy >= child.height) continue
            if (child is HorizontalScrollView || child is AbsSeekBar) return true
            return child is ViewGroup && startsOnSideways(child, cx, cy)
        }
        return false
    }
}
