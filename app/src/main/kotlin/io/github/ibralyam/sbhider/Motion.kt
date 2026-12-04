package io.github.ibralyam.sbhider

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import java.util.WeakHashMap

/** Shared timings and curves, so every animation in the app feels the same. */
internal object Motion {
    /** Material "emphasized decelerate": fast start, long soft landing. For things that enter. */
    val enter = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)

    /** Material "emphasized accelerate". For things that leave. */
    val exit = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)

    /** Material "standard". For things that move or resize on screen. */
    val standard = PathInterpolator(0.2f, 0f, 0f, 1f)

    const val SHORT = 160L
    const val MEDIUM = 240L
    const val LONG = 320L

    private val running = WeakHashMap<View, Animator>()

    fun rotate(view: View, degrees: Float) {
        view.animate().cancel()
        view.animate().rotation(degrees).setDuration(MEDIUM).setInterpolator(standard).start()
    }

    /**
     * Expands or collapses [view] by animating its height and fading it. Without [animate], or
     * before the first layout, the state is set at once.
     */
    fun setExpanded(view: View, expanded: Boolean, animate: Boolean) {
        running.remove(view)?.cancel()
        val lp = view.layoutParams ?: return
        val parent = view.parent as? ViewGroup

        if (!animate || parent == null || parent.width == 0) {
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            view.layoutParams = lp
            view.alpha = 1f
            view.visibility = if (expanded) View.VISIBLE else View.GONE
            return
        }

        val from: Int
        val to: Int
        if (expanded) {
            val width = parent.width - parent.paddingLeft - parent.paddingRight
            view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            from = 0
            to = view.measuredHeight
            lp.height = 0
            view.alpha = 0f
            view.visibility = View.VISIBLE
        } else {
            from = view.height
            to = 0
        }

        val animator = ValueAnimator.ofInt(from, to).apply {
            duration = LONG
            interpolator = standard
            addUpdateListener {
                val fraction = it.animatedFraction
                lp.height = it.animatedValue as Int
                view.layoutParams = lp
                view.alpha = if (expanded) fraction else 1f - fraction
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    running.remove(view)
                    if (cancelled) return
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    view.layoutParams = lp
                    view.alpha = 1f
                    if (!expanded) view.visibility = View.GONE
                }
            })
        }
        running[view] = animator
        animator.start()
    }
}
