package com.voicelauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Subtle dark tech/blueprint grid backdrop with faint octagon rings and side cyan rail accents
 * matching the Chat v2 and Setup v2 HUD mockups.
 */
class HudTechGridBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = Color.parseColor("#1100C8FF")
    }
    private val waterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
        color = Color.parseColor("#1800D8FF")
    }
    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f
        color = Color.parseColor("#5500D8FF")
    }
    private val railGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 10f
        color = Color.parseColor("#1C00D8FF")
    }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        bgPaint.shader = RadialGradient(
            w / 2f, h * 0.24f, h * 0.85f,
            intArrayOf(
                Color.parseColor("#0A1D30"),
                Color.parseColor("#050D17"),
                Color.parseColor("#02070D")
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val step = 54f
        var x = 0f
        while (x < w) {
            canvas.drawLine(x, 0f, x, h, gridPaint)
            x += step
        }
        var y = 0f
        while (y < h) {
            canvas.drawLine(0f, y, w, y, gridPaint)
            y += step
        }

        // Faint octagonal reactor watermark in lower center
        val cx = w / 2f
        val cy = h * 0.68f
        drawOctagon(canvas, cx, cy, w * 0.34f)
        drawOctagon(canvas, cx, cy, w * 0.22f)
        canvas.drawLine(cx, cy - w * 0.42f, cx, cy + w * 0.42f, gridPaint)
        canvas.drawLine(cx - w * 0.42f, cy, cx + w * 0.42f, cy, gridPaint)

        // Subtle vertical cyan HUD side rails
        val inset = 10f
        canvas.drawLine(inset, h * 0.16f, inset, h * 0.84f, railGlowPaint)
        canvas.drawLine(inset, h * 0.16f, inset, h * 0.84f, railPaint)
        canvas.drawLine(w - inset, h * 0.16f, w - inset, h * 0.84f, railGlowPaint)
        canvas.drawLine(w - inset, h * 0.16f, w - inset, h * 0.84f, railPaint)
    }

    private fun drawOctagon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        path.reset()
        for (i in 0 until 8) {
            val a = Math.toRadians(22.5 + i * 45.0)
            val px = cx + cos(a).toFloat() * r
            val py = cy + sin(a).toFloat() * r
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        canvas.drawPath(path, waterPaint)
    }
}

/**
 * Compact circular arc-reactor badge with glowing 'J' for the top-left header.
 */
class MiniJBadgeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFF0FDFF")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
    private val oval = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) * 0.44f

        glowPaint.shader = RadialGradient(
            cx, cy, r * 1.15f,
            intArrayOf(Color.parseColor("#6600D8FF"), Color.parseColor("#220088CC"), Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * 1.15f, glowPaint)

        // Outer ticks
        ringPaint.color = Color.parseColor("#9900E5FF")
        ringPaint.strokeWidth = 1.6f
        for (i in 0 until 16) {
            val a = Math.toRadians(i * 22.5)
            val l = if (i % 4 == 0) r * 0.14f else r * 0.08f
            canvas.drawLine(
                cx + cos(a).toFloat() * (r - l),
                cy + sin(a).toFloat() * (r - l),
                cx + cos(a).toFloat() * r,
                cy + sin(a).toFloat() * r,
                ringPaint
            )
        }

        // Dual inner ring
        ringPaint.color = Color.parseColor("#EE3DE6FF")
        ringPaint.strokeWidth = (r * 0.11f).coerceAtLeast(2.2f)
        oval.set(cx - r * 0.72f, cy - r * 0.72f, cx + r * 0.72f, cy + r * 0.72f)
        canvas.drawCircle(cx, cy, r * 0.72f, ringPaint)

        ringPaint.color = Color.parseColor("#AA00B8FF")
        ringPaint.strokeWidth = 1.4f
        canvas.drawCircle(cx, cy, r * 0.56f, ringPaint)

        textPaint.textSize = r * 0.96f
        val fm = textPaint.fontMetrics
        canvas.drawText("J", cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
    }
}

/**
 * Chamfered cyan frame with amber lower corner bevels for the Chat v2 Hero card.
 */
class HeroReactorFrameDrawable(private val density: Float) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f * density
        color = Color.parseColor("#2A00D8FF")
    }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = Color.parseColor("#CC3DE6FF")
    }
    private val amber = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * density
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#EEFFB74D")
    }
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val p = 4f * density
        val l = b.left + p
        val t = b.top + p
        val r = b.right - p
        val bt = b.bottom - p
        val c = 26f * density

        fill.shader = RadialGradient(
            (l + r) / 2f, (t + bt) / 2f, (r - l) * 0.55f,
            intArrayOf(Color.parseColor("#CC071E33"), Color.parseColor("#EE030C16")),
            null,
            Shader.TileMode.CLAMP
        )

        path.reset()
        path.moveTo(l + c, t); path.lineTo(r - c, t); path.lineTo(r, t + c)
        path.lineTo(r, bt - c); path.lineTo(r - c, bt); path.lineTo(l + c, bt)
        path.lineTo(l, bt - c); path.lineTo(l, t + c); path.close()

        canvas.drawPath(path, glow)
        canvas.drawPath(path, fill)
        canvas.drawPath(path, border)

        // Amber lower corner bevel accents matching mockup 66008.png
        canvas.drawLine(l, bt - c - 10f * density, l + c * 0.72f, bt - c * 0.25f, amber)
        canvas.drawLine(r, bt - c - 10f * density, r - c * 0.72f, bt - c * 0.25f, amber)
    }

    override fun setAlpha(alpha: Int) { border.alpha = alpha; fill.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { border.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Glowing circular cyan ring with minimalist two-eye bot face for assistant bubbles (66008.png).
 */
class BotAvatarBadgeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val oval = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) * 0.42f

        fill.shader = RadialGradient(
            cx, cy, r * 1.15f,
            intArrayOf(Color.parseColor("#5500D8FF"), Color.parseColor("#220088CC"), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * 1.15f, fill)
        fill.shader = null

        fill.color = Color.parseColor("#EE041526")
        canvas.drawCircle(cx, cy, r * 0.85f, fill)

        ring.color = Color.parseColor("#EE3DE6FF")
        ring.strokeWidth = (r * 0.12f).coerceAtLeast(2.4f)
        canvas.drawCircle(cx, cy, r * 0.85f, ring)

        ring.color = Color.parseColor("#BB7AF6FF")
        ring.strokeWidth = (r * 0.06f).coerceAtLeast(1.4f)
        oval.set(cx - r * 0.65f, cy - r * 0.65f, cx + r * 0.65f, cy + r * 0.65f)
        canvas.drawArc(oval, -20f, 110f, false, ring)
        canvas.drawArc(oval, 160f, 110f, false, ring)

        // Two bright cyan eyes
        fill.color = Color.parseColor("#FF7AF6FF")
        canvas.drawCircle(cx - r * 0.24f, cy, r * 0.11f, fill)
        canvas.drawCircle(cx + r * 0.24f, cy, r * 0.11f, fill)
    }
}

/**
 * Chamfered glowing cyan chat bubble frame (66008.png).
 */
class HudBubbleDrawable(
    private val density: Float,
    private val isUser: Boolean = false
) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f * density
        color = if (isUser) Color.parseColor("#2400B8FF") else Color.parseColor("#3200D8FF")
    }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = if (isUser) Color.parseColor("#BB3F92C4") else Color.parseColor("#EE2FD4FF")
    }
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val p = 2f * density
        val l = b.left + p
        val t = b.top + p
        val r = b.right - p
        val bt = b.bottom - p
        val c = 12f * density

        fill.shader = LinearGradient(
            l, t, r, bt,
            if (isUser) intArrayOf(Color.parseColor("#E6162D42"), Color.parseColor("#E60F2233"))
            else intArrayOf(Color.parseColor("#EA061829"), Color.parseColor("#EA0A2236")),
            null,
            Shader.TileMode.CLAMP
        )

        path.reset()
        path.moveTo(l + c, t); path.lineTo(r - c, t); path.lineTo(r, t + c)
        path.lineTo(r, bt - c); path.lineTo(r - c, bt); path.lineTo(l + c, bt)
        path.lineTo(l, bt - c); path.lineTo(l, t + c); path.close()

        canvas.drawPath(path, glow)
        canvas.drawPath(path, fill)
        canvas.drawPath(path, border)
    }

    override fun setAlpha(alpha: Int) { border.alpha = alpha; fill.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { border.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Chamfered HUD tab button (active glowing cyan vs inactive dark slate).
 */
class HudTabDrawable(
    private val density: Float,
    private val active: Boolean
) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f * density
        color = if (active) Color.parseColor("#4400E5FF") else Color.TRANSPARENT
    }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = if (active) 1.6f * density else 1f * density
        color = if (active) Color.parseColor("#FF78F4FF") else Color.parseColor("#772C5E7E")
    }
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val p = 2f * density
        val l = b.left + p
        val t = b.top + p
        val r = b.right - p
        val bt = b.bottom - p
        val c = (bt - t) * 0.30f

        fill.shader = LinearGradient(
            l, t, r, bt,
            if (active) intArrayOf(Color.parseColor("#EE0A3E63"), Color.parseColor("#EE0D628A"))
            else intArrayOf(Color.parseColor("#CC071522"), Color.parseColor("#CC0B1E30")),
            null,
            Shader.TileMode.CLAMP
        )

        path.reset()
        path.moveTo(l + c, t); path.lineTo(r - c, t); path.lineTo(r, (t + bt) / 2f)
        path.lineTo(r - c, bt); path.lineTo(l + c, bt); path.lineTo(l, (t + bt) / 2f); path.close()

        if (active) canvas.drawPath(path, glow)
        canvas.drawPath(path, fill)
        canvas.drawPath(path, border)
    }

    override fun setAlpha(alpha: Int) { border.alpha = alpha; fill.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { border.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Glowing HUD capsule composer plate matching 66008.png.
 */
class HudComposerDockDrawable(private val density: Float) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f * density
        color = Color.parseColor("#3300D8FF")
    }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = Color.parseColor("#EE3AD8FF")
    }
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val p = 2.5f * density
        rect.set(b.left + p, b.top + p, b.right - p, b.bottom - p)
        val rad = rect.height() * 0.48f
        fill.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(Color.parseColor("#EE041322"), Color.parseColor("#EE071E33")),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, rad, rad, glow)
        canvas.drawRoundRect(rect, rad, rad, fill)
        canvas.drawRoundRect(rect, rad, rad, border)
    }

    override fun setAlpha(alpha: Int) { border.alpha = alpha; fill.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { border.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Double-ring glowing cyan circular send button matching 66008.png.
 */
class HudSendRingDrawable(private val density: Float) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#EE062036")
    }
    private val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.parseColor("#EE46E6FF")
    }
    private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
        color = Color.parseColor("#9900B8FF")
    }

    override fun draw(canvas: Canvas) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val r = min(bounds.width(), bounds.height()) / 2f - 2f * density
        canvas.drawCircle(cx, cy, r, fill)
        canvas.drawCircle(cx, cy, r, outer)
        canvas.drawCircle(cx, cy, r * 0.78f, inner)
    }

    override fun setAlpha(alpha: Int) { outer.alpha = alpha; fill.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { outer.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Small glowing cyan 5-bar waveform icon for the left side of the Chat composer (66008.png).
 */
class ComposerWaveformIconView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF4CEBFF")
        strokeCap = Paint.Cap.ROUND
    }
    private val heights = floatArrayOf(0.28f, 0.56f, 0.92f, 0.58f, 0.30f)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val step = w / heights.size
        paint.strokeWidth = (step * 0.42f).coerceIn(2.5f, 5.5f)
        val cy = h / 2f
        for (i in heights.indices) {
            val x = step * (i + 0.5f)
            val half = h * 0.40f * heights[i]
            canvas.drawLine(x, cy - half, x, cy + half, paint)
        }
    }
}
