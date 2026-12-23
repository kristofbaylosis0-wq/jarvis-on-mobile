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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Full Stark-inspired J.A.R.V.I.S. arc-reactor orb with:
 * - Dual cyan + amber/gold segmented counter-rotating rings
 * - Radial audio-reactive frequency ticks
 * - Optional horizontal HUD waveform wings + corner telemetry mini-bars (fullMode = true)
 */
class JarvisOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var fullHudMode: Boolean = false

    private var smoothLevel = 0f
    private var targetLevel = 0f
    private var smoothBands = FloatArray(8)
    private var targetBands = FloatArray(8)
    private var orbState = "listening" // idle, listening, thinking, speaking
    private var lastFrameMs = SystemClock.uptimeMillis()
    private var rotationAngle = 0f

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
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
    private val hudLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val hudBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val arcRect = RectF()
    private val calloutPath = Path()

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
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(1L, 50L)) / 1000f
        lastFrameMs = now

        smoothLevel += (targetLevel - smoothLevel) * (dt * 14f).coerceIn(0f, 1f)
        for (i in smoothBands.indices) {
            smoothBands[i] += (targetBands[i] - smoothBands[i]) * (dt * 12f).coerceIn(0f, 1f)
        }

        val speed = when (orbState) {
            "thinking" -> 92f
            "speaking" -> 52f
            "listening" -> 34f + smoothLevel * 55f
            else -> 18f
        }
        rotationAngle = (rotationAngle + speed * dt) % 360f

        val cx = w / 2f
        val cy = h / 2f
        val baseRadius = min(w, h) * if (fullHudMode) 0.25f else 0.28f
        val timeSec = now / 1000f

        val energy = if (orbState == "speaking") {
            (0.32f + 0.24f * abs(sin(timeSec * 8.5f)) + smoothLevel * 0.38f).coerceIn(0f, 1f)
        } else {
            (0.06f + smoothLevel * 0.94f).coerceIn(0f, 1f)
        }

        val cyanBright = Color.rgb(120, 234, 255)
        val cyanPrimary = Color.rgb(0, 188, 255)
        val cyanDim = Color.argb(135, 38, 165, 224)
        val amberBright = Color.rgb(255, 178, 72)
        val amberDim = Color.argb(195, 245, 146, 48)

        // 1. Soft radial core aura
        val glowRadius = baseRadius * (1.85f + energy * 0.65f)
        glowPaint.shader = RadialGradient(
            cx, cy, glowRadius,
            intArrayOf(
                Color.argb((125 + energy * 85).toInt().coerceIn(0, 255), 0, 195, 255),
                Color.argb((42 + energy * 45).toInt().coerceIn(0, 255), 0, 120, 210),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, glowRadius, glowPaint)

        // 2. Full HUD wings + corner telemetry mini-charts (Chat centerpiece only)
        if (fullHudMode && w > 260f) {
            drawTelemetryCorners(canvas, w, h, cx, cy, baseRadius, timeSec, energy, cyanPrimary, amberBright)
            drawHorizontalWaveWings(canvas, w, cy, baseRadius, timeSec, energy, cyanBright)
        }

        // 3. Outer thin precision degree ticks ring
        val outerTickIn = baseRadius * 1.18f
        val outerTickOut = baseRadius * (1.28f + energy * 0.05f)
        tickPaint.strokeWidth = (baseRadius * 0.016f).coerceAtLeast(1.5f)
        val tickCount = if (fullHudMode) 96 else 36
        for (i in 0 until tickCount) {
            val a = Math.toRadians((i * 360.0 / tickCount) + rotationAngle * 0.22)
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            val bandVal = smoothBands[i % smoothBands.size]
            val extra = if (i % 4 == 0) baseRadius * 0.05f else 0f
            val reach = outerTickOut + extra + bandVal * baseRadius * 0.14f
            tickPaint.color = if (i % 12 == 0) amberDim else cyanDim
            canvas.drawLine(
                cx + ca * outerTickIn, cy + sa * outerTickIn,
                cx + ca * reach, cy + sa * reach,
                tickPaint
            )
        }

        // 4. Outer segmented cyan + amber dual arcs
        val rOuter = baseRadius * (1.08f + energy * 0.06f)
        arcRect.set(cx - rOuter, cy - rOuter, cx + rOuter, cy + rOuter)
        ringPaint.strokeWidth = (baseRadius * 0.052f).coerceAtLeast(3f)
        ringPaint.color = cyanPrimary
        canvas.drawArc(arcRect, rotationAngle, 68f, false, ringPaint)
        canvas.drawArc(arcRect, rotationAngle + 180f, 82f, false, ringPaint)

        ringPaint.color = amberBright
        ringPaint.strokeWidth = (baseRadius * 0.036f).coerceAtLeast(2.2f)
        canvas.drawArc(arcRect, rotationAngle + 98f, 34f, false, ringPaint)
        canvas.drawArc(arcRect, rotationAngle + 286f, 26f, false, ringPaint)

        // 5. Counter-rotating mid cyan + warm-gold telemetry ring
        val rMid = baseRadius * 0.88f
        arcRect.set(cx - rMid, cy - rMid, cx + rMid, cy + rMid)
        ringPaint.color = cyanBright
        ringPaint.strokeWidth = (baseRadius * 0.032f).coerceAtLeast(2f)
        for (k in 0 until 3) {
            canvas.drawArc(arcRect, -rotationAngle * 1.35f + k * 120f, 64f, false, ringPaint)
        }
        ringPaint.color = amberDim
        ringPaint.strokeWidth = (baseRadius * 0.022f).coerceAtLeast(1.6f)
        canvas.drawArc(arcRect, -rotationAngle * 1.35f + 78f, 26f, false, ringPaint)
        canvas.drawArc(arcRect, -rotationAngle * 1.35f + 258f, 26f, false, ringPaint)

        // 6. Audio-reactive inner radial bars
        val barCount = if (fullHudMode) 48 else 24
        val innerWaveR = baseRadius * 0.62f
        wavePaint.strokeWidth = (baseRadius * 0.024f).coerceAtLeast(1.8f)
        for (i in 0 until barCount) {
            val angleRad = (i * 2.0 * PI / barCount) + Math.toRadians((rotationAngle * 0.5f).toDouble())
            val bandVal = if (orbState == "speaking") {
                0.28f + 0.55f * abs(sin(timeSec * 7.2f + i * 0.45f))
            } else {
                smoothBands[i % smoothBands.size]
            }
            val barLen = baseRadius * (0.045f + bandVal * 0.16f + energy * 0.08f)
            val ca = cos(angleRad).toFloat()
            val sa = sin(angleRad).toFloat()
            wavePaint.color = if (i in 8..16 || i in 30..36) {
                Color.argb(215, 255, 178, 72)
            } else {
                Color.argb(210, 95, 224, 255)
            }
            canvas.drawLine(
                cx + ca * innerWaveR, cy + sa * innerWaveR,
                cx + ca * (innerWaveR + barLen), cy + sa * (innerWaveR + barLen),
                wavePaint
            )
        }

        // 7. Inner bright arc ring
        val rInner = baseRadius * 0.52f
        arcRect.set(cx - rInner, cy - rInner, cx + rInner, cy + rInner)
        ringPaint.color = Color.argb(235, 165, 240, 255)
        ringPaint.strokeWidth = (baseRadius * 0.032f).coerceAtLeast(2f)
        canvas.drawArc(arcRect, rotationAngle * 1.8f, 110f, false, ringPaint)
        canvas.drawArc(arcRect, rotationAngle * 1.8f + 150f, 140f, false, ringPaint)

        // 8. Glowing white-cyan reactor core
        val coreR = baseRadius * (0.36f + energy * 0.10f)
        corePaint.shader = RadialGradient(
            cx, cy, coreR,
            intArrayOf(
                Color.WHITE,
                cyanBright,
                cyanPrimary,
                Color.argb(30, 0, 120, 220)
            ),
            floatArrayOf(0f, 0.34f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, coreR, corePaint)

        postInvalidateOnAnimation()
    }

    private fun drawHorizontalWaveWings(
        canvas: Canvas,
        w: Float,
        cy: Float,
        baseRadius: Float,
        timeSec: Float,
        energy: Float,
        cyanBright: Int
    ) {
        val cx = w / 2f
        val startOffset = baseRadius * 1.32f
        val wingWidth = (cx - startOffset - 18f).coerceAtLeast(0f)
        if (wingWidth < 20f) return

        val bars = 14
        val step = wingWidth / bars
        wavePaint.strokeWidth = 3.2f
        wavePaint.color = cyanBright

        for (side in intArrayOf(-1, 1)) {
            for (i in 0 until bars) {
                val frac = 1f - (i.toFloat() / bars)
                val x = cx + side * (startOffset + i * step + step * 0.5f)
                val band = smoothBands[i % smoothBands.size]
                val wave = 0.35f + 0.65f * abs(sin(timeSec * 6.5f + i * 0.7f))
                val halfH = baseRadius * (0.04f + frac * (0.14f + (energy * 0.24f + band * 0.22f) * wave))
                wavePaint.alpha = (95 + frac * 155).toInt().coerceIn(60, 255)
                canvas.drawLine(x, cy - halfH, x, cy + halfH, wavePaint)
            }
        }
    }

    private fun drawTelemetryCorners(
        canvas: Canvas,
        w: Float,
        h: Float,
        cx: Float,
        cy: Float,
        baseRadius: Float,
        timeSec: Float,
        energy: Float,
        cyan: Int,
        amber: Int
    ) {
        hudLinePaint.strokeWidth = 2f
        val diag = baseRadius * 1.15f

        // Top-left cyan callout + mini spectrum bars
        hudLinePaint.color = Color.argb(170, 56, 198, 255)
        calloutPath.reset()
        calloutPath.moveTo(cx - diag * 0.78f, cy - diag * 0.78f)
        calloutPath.lineTo(cx - diag * 1.18f, cy - diag * 1.18f)
        calloutPath.lineTo(w * 0.08f, cy - diag * 1.18f)
        canvas.drawPath(calloutPath, hudLinePaint)

        hudBarPaint.color = cyan
        val tlBaseY = cy - diag * 1.24f
        for (i in 0 until 12) {
            val bh = 6f + (18f + energy * 18f) * (0.25f + 0.75f * abs(sin(timeSec * 4.2f + i * 0.6f)))
            val bx = w * 0.08f + i * 8f
            canvas.drawRect(bx, tlBaseY - bh, bx + 4f, tlBaseY, hudBarPaint)
        }

        // Top-right amber callout + mini spectrum bars
        hudLinePaint.color = Color.argb(185, 255, 174, 72)
        calloutPath.reset()
        calloutPath.moveTo(cx + diag * 0.78f, cy - diag * 0.78f)
        calloutPath.lineTo(cx + diag * 1.18f, cy - diag * 1.18f)
        calloutPath.lineTo(w * 0.92f, cy - diag * 1.18f)
        canvas.drawPath(calloutPath, hudLinePaint)

        hudBarPaint.color = amber
        val trBaseY = cy - diag * 1.24f
        for (i in 0 until 12) {
            val bh = 5f + (16f + energy * 20f) * (0.25f + 0.75f * abs(sin(timeSec * 3.8f + i * 0.8f)))
            val bx = w * 0.92f - i * 8f - 4f
            canvas.drawRect(bx, trBaseY - bh, bx + 4f, trBaseY, hudBarPaint)
        }

        // Bottom-left cyan diagnostic bars
        hudLinePaint.color = Color.argb(165, 56, 198, 255)
        calloutPath.reset()
        calloutPath.moveTo(cx - diag * 0.75f, cy + diag * 0.75f)
        calloutPath.lineTo(cx - diag * 1.15f, cy + diag * 1.18f)
        calloutPath.lineTo(w * 0.08f, cy + diag * 1.18f)
        canvas.drawPath(calloutPath, hudLinePaint)

        hudBarPaint.color = Color.argb(190, 82, 212, 255)
        val blY = cy + diag * 1.08f
        for (i in 0 until 8) {
            val bx = w * 0.08f + i * 9f
            canvas.drawRect(bx, blY - 10f, bx + 5f, blY, hudBarPaint)
        }

        // Bottom-right amber telemetry line
        hudLinePaint.color = Color.argb(180, 255, 174, 72)
        calloutPath.reset()
        calloutPath.moveTo(cx + diag * 0.75f, cy + diag * 0.75f)
        calloutPath.lineTo(cx + diag * 1.15f, cy + diag * 1.18f)
        calloutPath.lineTo(w * 0.92f, cy + diag * 1.18f)
        canvas.drawPath(calloutPath, hudLinePaint)

        hudBarPaint.color = Color.argb(200, 255, 178, 72)
        val brY = cy + diag * 1.12f
        for (i in 0 until 10) {
            val bh = 4f + 12f * abs(sin(timeSec * 3.1f + i * 0.9f))
            val bx = w * 0.92f - i * 8f - 4f
            canvas.drawRect(bx, brY - bh, bx + 4f, brY, hudBarPaint)
        }
    }
}
