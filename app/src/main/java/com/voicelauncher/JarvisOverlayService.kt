package com.voicelauncher

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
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
import kotlin.math.abs
import kotlin.math.sin

/**
 * HUD v2 listening overlay matching the refined cyan + amber 'J' reactor mockup:
 * - Full-screen ambient blue edge glow + blueprint grid + side rulers (JarvisEdgeGlowView)
 * - Floating notched chamfered protocol card with amber side rails & slanted header bars
 * - Centerpiece arc-reactor orb with glowing neon 'J' + tilted orbital ellipse
 * - Centered tapered audio-reactive equalizer bar strip above "Listening..." / "Tap to dismiss"
 * - Bottom glowing pill displaying live heard transcript (tap to jump to Chat)
 */
class JarvisOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var rootView: FrameLayout? = null
    private var edgeGlowView: JarvisEdgeGlowView? = null
    private var orbView: JarvisOrbView? = null
    private var headerText: TextView? = null
    private var statusText: TextView? = null
    private var subText: TextView? = null
    private var transcriptText: TextView? = null
    private var eqView: CenterEqualizerView? = null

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
                val status = intent?.getStringExtra(EXTRA_STATUS) ?: "Listening..."
                val transcript = intent?.getStringExtra(EXTRA_TRANSCRIPT)
                val level = intent?.getFloatExtra(EXTRA_LEVEL, 0.28f) ?: 0.28f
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
            val upper = status.replace(".", "").trim().uppercase()
            headerText?.text = "JARVIS • $upper"
            orbView?.setState(status)
            edgeGlowView?.setState(status)
            subText?.text = when {
                status.contains("think", true) -> "Processing command..."
                status.contains("speak", true) -> "Voice reply active"
                else -> "Tap to dismiss"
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
            eqView?.setLevel(level)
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

        // 1. Full-screen ambient blue edge glow + blueprint grid + side rulers
        val edgeGlow = JarvisEdgeGlowView(this)
        root.addView(
            edgeGlow,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // 2. Centered floating HUD v2 protocol card
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = ProtocolCardDrawable(dp(26).toFloat())
            setPadding(dp(24), dp(22), dp(24), dp(26))
            setOnClickListener { removeOverlay() }
        }

        val header = TextView(this).apply {
            text = "JARVIS • LISTENING"
            setTextColor(Color.parseColor("#6CF0FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.14f
            gravity = Gravity.CENTER
        }
        card.addView(header)

        val orb = JarvisOrbView(this).apply {
            fullHudMode = true
            showHorizontalWings = false
            showJEmblem = true
            setOnClickListener { removeOverlay() }
        }
        val orbParams = LinearLayout.LayoutParams(dp(250), dp(250)).apply {
            topMargin = dp(8)
        }
        card.addView(orb, orbParams)

        // Tapered centered equalizer bar strip (mirrors mockup)
        val eq = CenterEqualizerView(this)
        val eqParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(40)
        ).apply {
            leftMargin = dp(8)
            rightMargin = dp(8)
            bottomMargin = dp(8)
        }
        card.addView(eq, eqParams)

        val statusTv = TextView(this).apply {
            text = "Listening..."
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        card.addView(statusTv)

        val subTv = TextView(this).apply {
            text = "Tap to dismiss"
            setTextColor(Color.parseColor("#85A8C0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }
        card.addView(subTv)

        val cardParams = FrameLayout.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.88f).toInt(),
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER
            bottomMargin = dp(20)
        }
        root.addView(card, cardParams)

        // 3. Bottom glowing capsule pill (live transcript; tap opens Chat)
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(16), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                colors = intArrayOf(
                    Color.parseColor("#E6061626"),
                    Color.parseColor("#E60C2338")
                )
                setStroke(dp(1.8f), Color.parseColor("#AA00E5FF"))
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
            setPadding(dp(12), 0, dp(8), 0)
        }
        pill.addView(
            trTv,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        val pillParams = FrameLayout.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.88f).toInt(),
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(40)
        }
        root.addView(pill, pillParams)

        root.setOnClickListener { removeOverlay() }

        rootView = root
        edgeGlowView = edgeGlow
        orbView = orb
        headerText = header
        statusText = statusTv
        subText = subTv
        transcriptText = trTv
        eqView = eq

        runCatching { wm.addView(root, params) }
    }

    private fun removeOverlay() {
        handler.removeCallbacks(autoHideRunnable)
        edgeGlowView?.stop()
        orbView?.stop()
        eqView?.stop()
        rootView?.let { v ->
            runCatching { windowManager?.removeView(v) }
        }
        rootView = null
        edgeGlowView = null
        orbView = null
        headerText = null
        statusText = null
        subText = null
        transcriptText = null
        eqView = null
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
     * Full-width centered cyan equalizer strip peaking in the middle (mirrors HUD v2 mockup).
     */
    private class CenterEqualizerView(context: Context) : View(context) {
        private var targetLevel = 0.30f
        private var smoothLevel = 0.30f
        private var running = true
        private val barCount = 37

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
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

            val baseLineY = h * 0.86f
            val maxBarH = h * 0.78f
            val t = SystemClock.uptimeMillis() * 0.006f
            smoothLevel += (targetLevel - smoothLevel) * 0.2f

            val step = w / barCount
            paint.strokeWidth = (step * 0.44f).coerceIn(2.2f, 5f)
            paint.shader = LinearGradient(
                0f, baseLineY - maxBarH, 0f, baseLineY,
                intArrayOf(Color.parseColor("#FFB5F9FF"), Color.parseColor("#FF00B8FF")),
                null,
                Shader.TileMode.CLAMP
            )

            for (i in 0 until barCount) {
                val centerFrac = 1f - abs(i - (barCount - 1) / 2f) / ((barCount - 1) / 2f)
                val envelope = centerFrac * centerFrac
                val wave = 0.28f + 0.72f * abs(sin(t + i * 0.48f))
                val barH = 2.5f + envelope * wave * (0.4f + smoothLevel * 0.6f) * maxBarH
                val x = step * (i + 0.5f)
                paint.alpha = (90 + 165 * centerFrac).toInt().coerceIn(70, 255)
                canvas.drawLine(x, baseLineY, x, baseLineY - barH, paint)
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

        fun show(context: Context, status: String = "Listening...", transcript: String = "") {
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

        fun scheduleHide(context: Context, delayMs: Long = 2200L) {
            if (!Settings.canDrawOverlays(context)) return
            val i = Intent(context, JarvisOverlayService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_AUTO_HIDE_MS, delayMs)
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
