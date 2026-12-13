package io.github.ibralyam.sbhider

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.exp

/**
 * Pull-down gesture for a page that is already scrolled to the top. The page follows the finger
 * with rubber-band resistance, a sync icon turns as it is pulled, and a short tick tells you when
 * letting go will refresh. Letting go early just springs the page back. Nothing is wrapped: the
 * page itself moves, so scrolling, taps and the tab swap animation stay as they were.
 */
internal class PullRefresh(
    private val ui: Ui,
    private val target: View,
    private val host: FrameLayout,
    private val enabled: () -> Boolean,
    private val onRefresh: (done: () -> Unit) -> Unit,
) {
    private val slop = ViewConfiguration.get(ui.context).scaledTouchSlop
    private val max = ui.dp(140).toFloat()
    private val threshold = ui.dp(64).toFloat()
    private val hold = ui.dp(52).toFloat()
    private val handler = Handler(Looper.getMainLooper())

    private val indicator = ImageView(ui.context).apply {
        setImageDrawable(Glyph(Glyph.Kind.SYNC, 0xFFFFFFFF.toInt()))
        setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8))
        background = ui.circle(ui.pal.surfaceHigh, ui.pal.strokeStrong)
        elevation = ui.dp(4).toFloat()
        visibility = View.GONE
    }
    private val size = ui.dp(38)

    private var startY = 0f
    private var tracking = false
    private var pulling = false
    private var consuming = false
    private var armed = false
    private var refreshing = false
    private var bypass = false
    private var sawDown = false
    private var settle: ValueAnimator? = null
    private var spin: ObjectAnimator? = null

    fun attach() {
        host.addView(indicator, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        indicator.setColorFilter(ui.pal.textDim)
        target.setOnTouchListener { _, e -> onTouch(e) }
    }

    private fun onTouch(e: MotionEvent): Boolean {
        if (bypass) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                sawDown = true
                settle?.cancel()
                // A touch that cuts a spring-back short must not leave the page offset.
                if (!refreshing && target.translationY != 0f) hideIndicator()
                startY = e.rawY
                pulling = false
                consuming = false
                armed = false
                tracking = enabled() && !refreshing && !target.canScrollVertically(-1)
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!sawDown) {
                    // The finger landed on a clickable child, so the list never showed us the DOWN.
                    sawDown = true
                    startY = e.rawY
                    pulling = false
                    consuming = false
                    armed = false
                    tracking = enabled() && !refreshing && !target.canScrollVertically(-1)
                    return false
                }
                if (consuming && !pulling) return true
                if (!tracking) return false
                val dy = e.rawY - startY
                if (!pulling) {
                    if (dy < -slop) {
                        tracking = false
                        return false
                    }
                    if (dy <= slop) return false
                    // The gesture is ours now. The page under the finger gets a cancel first.
                    pulling = true
                    consuming = true
                    startY = e.rawY - slop
                    cancelChild(e)
                    indicator.visibility = View.VISIBLE
                    indicator.setColorFilter(ui.pal.textDim)
                }
                val pull = e.rawY - startY
                if (pull <= 0f) {
                    // Back at the start line: hand the rest of the touch back to the page.
                    follow(0f)
                    hideIndicator()
                    pulling = false
                    consuming = false
                    tracking = false
                    return false
                }
                follow(max * (1f - exp(-pull / max)))
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                sawDown = false
                val wasConsuming = consuming
                val go = pulling && armed && e.actionMasked == MotionEvent.ACTION_UP
                tracking = false
                pulling = false
                consuming = false
                if (!wasConsuming) return false
                if (go) startRefresh() else release()
                return true
            }
        }
        return false
    }

    private fun cancelChild(e: MotionEvent) {
        val cancel = MotionEvent.obtain(e)
        cancel.action = MotionEvent.ACTION_CANCEL
        bypass = true
        try {
            target.dispatchTouchEvent(cancel)
        } finally {
            bypass = false
            cancel.recycle()
        }
    }

    /** Moves the page and the icon to [distance] pixels of pull. */
    private fun follow(distance: Float) {
        target.translationY = distance
        val fraction = (distance / threshold).coerceIn(0f, 1f)
        indicator.alpha = fraction
        indicator.scaleX = 0.6f + 0.4f * fraction
        indicator.scaleY = 0.6f + 0.4f * fraction
        indicator.translationY = (distance - size) / 2f
        if (!refreshing) indicator.rotation = distance * 2.4f
        val now = distance >= threshold
        if (now != armed) {
            armed = now
            indicator.setColorFilter(if (now) ui.pal.accent else ui.pal.textDim)
            if (now) ui.haptic(target, strong = true)
        }
    }

    private fun glideTo(to: Float, onEnd: () -> Unit = {}) {
        settle?.cancel()
        val from = target.translationY
        settle = ValueAnimator.ofFloat(from, to).apply {
            duration = Motion.LONG
            interpolator = Motion.spring
            addUpdateListener { follow(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!cancelled) onEnd()
                }
            })
            start()
        }
    }

    private fun release() {
        glideTo(0f) { hideIndicator() }
    }

    private fun hideIndicator() {
        indicator.visibility = View.GONE
        target.translationY = 0f
    }

    private fun startRefresh() {
        refreshing = true
        ui.haptic(indicator, strong = true)
        glideTo(hold)
        spin?.cancel()
        spin = ObjectAnimator.ofFloat(indicator, View.ROTATION, indicator.rotation, indicator.rotation + 360f).apply {
            duration = 800L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
        var finished = false
        val finish = {
            if (!finished) {
                finished = true
                handler.removeCallbacksAndMessages(null)
                spin?.cancel()
                spin = null
                refreshing = false
                glideTo(0f) { hideIndicator() }
            }
        }
        // A refresh that never reports back still lets the page go after a few seconds.
        handler.postDelayed({ finish() }, 6000L)
        try {
            onRefresh { finish() }
        } catch (t: Throwable) {
            finish()
        }
    }
}
