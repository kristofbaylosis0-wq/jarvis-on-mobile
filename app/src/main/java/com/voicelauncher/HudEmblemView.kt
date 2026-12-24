package com.voicelauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Glowing holographic cyan HUD emblems for the 4 Setup cards:
 * - MIC: Silent wake listener microphone inside calibration ring
 * - REACTOR_J: Arc-reactor ring with glowing geometric 'J'
 * - BRAIN: Futuristic neural-node brain outline
 * - SHIELD: Security & permissions shield with check mark
 */
class HudEmblemView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class Type { MIC, REACTOR_J, BRAIN, SHIELD }

    var emblemType: Type = Type.MIC
        set(value) {
            field = value
            invalidate()
        }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#6600D8FF")
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#FF66EEFF")
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val oval = RectF()
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) * 0.42f

        // Soft cyan radial halo behind emblem
        fillPaint.shader = RadialGradient(
            cx, cy, r * 1.1f,
            intArrayOf(Color.parseColor("#4400D8FF"), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * 1.1f, fillPaint)
        fillPaint.shader = null

        when (emblemType) {
            Type.MIC -> drawMic(canvas, cx, cy, r)
            Type.REACTOR_J -> drawReactorJ(canvas, cx, cy, r)
            Type.BRAIN -> drawBrain(canvas, cx, cy, r)
            Type.SHIELD -> drawShield(canvas, cx, cy, r)
        }
    }

    private fun drawMic(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        // Outer dashed calibration circle
        glowPaint.strokeWidth = 3f
        linePaint.strokeWidth = 2.2f
        oval.set(cx - r * 0.92f, cy - r * 0.92f, cx + r * 0.92f, cy + r * 0.92f)
        for (i in 0 until 4) {
            canvas.drawArc(oval, i * 90f + 12f, 66f, false, linePaint)
        }

        // Mic capsule
        val mw = r * 0.30f
        val mh = r * 0.46f
        oval.set(cx - mw, cy - mh * 1.05f, cx + mw, cy + mh * 0.25f)
        glowPaint.strokeWidth = 10f
        canvas.drawRoundRect(oval, mw, mw, glowPaint)
        linePaint.strokeWidth = 3.5f
        canvas.drawRoundRect(oval, mw, mw, linePaint)

        // Cradle arc + stand
        oval.set(cx - r * 0.44f, cy - r * 0.28f, cx + r * 0.44f, cy + r * 0.36f)
        glowPaint.strokeWidth = 9f
        canvas.drawArc(oval, 10f, 160f, false, glowPaint)
        canvas.drawArc(oval, 10f, 160f, false, linePaint)

        canvas.drawLine(cx, cy + r * 0.36f, cx, cy + r * 0.62f, glowPaint)
        canvas.drawLine(cx, cy + r * 0.36f, cx, cy + r * 0.62f, linePaint)
        canvas.drawLine(cx - r * 0.24f, cy + r * 0.62f, cx + r * 0.24f, cy + r * 0.62f, linePaint)
    }

    private fun drawReactorJ(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        // Outer tick ring
        linePaint.strokeWidth = 2.2f
        for (i in 0 until 24) {
            val a = Math.toRadians(i * 15.0)
            val len = if (i % 3 == 0) r * 0.14f else r * 0.08f
            canvas.drawLine(
                cx + cos(a).toFloat() * (r * 0.92f - len),
                cy + sin(a).toFloat() * (r * 0.92f - len),
                cx + cos(a).toFloat() * (r * 0.92f),
                cy + sin(a).toFloat() * (r * 0.92f),
                linePaint
            )
        }

        // Segmented glowing arcs
        oval.set(cx - r * 0.72f, cy - r * 0.72f, cx + r * 0.72f, cy + r * 0.72f)
        glowPaint.strokeWidth = 9f
        linePaint.strokeWidth = 3.2f
        for (i in 0 until 3) {
            canvas.drawArc(oval, i * 120f + 10f, 88f, false, glowPaint)
            canvas.drawArc(oval, i * 120f + 10f, 88f, false, linePaint)
        }

        // Bold neon 'J'
        path.reset()
        path.moveTo(cx - r * 0.08f, cy - r * 0.38f)
        path.lineTo(cx + r * 0.28f, cy - r * 0.38f)
        path.moveTo(cx + r * 0.14f, cy - r * 0.38f)
        path.lineTo(cx + r * 0.14f, cy + r * 0.20f)
        path.lineTo(cx - r * 0.04f, cy + r * 0.36f)
        path.lineTo(cx - r * 0.24f, cy + r * 0.24f)
        glowPaint.strokeWidth = 10f
        canvas.drawPath(path, glowPaint)
        linePaint.strokeWidth = 4f
        linePaint.color = Color.parseColor("#FFE8FCFF")
        canvas.drawPath(path, linePaint)
        linePaint.color = Color.parseColor("#FF66EEFF")
    }

    private fun drawBrain(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val left = RectF(cx - r * 0.72f, cy - r * 0.62f, cx + r * 0.02f, cy + r * 0.42f)
        val right = RectF(cx - r * 0.02f, cy - r * 0.62f, cx + r * 0.72f, cy + r * 0.42f)
        glowPaint.strokeWidth = 9f
        linePaint.strokeWidth = 3f
        canvas.drawRoundRect(left, r * 0.34f, r * 0.34f, glowPaint)
        canvas.drawRoundRect(right, r * 0.34f, r * 0.34f, glowPaint)
        canvas.drawRoundRect(left, r * 0.34f, r * 0.34f, linePaint)
        canvas.drawRoundRect(right, r * 0.34f, r * 0.34f, linePaint)

        // Internal neural circuit traces
        linePaint.strokeWidth = 2.2f
        canvas.drawLine(cx - r * 0.44f, cy - r * 0.22f, cx - r * 0.16f, cy - r * 0.08f, linePaint)
        canvas.drawLine(cx - r * 0.40f, cy + r * 0.16f, cx - r * 0.14f, cy + r * 0.04f, linePaint)
        canvas.drawLine(cx + r * 0.44f, cy - r * 0.22f, cx + r * 0.16f, cy - r * 0.08f, linePaint)
        canvas.drawLine(cx + r * 0.40f, cy + r * 0.16f, cx + r * 0.14f, cy + r * 0.04f, linePaint)

        // Neural node dots
        fillPaint.color = Color.parseColor("#FFB5F8FF")
        val nodes = arrayOf(
            cx - r * 0.44f to cy - r * 0.22f,
            cx - r * 0.16f to cy - r * 0.08f,
            cx - r * 0.40f to cy + r * 0.16f,
            cx + r * 0.44f to cy - r * 0.22f,
            cx + r * 0.16f to cy - r * 0.08f,
            cx + r * 0.40f to cy + r * 0.16f
        )
        for ((nx, ny) in nodes) {
            canvas.drawCircle(nx, ny, r * 0.065f, fillPaint)
        }
    }

    private fun drawShield(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        path.reset()
        path.moveTo(cx, cy - r * 0.78f)
        path.lineTo(cx + r * 0.66f, cy - r * 0.48f)
        path.lineTo(cx + r * 0.56f, cy + r * 0.14f)
        path.quadTo(cx + r * 0.34f, cy + r * 0.62f, cx, cy + r * 0.80f)
        path.quadTo(cx - r * 0.34f, cy + r * 0.62f, cx - r * 0.56f, cy + r * 0.14f)
        path.lineTo(cx - r * 0.66f, cy - r * 0.48f)
        path.close()

        glowPaint.strokeWidth = 10f
        linePaint.strokeWidth = 3.5f
        canvas.drawPath(path, glowPaint)
        canvas.drawPath(path, linePaint)

        // Check mark inside shield
        val check = Path().apply {
            moveTo(cx - r * 0.26f, cy - r * 0.02f)
            lineTo(cx - r * 0.05f, cy + r * 0.20f)
            lineTo(cx + r * 0.30f, cy - r * 0.20f)
        }
        glowPaint.strokeWidth = 10f
        canvas.drawPath(check, glowPaint)
        linePaint.strokeWidth = 4f
        linePaint.color = Color.parseColor("#FFE8FCFF")
        canvas.drawPath(check, linePaint)
        linePaint.color = Color.parseColor("#FF66EEFF")
    }
}
