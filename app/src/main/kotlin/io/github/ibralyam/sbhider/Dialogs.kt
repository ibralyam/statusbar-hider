package io.github.ibralyam.sbhider

import android.animation.Animator
import android.animation.ObjectAnimator
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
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

    /** True while the sheet holds changes that are not applied yet. Blocks accidental dismissal. */
    var dirty: (() -> Boolean)? = null

    /** The view the dialog morphs out of and back into. Null means grow from the center. */
    var source: View? = null
    var sourceRadiusPx = 0

    /** A tall sheet for long content. */
    var tall = false
}

/**
 * Card container that lets the whole sheet be dragged down, not only a handle. It takes over a
 * vertical drag that starts anywhere on the sheet once the inner scroll content is at the top.
 */
private class SheetFrame(context: Context) : FrameLayout(context) {
    var canDrag: () -> Boolean = { false }
    var atTop: () -> Boolean = { true }
    var onDrag: (Float) -> Unit = {}
    var onRelease: (Float, Float) -> Unit = { _, _ -> }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var dragging = false
    private var tracker: VelocityTracker? = null

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = ev.x
                startY = ev.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = ev.y - startY
                if (!dragging && canDrag() && atTop() && dy > slop && dy > Math.abs(ev.x - startX)) {
                    dragging = true
                    tracker = VelocityTracker.obtain()
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
        }
        return dragging
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(ev)
        tracker?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> onDrag(maxOf(0f, ev.y - startY - slop))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracker?.computeCurrentVelocity(1000)
                val velocity = tracker?.yVelocity ?: 0f
                tracker?.recycle()
                tracker = null
                dragging = false
                onRelease(
                    maxOf(0f, ev.y - startY - slop),
                    if (ev.actionMasked == MotionEvent.ACTION_UP) velocity else 0f,
                )
            }
        }
        return true
    }
}

/** A ScrollView that stops growing at [maxHeight], so tall dialog content scrolls. */
private class CappedScrollView(context: Context, var maxHeight: Int) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(heightMeasureSpec)
        val limit = if (available > 0) minOf(maxHeight, available) else maxHeight
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
    }
}

/**
 * Dialogs drawn inside the activity instead of a separate window. A dialog opened from a view
 * morphs out of that view: the container starts at the view's exact bounds and corner radius and
 * grows to the centered modal bounds, while its content fades in at full size. Closing runs the
 * same path backwards, to wherever the source view is at that moment.
 */
internal class DialogHost(private val ui: Ui, private val layer: FrameLayout) {

    private class Entry(
        val root: FrameLayout,
        val card: FrameLayout,
        val content: View,
        val backdrop: View,
        val bg: GradientDrawable,
        val spec: DialogSpec,
    ) {
        /** Left, top, width, height in layer coordinates. */
        var src = IntArray(4)
        var fin = IntArray(4)
        var srcRadius = 0
        var dstRadius = 0
        var progress = 0f
        var closing = false
        var settled = false
        var anim: ValueAnimator? = null
        var pastThreshold = false

        /** Taps count only while the dialog is visible and not closing. Ignores double taps. */
        fun usable(): Boolean = !closing && progress >= 0.5f
    }

    private val stack = ArrayList<Entry>()
    private var insets = intArrayOf(0, 0, 0, 0)

    /** Left, top, right and bottom space to keep clear. The bottom includes the keyboard. */
    fun setInsets(left: Int, top: Int, right: Int, bottom: Int) {
        insets = intArrayOf(left, top, right, bottom)
        val lw = if (layer.width > 0) layer.width else layer.resources.displayMetrics.widthPixels
        val lh = if (layer.height > 0) layer.height else layer.resources.displayMetrics.heightPixels
        for (e in stack) {
            if (e.settled) {
                applySettledMargins(e)
            } else if (!e.closing) {
                // Still opening: aim at the new centre, so the card never lands on a stale spot.
                e.fin[0] = left + (lw - left - right - e.fin[2]) / 2
                e.fin[1] = top + (lh - top - bottom - e.fin[3]) / 2
            }
        }
    }

    private fun applySettledMargins(e: Entry) {
        val p = e.card.layoutParams as? FrameLayout.LayoutParams ?: return
        val pad = ui.dp(16)
        p.setMargins(insets[0] + pad, insets[1] + pad, insets[2] + pad, insets[3] + pad)
        e.card.layoutParams = p
    }

    private fun lerp(a: Int, b: Int, t: Float): Int = (a + (b - a) * t).toInt()

    fun show(spec: DialogSpec) {
        val metrics = ui.context.resources.displayMetrics
        val lw = if (layer.width > 0) layer.width else metrics.widthPixels
        val lh = if (layer.height > 0) layer.height else metrics.heightPixels
        val availW = lw - insets[0] - insets[2]
        val availH = lh - insets[1] - insets[3]

        val unlimited = 1 shl 20
        val content = buildCard(spec, unlimited)
        val w = minOf(availW - ui.dp(32), ui.dp(if (spec.tall) 440 else 380))
        val widthSpec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
        content.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(unlimited, View.MeasureSpec.AT_MOST))
        // Title, message and buttons keep their height. Only the body between them scrolls.
        val scroll = content.tag as? CappedScrollView
        if (scroll != null) {
            val chrome = content.measuredHeight - scroll.measuredHeight
            scroll.maxHeight = minOf(
                (lh * (if (spec.tall) 0.8f else 0.6f)).toInt(),
                availH - ui.dp(32) - chrome,
            ).coerceAtLeast(ui.dp(80))
            content.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(unlimited, View.MeasureSpec.AT_MOST))
        }
        val h = content.measuredHeight

        val root = FrameLayout(ui.context).apply { isClickable = true }
        val backdrop = View(ui.context).apply { setBackgroundColor(0xEB000000.toInt()) }
        root.addView(backdrop, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val bg = ui.box(ui.pal.surfaceHigh, ui.pal.strokeStrong, 24)
        val card = SheetFrame(ui.context).apply {
            background = bg
            clipChildren = true
            clipToOutline = true
            isClickable = true
            // Only a settled card can be dragged, and only while its scroll content is at the top.
            canDrag = { stack.any { it.card === this && it.settled && !it.closing } }
            atTop = { (content.tag as? CappedScrollView)?.canScrollVertically(-1) != true }
            onDrag = { dy -> stack.firstOrNull { it.card === this }?.let { drag(it, dy) } }
            onRelease = { dy, velocity -> stack.firstOrNull { it.card === this }?.let { release(it, dy, velocity) } }
        }
        content.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.START)
        card.addView(content)
        root.addView(card, FrameLayout.LayoutParams(w, h))

        val entry = Entry(root, card, content, backdrop, bg, spec)
        entry.fin = intArrayOf(insets[0] + (availW - w) / 2, insets[1] + (availH - h) / 2, w, h)
        entry.src = sourceBounds(spec, entry.fin)
        entry.srcRadius = if (spec.source != null) spec.sourceRadiusPx else ui.dp(24)
        entry.dstRadius = ui.dp(24)
        backdrop.setOnClickListener { ui.haptic(it); userDismiss(entry) }

        stack.add(entry)
        layer.addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        apply(entry, 0f)
        animate(entry, 1f)
    }

    /** Where the source view is inside the layer now, or a slightly smaller copy of the target. */
    private fun sourceBounds(spec: DialogSpec, fin: IntArray): IntArray {
        val v = spec.source
        if (v != null && v.isAttachedToWindow && v.isShown && v.width > 0 && v.height > 0) {
            val a = IntArray(2)
            val b = IntArray(2)
            v.getLocationInWindow(a)
            layer.getLocationInWindow(b)
            return intArrayOf(a[0] - b[0], a[1] - b[1], v.width, v.height)
        }
        val w = (fin[2] * 0.9f).toInt()
        val h = (fin[3] * 0.9f).toInt()
        return intArrayOf(fin[0] + (fin[2] - w) / 2, fin[1] + (fin[3] - h) / 2, w, h)
    }

    /** Puts the container at animation fraction [p]: 0 is the source, 1 is the open dialog. */
    private fun apply(e: Entry, p: Float) {
        e.progress = p
        val lp = e.card.layoutParams as FrameLayout.LayoutParams
        lp.gravity = Gravity.TOP or Gravity.START
        lp.width = lerp(e.src[2], e.fin[2], p)
        lp.height = lerp(e.src[3], e.fin[3], p)
        lp.setMargins(lerp(e.src[0], e.fin[0], p), lerp(e.src[1], e.fin[1], p), 0, 0)
        e.card.layoutParams = lp
        e.bg.cornerRadius = lerp(e.srcRadius, e.dstRadius, p).toFloat()
        e.card.invalidateOutline()
        // The container fades in over the source first, so there is no pop at the start.
        e.card.alpha = (p / 0.25f).coerceIn(0f, 1f)
        // Content waits until the container is mostly open, so it never looks squeezed.
        e.content.alpha = ((p - 0.4f) / 0.6f).coerceIn(0f, 1f)
        e.backdrop.alpha = p
    }

    private fun animate(e: Entry, to: Float) {
        e.anim?.let {
            it.removeAllListeners()
            it.cancel()
        }
        val opening = to > e.progress
        val animator = ValueAnimator.ofFloat(e.progress, to)
        animator.duration = if (opening) 400L else 300L
        animator.interpolator = if (opening) Motion.enter else Motion.exit
        animator.addUpdateListener { apply(e, it.animatedValue as Float) }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                e.anim = null
                if (opening) settle(e) else remove(e)
            }
        })
        e.anim = animator
        animator.start()
    }

    /** Hands the open card to normal layout: centered, wrapping its content, above the keyboard. */
    private fun settle(e: Entry) {
        e.progress = 1f
        e.settled = true
        val lp = e.card.layoutParams as FrameLayout.LayoutParams
        lp.gravity = Gravity.CENTER
        lp.width = e.fin[2]
        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
        e.card.layoutParams = lp
        applySettledMargins(e)
        e.content.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP,
        )
        e.card.alpha = 1f
        e.content.alpha = 1f
        e.backdrop.alpha = 1f
        e.bg.cornerRadius = e.dstRadius.toFloat()
        e.card.invalidateOutline()
    }

    private fun remove(e: Entry) {
        layer.removeView(e.root)
        stack.remove(e)
        e.spec.onDismiss?.invoke()
    }

    /** Closes the top dialog. Returns true while a close animation is still running. */
    fun dismissTop(): Boolean {
        val top = stack.lastOrNull { !it.closing }
        if (top == null) return stack.isNotEmpty() // a close animation is still running
        userDismiss(top)
        return true
    }

    /** Finishes every running animation at once. Called when the screen stops. */
    fun settleAll() {
        for (e in stack.toList()) {
            e.anim?.let {
                it.removeAllListeners()
                it.cancel()
            }
            e.anim = null
            if (e.closing) remove(e) else if (!e.settled) {
                apply(e, 1f)
                settle(e)
            }
        }
    }

    /** Closes every dialog at once with its callbacks. Used when the window size changes. */
    fun closeAll() {
        for (e in stack.toList()) {
            e.anim?.let {
                it.removeAllListeners()
                it.cancel()
            }
            e.anim = null
            remove(e)
        }
    }

    /** Drops every dialog without callbacks. Called when the activity is destroyed. */
    fun release() {
        for (e in stack.toList()) {
            e.anim?.let {
                it.removeAllListeners()
                it.cancel()
            }
            e.anim = null
            layer.removeView(e.root)
        }
        stack.clear()
    }

    /**
     * Dismissal the person did not choose with a button: tap outside, drag down, or Back. If the
     * sheet holds changes that are not applied, it nudges and stays open instead of losing them.
     * The Cancel button is the explicit way to discard.
     */
    private fun userDismiss(e: Entry) {
        if (e.closing) return
        if (e.spec.dirty?.invoke() == true) {
            nudge(e)
        } else {
            dismiss(e)
        }
    }

    private fun nudge(e: Entry) {
        ui.haptic(e.card, strong = true)
        val d = ui.dp(8).toFloat()
        ObjectAnimator.ofFloat(e.card, View.TRANSLATION_X, 0f, -d, d, -d * 0.6f, d * 0.6f, 0f).apply {
            duration = 300L
            start()
        }
    }

    private fun threshold(e: Entry): Float = maxOf(ui.dp(96).toFloat(), e.card.height * 0.25f)

    private fun drag(e: Entry, dy: Float) {
        e.card.translationY = dy
        e.backdrop.alpha = 1f - 0.7f * (dy / maxOf(1, e.card.height)).coerceIn(0f, 1f)
        val past = dy >= threshold(e)
        if (past != e.pastThreshold) {
            e.pastThreshold = past
            ui.haptic(e.card) // a light tick when the sheet would close, and again if it would not
        }
    }

    private fun release(e: Entry, dy: Float, velocity: Float) {
        val close = dy >= threshold(e) || velocity > 1400f
        e.pastThreshold = false
        if (close && e.spec.dirty?.invoke() != true) {
            e.closing = true
            hideKeyboard(e.root)
            val travel = (layer.height - e.card.top).toFloat()
            e.card.animate().translationY(travel).setDuration(240L).setInterpolator(Motion.exit)
                .withEndAction { remove(e) }.start()
            e.backdrop.animate().alpha(0f).setDuration(240L).start()
        } else {
            if (close) nudge(e)
            e.card.animate().translationY(0f).setDuration(Motion.LONG).setInterpolator(Motion.spring).start()
            e.backdrop.animate().alpha(1f).setDuration(Motion.MEDIUM).start()
        }
    }

    private fun dismiss(e: Entry) {
        if (e.closing) return
        e.closing = true
        hideKeyboard(e.root)
        if (e.settled) {
            // Freeze the real bounds, so the content keeps its size while the card shrinks.
            e.fin = intArrayOf(e.card.left, e.card.top, e.card.width, e.card.height)
            e.content.layoutParams = FrameLayout.LayoutParams(e.fin[2], e.fin[3], Gravity.TOP or Gravity.START)
            e.settled = false
            e.progress = 1f
            e.srcRadius = if (e.spec.source != null) e.spec.sourceRadiusPx else ui.dp(24)
        }
        e.src = sourceBounds(e.spec, e.fin)
        animate(e, 0f)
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
            setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(12))
        }
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT

        // A small handle says the whole sheet can be dragged down.
        val handle = View(ui.context).apply { background = ui.box(ui.pal.strokeStrong, null, 2) }
        card.addView(
            handle,
            ui.params(ui.dp(36), ui.dp(4), bottom = 12).apply { gravity = Gravity.CENTER_HORIZONTAL },
        )

        spec.title?.let { card.addView(ui.label(it, 18f, ui.pal.text, true), ui.params(match, wrap, bottom = 8)) }
        spec.message?.let { card.addView(ui.label(it, 14f, ui.pal.textDim), ui.params(match, wrap, bottom = 8)) }

        val body = LinearLayout(ui.context).apply { orientation = LinearLayout.VERTICAL }
        spec.content?.let { body.addView(it) }
        spec.items?.forEachIndexed { index, text ->
            val row = ui.label(text, 15f, ui.pal.text).apply {
                setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
                background = ui.box(Color.TRANSPARENT, ui.pal.stroke, 14)
                setOnClickListener {
                    val owner = stack.lastOrNull { e -> e.spec === spec }
                    if (owner == null || !owner.usable()) return@setOnClickListener
                    ui.haptic(it)
                    dismiss(owner)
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
            card.tag = scroll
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
                        val owner = stack.lastOrNull { e -> e.spec === spec }
                        if (owner == null || !owner.usable()) return@setOnClickListener
                        ui.haptic(it)
                        button.action?.invoke()
                        if (!button.keepOpen) dismiss(owner)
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

    /** Morphs from [view]. [radiusDp] is the view's corner radius. */
    fun from(view: View?, radiusDp: Int = 20) = apply {
        spec.source = view
        spec.sourceRadiusPx = (radiusDp * context.resources.displayMetrics.density).toInt()
    }

    fun tall() = apply { spec.tall = true }

    /** Marks the sheet as having unapplied changes while [check] returns true. */
    fun dirty(check: () -> Boolean) = apply { spec.dirty = check }

    fun show() = host.show(spec)
}
