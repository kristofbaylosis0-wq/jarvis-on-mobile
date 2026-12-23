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
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Stark-HUD Arc Reactor orb with:
 * - Glowing plasma-blue core
 * - Counter-rotating cyan + amber/gold segmented rings
 * - 96-tick outer calibration ring
 * - Audio-reactive waveform ring & optional horizontal wings
 * - Diagonal callout connector lines in fullHudMode
 */
class JarvisOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var fullHudMode: Boolean = false
    var showHorizontalWings: Boolean = true

    private var targetLevel = 0.22f
    private var smoothLevel = 0.22f
    private var pitchFactor = 0.5f
    private var externalBars: FloatArray? = null
    private var isThinking = false
    private var isSpeaking = false
    private var isAnimating = false

    private val oval = RectF()

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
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
            for (v in samples) sum += kotlin.math.abs(v)
            pitchFactor = (sum / samples.size).coerceIn(0f, 1f)
        }
    }

    fun updateAudio(samples: FloatArray, pitch: Float = 0.5f) {
        if (samples.isEmpty()) return
        externalBars = samples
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

        val cx = w / 2f
        val cy = h / 2f
        val baseR = min(w, h) * if (fullHudMode && showHorizontalWings) 0.34f else 0.41f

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

        if (fullHudMode) {
            val innerD = baseR * 0.96f
            val outerD = baseR * 1.18f
            val diagAngles = floatArrayOf(45f, 135f, 225f, 315f)
            for (deg in diagAngles) {
                val rad = Math.toRadians(deg.toDouble())
                val x1 = cx + cos(rad).toFloat() * innerD
                val y1 = cy + sin(rad).toFloat() * innerD
                val x2 = cx + cos(rad).toFloat() * outerD
                val y2 = cy + sin(rad).toFloat() * outerD
                canvas.drawLine(x1, y1, x2, y2, diagPaint)
                val shelf = if (cos(rad) > 0) 18f else -18f
                canvas.drawLine(x2, y2, x2 + shelf, y2, diagPaint)
            }
            canvas.drawLine(cx - baseR * 1.12f, cy, cx - baseR * 0.42f, cy, diagPaint)
            canvas.drawLine(cx + baseR * 0.42f, cy, cx + baseR * 1.12f, cy, diagPaint)
            canvas.drawLine(cx, cy - baseR * 1.12f, cx, cy - baseR * 0.42f, diagPaint)
            canvas.drawLine(cx, cy + baseR * 0.42f, cx, cy + baseR * 1.12f, diagPaint)
        }

        corePaint.shader = RadialGradient(
            cx, cy, baseR * 1.05f,
            intArrayOf(
                Color.argb((125 + 65 * amp).toInt(), 0, 212, 255),
                Color.argb(46, 0, 140, 220),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, baseR * 1.05f, corePaint)

        val tickR = baseR * 0.98f
        tickPaint.strokeWidth = (baseR * 0.011f).coerceAtLeast(1.2f)
        for (i in 0 until 96) {
            val angle = Math.toRadians((i * 3.75) + (t * 6.0 * speedMul))
            val isMajor = i % 8 == 0
            val len = if (isMajor) baseR * 0.085f else baseR * 0.042f
            tickPaint.color = when {
                isMajor && (i % 16 == 0) -> amber
                isMajor -> lightCyan
                else -> deepCyan
            }
            val x1 = cx + cos(angle).toFloat() * (tickR - len)
            val y1 = cy + sin(angle).toFloat() * (tickR - len)
            val x2 = cx + cos(angle).toFloat() * tickR
            val y2 = cy + sin(angle).toFloat() * tickR
            canvas.drawLine(x1, y1, x2, y2, tickPaint)
        }

        val rArcOuter = baseR * 0.85f
        oval.set(cx - rArcOuter, cy - rArcOuter, cx + rArcOuter, cy + rArcOuter)
        val rot1 = (t * 28f * speedMul) % 360f
        ringPaint.strokeWidth = (baseR * 0.036f).coerceAtLeast(2.5f)
        ringPaint.color = cyan
        canvas.drawArc(oval, rot1, 78f, false, ringPaint)
        canvas.drawArc(oval, rot1 + 145f, 64f, false, ringPaint)
        ringPaint.color = amber
        canvas.drawArc(oval, rot1 + 250f, 38f, false, ringPaint)

        val rArcMid = baseR * 0.74f
        oval.set(cx - rArcMid, cy - rArcMid, cx + rArcMid, cy + rArcMid)
        val rot2 = (-t * 42f * speedMul) % 360f
        ringPaint.strokeWidth = (baseR * 0.022f).coerceAtLeast(1.8f)
        ringPaint.color = softAmber
        canvas.drawArc(oval, rot2, 54f, false, ringPaint)
        canvas.drawArc(oval, rot2 + 180f, 68f, false, ringPaint)
        ringPaint.color = lightCyan
        canvas.drawArc(oval, rot2 + 95f, 52f, false, ringPaint)

        val waveBaseR = baseR * 0.56f
        val barCount = 56
        val bars = externalBars
        wavePaint.strokeWidth = (baseR * 0.015f).coerceAtLeast(1.6f)
        for (i in 0 until barCount) {
            val angleDeg = (360f / barCount) * i
            val rad = Math.toRadians((angleDeg + t * 14f).toDouble())
            val wave = if (bars != null && bars.isNotEmpty()) {
                (0.25f + 0.75f * kotlin.math.abs(bars[i % bars.size]).coerceIn(0f, 1f))
            } else {
                (0.35f + 0.65f * kotlin.math.abs(sin(t * (5.2f + pitchFactor * 2f) + i * 0.45f)))
            }
            val hBar = (baseR * 0.04f) + wave * amp * baseR * 0.14f
            wavePaint.color = if (i % 7 == 0) lightCyan else cyan
            val x1 = cx + cos(rad).toFloat() * (waveBaseR - hBar * 0.42f)
            val y1 = cy + sin(rad).toFloat() * (waveBaseR - hBar * 0.42f)
            val x2 = cx + cos(rad).toFloat() * (waveBaseR + hBar * 0.58f)
            val y2 = cy + sin(rad).toFloat() * (waveBaseR + hBar * 0.58f)
            canvas.drawLine(x1, y1, x2, y2, wavePaint)
        }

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

        if (fullHudMode && showHorizontalWings) {
            drawHorizontalWing(canvas, cx - baseR * 1.04f, cy, -1f, baseR * 0.52f, t, amp, cyan)
            drawHorizontalWing(canvas, cx + baseR * 1.04f, cy, 1f, baseR * 0.52f, t, amp, cyan)
        }

        corePaint.shader = null

        if (isAnimating) {
            postInvalidateOnAnimation()
        }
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
                0.25f + 0.75f * kotlin.math.abs(ext[i % ext.size]).coerceIn(0f, 1f)
            } else {
                0.25f + 0.75f * kotlin.math.abs(sin(t * 6.5f + i * 0.62f))
            }
            val halfH = 3f + env * mod * amp * 42f
            val x = startX + dir * (i * step)
            canvas.drawLine(x, cy - halfH, x, cy + halfH, wavePaint)
        }
    }
}
