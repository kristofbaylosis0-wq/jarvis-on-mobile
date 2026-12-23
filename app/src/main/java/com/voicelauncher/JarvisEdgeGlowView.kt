package com.voicelauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

/**
 * Full-screen non-blocking ambient edge glow inspired by Gemini's soft blue aura.
 * Hugs the left, right, top, and bottom edges of the phone and breathes/flares
 * in real time with voice loudness and Jarvis state.
 */
class JarvisEdgeGlowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var smoothLevel = 0f
    private var targetLevel = 0f
    private var orbState = "listening"
    private var lastFrameMs = SystemClock.uptimeMillis()
    private var phase = 0f

    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun updateAudio(level: Float) {
        targetLevel = level.coerceIn(0f, 1f)
    }

    fun setState(state: String) {
        orbState = state
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(1L, 50L)) / 1000f
        lastFrameMs = now

        smoothLevel += (targetLevel - smoothLevel) * (dt * 12f).coerceIn(0f, 1f)

        val speed = when (orbState) {
            "thinking" -> 3.4f
            "speaking" -> 2.4f
            else -> 1.5f
        }
        phase = (phase + dt * speed) % (2f * PI.toFloat())

        val breath = 0.5f + 0.5f * sin(phase)
        val energy = if (orbState == "speaking") {
            (0.35f + 0.35f * breath + smoothLevel * 0.3f).coerceIn(0f, 1f)
        } else {
            (0.18f + 0.14f * breath + smoothLevel * 0.68f).coerceIn(0f, 1f)
        }

        val edgeAlpha = (95 + energy * 145).toInt().coerceIn(0, 240)
        val midAlpha = (38 + energy * 72).toInt().coerceIn(0, 140)

        // Blend electric cyan -> vibrant blue -> deep royal blue smoothly
        val cyanShift = 0.5f + 0.5f * sin(phase * 0.7f)
        val primaryEdge = Color.argb(
            edgeAlpha,
            (0 + cyanShift * 42).toInt(),
            (150 + cyanShift * 72).toInt(),
            255
        )
        val midGlow = Color.argb(
            midAlpha,
            (18 + (1f - cyanShift) * 45).toInt(),
            (95 + cyanShift * 65).toInt(),
            255
        )
        val sideThickness = (w * (0.09f + energy * 0.085f)).coerceAtLeast(36f)
        val topThickness = (h * (0.045f + energy * 0.04f)).coerceAtLeast(28f)
        val bottomThickness = (h * (0.12f + energy * 0.09f)).coerceAtLeast(90f)

        // Left edge glow
        edgePaint.shader = LinearGradient(
            0f, 0f, sideThickness, 0f,
            intArrayOf(primaryEdge, midGlow, Color.TRANSPARENT),
            floatArrayOf(0f, 0.38f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, sideThickness, h, edgePaint)

        // Right edge glow
        edgePaint.shader = LinearGradient(
            w, 0f, w - sideThickness, 0f,
            intArrayOf(primaryEdge, midGlow, Color.TRANSPARENT),
            floatArrayOf(0f, 0.38f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(w - sideThickness, 0f, w, h, edgePaint)

        // Top subtle glow
        edgePaint.shader = LinearGradient(
            0f, 0f, 0f, topThickness,
            intArrayOf(midGlow, Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, topThickness, edgePaint)

        // Bottom lush Gemini-style rising glow
        val bottomAccent = Color.argb(
            (edgeAlpha * 0.95f).toInt().coerceIn(0, 255),
            (65 + cyanShift * 55).toInt(),
            (195 + cyanShift * 55).toInt(),
            255
        )
        edgePaint.shader = LinearGradient(
            0f, h, 0f, h - bottomThickness,
            intArrayOf(bottomAccent, primaryEdge, midGlow, Color.TRANSPARENT),
            floatArrayOf(0f, 0.16f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, h - bottomThickness, w, h, edgePaint)

        // Sweeping corner aura hotspots for that alive liquid-glass look
        val swayX = w * (0.25f + 0.5f * (0.5f + 0.5f * sin(phase * 0.85f)))
        val spotRadius = w * (0.55f + energy * 0.25f)
        cornerPaint.shader = RadialGradient(
            swayX, h, spotRadius,
            intArrayOf(
                Color.argb((70 + energy * 95).toInt().coerceIn(0, 200), 100, 225, 255),
                Color.argb((30 + energy * 55).toInt().coerceIn(0, 120), 0, 120, 255),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(swayX, h, spotRadius, cornerPaint)

        postInvalidateOnAnimation()
    }
}
