package com.voicelauncher

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private lateinit var rootLayout: View
    private lateinit var headerOrb: JarvisOrbView
    private lateinit var tvHeaderSubtitle: TextView
    private lateinit var btnTabChat: TextView
    private lateinit var btnTabSetup: TextView

    private lateinit var chatContainer: View
    private lateinit var setupContainer: ScrollView
    private lateinit var chatMessagesList: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var etChatInput: EditText

    private lateinit var tvListenerStatus: TextView
    private lateinit var tvModelStatus: TextView
    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvShizukuStatus: TextView
    private lateinit var tvAccessStatus: TextView
    private lateinit var etWakeWord: EditText
    private lateinit var etApiUrl: EditText
    private lateinit var etModel: EditText
    private lateinit var etApiKey: EditText
    private lateinit var btnToggleWake: Button
    private lateinit var btnToggleVoiceReply: Button
    private lateinit var btnDownloadModel: Button

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshStatuses() }

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { code, _ ->
        if (code == ShizukuHelper.REQUEST_CODE) runOnUiThread { refreshStatuses() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Proper edge-to-edge dark status/nav bar handling for Android 15/16
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContentView(R.layout.activity_main)
        JarvisSpeaker.init(this)

        rootLayout = findViewById(R.id.rootLayout)
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        headerOrb = findViewById(R.id.headerOrb)
        tvHeaderSubtitle = findViewById(R.id.tvHeaderSubtitle)
        btnTabChat = findViewById(R.id.btnTabChat)
        btnTabSetup = findViewById(R.id.btnTabSetup)

        chatContainer = findViewById(R.id.chatContainer)
        setupContainer = findViewById(R.id.setupContainer)
        chatMessagesList = findViewById(R.id.chatMessagesList)
        chatScroll = findViewById(R.id.chatScroll)
        etChatInput = findViewById(R.id.etChatInput)

        tvListenerStatus = findViewById(R.id.tvListenerStatus)
        tvModelStatus = findViewById(R.id.tvModelStatus)
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvShizukuStatus = findViewById(R.id.tvShizukuStatus)
        tvAccessStatus = findViewById(R.id.tvAccessStatus)
        etWakeWord = findViewById(R.id.etWakeWord)
        etApiUrl = findViewById(R.id.etApiUrl)
        etModel = findViewById(R.id.etModel)
        etApiKey = findViewById(R.id.etApiKey)
        btnToggleWake = findViewById(R.id.btnToggleWake)
        btnToggleVoiceReply = findViewById(R.id.btnToggleVoiceReply)
        btnDownloadModel = findViewById(R.id.btnDownloadModel)

        btnTabChat.setOnClickListener { selectTab(chat = true) }
        btnTabSetup.setOnClickListener {
            selectTab(chat = false)
            refreshStatuses()
        }

        etWakeWord.setText(Prefs.getWakeWord(this))
        etApiUrl.setText(Prefs.getApiUrl(this))
        etModel.setText(Prefs.getModel(this))
        etApiKey.setText(Prefs.getApiKey(this))

        findViewById<Button>(R.id.btnSaveWakeWord).setOnClickListener {
            val saved = Prefs.setWakeWord(this, etWakeWord.text.toString())
            etWakeWord.setText(saved)
            Toast.makeText(this, "Voice word set to \"$saved\" (live!)", Toast.LENGTH_SHORT).show()
            if (ChatStore.isListening.value) {
                ChatStore.setStatus("Listening silently for \"$saved\"")
            }
        }

        btnToggleVoiceReply.setOnClickListener {
            Prefs.setVoiceReplyEnabled(this, !Prefs.isVoiceReplyEnabled(this))
            refreshStatuses()
        }

        findViewById<Button>(R.id.btnOverlayPerm).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } else {
                Toast.makeText(this, "Overlay permission already enabled!", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnPreviewOverlay).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Grant overlay permission first.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            ChatStore.setOrbState("listening")
            ChatStore.setOverlayCaption("Jarvis HUD online. Tap to dismiss.")
            JarvisOverlayService.show(this)
            JarvisSpeaker.speak(this, "Jarvis online and ready.")
        }

        findViewById<Button>(R.id.btnSaveAi).setOnClickListener {
            Prefs.setApiUrl(this, etApiUrl.text.toString())
            Prefs.setModel(this, etModel.text.toString())
            Prefs.setApiKey(this, etApiKey.text.toString())
            Toast.makeText(this, "AI settings saved", Toast.LENGTH_SHORT).show()
        }

        val sendAction = {
            val msg = etChatInput.text.toString().trim()
            if (msg.isNotEmpty()) {
                etChatInput.setText("")
                lifecycleScope.launch { JarvisAgent.handleUserRequest(this@MainActivity, msg) }
            }
        }
        findViewById<TextView>(R.id.btnSendChat).setOnClickListener { sendAction() }
        etChatInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendAction()
                true
            } else false
        }

        findViewById<Button>(R.id.btnMicPerms).setOnClickListener {
            val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            permLauncher.launch(perms.toTypedArray())
        }

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnShizuku).setOnClickListener {
            if (!ShizukuHelper.isBinderAlive()) {
                Toast.makeText(this, "Start Shizuku app first.", Toast.LENGTH_SHORT).show()
            } else {
                ShizukuHelper.requestPermission()
            }
        }

        findViewById<Button>(R.id.btnBattery).setOnClickListener {
            val pm = getSystemService(PowerManager::class.java)
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                })
            } else {
                Toast.makeText(this, "Already unrestricted!", Toast.LENGTH_SHORT).show()
            }
        }

        btnDownloadModel.setOnClickListener {
            btnDownloadModel.isEnabled = false
            lifecycleScope.launch {
                val res = ModelManager.downloadAndExtract(this@MainActivity) { msg ->
                    runOnUiThread { tvModelStatus.text = "Offline voice model: $msg" }
                }
                if (res.isFailure) {
                    tvModelStatus.text = "Download failed: ${res.exceptionOrNull()?.message}"
                    btnDownloadModel.isEnabled = true
                } else refreshStatuses()
            }
        }

        btnToggleWake.setOnClickListener {
            if (ChatStore.isListening.value) {
                stopService(Intent(this, VoiceWakeService::class.java).apply {
                    action = VoiceWakeService.ACTION_STOP
                })
            } else {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                    return@setOnClickListener
                }
                if (!ModelManager.isModelReady(this)) {
                    Toast.makeText(this, "Download offline model first.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, VoiceWakeService::class.java).apply { action = VoiceWakeService.ACTION_START }
                )
            }
        }

        Shizuku.addRequestPermissionResultListener(shizukuPermListener)
        observeFlows()
        refreshStatuses()
    }

    override fun onResume() {
        super.onResume()
        refreshStatuses()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermListener)
        super.onDestroy()
    }

    private fun selectTab(chat: Boolean) {
        chatContainer.visibility = if (chat) View.VISIBLE else View.GONE
        setupContainer.visibility = if (chat) View.GONE else View.VISIBLE

        btnTabChat.setBackgroundResource(if (chat) R.drawable.bg_tab_active else android.R.color.transparent)
        btnTabChat.setTextColor(if (chat) Color.parseColor("#041320") else Color.parseColor("#9BC4E2"))

        btnTabSetup.setBackgroundResource(if (!chat) R.drawable.bg_tab_active else android.R.color.transparent)
        btnTabSetup.setTextColor(if (!chat) Color.parseColor("#041320") else Color.parseColor("#9BC4E2"))
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics
    ).toInt()

    private fun renderChatMessages(list: List<ChatEntry>) {
        chatMessagesList.removeAllViews()
        for (entry in list) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                gravity = when (entry.role) {
                    "user" -> Gravity.END
                    "tool" -> Gravity.START
                    else -> Gravity.START
                }
            }

            val bubble = TextView(this).apply {
                text = entry.text
                maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
                when (entry.role) {
                    "user" -> {
                        setTextColor(Color.parseColor("#031321"))
                        textSize = 14f
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(16).toFloat()
                            setColor(Color.parseColor("#00B8FF"))
                        }
                    }
                    "tool" -> {
                        setTextColor(Color.parseColor("#6AC8F5"))
                        typeface = Typeface.MONOSPACE
                        textSize = 11.5f
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(10).toFloat()
                            setColor(Color.parseColor("#0A1526"))
                            setStroke(dp(1), Color.parseColor("#1B385E"))
                        }
                    }
                    else -> {
                        setTextColor(Color.parseColor("#E6F2FC"))
                        textSize = 14f
                        setLineSpacing(dp(2).toFloat(), 1f)
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(16).toFloat()
                            setColor(Color.parseColor("#0F1B30"))
                            setStroke(dp(1), Color.parseColor("#1E3B63"))
                        }
                    }
                }
            }

            row.addView(bubble)
            chatMessagesList.addView(row)
        }
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun observeFlows() {
        lifecycleScope.launch {
            ChatStore.messages.collectLatest { list -> renderChatMessages(list) }
        }
        lifecycleScope.launch {
            ChatStore.listenerStatus.collectLatest { status ->
                tvListenerStatus.text = status
                tvHeaderSubtitle.text = status
            }
        }
        lifecycleScope.launch {
            ChatStore.isListening.collectLatest { active ->
                btnToggleWake.text = if (active) "Stop Silent Listener" else "Start Silent Listener"
                btnToggleWake.backgroundTintList = android.content.res.ColorStateList.valueOf(
                    if (active) Color.parseColor("#E11D48") else Color.parseColor("#00B8FF")
                )
                btnToggleWake.setTextColor(if (active) Color.WHITE else Color.parseColor("#031321"))
            }
        }
        lifecycleScope.launch {
            ChatStore.orbState.collectLatest { state -> headerOrb.setState(state) }
        }
        lifecycleScope.launch {
            ChatStore.audioLevel.collectLatest { level ->
                headerOrb.updateAudio(level, ChatStore.audioBands.value)
            }
        }
    }

    private fun refreshStatuses() {
        val modelOk = ModelManager.isModelReady(this)
        tvModelStatus.text = if (modelOk) "● Offline voice model: Ready (zero chime)" else "○ Offline voice model: Not downloaded"
        tvModelStatus.setTextColor(Color.parseColor(if (modelOk) "#34D399" else "#94A3B8"))
        btnDownloadModel.isEnabled = !modelOk

        val overlayOk = Settings.canDrawOverlays(this)
        tvOverlayStatus.text = if (overlayOk) "● Blue Jarvis Overlay: Enabled" else "○ Blue Jarvis Overlay: Disabled"
        tvOverlayStatus.setTextColor(Color.parseColor(if (overlayOk) "#34D399" else "#94A3B8"))

        btnToggleVoiceReply.text = if (Prefs.isVoiceReplyEnabled(this)) {
            "Jarvis Voice Reply (TTS): ON"
        } else {
            "Jarvis Voice Reply (TTS): OFF"
        }

        val shizukuOk = ShizukuHelper.hasPermission()
        tvShizukuStatus.text = (if (shizukuOk) "● " else "○ ") + "Shizuku: ${ShizukuHelper.statusText()}"
        tvShizukuStatus.setTextColor(Color.parseColor(if (shizukuOk) "#34D399" else "#94A3B8"))

        val accessOk = JarvisAccessibilityService.instance != null
        tvAccessStatus.text = if (accessOk) "● Accessibility Service: Enabled" else "○ Accessibility Service: Disabled"
        tvAccessStatus.setTextColor(Color.parseColor(if (accessOk) "#34D399" else "#94A3B8"))
    }
}
