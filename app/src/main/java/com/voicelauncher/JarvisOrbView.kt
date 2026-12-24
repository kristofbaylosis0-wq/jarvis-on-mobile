package com.voicelauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Stark-HUD Arc Reactor orb (v2.1) closely matching the listening mockup:
 * - Sharp angular beveled hollow 'J' reactor emblem (NO top crossbar) when showJEmblem = true
 * - Brighter 8-block segmented cyan reactor ring + crisp double inner rings
 * - Thin tilted cyan orbital ellipse with traveling bright glint dot
 * - Optional horizontal waveform wings for Chat hero usage
 */
class JarvisOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var fullHudMode: Boolean = false
    var showHorizontalWings: Boolean = true
    var showJEmblem: Boolean = false

    private var targetLevel = 0.22f
    private var smoothLevel = 0.22f
    private var pitchFactor = 0.5f
    private var externalBars: FloatArray? = null
    private var isThinking = false
    private var isSpeaking = false
    private var isAnimating = false

    private val oval = RectF()
    private val jPath = Path()

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val diagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f
        color = Color.parseColor("#5500D8FF")
    }
    private val orbitGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 9f
        color = Color.parseColor("#4400E5FF")
    }
    private val orbitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f
        color = Color.parseColor("#EE8AF8FF")
    }
    private val jFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val jGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.MITER
        strokeCap = Paint.Cap.SQUARE
        color = Color.parseColor("#8800DCFF")
    }
    private val jStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.MITER
        strokeCap = Paint.Cap.SQUARE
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
            externalBars = samples
            var sum = 0f
            for (v in samples) sum += abs(v)
            pitchFactor = (sum / samples.size).coerceIn(0f, 1f)
        }
    }

    fun updateAudio(samples: FloatArray, pitch: Float = 0.5f) {
        if (samples.isEmpty()) return
        externalBars = samples
        var sum = 0f
        for (v in samples) sum += abs(v)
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

        val cx = w / 2f
        val cy = h / 2f
        val baseR = min(w, h) * if (fullHudMode && showHorizontalWings) 0.34f else 0.43f

        val t = SystemClock.uptimeMillis() * 0.001f
        smoothLevel += (targetLevel - smoothLevel) * 0.18f
        val speedMul = when {
            isThinking -> 2.1f
            isSpeaking -> 1.6f
            else -> 1.0f + pitchFactor * 0.25f
        }
        val amp = (0.16f + smoothLevel * 0.84f).coerceIn(0.16f, 1.0f)

        val cyan = Color.parseColor("#FF00E5FF")
        val lightCyan = Color.parseColor("#FFC8FAFF")
        val deepCyan = Color.parseColor("#6600A8CC")
        val amber = Color.parseColor("#FFFFB74D")

        // Subtle radial ambient bloom behind the reactor
        corePaint.shader = RadialGradient(
            cx, cy, baseR * 1.18f,
            intArrayOf(
                Color.argb((120 + 65 * amp).toInt(), 0, 212, 255),
                Color.argb(46, 0, 136, 218),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, baseR * 1.18f, corePaint)

        // Subtle crosshair + diagonal ticks
        if (fullHudMode) {
            val innerD = baseR * 0.94f
            val outerD = baseR * 1.12f
            for (deg in floatArrayOf(45f, 135f, 225f, 315f)) {
                val rad = Math.toRadians(deg.toDouble())
                canvas.drawLine(
                    cx + cos(rad).toFloat() * innerD,
                    cy + sin(rad).toFloat() * innerD,
                    cx + cos(rad).toFloat() * outerD,
                    cy + sin(rad).toFloat() * outerD,
                    diagPaint
                )
            }
        }

        // Bright 8-block segmented cyan reactor ring (stronger glow matching mockup)
        val rBlocks = baseR * 0.78f
        oval.set(cx - rBlocks, cy - rBlocks, cx + rBlocks, cy + rBlocks)
        val blockRot = (t * 14f * speedMul) % 360f
        val blockStroke = (baseR * 0.105f).coerceAtLeast(7f)

        // Soft bloom behind segmented blocks
        ringPaint.strokeWidth = blockStroke * 1.75f
        for (i in 0 until 8) {
            val start = blockRot + i * 45f
            ringPaint.color = Color.argb((38 + 28 * amp).toInt(), 0, 220, 255)
            canvas.drawArc(oval, start, 30f, false, ringPaint)
        }

        // Crisp segmented reactor blocks
        ringPaint.strokeWidth = blockStroke
        for (i in 0 until 8) {
            val start = blockRot + i * 45f
            ringPaint.color = if (i % 2 == 0) {
                Color.argb((185 + 65 * amp).toInt().coerceAtMost(255), 0, 228, 255)
            } else {
                Color.argb((105 + 75 * amp).toInt().coerceAtMost(255), 0, 180, 232)
            }
            canvas.drawArc(oval, start, 30f, false, ringPaint)
        }

        // Outer hairline ring hugging the blocks
        val rOuterHair = baseR * 0.89f
        oval.set(cx - rOuterHair, cy - rOuterHair, cx + rOuterHair, cy + rOuterHair)
        ringPaint.strokeWidth = (baseR * 0.012f).coerceAtLeast(1.4f)
        ringPaint.color = Color.parseColor("#8800E0FF")
        canvas.drawArc(oval, 0f, 360f, false, ringPaint)

        // 96-tick outer calibration ring
        val tickR = baseR * 0.99f
        tickPaint.strokeWidth = (baseR * 0.01f).coerceAtLeast(1.2f)
        for (i in 0 until 96) {
            val angle = Math.toRadians((i * 3.75) - (t * 4.5 * speedMul))
            val isMajor = i % 8 == 0
            val len = if (isMajor) baseR * 0.072f else baseR * 0.032f
            tickPaint.color = when {
                isMajor && (i % 24 == 0) -> amber
                isMajor -> lightCyan
                else -> deepCyan
            }
            canvas.drawLine(
                cx + cos(angle).toFloat() * (tickR - len),
                cy + sin(angle).toFloat() * (tickR - len),
                cx + cos(angle).toFloat() * tickR,
                cy + sin(angle).toFloat() * tickR,
                tickPaint
            )
        }

        // Double crisp inner concentric cyan rings framing the J emblem
        val rInnerOuter = baseR * 0.62f
        val rInnerInner = baseR * 0.56f
        val rot2 = (-t * 36f * speedMul) % 360f

        oval.set(cx - rInnerOuter, cy - rInnerOuter, cx + rInnerOuter, cy + rInnerOuter)
        ringPaint.strokeWidth = (baseR * 0.022f).coerceAtLeast(2.2f)
        ringPaint.color = Color.parseColor("#EE7DF6FF")
        canvas.drawArc(oval, rot2, 155f, false, ringPaint)
        canvas.drawArc(oval, rot2 + 185f, 140f, false, ringPaint)

        oval.set(cx - rInnerInner, cy - rInnerInner, cx + rInnerInner, cy + rInnerInner)
        ringPaint.strokeWidth = (baseR * 0.014f).coerceAtLeast(1.4f)
        ringPaint.color = Color.parseColor("#AA00D4FF")
        canvas.drawArc(oval, 0f, 360f, false, ringPaint)

        // Audio-reactive circular ticks (hidden in J-emblem mode for cleaner mockup fidelity)
        if (!showJEmblem) {
            val waveBaseR = baseR * 0.49f
            val barCount = 52
            val bars = externalBars
            wavePaint.strokeWidth = (baseR * 0.015f).coerceAtLeast(1.6f)
            for (i in 0 until barCount) {
                val angleDeg = (360f / barCount) * i
                val rad = Math.toRadians((angleDeg + t * 14f).toDouble())
                val wave = if (bars != null && bars.isNotEmpty()) {
                    0.25f + 0.75f * abs(bars[i % bars.size]).coerceIn(0f, 1f)
                } else {
                    0.35f + 0.65f * abs(sin(t * (5.2f + pitchFactor * 2f) + i * 0.45f))
                }
                val hBar = (baseR * 0.035f) + wave * amp * baseR * 0.12f
                wavePaint.color = if (i % 7 == 0) lightCyan else cyan
                canvas.drawLine(
                    cx + cos(rad).toFloat() * (waveBaseR - hBar * 0.4f),
                    cy + sin(rad).toFloat() * (waveBaseR - hBar * 0.4f),
                    cx + cos(rad).toFloat() * (waveBaseR + hBar * 0.6f),
                    cy + sin(rad).toFloat() * (waveBaseR + hBar * 0.6f),
                    wavePaint
                )
            }
        }

        // Center: sharp angular beveled 'J' reactor emblem OR glowing plasma orb core
        if (showJEmblem) {
            drawAngularReactorJ(canvas, cx, cy, baseR * 0.46f, amp)
        } else {
            val coreR = baseR * (0.31f + 0.04f * sin(t * 4.0f) + 0.04f * amp)
            corePaint.shader = RadialGradient(
                cx, cy, coreR * 1.4f,
                intArrayOf(
                    Color.WHITE,
                    Color.parseColor("#FF79F2FF"),
                    Color.parseColor("#CC00B4E6"),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.28f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, coreR * 1.4f, corePaint)

            oval.set(cx - coreR * 1.15f, cy - coreR * 1.15f, cx + coreR * 1.15f, cy + coreR * 1.15f)
            ringPaint.strokeWidth = (baseR * 0.025f).coerceAtLeast(2f)
            ringPaint.color = lightCyan
            canvas.drawArc(oval, t * 75f, 115f, false, ringPaint)
            canvas.drawArc(oval, t * 75f + 180f, 105f, false, ringPaint)
        }

        // Tilted thin glowing cyan orbital ellipse sweeping diagonally across the reactor
        if (fullHudMode) {
            canvas.save()
            canvas.rotate(-24f + sin(t * 0.65f) * 2.5f, cx, cy)
            val rx = baseR * 1.16f
            val ry = baseR * 0.34f
            oval.set(cx - rx, cy - ry, cx + rx, cy + ry)
            orbitGlowPaint.alpha = (60 + 55 * amp).toInt().coerceIn(45, 130)
            canvas.drawOval(oval, orbitGlowPaint)
            canvas.drawOval(oval, orbitPaint)

            val glintAngle = t * 1.55f * speedMul
            val gx = cx + cos(glintAngle) * rx
            val gy = cy + sin(glintAngle) * ry
            corePaint.shader = RadialGradient(
                gx, gy, 18f,
                intArrayOf(Color.WHITE, cyan, Color.TRANSPARENT),
                floatArrayOf(0f, 0.38f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(gx, gy, 18f, corePaint)
            canvas.restore()
        }

        // Optional horizontal waveform wings (used in Chat hero)
        if (fullHudMode && showHorizontalWings) {
            drawHorizontalWing(canvas, cx - baseR * 1.04f, cy, -1f, baseR * 0.52f, t, amp, cyan)
            drawHorizontalWing(canvas, cx + baseR * 1.04f, cy, 1f, baseR * 0.52f, t, amp, cyan)
        }

        corePaint.shader = null

        if (isAnimating) {
            postInvalidateOnAnimation()
        }
    }

    /**
     * Sharp, angular, beveled futuristic 'J' contour matching the listening mockup:
     * NO top crossbar, crisp diagonal cut corners, translucent cyan glass fill,
     * neon outer halo, and crisp white-cyan bevel rim.
     */
    private fun drawAngularReactorJ(canvas: Canvas, cx: Float, cy: Float, s: Float, amp: Float) {
        jPath.reset()
        // Outer polygon traced clockwise — no flat T-bar cap
        jPath.moveTo(cx + s * 0.06f, cy - s * 0.80f) // top-left of vertical stem
        jPath.lineTo(cx + s * 0.48f, cy - s * 0.80f) // top-right of stem
        jPath.lineTo(cx + s * 0.48f, cy + s * 0.42f) // outer right down
        jPath.lineTo(cx + s * 0.14f, cy + s * 0.78f) // outer bottom-right chamfer
        jPath.lineTo(cx - s * 0.30f, cy + s * 0.78f) // outer bottom flat
        jPath.lineTo(cx - s * 0.54f, cy + s * 0.54f) // outer left hook chamfer
        jPath.lineTo(cx - s * 0.34f, cy + s * 0.34f) // hook top edge
        jPath.lineTo(cx - s * 0.20f, cy + s * 0.48f) // inner hook base
        jPath.lineTo(cx + s * 0.00f, cy + s * 0.48f) // inner bottom flat
        jPath.lineTo(cx + s * 0.14f, cy + s * 0.32f) // inner right chamfer
        jPath.lineTo(cx + s * 0.14f, cy - s * 0.62f) // inner stem right edge up
        jPath.lineTo(cx + s * 0.06f, cy - s * 0.62f) // slight angular serif notch
        jPath.close()

        // Translucent cyan holographic glass fill
        jFillPaint.shader = LinearGradient(
            cx - s * 0.5f, cy - s * 0.8f,
            cx + s * 0.5f, cy + s * 0.8f,
            intArrayOf(
                Color.argb((125 + 45 * amp).toInt(), 120, 245, 255),
                Color.argb((75 + 40 * amp).toInt(), 0, 175, 235),
                Color.argb((115 + 40 * amp).toInt(), 0, 224, 255)
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(jPath, jFillPaint)
        jFillPaint.shader = null

        // Multi-pass neon cyan outer glow
        val baseStroke = (s * 0.06f).coerceAtLeast(2.4f)
        jGlowPaint.strokeWidth = baseStroke * (4.6f + amp * 1.1f)
        jGlowPaint.color = Color.argb((80 + 55 * amp).toInt(), 0, 214, 255)
        canvas.drawPath(jPath, jGlowPaint)

        jGlowPaint.strokeWidth = baseStroke * 2.4f
        jGlowPaint.color = Color.argb((155 + 65 * amp).toInt(), 0, 235, 255)
        canvas.drawPath(jPath, jGlowPaint)

        // Crisp cyan rim + bright white-cyan core highlight
        jStrokePaint.strokeWidth = baseStroke * 1.1f
        jStrokePaint.color = Color.parseColor("#FF58F2FF")
        canvas.drawPath(jPath, jStrokePaint)

        jStrokePaint.strokeWidth = baseStroke * 0.45f
        jStrokePaint.color = Color.parseColor("#FFF4FEFF")
        canvas.drawPath(jPath, jStrokePaint)
    }

    private fun drawHorizontalWing(
        canvas: Canvas,
        startX: Float,
        cy: Float,
        dir: Float,
        length: Float,
        t: Float,
        amp: Float,
        color: Int
    ) {
        val bars = 14
        val step = length / bars
        val ext = externalBars
        wavePaint.color = color
        wavePaint.strokeWidth = 2.6f
        for (i in 0 until bars) {
            val env = sin((i.toFloat() / (bars - 1)) * Math.PI).toFloat()
            val mod = if (ext != null && ext.isNotEmpty()) {
                0.25f + 0.75f * abs(ext[i % ext.size]).coerceIn(0f, 1f)
            } else {
                0.25f + 0.75f * abs(sin(t * 6.5f + i * 0.62f))
            }
            val halfH = 3f + env * mod * amp * 42f
            val x = startX + dir * (i * step)
            canvas.drawLine(x, cy - halfH, x, cy + halfH, wavePaint)
        }
    }
}
