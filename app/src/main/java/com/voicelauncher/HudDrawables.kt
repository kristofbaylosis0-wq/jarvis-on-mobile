package com.voicelauncher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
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

        val arm = c * 1.35f
        val bracket = Path().apply {
            moveTo(left, top + arm)
            lineTo(left, top + c)
            lineTo(left + c, top)
            lineTo(left + arm, top)
            moveTo(right - arm, top)
            lineTo(right - c, top)
            lineTo(right, top + c)
            lineTo(right, top + arm)
            moveTo(right, bottom - arm)
            lineTo(right, bottom - c)
            lineTo(right - c, bottom)
            lineTo(right - arm, bottom)
            moveTo(left + arm, bottom)
            lineTo(left + c, bottom)
            lineTo(left, bottom - c)
            lineTo(left, bottom - arm)
        }
        canvas.drawPath(bracket, accentPaint)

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
 * Parameter order: (cornerCutPx, primary, activeDanger) to match MainActivity callers.
 */
class HudButtonDrawable(
    private val cornerCutPx: Float = 16f,
    private val primary: Boolean = false,
    private val activeDanger: Boolean = false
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
 * HUD v2.1 listening card closely matching the cyan + amber reactor mockup:
 * - Deep dark translucent glass with subtle internal cyan radial core glow
 * - Stepped double-layer notched chamfered frame + layered neon cyan bloom
 * - Bold cyan corner bevel brackets + crisp top/bottom center laser flares
 * - Amber/gold vertical side rail accents + diagonal lower corner highlights
 * - Slanted cyan header hash bars flanking "JARVIS • LISTENING"
 */
class ProtocolCardDrawable(
    private val cornerCutPx: Float = 44f
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val radialGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val outerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 26f
        color = Color.parseColor("#2E00D8FF")
    }

    private val midGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 10f
        color = Color.parseColor("#7000E5FF")
    }

    private val crispBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
        color = Color.parseColor("#FF78F4FF")
    }

    private val innerBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        color = Color.parseColor("#7A00D8FF")
    }

    private val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#FF80F6FF")
    }

    private val amberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#FFFFB74D")
    }

    private val amberGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 18f
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#44FFA726")
    }

    private val hashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.6f
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#CC00E5FF")
    }

    private val flarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val inset = 22f
        val left = b.left + inset
        val top = b.top + inset
        val right = b.right - inset
        val bottom = b.bottom - inset
        val w = right - left
        val h = bottom - top
        val c = cornerCutPx.coerceAtMost(w * 0.14f).coerceAtMost(h * 0.14f)
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f

        fillPaint.shader = LinearGradient(
            left, top, right, bottom,
            intArrayOf(
                Color.parseColor("#F4020A14"),
                Color.parseColor("#F7061524"),
                Color.parseColor("#F4020A14")
            ),
            null,
            Shader.TileMode.CLAMP
        )

        val outerPath = buildNotchedChamferPath(left, top, right, bottom, c, notchDepth = 16f)
        val innerPath = buildNotchedChamferPath(
            left + 14f,
            top + 14f,
            right - 14f,
            bottom - 14f,
            (c - 10f).coerceAtLeast(14f),
            notchDepth = 10f
        )

        canvas.drawPath(outerPath, outerGlowPaint)
        canvas.drawPath(outerPath, fillPaint)

        // Subtle cyan inner reactor atmosphere behind the J emblem
        canvas.save()
        canvas.clipPath(outerPath)
        radialGlowPaint.shader = RadialGradient(
            cx, cy - h * 0.04f, (w * 0.52f).coerceAtLeast(120f),
            intArrayOf(
                Color.parseColor("#3300C8FF"),
                Color.parseColor("#140088CC"),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(left, top, right, bottom, radialGlowPaint)
        canvas.restore()
        radialGlowPaint.shader = null

        canvas.drawPath(outerPath, midGlowPaint)
        canvas.drawPath(outerPath, crispBorderPaint)
        canvas.drawPath(innerPath, innerBorderPaint)

        // Bold stepped cyan corner brackets
        val arm = c * 1.15f
        val bracketPath = Path().apply {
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
        canvas.drawPath(bracketPath, outerGlowPaint)
        canvas.drawPath(bracketPath, bracketPaint)

        // Amber/gold vertical mid-side rail accents
        val railHalf = (h * 0.095f).coerceAtLeast(36f)
        canvas.drawLine(left - 1f, cy - railHalf, left - 1f, cy + railHalf, amberGlowPaint)
        canvas.drawLine(left - 1f, cy - railHalf, left - 1f, cy + railHalf, amberPaint)
        canvas.drawLine(right + 1f, cy - railHalf, right + 1f, cy + railHalf, amberGlowPaint)
        canvas.drawLine(right + 1f, cy - railHalf, right + 1f, cy + railHalf, amberPaint)

        // Amber diagonal lower-corner bevel accents
        val bevelLen = c * 0.78f
        canvas.drawLine(left + 4f, bottom - c - bevelLen * 0.28f, left + c * 0.68f, bottom - c * 0.30f, amberGlowPaint)
        canvas.drawLine(left + 4f, bottom - c - bevelLen * 0.28f, left + c * 0.68f, bottom - c * 0.30f, amberPaint)
        canvas.drawLine(right - 4f, bottom - c - bevelLen * 0.28f, right - c * 0.68f, bottom - c * 0.30f, amberGlowPaint)
        canvas.drawLine(right - 4f, bottom - c - bevelLen * 0.28f, right - c * 0.68f, bottom - c * 0.30f, amberPaint)

        // Slanted cyan header hash bars flanking the title (////   \\\\)
        val hashY1 = top + 36f
        val hashY2 = top + 53f
        for (i in 0 until 4) {
            val lx = cx - w * 0.265f - i * 11.5f
            canvas.drawLine(lx, hashY2, lx + 8.5f, hashY1, hashPaint)
            val rx = cx + w * 0.265f + i * 11.5f
            canvas.drawLine(rx, hashY2, rx - 8.5f, hashY1, hashPaint)
        }

        // Top & bottom center cyan-white laser flares
        val flareHalf = (w * 0.25f).coerceAtLeast(86f)
        drawCenterFlare(canvas, cx, top, flareHalf)
        drawCenterFlare(canvas, cx, bottom, flareHalf)
    }

    private fun drawCenterFlare(canvas: Canvas, cx: Float, y: Float, halfWidth: Float) {
        flarePaint.strokeWidth = 17f
        flarePaint.shader = LinearGradient(
            cx - halfWidth, y, cx + halfWidth, y,
            intArrayOf(
                Color.TRANSPARENT,
                Color.parseColor("#6600D8FF"),
                Color.parseColor("#EE88F8FF"),
                Color.parseColor("#6600D8FF"),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.28f, 0.5f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawLine(cx - halfWidth, y, cx + halfWidth, y, flarePaint)

        flarePaint.strokeWidth = 4f
        flarePaint.shader = LinearGradient(
            cx - halfWidth * 0.45f, y, cx + halfWidth * 0.45f, y,
            intArrayOf(Color.TRANSPARENT, Color.WHITE, Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawLine(cx - halfWidth * 0.45f, y, cx + halfWidth * 0.45f, y, flarePaint)
        flarePaint.shader = null
    }

    private fun buildNotchedChamferPath(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        c: Float,
        notchDepth: Float
    ): Path {
        val midX = (left + right) / 2f
        val notchHalf = ((right - left) * 0.20f).coerceAtLeast(52f)
        val stepW = 18f
        return Path().apply {
            moveTo(left + c, top)
            lineTo(midX - notchHalf - stepW, top)
            lineTo(midX - notchHalf, top + notchDepth)
            lineTo(midX + notchHalf, top + notchDepth)
            lineTo(midX + notchHalf + stepW, top)
            lineTo(right - c, top)
            lineTo(right, top + c)
            lineTo(right, bottom - c)
            lineTo(right - c, bottom)
            lineTo(midX + notchHalf + stepW, bottom)
            lineTo(midX + notchHalf, bottom - notchDepth)
            lineTo(midX - notchHalf, bottom - notchDepth)
            lineTo(midX - notchHalf - stepW, bottom)
            lineTo(left + c, bottom)
            lineTo(left, bottom - c)
            lineTo(left, top + c)
            close()
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        radialGlowPaint.alpha = alpha
        outerGlowPaint.alpha = alpha
        midGlowPaint.alpha = alpha
        crispBorderPaint.alpha = alpha
        innerBorderPaint.alpha = alpha
        bracketPaint.alpha = alpha
        amberPaint.alpha = alpha
        amberGlowPaint.alpha = alpha
        hashPaint.alpha = alpha
        flarePaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        crispBorderPaint.colorFilter = colorFilter
        bracketPaint.colorFilter = colorFilter
        amberPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
