package com.voicelauncher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.ColorFilter
import android.graphics.drawable.Drawable

/**
 * Chamfered Stark-HUD card panel with subtle cyan border, glowing corner brackets,
 * and top-right calibration ticks.
 */
class HudPanelDrawable(
    private val cornerCutPx: Float = 28f,
    private val fillColor: Int = Color.parseColor("#D8081624"),
    private val borderColor: Int = Color.parseColor("#6600D4FF"),
    private val accentColor: Int = Color.parseColor("#FF00E5FF"),
    private val strokePx: Float = 2.5f
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
        color = borderColor
    }

    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx * 1.6f
        strokeCap = Paint.Cap.ROUND
        color = accentColor
    }

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.parseColor("#8800E5FF")
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val inset = strokePx + 2f
        val left = b.left + inset
        val top = b.top + inset
        val right = b.right - inset
        val bottom = b.bottom - inset
        val c = cornerCutPx.coerceAtMost((right - left) * 0.15f).coerceAtMost((bottom - top) * 0.15f)

        val path = Path().apply {
            moveTo(left + c, top)
            lineTo(right - c, top)
            lineTo(right, top + c)
            lineTo(right, bottom - c)
            lineTo(right - c, bottom)
            lineTo(left + c, bottom)
            lineTo(left, bottom - c)
            lineTo(left, top + c)
            close()
        }

        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, borderPaint)

        // Glowing corner brackets
        val arm = c * 1.35f
        val bracket = Path().apply {
            // Top-left
            moveTo(left, top + arm)
            lineTo(left, top + c)
            lineTo(left + c, top)
            lineTo(left + arm, top)
            // Top-right
            moveTo(right - arm, top)
            lineTo(right - c, top)
            lineTo(right, top + c)
            lineTo(right, top + arm)
            // Bottom-right
            moveTo(right, bottom - arm)
            lineTo(right, bottom - c)
            lineTo(right - c, bottom)
            lineTo(right - arm, bottom)
            // Bottom-left
            moveTo(left + arm, bottom)
            lineTo(left + c, bottom)
            lineTo(left, bottom - c)
            lineTo(left, bottom - arm)
        }
        canvas.drawPath(bracket, accentPaint)

        // Small top-right tech ticks
        val txStart = right - c - 56f
        if (txStart > left + c + 40f) {
            for (i in 0 until 5) {
                val x = txStart + i * 9f
                canvas.drawLine(x, top + 6f, x, top + 14f, tickPaint)
            }
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        borderPaint.alpha = alpha
        accentPaint.alpha = alpha
        tickPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        borderPaint.colorFilter = colorFilter
        accentPaint.colorFilter = colorFilter
        tickPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Chamfered primary (cyan gradient) or secondary (dark-steel) Stark-HUD button.
 */
class HudButtonDrawable(
    private val primary: Boolean = false,
    private val activeDanger: Boolean = false,
    private val cornerCutPx: Float = 16f
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = if (primary || activeDanger) 3f else 2f
        color = when {
            activeDanger -> Color.parseColor("#FFFF6B6B")
            primary -> Color.parseColor("#FF7CF3FF")
            else -> Color.parseColor("#8800C8EE")
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val inset = 3f
        val left = b.left + inset
        val top = b.top + inset
        val right = b.right - inset
        val bottom = b.bottom - inset
        val c = cornerCutPx.coerceAtMost((bottom - top) * 0.36f)

        fillPaint.shader = when {
            activeDanger -> LinearGradient(
                left, top, right, bottom,
                intArrayOf(Color.parseColor("#CC7F1D1D"), Color.parseColor("#EEB91C1C")),
                null,
                Shader.TileMode.CLAMP
            )
            primary -> LinearGradient(
                left, top, right, bottom,
                intArrayOf(Color.parseColor("#FF0A6C8F"), Color.parseColor("#FF00B8D9"), Color.parseColor("#FF0A6C8F")),
                null,
                Shader.TileMode.CLAMP
            )
            else -> LinearGradient(
                left, top, left, bottom,
                intArrayOf(Color.parseColor("#E6162636"), Color.parseColor("#E60B1622")),
                null,
                Shader.TileMode.CLAMP
            )
        }

        val path = Path().apply {
            moveTo(left + c, top)
            lineTo(right - c, top)
            lineTo(right, top + c)
            lineTo(right, bottom - c)
            lineTo(right - c, bottom)
            lineTo(left + c, bottom)
            lineTo(left, bottom - c)
            lineTo(left, top + c)
            close()
        }

        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, borderPaint)
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        borderPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        borderPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Floating Stark-HUD Voice Interaction Protocol card:
 * dark translucent glass, glowing double cyan border, chamfered corner brackets,
 * and bright top/bottom center laser flares matching the listening mockup.
 */
class ProtocolCardDrawable(
    private val cornerCutPx: Float = 44f
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val outerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 18f
        color = Color.parseColor("#2B00D8FF")
    }

    private val midGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 7f
        color = Color.parseColor("#6600E5FF")
    }

    private val crispBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f
        color = Color.parseColor("#D872F2FF")
    }

    private val innerBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
        color = Color.parseColor("#5500D0FF")
    }

    private val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#EE7BF4FF")
    }

    private val flarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val inset = 22f
        val left = b.left + inset
        val top = b.top + inset
        val right = b.right - inset
        val bottom = b.bottom - inset
        val c = cornerCutPx.coerceAtMost((right - left) * 0.14f).coerceAtMost((bottom - top) * 0.14f)

        fillPaint.shader = LinearGradient(
            left, top, right, bottom,
            intArrayOf(
                Color.parseColor("#EB061322"),
                Color.parseColor("#F00C1E31"),
                Color.parseColor("#EB071423")
            ),
            null,
            Shader.TileMode.CLAMP
        )

        val outerPath = buildChamferPath(left, top, right, bottom, c)
        val innerPath = buildChamferPath(left + 12f, top + 12f, right - 12f, bottom - 12f, (c - 8f).coerceAtLeast(12f))

        // Layered glow + glass fill + double border
        canvas.drawPath(outerPath, outerGlowPaint)
        canvas.drawPath(outerPath, fillPaint)
        canvas.drawPath(outerPath, midGlowPaint)
        canvas.drawPath(outerPath, crispBorderPaint)
        canvas.drawPath(innerPath, innerBorderPaint)

        // Heavy chamfered corner brackets
        val arm = c * 1.45f
        val bracket = Path().apply {
            // Top-left
            moveTo(left - 1f, top + arm)
            lineTo(left - 1f, top + c)
            lineTo(left + c, top - 1f)
            lineTo(left + arm, top - 1f)
            // Top-right
            moveTo(right - arm, top - 1f)
            lineTo(right - c, top - 1f)
            lineTo(right + 1f, top + c)
            lineTo(right + 1f, top + arm)
            // Bottom-right
            moveTo(right + 1f, bottom - arm)
            lineTo(right + 1f, bottom - c)
            lineTo(right - c, bottom + 1f)
            lineTo(right - arm, bottom + 1f)
            // Bottom-left
            moveTo(left + arm, bottom + 1f)
            lineTo(left + c, bottom + 1f)
            lineTo(left - 1f, bottom - c)
            lineTo(left - 1f, bottom - arm)
        }
        canvas.drawPath(bracket, bracketPaint)

        // Top & bottom center laser flares
        val cx = (left + right) / 2f
        val flareHalf = ((right - left) * 0.28f).coerceAtLeast(90f)
        drawCenterFlare(canvas, cx, top, flareHalf)
        drawCenterFlare(canvas, cx, bottom, flareHalf)

        // Left & right mid edge subtle vertical glow highlights
        val cy = (top + bottom) / 2f
        val vHalf = ((bottom - top) * 0.16f).coerceAtLeast(50f)
        flarePaint.strokeWidth = 10f
        flarePaint.shader = LinearGradient(
            left, cy - vHalf, left, cy + vHalf,
            intArrayOf(Color.TRANSPARENT, Color.parseColor("#8800E5FF"), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawLine(left, cy - vHalf, left, cy + vHalf, flarePaint)

        flarePaint.shader = LinearGradient(
            right, cy - vHalf, right, cy + vHalf,
            intArrayOf(Color.TRANSPARENT, Color.parseColor("#8800E5FF"), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawLine(right, cy - vHalf, right, cy + vHalf, flarePaint)
        flarePaint.shader = null
        rect.set(left, top, right, bottom)
    }

    private fun drawCenterFlare(canvas: Canvas, cx: Float, y: Float, halfWidth: Float) {
        flarePaint.strokeWidth = 16f
        flarePaint.shader = LinearGradient(
            cx - halfWidth, y, cx + halfWidth, y,
            intArrayOf(
                Color.TRANSPARENT,
                Color.parseColor("#5500D8FF"),
                Color.parseColor("#CC7DF6FF"),
                Color.parseColor("#5500D8FF"),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.28f, 0.5f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawLine(cx - halfWidth, y, cx + halfWidth, y, flarePaint)

        flarePaint.strokeWidth = 4f
        flarePaint.shader = LinearGradient(
            cx - halfWidth * 0.55f, y, cx + halfWidth * 0.55f, y,
            intArrayOf(
                Color.TRANSPARENT,
                Color.parseColor("#FFFFFFFF"),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawLine(cx - halfWidth * 0.55f, y, cx + halfWidth * 0.55f, y, flarePaint)
    }

    private fun buildChamferPath(left: Float, top: Float, right: Float, bottom: Float, c: Float): Path =
        Path().apply {
            moveTo(left + c, top)
            lineTo(right - c, top)
            lineTo(right, top + c)
            lineTo(right, bottom - c)
            lineTo(right - c, bottom)
            lineTo(left + c, bottom)
            lineTo(left, bottom - c)
            lineTo(left, top + c)
            close()
        }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        outerGlowPaint.alpha = alpha
        midGlowPaint.alpha = alpha
        crispBorderPaint.alpha = alpha
        innerBorderPaint.alpha = alpha
        bracketPaint.alpha = alpha
        flarePaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        crispBorderPaint.colorFilter = colorFilter
        bracketPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
