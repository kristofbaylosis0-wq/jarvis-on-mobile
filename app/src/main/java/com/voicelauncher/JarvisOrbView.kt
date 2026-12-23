package com.voicelauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Animated blue Jarvis arc-reactor orb with audio-reactive wave rings.
 * Responds to live RMS loudness and 8 tone/frequency energy bands from AudioRecord.
 */
class JarvisOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var smoothLevel = 0f
    private var targetLevel = 0f
    private var smoothBands = FloatArray(8)
    private var targetBands = FloatArray(8)
    private var orbState = "listening" // listening, thinking, speaking, idle
    private var lastFrameMs = SystemClock.uptimeMillis()
    private var rotationAngle = 0f

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcRect = RectF()

    fun updateAudio(level: Float, bands: FloatArray) {
        targetLevel = level.coerceIn(0f, 1f)
        val n = min(bands.size, targetBands.size)
        for (i in 0 until n) {
            targetBands[i] = bands[i].coerceIn(0f, 1f)
        }
    }

    fun setState(state: String) {
        orbState = state
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(1L, 50L)) / 1000f
        lastFrameMs = now

        // Smooth interpolation for fluid wave motion
        smoothLevel += (targetLevel - smoothLevel) * (dt * 14f).coerceIn(0f, 1f)
        for (i in smoothBands.indices) {
            smoothBands[i] += (targetBands[i] - smoothBands[i]) * (dt * 12f).coerceIn(0f, 1f)
        }

        val speed = when (orbState) {
            "thinking" -> 115f
            "speaking" -> 58f
            "listening" -> 38f + smoothLevel * 60f
            else -> 22f
        }
        rotationAngle = (rotationAngle + speed * dt) % 360f

        val cx = width / 2f
        val cy = height / 2f
        val baseRadius = min(width, height) * 0.24f
        val timeSec = now / 1000f

        // Synthetic speaking pulse when TTS is talking
        val energy = if (orbState == "speaking") {
            (0.28f + 0.22f * absSin(timeSec * 8.5f) + smoothLevel * 0.4f).coerceIn(0f, 1f)
        } else {
            smoothLevel
        }

        val accentPrimary = if (orbState == "thinking") {
            Color.rgb(56, 224, 255)
        } else {
            Color.rgb(0, 184, 255)
        }
        val accentBright = Color.rgb(155, 238, 255)

        // 1. Soft radial background halo
        val glowRadius = baseRadius * (2.0f + energy * 0.85f)
        glowPaint.shader = RadialGradient(
            cx, cy, glowRadius,
            intArrayOf(
                Color.argb((120 + energy * 95).toInt().coerceIn(0, 255), 0, 175, 255),
                Color.argb((45 + energy * 45).toInt().coerceIn(0, 255), 0, 110, 255),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, glowRadius, glowPaint)

        // 2. Reactive circular waveform bars shaking to voice tone & loudness
        val barCount = 64
        val innerWaveR = baseRadius * 1.18f
        wavePaint.strokeWidth = (baseRadius * 0.032f).coerceAtLeast(3f)
        for (i in 0 until barCount) {
            val angleRad = (i * 2.0 * PI / barCount) + Math.toRadians((rotationAngle * 0.35f).toDouble())
            val bandIdx = i % smoothBands.size
            val bandVal = if (orbState == "speaking") {
                0.25f + 0.55f * absSin(timeSec * 7.2f + i * 0.42f)
            } else {
                smoothBands[bandIdx]
            }
            val harmonic = 0.5f + 0.5f * sin(timeSec * 6f + i * 0.55f).toFloat()
            val barLen = baseRadius * (0.08f + (bandVal * 0.62f + energy * 0.45f) * (0.55f + 0.45f * harmonic))

            val cosA = cos(angleRad).toFloat()
            val sinA = sin(angleRad).toFloat()
            val x1 = cx + cosA * innerWaveR
            val y1 = cy + sinA * innerWaveR
            val x2 = cx + cosA * (innerWaveR + barLen)
            val y2 = cy + sinA * (innerWaveR + barLen)

            val alpha = (115 + (bandVal + energy) * 120).toInt().coerceIn(90, 255)
            wavePaint.color = Color.argb(alpha, 55, 210, 255)
            canvas.drawLine(x1, y1, x2, y2, wavePaint)
        }

        // 3. Outer rotating segmented arc ring
        val outerR = baseRadius * (1.06f + energy * 0.14f)
        arcRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
        ringPaint.color = accentPrimary
        ringPaint.strokeWidth = (baseRadius * 0.045f).coerceAtLeast(4f)
        for (k in 0 until 4) {
            canvas.drawArc(arcRect, rotationAngle + k * 90f, 52f, false, ringPaint)
        }

        // 4. Counter-rotating inner precision ticks ring
        val midR = baseRadius * 0.88f
        arcRect.set(cx - midR, cy - midR, cx + midR, cy + midR)
        ringPaint.color = Color.argb(210, 125, 228, 255)
        ringPaint.strokeWidth = (baseRadius * 0.025f).coerceAtLeast(2.5f)
        for (k in 0 until 6) {
            canvas.drawArc(arcRect, -rotationAngle * 1.4f + k * 60f, 28f, false, ringPaint)
        }

        // 5. Fine HUD radial ticks
        val tickInner = baseRadius * 0.68f
        val tickOuter = baseRadius * 0.78f
        tickPaint.color = Color.argb(180, 160, 240, 255)
        tickPaint.strokeWidth = (baseRadius * 0.02f).coerceAtLeast(2f)
        for (t in 0 until 24) {
            val a = Math.toRadians((t * 15.0) - rotationAngle * 0.6)
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            canvas.drawLine(
                cx + ca * tickInner, cy + sa * tickInner,
                cx + ca * tickOuter, cy + sa * tickOuter,
                tickPaint
            )
        }

        // 6. Glowing Jarvis core orb
        val coreR = baseRadius * (0.48f + energy * 0.14f)
        corePaint.shader = RadialGradient(
            cx, cy, coreR,
            intArrayOf(
                Color.WHITE,
                accentBright,
                accentPrimary,
                Color.argb(40, 0, 120, 255)
            ),
            floatArrayOf(0f, 0.35f, 0.75f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, coreR, corePaint)

        postInvalidateOnAnimation()
    }

    private fun absSin(x: Float): Float = kotlin.math.abs(sin(x.toDouble())).toFloat()
}
