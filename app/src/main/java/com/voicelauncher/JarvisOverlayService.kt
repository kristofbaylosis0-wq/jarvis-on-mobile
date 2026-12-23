package com.voicelauncher

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.sin

/**
 * Full-screen Stark-HUD listening overlay:
 * - Non-touch-blocking ambient blue edge glow + blueprint grid + side rulers (JarvisEdgeGlowView)
 * - Floating chamfered protocol card ("JARVIS • VOICE INTERACTION PROTOCOL")
 * - Centerpiece arc-reactor orb + flanking mini waveforms around status label
 * - Bottom glowing pill displaying live transcript (tap to jump into Chat without stealing focus)
 */
class JarvisOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var rootView: FrameLayout? = null
    private var edgeGlowView: JarvisEdgeGlowView? = null
    private var orbView: JarvisOrbView? = null
    private var statusText: TextView? = null
    private var subText: TextView? = null
    private var transcriptText: TextView? = null
    private var leftWave: MiniWaveformView? = null
    private var rightWave: MiniWaveformView? = null
    private var pillWave: MiniWaveformView? = null

    private val handler = Handler(Looper.getMainLooper())
    private val autoHideRunnable = Runnable { removeOverlay() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HIDE -> {
                removeOverlay()
                stopSelf()
            }
            ACTION_UPDATE -> {
                if (rootView == null) showOverlay()
                val status = intent.getStringExtra(EXTRA_STATUS)
                val transcript = intent.getStringExtra(EXTRA_TRANSCRIPT)
                val level = intent.getFloatExtra(EXTRA_LEVEL, -1f)
                val autoHideMs = intent.getLongExtra(EXTRA_AUTO_HIDE_MS, 0L)
                applyUpdates(status, transcript, level, autoHideMs)
            }
            else -> {
                showOverlay()
                val status = intent?.getStringExtra(EXTRA_STATUS) ?: "Listening"
                val transcript = intent?.getStringExtra(EXTRA_TRANSCRIPT)
                val level = intent?.getFloatExtra(EXTRA_LEVEL, 0.25f) ?: 0.25f
                val autoHideMs = intent?.getLongExtra(EXTRA_AUTO_HIDE_MS, 0L) ?: 0L
                applyUpdates(status, transcript, level, autoHideMs)
            }
        }
        return START_NOT_STICKY
    }

    private fun applyUpdates(
        status: String?,
        transcript: String?,
        level: Float,
        autoHideMs: Long
    ) {
        if (!status.isNullOrBlank()) {
            statusText?.text = status
            orbView?.setState(status)
            edgeGlowView?.setState(status)
            subText?.text = when {
                status.contains("think", true) -> "Tap orb to dismiss // Processing command"
                status.contains("speak", true) -> "Tap orb to dismiss // Voice reply active"
                else -> "Tap orb to dismiss // Voice input active"
            }
        }
        if (transcript != null) {
            transcriptText?.text = if (transcript.isBlank()) {
                "Speak or type a command..."
            } else {
                transcript
            }
            transcriptText?.setTextColor(
                if (transcript.isBlank()) Color.parseColor("#8FAEC4") else Color.parseColor("#E6F8FF")
            )
        }
        if (level >= 0f) {
            orbView?.setAmplitude(level)
            edgeGlowView?.setAmplitude(level)
            leftWave?.setLevel(level)
            rightWave?.setLevel(level)
            pillWave?.setLevel(level)
        }
        handler.removeCallbacks(autoHideRunnable)
        if (autoHideMs > 0L) {
            handler.postDelayed(autoHideRunnable, autoHideMs)
        }
    }

    private fun showOverlay() {
        if (rootView != null) return
        if (!Settings.canDrawOverlays(this)) return

        val wm = windowManager ?: return
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val root = FrameLayout(this)

        // 1. Full-screen non-touch-blocking edge glow + blueprint grid + rulers
        val edgeGlow = JarvisEdgeGlowView(this)
        root.addView(
            edgeGlow,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // 2. Centered floating Voice Interaction Protocol card
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = ProtocolCardDrawable(dp(18).toFloat())
            setPadding(dp(26), dp(28), dp(26), dp(28))
            setOnClickListener { removeOverlay() }
        }

        val header = TextView(this).apply {
            text = "JARVIS • VOICE INTERACTION PROTOCOL"
            setTextColor(Color.parseColor("#9CC2DA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0.09f
            gravity = Gravity.CENTER
        }
        card.addView(header)

        val orb = JarvisOrbView(this).apply {
            fullHudMode = true
            showHorizontalWings = false
            setOnClickListener { removeOverlay() }
        }
        val orbParams = LinearLayout.LayoutParams(dp(236), dp(236)).apply {
            topMargin = dp(10)
            bottomMargin = dp(6)
        }
        card.addView(orb, orbParams)

        // Flanking waveform status row: —||||— Listening —||||—
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val lw = MiniWaveformView(this, bars = 12, alignRight = true)
        val rw = MiniWaveformView(this, bars = 12, alignRight = false)
        val statusTv = TextView(this).apply {
            text = "Listening"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(10), 0, dp(10), 0)
        }
        statusRow.addView(lw, LinearLayout.LayoutParams(dp(56), dp(26)))
        statusRow.addView(statusTv)
        statusRow.addView(rw, LinearLayout.LayoutParams(dp(56), dp(26)))
        card.addView(statusRow)

        val subTv = TextView(this).apply {
            text = "Tap orb to dismiss // Voice input active"
            setTextColor(Color.parseColor("#85A8C0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        }
        card.addView(subTv)

        val cardParams = FrameLayout.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.84f).toInt(),
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER
            bottomMargin = dp(24)
        }
        root.addView(card, cardParams)

        // 3. Bottom glowing capsule bar (live transcript; tap opens Chat tab)
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(16), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                colors = intArrayOf(
                    Color.parseColor("#E6071828"),
                    Color.parseColor("#E60C2236")
                )
                setStroke(dp(1.5f), Color.parseColor("#8800E5FF"))
            }
            setOnClickListener {
                removeOverlay()
                val openChat = Intent(this@JarvisOverlayService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(openChat)
            }
        }

        val micIcon = ImageView(this).apply {
            setImageResource(android.R.drawable.ic_btn_speak_now)
            setColorFilter(Color.parseColor("#5FE8FF"))
        }
        pill.addView(micIcon, LinearLayout.LayoutParams(dp(22), dp(22)))

        val trTv = TextView(this).apply {
            text = "Speak or type a command..."
            setTextColor(Color.parseColor("#8FAEC4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            maxLines = 1
            setPadding(dp(12), 0, dp(10), 0)
        }
        pill.addView(
            trTv,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        val pw = MiniWaveformView(this, bars = 10, alignRight = false)
        pill.addView(pw, LinearLayout.LayoutParams(dp(44), dp(24)))

        val pillParams = FrameLayout.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.86f).toInt(),
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(42)
        }
        root.addView(pill, pillParams)

        // Tap outside card dismisses cleanly
        root.setOnClickListener { removeOverlay() }

        rootView = root
        edgeGlowView = edgeGlow
        orbView = orb
        statusText = statusTv
        subText = subTv
        transcriptText = trTv
        leftWave = lw
        rightWave = rw
        pillWave = pw

        runCatching { wm.addView(root, params) }
    }

    private fun removeOverlay() {
        handler.removeCallbacks(autoHideRunnable)
        edgeGlowView?.stop()
        orbView?.stop()
        leftWave?.stop()
        rightWave?.stop()
        pillWave?.stop()
        rootView?.let { v ->
            runCatching { windowManager?.removeView(v) }
        }
        rootView = null
        edgeGlowView = null
        orbView = null
        statusText = null
        subText = null
        transcriptText = null
        leftWave = null
        rightWave = null
        pillWave = null
    }

    override fun onDestroy() {
        removeOverlay()
        super.onDestroy()
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            resources.displayMetrics
        ).toInt()

    /**
     * Compact animated cyan equalizer flanking the "Listening" label and bottom pill.
     */
    private class MiniWaveformView(
        context: Context,
        private val bars: Int = 12,
        private val alignRight: Boolean = false
    ) : View(context) {

        private var targetLevel = 0.25f
        private var smoothLevel = 0.25f
        private var running = true

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 3f
            strokeCap = Paint.Cap.ROUND
            color = Color.parseColor("#FF5FE8FF")
        }

        fun setLevel(level: Float) {
            targetLevel = level.coerceIn(0f, 1f)
        }

        fun stop() {
            running = false
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val cy = h / 2f
            val t = SystemClock.uptimeMillis() * 0.006f
            smoothLevel += (targetLevel - smoothLevel) * 0.2f
            val step = w / bars
            paint.strokeWidth = (step * 0.42f).coerceIn(2f, 4.5f)

            for (i in 0 until bars) {
                val frac = if (alignRight) i.toFloat() / (bars - 1) else 1f - i.toFloat() / (bars - 1)
                val envelope = 0.22f + 0.78f * frac
                val wave = 0.28f + 0.72f * abs(sin(t + i * 0.7f))
                val halfH = 2f + envelope * wave * (0.35f + smoothLevel * 0.65f) * (h * 0.46f)
                val x = step * (i + 0.5f)
                paint.alpha = (110 + 145 * frac).toInt().coerceIn(80, 255)
                canvas.drawLine(x, cy - halfH, x, cy + halfH, paint)
            }

            if (running) {
                postInvalidateOnAnimation()
            }
        }
    }

    companion object {
        const val ACTION_SHOW = "com.voicelauncher.overlay.SHOW"
        const val ACTION_UPDATE = "com.voicelauncher.overlay.UPDATE"
        const val ACTION_HIDE = "com.voicelauncher.overlay.HIDE"

        const val EXTRA_STATUS = "status"
        const val EXTRA_TRANSCRIPT = "transcript"
        const val EXTRA_LEVEL = "level"
        const val EXTRA_AUTO_HIDE_MS = "auto_hide_ms"

        fun show(context: Context, status: String = "Listening", transcript: String = "") {
            if (!Settings.canDrawOverlays(context)) return
            val i = Intent(context, JarvisOverlayService::class.java).apply {
                action = ACTION_SHOW
                putExtra(EXTRA_STATUS, status)
                putExtra(EXTRA_TRANSCRIPT, transcript)
            }
            runCatching { context.startService(i) }
        }

        fun update(
            context: Context,
            status: String? = null,
            transcript: String? = null,
            level: Float = -1f,
            autoHideMs: Long = 0L
        ) {
            if (!Settings.canDrawOverlays(context)) return
            val i = Intent(context, JarvisOverlayService::class.java).apply {
                action = ACTION_UPDATE
                if (status != null) putExtra(EXTRA_STATUS, status)
                if (transcript != null) putExtra(EXTRA_TRANSCRIPT, transcript)
                if (level >= 0f) putExtra(EXTRA_LEVEL, level)
                if (autoHideMs > 0L) putExtra(EXTRA_AUTO_HIDE_MS, autoHideMs)
            }
            runCatching { context.startService(i) }
        }

        fun hide(context: Context) {
            val i = Intent(context, JarvisOverlayService::class.java).apply {
                action = ACTION_HIDE
            }
            runCatching { context.startService(i) }
        }
    }
}
