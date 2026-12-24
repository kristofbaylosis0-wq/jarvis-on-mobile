package com.voicelauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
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
 * Stark-HUD Arc Reactor orb (v2) with:
 * - Glowing plasma-blue core (or neon geometric 'J' emblem when showJEmblem = true)
 * - Tilted glowing cyan orbital ellipse sweeping across the reactor ring
 * - Thick segmented cyan reactor blocks + counter-rotating amber/gold accent arcs
 * - 96-tick outer calibration ring & diagonal crosshair callouts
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
        strokeWidth = 1.6f
        color = Color.parseColor("#6600D8FF")
    }
    private val orbitGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 8f
        color = Color.parseColor("#4400E5FF")
    }
    private val orbitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f
        color = Color.parseColor("#EE7AF6FF")
    }
    private val jGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.MITER
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#8800D8FF")
    }
    private val jStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.MITER
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#FFE8FCFF")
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
        val baseR = min(w, h) * if (fullHudMode && showHorizontalWings) 0.34f else 0.42f

        val t = SystemClock.uptimeMillis() * 0.001f
        smoothLevel += (targetLevel - smoothLevel) * 0.18f
        val speedMul = when {
            isThinking -> 2.1f
            isSpeaking -> 1.6f
            else -> 1.0f + pitchFactor * 0.25f
        }
        val amp = (0.14f + smoothLevel * 0.86f).coerceIn(0.14f, 1.0f)

        val cyan = Color.parseColor("#FF00E5FF")
        val lightCyan = Color.parseColor("#FFB5F8FF")
        val deepCyan = Color.parseColor("#6600A8CC")
        val amber = Color.parseColor("#FFFFB74D")
        val softAmber = Color.parseColor("#99FFA726")

        // Subtle radial ambient bloom
        corePaint.shader = RadialGradient(
            cx, cy, baseR * 1.12f,
            intArrayOf(
                Color.argb((110 + 70 * amp).toInt(), 0, 212, 255),
                Color.argb(44, 0, 140, 220),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, baseR * 1.12f, corePaint)

        // Outer diagonal HUD ticks
        if (fullHudMode) {
            val innerD = baseR * 0.96f
            val outerD = baseR * 1.14f
            for (deg in floatArrayOf(45f, 135f, 225f, 315f)) {
                val rad = Math.toRadians(deg.toDouble())
                val x1 = cx + cos(rad).toFloat() * innerD
                val y1 = cy + sin(rad).toFloat() * innerD
                val x2 = cx + cos(rad).toFloat() * outerD
                val y2 = cy + sin(rad).toFloat() * outerD
                canvas.drawLine(x1, y1, x2, y2, diagPaint)
            }
        }

        // Thick segmented cyan reactor blocks (arc-reactor ring from mockup)
        val rBlocks = baseR * 0.78f
        oval.set(cx - rBlocks, cy - rBlocks, cx + rBlocks, cy + rBlocks)
        val blockRot = (t * 18f * speedMul) % 360f
        ringPaint.strokeWidth = (baseR * 0.105f).coerceAtLeast(6f)
        for (i in 0 until 8) {
            val start = blockRot + i * 45f
            ringPaint.color = if (i % 2 == 0) {
                Color.argb((115 + 90 * amp).toInt(), 0, 216, 255)
            } else {
                Color.argb((65 + 60 * amp).toInt(), 0, 168, 220)
            }
            canvas.drawArc(oval, start, 31f, false, ringPaint)
        }

        // 96-tick outer calibration ring
        val tickR = baseR * 0.98f
        tickPaint.strokeWidth = (baseR * 0.011f).coerceAtLeast(1.2f)
        for (i in 0 until 96) {
            val angle = Math.toRadians((i * 3.75) - (t * 5.0 * speedMul))
            val isMajor = i % 8 == 0
            val len = if (isMajor) baseR * 0.08f else baseR * 0.038f
            tickPaint.color = when {
                isMajor && (i % 16 == 0) -> amber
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

        // Counter-rotating inner crisp rings (cyan + amber)
        val rArcMid = baseR * 0.62f
        oval.set(cx - rArcMid, cy - rArcMid, cx + rArcMid, cy + rArcMid)
        val rot2 = (-t * 42f * speedMul) % 360f
        ringPaint.strokeWidth = (baseR * 0.024f).coerceAtLeast(2f)
        ringPaint.color = lightCyan
        canvas.drawArc(oval, rot2, 128f, false, ringPaint)
        canvas.drawArc(oval, rot2 + 172f, 92f, false, ringPaint)
        ringPaint.color = softAmber
        canvas.drawArc(oval, rot2 + 288f, 44f, false, ringPaint)

        // Audio-reactive circular ticks (subtle in J-emblem mode, bolder otherwise)
        if (!showJEmblem) {
            val waveBaseR = baseR * 0.50f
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

        // Center: Glowing geometric 'J' emblem OR plasma orb core
        if (showJEmblem) {
            drawNeonJ(canvas, cx, cy, baseR * 0.52f, amp)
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

        // Tilted glowing cyan orbital ellipse sweeping diagonally across the reactor
        if (fullHudMode) {
            canvas.save()
            canvas.rotate(-22f + sin(t * 0.7f) * 3f, cx, cy)
            val rx = baseR * 1.18f
            val ry = baseR * 0.36f
            oval.set(cx - rx, cy - ry, cx + rx, cy + ry)
            orbitGlowPaint.alpha = (55 + 55 * amp).toInt().coerceIn(40, 120)
            canvas.drawOval(oval, orbitGlowPaint)
            canvas.drawOval(oval, orbitPaint)

            // Moving bright glint dot along orbital ellipse
            val glintAngle = t * 1.65f * speedMul
            val gx = cx + cos(glintAngle) * rx
            val gy = cy + sin(glintAngle) * ry
            corePaint.shader = RadialGradient(
                gx, gy, 16f,
                intArrayOf(Color.WHITE, cyan, Color.TRANSPARENT),
                floatArrayOf(0f, 0.4f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(gx, gy, 16f, corePaint)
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

    private fun drawNeonJ(canvas: Canvas, cx: Float, cy: Float, s: Float, amp: Float) {
        jPath.reset()
        // Bold futuristic chamfered 'J'
        jPath.moveTo(cx - s * 0.14f, cy - s * 0.78f)
        jPath.lineTo(cx + s * 0.52f, cy - s * 0.78f)
        jPath.moveTo(cx + s * 0.24f, cy - s * 0.78f)
        jPath.lineTo(cx + s * 0.24f, cy + s * 0.42f)
        jPath.lineTo(cx - s * 0.08f, cy + s * 0.74f)
        jPath.lineTo(cx - s * 0.46f, cy + s * 0.56f)
        jPath.lineTo(cx - s * 0.54f, cy + s * 0.28f)

        val thick = (s * 0.22f).coerceAtLeast(10f)
        jGlowPaint.strokeWidth = thick * (1.75f + amp * 0.28f)
        jGlowPaint.color = Color.argb((125 + 75 * amp).toInt(), 0, 218, 255)
        canvas.drawPath(jPath, jGlowPaint)

        jStrokePaint.strokeWidth = thick * 0.85f
        jStrokePaint.color = Color.parseColor("#FF00D8FF")
        canvas.drawPath(jPath, jStrokePaint)

        jStrokePaint.strokeWidth = thick * 0.34f
        jStrokePaint.color = Color.parseColor("#FFF0FDFF")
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
