package com.voicelauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin

/**
 * Full-screen non-touch-blocking Stark-HUD overlay backdrop:
 * - Soft Gemini-style electric blue ambient glow along all 4 screen edges
 * - Subtle dark blueprint grid behind the floating protocol card
 * - Vertical HUD calibration ruler ticks along left & right edges
 */
class JarvisEdgeGlowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var targetLevel = 0.25f
    private var smoothLevel = 0.25f
    private var pitchFactor = 0.5f
    private var isThinking = false
    private var isSpeaking = false
    private var isAnimating = false

    private val bgPaint = Paint().apply {
        color = Color.parseColor("#CC020912")
        style = Paint.Style.FILL
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1800D0FF")
        strokeWidth = 1f
        style = Paint.Style.STROKE
    }

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5500D8FF")
        strokeWidth = 1.6f
        strokeCap = Paint.Cap.ROUND
    }

    private val frameLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3300D8FF")
        strokeWidth = 1.6f
    }

    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setAmplitude(level: Float) {
        targetLevel = level.coerceIn(0f, 1f)
    }

    fun setLevel(level: Float) = setAmplitude(level)

    fun updateAudio(level: Float, pitch: Float = 0.5f) {
        targetLevel = level.coerceIn(0f, 1f)
        pitchFactor = pitch.coerceIn(0f, 1f)
    }

    fun updateAudio(level: Float, samples: FloatArray) {
        targetLevel = level.coerceIn(0f, 1f)
        if (samples.isNotEmpty()) {
            var sum = 0f
            for (v in samples) sum += kotlin.math.abs(v)
            pitchFactor = (sum / samples.size).coerceIn(0f, 1f)
        }
    }

    fun updateAudio(samples: FloatArray, pitch: Float = 0.5f) {
        if (samples.isEmpty()) return
        var sum = 0f
        for (v in samples) sum += kotlin.math.abs(v)
        targetLevel = (sum / samples.size).coerceIn(0f, 1f)
        pitchFactor = pitch.coerceIn(0f, 1f)
    }

    fun setState(state: String) {
        val s = state.lowercase()
        isThinking = s.contains("think") || s.contains("process")
        isSpeaking = s.contains("speak") || s.contains("reply")
    }

    fun setMode(mode: String) = setState(mode)

    fun start() {
        if (!isAnimating) {
            isAnimating = true
            postInvalidateOnAnimation()
        }
    }

    fun stop() {
        isAnimating = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val t = SystemClock.uptimeMillis() * 0.0022f
        smoothLevel += (targetLevel - smoothLevel) * 0.16f
        val pulse = 0.5f + 0.5f * sin(t * (if (isThinking) 3.2f else 1.4f + pitchFactor * 0.6f))
        val energy = (0.38f + smoothLevel * 0.62f + pulse * 0.16f).coerceIn(0.25f, 1.0f)

        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val gridStep = (w / 10f).coerceIn(64f, 110f)
        var x = gridStep
        while (x < w) {
            canvas.drawLine(x, 0f, x, h, gridPaint)
            x += gridStep
        }
        var y = gridStep
        while (y < h) {
            canvas.drawLine(0f, y, w, y, gridPaint)
            y += gridStep
        }

        val railInset = w * 0.045f
        canvas.drawLine(railInset, h * 0.07f, railInset, h * 0.93f, frameLinePaint)
        canvas.drawLine(w - railInset, h * 0.07f, w - railInset, h * 0.93f, frameLinePaint)

        drawRulerBand(canvas, railInset, h * 0.22f, h * 0.44f, isLeft = true)
        drawRulerBand(canvas, w - railInset, h * 0.20f, h * 0.46f, isLeft = false)
        drawRulerBand(canvas, railInset, h * 0.60f, h * 0.78f, isLeft = true)
        drawRulerBand(canvas, w - railInset, h * 0.62f, h * 0.80f, isLeft = false)

        val baseRgb = when {
            isSpeaking -> intArrayOf(56, 226, 255)
            isThinking -> intArrayOf(96, 165, 250)
            else -> intArrayOf(0, 195, 255)
        }
        val strongAlpha = (155 * energy).toInt().coerceIn(45, 195)
        val softAlpha = (65 * energy).toInt().coerceIn(20, 90)
        val cStrong = Color.argb(strongAlpha, baseRgb[0], baseRgb[1], baseRgb[2])
        val cSoft = Color.argb(softAlpha, baseRgb[0], baseRgb[1], baseRgb[2])

        val sideBand = (w * 0.20f) * (0.85f + energy * 0.35f)
        val tbBand = (h * 0.14f) * (0.85f + energy * 0.35f)

        edgePaint.shader = LinearGradient(
            0f, 0f, sideBand, 0f,
            intArrayOf(cStrong, cSoft, Color.TRANSPARENT),
            floatArrayOf(0f, 0.36f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, sideBand, h, edgePaint)

        edgePaint.shader = LinearGradient(
            w, 0f, w - sideBand, 0f,
            intArrayOf(cStrong, cSoft, Color.TRANSPARENT),
            floatArrayOf(0f, 0.36f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(w - sideBand, 0f, w, h, edgePaint)

        edgePaint.shader = LinearGradient(
            0f, 0f, 0f, tbBand,
            intArrayOf(cStrong, cSoft, Color.TRANSPARENT),
            floatArrayOf(0f, 0.35f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, tbBand, edgePaint)

        val bottomBand = tbBand * 1.25f
        edgePaint.shader = LinearGradient(
            0f, h, 0f, h - bottomBand,
            intArrayOf(cStrong, cSoft, Color.TRANSPARENT),
            floatArrayOf(0f, 0.38f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, h - bottomBand, w, h, edgePaint)

        edgePaint.shader = null

        if (isAnimating) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawRulerBand(
        canvas: Canvas,
        railX: Float,
        startY: Float,
        endY: Float,
        isLeft: Boolean
    ) {
        val dir = if (isLeft) 1f else -1f
        val step = 12f
        var y = startY
        var i = 0
        while (y <= endY) {
            val len = when {
                i % 5 == 0 -> 26f
                i % 2 == 0 -> 15f
                else -> 8f
            }
            tickPaint.alpha = if (i % 5 == 0) 130 else 72
            canvas.drawLine(railX, y, railX + dir * len, y, tickPaint)
            y += step
            i++
        }
    }
}
