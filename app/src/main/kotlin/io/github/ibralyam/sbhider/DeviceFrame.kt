package io.github.ibralyam.sbhider

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.provider.Settings
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal enum class CutoutShape { NONE, PUNCH_CENTER, PUNCH_LEFT, PUNCH_RIGHT, NOTCH }

/** What the screen of this device looks like. Read once, then used to draw the device frame. */
internal class DeviceProfile(
    val name: String,
    val maker: String,
    /** Long side divided by short side. */
    val aspect: Float,
    /** Screen corner radius divided by screen width. */
    val cornerRatio: Float,
    val cutout: CutoutShape,
    /** Cutout width divided by screen width. */
    val cutoutRatio: Float,
) {
    companion object {
        val FALLBACK = DeviceProfile(Build.MODEL ?: "Device", Build.MANUFACTURER ?: "", 2.1f, 0.12f, CutoutShape.PUNCH_CENTER, 0.05f)

        /** Reads the real display. Every step is guarded, because OEM displays report odd values. */
        fun from(activity: Activity): DeviceProfile = try {
            read(activity)
        } catch (_: Throwable) {
            FALLBACK
        }

        @Suppress("DEPRECATION")
        private fun read(activity: Activity): DeviceProfile {
            val size = Point()
            val display = if (Build.VERSION.SDK_INT >= 30) activity.display else activity.windowManager.defaultDisplay
            if (Build.VERSION.SDK_INT >= 30) {
                val bounds = activity.windowManager.maximumWindowMetrics.bounds
                size.set(bounds.width(), bounds.height())
            } else {
                display?.getRealSize(size)
            }
            val shortSide = max(1, min(size.x, size.y))
            val longSide = max(size.x, size.y)
            val aspect = (longSide.toFloat() / shortSide).coerceIn(1.2f, 2.6f)

            var corner = if (aspect > 1.9f) 0.12f else 0.07f
            if (Build.VERSION.SDK_INT >= 31 && display != null) {
                val radius = display.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
                if (radius > 0) corner = (radius.toFloat() / shortSide).coerceIn(0.03f, 0.2f)
            }

            var shape = CutoutShape.NONE
            var ratio = 0f
            val cutout: android.view.DisplayCutout? = when {
                Build.VERSION.SDK_INT >= 30 -> display?.cutout
                Build.VERSION.SDK_INT >= 29 -> display?.cutout
                Build.VERSION.SDK_INT >= 28 -> activity.window.decorView.rootWindowInsets?.displayCutout
                else -> null
            }
            val rect = cutout?.boundingRects?.firstOrNull { it.top <= 1 && !it.isEmpty }
            if (rect != null) {
                val width = max(1, size.x).toFloat()
                ratio = rect.width() / width
                val center = rect.centerX() / width
                shape = when {
                    ratio >= 0.14f -> CutoutShape.NOTCH
                    abs(center - 0.5f) < 0.12f -> CutoutShape.PUNCH_CENTER
                    center < 0.5f -> CutoutShape.PUNCH_LEFT
                    else -> CutoutShape.PUNCH_RIGHT
                }
            }

            val named = Settings.Global.getString(activity.contentResolver, "device_name")
            val model = if (!named.isNullOrBlank()) named else (Build.MODEL ?: "Device")
            return DeviceProfile(model, Build.MANUFACTURER ?: "", aspect, corner, shape, ratio)
        }
    }
}

/**
 * Draws the device as a line-art frame that matches the real aspect ratio, corner radius and
 * cutout. It shows the module state on screen: the status bar mock is solid while the module is
 * off and dashed (hidden) while it is on. It owns no animation, so it cannot leak.
 */
internal class DeviceFrameView(
    context: Context,
    private val profile: DeviceProfile,
    private val accent: Int,
) : View(context) {

    var active: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val density = resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val outer = RectF()
    private val screen = RectF()

    override fun onDraw(canvas: Canvas) {
        val availableW = width.toFloat()
        val availableH = height.toFloat()
        if (availableW <= 0f || availableH <= 0f) return

        // Fit the frame inside the view. The position never depends on the banner.
        val frameH = min(availableH, availableW * profile.aspect)
        val frameW = frameH / profile.aspect
        val left = (availableW - frameW) / 2f
        val top = (availableH - frameH) / 2f
        outer.set(left, top, left + frameW, top + frameH)
        val radius = frameW * (profile.cornerRatio + 0.05f)

        fill.color = 0xFF050505.toInt()
        canvas.drawRoundRect(outer, radius, radius, fill)
        stroke.color = 0xFFB8B8B8.toInt()
        stroke.strokeWidth = 1.4f * density
        canvas.drawRoundRect(outer, radius, radius, stroke)

        val inset = frameW * 0.065f
        screen.set(outer.left + inset, outer.top + inset, outer.right - inset, outer.bottom - inset)
        val screenRadius = max(radius - inset, 2f * density)
        if (active) {
            // A soft accent glow from the top says the module is running.
            fill.shader = LinearGradient(
                0f, screen.top, 0f, screen.bottom * 0.7f + screen.top * 0.3f,
                Color.argb(0x38, Color.red(accent), Color.green(accent), Color.blue(accent)), Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(screen, screenRadius, screenRadius, fill)
            fill.shader = null
        }
        stroke.color = 0xFF6A6A6A.toInt()
        stroke.strokeWidth = 1f * density
        canvas.drawRoundRect(screen, screenRadius, screenRadius, stroke)

        drawStatusBar(canvas)
        drawCutout(canvas)
    }

    private fun drawStatusBar(canvas: Canvas) {
        val y = screen.top + screen.width() * 0.2f
        val from = screen.left + screen.width() * 0.14f
        val to = screen.right - screen.width() * 0.14f
        stroke.strokeWidth = 1.2f * density
        if (active) {
            stroke.color = 0xFF565656.toInt()
            stroke.pathEffect = DashPathEffect(floatArrayOf(2.5f * density, 3f * density), 0f)
            canvas.drawLine(from, y, to, y, stroke)
            stroke.pathEffect = null
        } else {
            // Visible status bar: clock on the left, icons on the right.
            stroke.color = 0xFFA0A0A0.toInt()
            stroke.strokeCap = Paint.Cap.ROUND
            val mid = (from + to) / 2f
            canvas.drawLine(from, y, from + (mid - from) * 0.55f, y, stroke)
            canvas.drawLine(to - (to - mid) * 0.7f, y, to, y, stroke)
        }
    }

    private fun drawCutout(canvas: Canvas) {
        val cy = screen.top + screen.width() * 0.085f
        val r = max(screen.width() * 0.032f, 1.6f * density)
        val cx = when (profile.cutout) {
            CutoutShape.PUNCH_LEFT -> screen.left + screen.width() * 0.22f
            CutoutShape.PUNCH_RIGHT -> screen.right - screen.width() * 0.22f
            else -> screen.centerX()
        }
        when (profile.cutout) {
            CutoutShape.NONE -> return
            CutoutShape.NOTCH -> {
                val half = screen.width() * (profile.cutoutRatio.coerceIn(0.14f, 0.5f)) / 2f
                fill.color = 0xFF000000.toInt()
                val notch = RectF(cx - half, screen.top - 1f, cx + half, screen.top + screen.width() * 0.1f)
                canvas.drawRoundRect(notch, r * 1.6f, r * 1.6f, fill)
                stroke.color = 0xFF6A6A6A.toInt()
                stroke.strokeWidth = 1f * density
                canvas.drawRoundRect(notch, r * 1.6f, r * 1.6f, stroke)
            }
            else -> {
                stroke.color = 0xFFB8B8B8.toInt()
                stroke.strokeWidth = 1f * density
                canvas.drawCircle(cx, cy, r * 1.6f, stroke)
            }
        }
        fill.color = accent
        canvas.drawCircle(cx, cy, r * 0.75f, fill)
    }
}
