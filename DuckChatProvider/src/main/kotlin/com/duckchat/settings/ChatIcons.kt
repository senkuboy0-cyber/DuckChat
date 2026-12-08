package com.duckchat.settings

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Line icons drawn with Canvas on a 24x24 grid: no XML vectors, no font
 * glyphs. Stroke style: 2px round caps.
 *
 * The intrinsic size must be reported or wrap_content ImageViews collapse to
 * their padding and the button becomes invisible.
 */
class IconDrawable(private val kind: Kind, color: Int = Color.WHITE) : Drawable() {

    enum class Kind { BACK, SEND, STOP, ATTACH, NEW_CHAT, CHEVRON_DOWN, THINK }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2f
        this.color = color
    }

    private val path = Path()
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        canvas.save()
        canvas.translate(b.left + (b.width() - 24f * s) / 2f, b.top + (b.height() - 24f * s) / 2f)
        canvas.scale(s, s)
        when (kind) {
            Kind.BACK -> {
                path.reset()
                path.moveTo(15f, 5f)
                path.lineTo(8f, 12f)
                path.lineTo(15f, 19f)
                canvas.drawPath(path, paint)
            }
            Kind.SEND -> {
                // paper plane
                path.reset()
                path.moveTo(3f, 11.5f)
                path.lineTo(21f, 3.5f)
                path.lineTo(14f, 21f)
                path.lineTo(11f, 13.5f)
                path.close()
                canvas.drawPath(path, paint)
            }
            Kind.STOP -> {
                paint.style = Paint.Style.FILL
                rect.set(7f, 7f, 17f, 17f)
                canvas.drawRoundRect(rect, 2.5f, 2.5f, paint)
                paint.style = Paint.Style.STROKE
            }
            Kind.ATTACH -> {
                // paperclip
                path.reset()
                path.moveTo(17.5f, 7f)
                path.lineTo(9.8f, 14.7f)
                canvas.drawPath(path, paint)
                path.reset()
                rect.set(5.5f, 8.5f, 13.2f, 16.2f)
                canvas.drawArc(rect, 90f, 180f, false, paint)
                path.reset()
                path.moveTo(9.8f, 12f)
                path.lineTo(16f, 5.8f)
                canvas.drawPath(path, paint)
                path.reset()
                rect.set(13.5f, 3.3f, 20.7f, 10.5f)
                canvas.drawArc(rect, 180f, -180f, false, paint)
            }
            Kind.NEW_CHAT -> {
                // message with plus
                path.reset()
                path.moveTo(4f, 6f)
                path.lineTo(4f, 16f)
                path.lineTo(12f, 16f)
                path.lineTo(15f, 19.5f)
                path.lineTo(15f, 16f)
                path.lineTo(16f, 16f)
                path.lineTo(16f, 12.5f)
                canvas.drawPath(path, paint)
                path.reset()
                path.moveTo(19.5f, 9f)
                path.lineTo(19.5f, 13f)
                canvas.drawPath(path, paint)
                path.reset()
                path.moveTo(17.5f, 11f)
                path.lineTo(21.5f, 11f)
                canvas.drawPath(path, paint)
            }
            Kind.CHEVRON_DOWN -> {
                path.reset()
                path.moveTo(6f, 9.5f)
                path.lineTo(12f, 15.5f)
                path.lineTo(18f, 9.5f)
                canvas.drawPath(path, paint)
            }
            Kind.THINK -> {
                // thought bubble outline
                path.reset()
                rect.set(3.5f, 5f, 20.5f, 15.5f)
                canvas.drawRoundRect(rect, 5f, 5f, paint)
                canvas.drawCircle(9f, 19f, 1.6f, paint)
                canvas.drawCircle(12.5f, 21f, 1.1f, paint)
                canvas.drawCircle(15.5f, 22f, 0.7f, paint)
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int = 24

    override fun getIntrinsicHeight(): Int = 24
}
