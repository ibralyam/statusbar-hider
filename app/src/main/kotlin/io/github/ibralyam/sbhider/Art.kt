package io.github.ibralyam.sbhider

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

/** Line-art icons drawn in code on a 24 x 24 grid. No icon files, so nothing can fail to inflate. */
internal class Glyph(private val kind: Kind, private val color: Int) : Drawable() {

    enum class Kind { TIMER, NOTCH, BACKUP, STYLE, INFO, SYNC, CHEVRON_DOWN, CHECK, LOGO, HOME, APPS, SAVE, RESTART, FULLSCREEN, CLOSE }

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()

    override fun draw(canvas: Canvas) {
        stroke.color = color
        fill.color = color
        val scale = min(bounds.width(), bounds.height()) / 24f
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(scale, scale)
        path.reset()
        when (kind) {
            Kind.TIMER -> {
                canvas.drawCircle(12f, 13.5f, 7.5f, stroke)
                canvas.drawLine(12f, 13.5f, 12f, 9.5f, stroke)
                canvas.drawLine(9.5f, 3f, 14.5f, 3f, stroke)
            }
            Kind.NOTCH -> {
                canvas.drawRoundRect(RectF(7f, 2.5f, 17f, 21.5f), 2.5f, 2.5f, stroke)
                canvas.drawCircle(12f, 5.6f, 1f, fill)
            }
            Kind.BACKUP -> {
                canvas.drawLine(12f, 3.5f, 12f, 14f, stroke)
                path.moveTo(8f, 10.5f)
                path.lineTo(12f, 14.5f)
                path.lineTo(16f, 10.5f)
                canvas.drawPath(path, stroke)
                path.reset()
                path.moveTo(4f, 15f)
                path.lineTo(4f, 19.5f)
                path.lineTo(20f, 19.5f)
                path.lineTo(20f, 15f)
                canvas.drawPath(path, stroke)
            }
            Kind.STYLE -> {
                // Contrast mark: a ring with its right half filled.
                canvas.drawCircle(12f, 12f, 8.5f, stroke)
                canvas.drawArc(RectF(3.5f, 3.5f, 20.5f, 20.5f), -90f, 180f, true, fill)
            }
            Kind.INFO -> {
                canvas.drawCircle(12f, 12f, 9f, stroke)
                canvas.drawLine(12f, 11f, 12f, 16.5f, stroke)
                canvas.drawCircle(12f, 7.9f, 1f, fill)
            }
            Kind.SYNC -> {
                canvas.drawArc(RectF(5f, 5f, 19f, 19f), 40f, 280f, false, stroke)
                path.moveTo(19.3f, 9.8f)
                path.lineTo(19.05f, 6.1f)
                path.lineTo(15.67f, 8.9f)
                path.close()
                canvas.drawPath(path, fill)
            }
            Kind.CHEVRON_DOWN -> {
                path.moveTo(6f, 9f)
                path.lineTo(12f, 15f)
                path.lineTo(18f, 9f)
                canvas.drawPath(path, stroke)
            }
            Kind.FULLSCREEN -> {
                // Four corner brackets: the picture of "fill the whole screen".
                path.moveTo(4f, 9f); path.lineTo(4f, 4f); path.lineTo(9f, 4f)
                path.moveTo(15f, 4f); path.lineTo(20f, 4f); path.lineTo(20f, 9f)
                path.moveTo(20f, 15f); path.lineTo(20f, 20f); path.lineTo(15f, 20f)
                path.moveTo(9f, 20f); path.lineTo(4f, 20f); path.lineTo(4f, 15f)
                canvas.drawPath(path, stroke)
            }
            Kind.CLOSE -> {
                canvas.drawLine(6.5f, 6.5f, 17.5f, 17.5f, stroke)
                canvas.drawLine(17.5f, 6.5f, 6.5f, 17.5f, stroke)
            }
            Kind.CHECK -> {
                path.moveTo(5f, 12.5f)
                path.lineTo(10f, 17.5f)
                path.lineTo(19f, 7.5f)
                canvas.drawPath(path, stroke)
            }
            Kind.HOME -> {
                path.moveTo(3.5f, 11f)
                path.lineTo(12f, 4f)
                path.lineTo(20.5f, 11f)
                canvas.drawPath(path, stroke)
                path.reset()
                path.moveTo(6f, 9.5f)
                path.lineTo(6f, 20f)
                path.lineTo(18f, 20f)
                path.lineTo(18f, 9.5f)
                canvas.drawPath(path, stroke)
                path.reset()
                path.moveTo(10f, 20f)
                path.lineTo(10f, 14f)
                path.lineTo(14f, 14f)
                path.lineTo(14f, 20f)
                canvas.drawPath(path, stroke)
            }
            Kind.APPS -> {
                canvas.drawRoundRect(RectF(4f, 4f, 10.5f, 10.5f), 1.8f, 1.8f, stroke)
                canvas.drawRoundRect(RectF(13.5f, 4f, 20f, 10.5f), 1.8f, 1.8f, stroke)
                canvas.drawRoundRect(RectF(4f, 13.5f, 10.5f, 20f), 1.8f, 1.8f, stroke)
                canvas.drawRoundRect(RectF(13.5f, 13.5f, 20f, 20f), 1.8f, 1.8f, stroke)
            }
            Kind.SAVE -> {
                path.moveTo(6f, 3f)
                path.lineTo(14f, 3f)
                path.lineTo(18.5f, 7.5f)
                path.lineTo(18.5f, 21f)
                path.lineTo(6f, 21f)
                path.close()
                canvas.drawPath(path, stroke)
                path.reset()
                path.moveTo(14f, 3f)
                path.lineTo(14f, 7.5f)
                path.lineTo(18.5f, 7.5f)
                canvas.drawPath(path, stroke)
                canvas.drawLine(9f, 12.5f, 15.5f, 12.5f, stroke)
                canvas.drawLine(9f, 16.5f, 15.5f, 16.5f, stroke)
            }
            Kind.RESTART -> {
                // Power mark: a ring that is open at the top, with a stroke through the gap.
                canvas.drawArc(RectF(4.5f, 4.5f, 19.5f, 19.5f), -60f, 300f, false, stroke)
                canvas.drawLine(12f, 3f, 12f, 11.5f, stroke)
            }
            Kind.LOGO -> {
                // Same concept as the launcher icon: a fullscreen phone with a masked notch.
                stroke.strokeWidth = 1.3f
                canvas.drawRoundRect(RectF(6.2f, 1.8f, 17.8f, 22.2f), 3.4f, 3.4f, stroke)
                stroke.strokeWidth = 1f
                canvas.drawRoundRect(RectF(8.2f, 3.8f, 15.8f, 20.2f), 2.2f, 2.2f, stroke)
                canvas.drawCircle(12f, 6.1f, 0.9f, fill)
                stroke.strokeWidth = 1.8f
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        stroke.alpha = alpha
        fill.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        stroke.colorFilter = colorFilter
        fill.colorFilter = colorFilter
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Default banner backdrop. Mostly black, so most pixels stay off on an OLED panel. It draws no
 * device: the device frame is a separate view that stays in the same place for every style.
 */
internal class HeroDrawable(
    private val accent: Int,
    private val density: Float,
    private val style: BannerStyle,
) : Drawable() {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.drawColor(Color.BLACK)
        when (style) {
            BannerStyle.WAVES -> {
                wave(canvas, w, h, 0.62f, 0.18f, 0x12)
                wave(canvas, w, h, 0.74f, 0.14f, 0x1C)
                wave(canvas, w, h, 0.86f, 0.10f, 0x28)
            }
            BannerStyle.GRID -> grid(canvas, w, h)
            BannerStyle.PLAIN -> Unit
        }
        // One thin accent line along the bottom edge, as the emphasis mark.
        fill.color = Color.argb(0x90, Color.red(accent), Color.green(accent), Color.blue(accent))
        canvas.drawRect(0f, h - 1.5f * density, w, h, fill)
        canvas.restore()
    }

    private fun grid(canvas: Canvas, w: Float, h: Float) {
        val step = 26f * density
        line.strokeWidth = 1f * density
        line.color = Color.argb(0x14, 255, 255, 255)
        var x = 0f
        while (x <= w) {
            canvas.drawLine(x, 0f, x, h, line)
            x += step
        }
        var y = 0f
        while (y <= h) {
            canvas.drawLine(0f, y, w, y, line)
            y += step
        }
        // Fade the grid out toward the left, where the text sits.
        fill.shader = LinearGradient(0f, 0f, w * 0.7f, 0f, Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, fill)
        fill.shader = null
    }

    private fun wave(canvas: Canvas, w: Float, h: Float, base: Float, amp: Float, alpha: Int) {
        path.reset()
        path.moveTo(0f, h * base)
        path.cubicTo(w * 0.25f, h * (base - amp), w * 0.45f, h * (base + amp), w * 0.7f, h * (base - amp * 0.4f))
        path.cubicTo(w * 0.85f, h * (base - amp * 0.9f), w * 0.95f, h * (base + amp * 0.2f), w, h * (base - amp * 0.2f))
        line.color = Color.argb(alpha + 0x20, 255, 255, 255)
        line.strokeWidth = 1f * density
        canvas.drawPath(path, line)
        path.lineTo(w, h)
        path.lineTo(0f, h)
        path.close()
        fill.color = Color.argb(alpha, 255, 255, 255)
        canvas.drawPath(path, fill)
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

/** Decodes and stores the banner and logo that the user picks through the file picker. */
internal object ImageStore {

    /** Decodes [uri] down to at most [maxSide] pixels on its longest side. Returns null on failure. */
    fun decode(resolver: ContentResolver, uri: Uri, maxSide: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            if (raw == null) null else upright(resolver, uri, scaleDown(raw, maxSide))
        }
    } catch (_: Throwable) {
        null
    }

    private fun scaleDown(src: Bitmap, maxSide: Int): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxSide) return src
        val ratio = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(
            src,
            max(1, (src.width * ratio).toInt()),
            max(1, (src.height * ratio).toInt()),
            true,
        )
    }

    private fun upright(resolver: ContentResolver, uri: Uri, src: Bitmap): Bitmap {
        val degrees = try {
            resolver.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (_: Throwable) {
            0f
        }
        if (degrees == 0f) return src
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    /** Center-crops to a square of [side] pixels. */
    fun squareCrop(src: Bitmap, side: Int): Bitmap {
        val edge = min(src.width, src.height)
        val x = (src.width - edge) / 2
        val y = (src.height - edge) / 2
        val cropped = Bitmap.createBitmap(src, x, y, edge, edge)
        return if (edge == side) cropped else Bitmap.createScaledBitmap(cropped, side, side, true)
    }

    /** Writes through a temporary file so a failed write never destroys the previous image. */
    fun save(bitmap: Bitmap, target: File, format: Bitmap.CompressFormat): Boolean = try {
        val temp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(temp).use { bitmap.compress(format, 90, it) }
        target.delete()
        temp.renameTo(target)
    } catch (_: Throwable) {
        false
    }

    fun load(file: File): Bitmap? = try {
        if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
    } catch (_: Throwable) {
        null
    }
}
