package com.voicelauncher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Chamfered Stark-HUD panel drawable matching the Setup screen mockup:
 * angled corners, dark slate fill, subtle cyan rim, and glowing corner brackets.
 */
class HudPanelDrawable(
    private val density: Float,
    private val fillColor: Int = Color.argb(232, 13, 27, 42),
    private val borderColor: Int = Color.argb(185, 38, 102, 146),
    private val accentColor: Int = Color.argb(235, 72, 202, 255),
    private val chamferDp: Float = 14f,
    private val showBrackets: Boolean = true
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
        color = borderColor
    }
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        strokeCap = Paint.Cap.SQUARE
        color = accentColor
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(165, 110, 210, 255)
    }
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val pad = 2f * density
        val l = b.left + pad
        val t = b.top + pad
        val r = b.right - pad
        val bt = b.bottom - pad
        val c = chamferDp * density

        path.reset()
        path.moveTo(l + c, t)
        path.lineTo(r - c, t)
        path.lineTo(r, t + c)
        path.lineTo(r, bt - c)
        path.lineTo(r - c, bt)
        path.lineTo(l + c, bt)
        path.lineTo(l, bt - c)
        path.lineTo(l, t + c)
        path.close()

        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, borderPaint)

        if (showBrackets) {
            val leg = 18f * density
            // Top-left cyan bracket
            canvas.drawLine(l, t + c + leg, l, t + c, accentPaint)
            canvas.drawLine(l, t + c, l + c, t, accentPaint)
            canvas.drawLine(l + c, t, l + c + leg, t, accentPaint)

            // Top-right cyan bracket
            canvas.drawLine(r - c - leg, t, r - c, t, accentPaint)
            canvas.drawLine(r - c, t, r, t + c, accentPaint)
            canvas.drawLine(r, t + c, r, t + c + leg, accentPaint)

            // Bottom-left cyan bracket
            canvas.drawLine(l, bt - c - leg, l, bt - c, accentPaint)
            canvas.drawLine(l, bt - c, l + c, bt, accentPaint)
            canvas.drawLine(l + c, bt, l + c + leg, bt, accentPaint)

            // Bottom-right cyan bracket
            canvas.drawLine(r - c - leg, bt, r - c, bt, accentPaint)
            canvas.drawLine(r - c, bt, r, bt - c, accentPaint)
            canvas.drawLine(r, bt - c, r, bt - c - leg, accentPaint)

            // Subtle top-right HUD tick marks
            val tickTop = t + 4.5f * density
            for (i in 0 until 4) {
                val tx = r - c - 26f * density - i * 6f * density
                canvas.drawRect(tx, tickTop, tx + 3.2f * density, tickTop + 2.5f * density, tickPaint)
            }
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Chamfered HUD button with optional glowing cyan gradient fill.
 */
class HudButtonDrawable(
    private val density: Float,
    private val primary: Boolean
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = if (primary) 1.5f * density else 1.2f * density
        color = if (primary) Color.argb(235, 130, 230, 255) else Color.argb(190, 58, 108, 146)
    }
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val pad = 1f * density
        val l = b.left + pad
        val t = b.top + pad
        val r = b.right - pad
        val bt = b.bottom - pad
        val c = 8f * density

        path.reset()
        path.moveTo(l + c, t)
        path.lineTo(r - c, t)
        path.lineTo(r, t + c)
        path.lineTo(r, bt - c)
        path.lineTo(r - c, bt)
        path.lineTo(l + c, bt)
        path.lineTo(l, bt - c)
        path.lineTo(l, t + c)
        path.close()

        fillPaint.shader = if (primary) {
            LinearGradient(
                l, t, r, bt,
                intArrayOf(Color.rgb(32, 118, 178), Color.rgb(44, 186, 238)),
                null,
                Shader.TileMode.CLAMP
            )
        } else {
            LinearGradient(
                l, t, l, bt,
                intArrayOf(Color.rgb(22, 42, 64), Color.rgb(13, 27, 43)),
                null,
                Shader.TileMode.CLAMP
            )
        }

        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, borderPaint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
