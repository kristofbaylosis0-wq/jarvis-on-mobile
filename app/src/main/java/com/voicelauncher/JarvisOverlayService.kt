package com.voicelauncher

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Draws a two-layer Jarvis HUD over any app:
 * 1) Full-screen non-touch-blocking ambient blue edge glow (Gemini-style aura)
 * 2) Centered glowing Jarvis arc-reactor orb + live caption card
 */
class JarvisOverlayService : Service() {

    companion object {
        const val ACTION_SHOW = "com.voicelauncher.overlay.SHOW"
        const val ACTION_HIDE = "com.voicelauncher.overlay.HIDE"
        const val ACTION_AUTO_HIDE = "com.voicelauncher.overlay.AUTO_HIDE"
        const val EXTRA_DELAY_MS = "delay_ms"

        fun show(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            context.startService(Intent(context, JarvisOverlayService::class.java).apply {
                action = ACTION_SHOW
            })
        }

        fun scheduleHide(context: Context, delayMs: Long = 3500L) {
            if (!Settings.canDrawOverlays(context)) return
            context.startService(Intent(context, JarvisOverlayService::class.java).apply {
                action = ACTION_AUTO_HIDE
                putExtra(EXTRA_DELAY_MS, delayMs)
            })
        }

        fun hide(context: Context) {
            context.startService(Intent(context, JarvisOverlayService::class.java).apply {
                action = ACTION_HIDE
            })
        }
    }

    private var windowManager: WindowManager? = null
    private var edgeGlowView: JarvisEdgeGlowView? = null
    private var rootView: LinearLayout? = null
    private var orbView: JarvisOrbView? = null
    private var captionView: TextView? = null
    private var stateBadge: TextView? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable {
        removeOverlay()
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HIDE -> {
                mainHandler.removeCallbacks(hideRunnable)
                removeOverlay()
                stopSelf()
            }
            ACTION_AUTO_HIDE -> {
                val delay = intent.getLongExtra(EXTRA_DELAY_MS, 3500L)
                mainHandler.removeCallbacks(hideRunnable)
                mainHandler.postDelayed(hideRunnable, delay)
            }
            else -> {
                mainHandler.removeCallbacks(hideRunnable)
                if (Settings.canDrawOverlays(this)) {
                    ensureOverlay()
                } else {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(hideRunnable)
        removeOverlay()
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureOverlay() {
        if (rootView != null) return

        val dp = { v: Int ->
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
            ).toInt()
        }

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // Layer 1: Full-screen non-blocking ambient blue edge glow
        val glow = JarvisEdgeGlowView(this)
        val glowParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )

        // Layer 2: Centered Jarvis Orb + live caption card
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(22), dp(24), dp(20))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setColor(Color.argb(218, 6, 16, 34))
                setStroke(dp(2), Color.argb(190, 0, 195, 255))
            }
            setOnClickListener {
                removeOverlay()
                stopSelf()
            }
        }

        val badge = TextView(this).apply {
            text = "JARVIS • LISTENING"
            setTextColor(Color.rgb(110, 225, 255))
            textSize = 11f
            letterSpacing = 0.18f
            gravity = Gravity.CENTER
        }
        stateBadge = badge

        val orb = JarvisOrbView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(220), dp(220)).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        }
        orbView = orb

        val caption = TextView(this).apply {
            text = ChatStore.overlayCaption.value
            setTextColor(Color.rgb(230, 246, 255))
            textSize = 15f
            gravity = Gravity.CENTER
            maxLines = 4
            layoutParams = LinearLayout.LayoutParams(dp(270), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        captionView = caption

        val hint = TextView(this).apply {
            text = "Tap orb to dismiss"
            setTextColor(Color.argb(145, 148, 200, 235))
            textSize = 11f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        container.addView(badge)
        container.addView(orb)
        container.addView(caption)
        container.addView(hint)

        val cardParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        try {
            windowManager?.addView(glow, glowParams)
            edgeGlowView = glow
            windowManager?.addView(container, cardParams)
            rootView = container
            observeMetrics()
        } catch (_: Throwable) {
            removeOverlay()
            stopSelf()
        }
    }

    private fun observeMetrics() {
        scope.launch {
            ChatStore.audioLevel.collectLatest { level ->
                orbView?.updateAudio(level, ChatStore.audioBands.value)
                edgeGlowView?.updateAudio(level)
            }
        }
        scope.launch {
            ChatStore.audioBands.collectLatest { bands ->
                orbView?.updateAudio(ChatStore.audioLevel.value, bands)
            }
        }
        scope.launch {
            ChatStore.orbState.collectLatest { state ->
                orbView?.setState(state)
                edgeGlowView?.setState(state)
                stateBadge?.text = "JARVIS • ${state.uppercase()}"
            }
        }
        scope.launch {
            ChatStore.overlayCaption.collectLatest { text ->
                captionView?.text = text
            }
        }
    }

    private fun removeOverlay() {
        rootView?.let {
            try { windowManager?.removeView(it) } catch (_: Throwable) {}
        }
        edgeGlowView?.let {
            try { windowManager?.removeView(it) } catch (_: Throwable) {}
        }
        rootView = null
        edgeGlowView = null
        orbView = null
        captionView = null
        stateBadge = null
    }
}
