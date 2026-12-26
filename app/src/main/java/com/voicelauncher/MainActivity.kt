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
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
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
    private lateinit var heroOrb: JarvisOrbView
    private lateinit var tvHeaderSubtitle: TextView
    private lateinit var btnTabChat: TextView
    private lateinit var btnTabSetup: TextView

    private lateinit var chatContainer: View
    private lateinit var setupContainer: ScrollView
    private lateinit var chatMessagesList: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var etChatInput: EditText

    private lateinit var tvListenerStatus: TextView
    private lateinit var tvSetupWakeBadge: TextView
    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvModelStatus: TextView
    private lateinit var capabilityRowsContainer: LinearLayout

    private lateinit var etWakeWord: EditText
    private lateinit var etApiUrl: EditText
    private lateinit var etModel: EditText
    private lateinit var etApiKey: EditText

    // Model 2 (Talking Mode)
    private lateinit var btnToggleTalkingMode: TextView
    private lateinit var etLiveApiUrl: EditText
    private lateinit var etLiveModel: EditText
    private lateinit var etLiveApiKey: EditText
    private lateinit var tvTalkingTtsNote: TextView

    // Optional Cloud STT
    private lateinit var btnToggleSttMode: TextView
    private lateinit var etCloudSttUrl: EditText
    private lateinit var etCloudSttModel: EditText
    private lateinit var etCloudSttApiKey: EditText
    private lateinit var btnSaveStt: TextView

    // OEM Permission Helper
    private lateinit var tvOemGuidance: TextView
    private lateinit var btnOemAppInfo: TextView
    private lateinit var btnOemPerms: TextView
    private lateinit var btnOemBattery: TextView

    private lateinit var btnToggleWake: TextView
    private lateinit var btnToggleVoiceReply: TextView
    private lateinit var btnDownloadModel: TextView
    private lateinit var btnDownloadModelMulti: TextView

    private lateinit var etMcpName: EditText
    private lateinit var etMcpUrl: EditText
    private lateinit var etMcpToken: EditText
    private lateinit var tvMcpBadge: TextView
    private lateinit var mcpServersContainer: LinearLayout
    private lateinit var mcpAllowlistContainer: LinearLayout

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshStatuses() }

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { _, _ ->
        runOnUiThread { refreshStatuses() }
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

        // Wire the Stark-HUD MCP PERMISSION dialog (fail-closed if activity finishes)
        McpApprovalDialog.install(
            activity = this,
            onOpenSetup = {
                selectTab(chat = false)
                refreshStatuses()
            }
        )

        rootLayout = findViewById(R.id.rootLayout)
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        heroOrb = findViewById(R.id.heroOrb)
        heroOrb.fullHudMode = true
        heroOrb.showHorizontalWings = false
        heroOrb.showJEmblem = true

        tvHeaderSubtitle = findViewById(R.id.tvHeaderSubtitle)
        btnTabChat = findViewById(R.id.btnTabChat)
        btnTabSetup = findViewById(R.id.btnTabSetup)

        chatContainer = findViewById(R.id.chatContainer)
        setupContainer = findViewById(R.id.setupContainer)
        chatMessagesList = findViewById(R.id.chatMessagesList)
        chatScroll = findViewById(R.id.chatScroll)
        etChatInput = findViewById(R.id.etChatInput)

        tvListenerStatus = findViewById(R.id.tvListenerStatus)
        tvSetupWakeBadge = findViewById(R.id.tvSetupWakeBadge)
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvModelStatus = findViewById(R.id.tvModelStatus)
        capabilityRowsContainer = findViewById(R.id.capabilityRowsContainer)

        etWakeWord = findViewById(R.id.etWakeWord)
        etApiUrl = findViewById(R.id.etApiUrl)
        etModel = findViewById(R.id.etModel)
        etApiKey = findViewById(R.id.etApiKey)

        btnToggleTalkingMode = findViewById(R.id.btnToggleTalkingMode)
        etLiveApiUrl = findViewById(R.id.etLiveApiUrl)
        etLiveModel = findViewById(R.id.etLiveModel)
        etLiveApiKey = findViewById(R.id.etLiveApiKey)
        tvTalkingTtsNote = findViewById(R.id.tvTalkingTtsNote)

        btnToggleSttMode = findViewById(R.id.btnToggleSttMode)
        etCloudSttUrl = findViewById(R.id.etCloudSttUrl)
        etCloudSttModel = findViewById(R.id.etCloudSttModel)
        etCloudSttApiKey = findViewById(R.id.etCloudSttApiKey)
        btnSaveStt = findViewById(R.id.btnSaveStt)

        tvOemGuidance = findViewById(R.id.tvOemGuidance)
        btnOemAppInfo = findViewById(R.id.btnOemAppInfo)
        btnOemPerms = findViewById(R.id.btnOemPerms)
        btnOemBattery = findViewById(R.id.btnOemBattery)

        btnToggleWake = findViewById(R.id.btnToggleWake)
        btnToggleVoiceReply = findViewById(R.id.btnToggleVoiceReply)
        btnDownloadModel = findViewById(R.id.btnDownloadModel)
        btnDownloadModelMulti = findViewById(R.id.btnDownloadModelMulti)

        etMcpName = findViewById(R.id.etMcpName)
        etMcpUrl = findViewById(R.id.etMcpUrl)
        etMcpToken = findViewById(R.id.etMcpToken)
        tvMcpBadge = findViewById(R.id.tvMcpBadge)
        mcpServersContainer = findViewById(R.id.mcpServersContainer)
        mcpAllowlistContainer = findViewById(R.id.mcpAllowlistContainer)

        // Bind the 4 Setup holographic emblem views
        findViewById<HudEmblemView>(R.id.emblemWakeMic).emblemType = HudEmblemView.Type.MIC
        findViewById<HudEmblemView>(R.id.emblemReactorJ).emblemType = HudEmblemView.Type.REACTOR_J
        findViewById<HudEmblemView>(R.id.emblemBrain).emblemType = HudEmblemView.Type.BRAIN
        findViewById<HudEmblemView>(R.id.emblemShield).emblemType = HudEmblemView.Type.SHIELD

        applyHudStyling()
        selectTab(chat = true)

        btnTabChat.setOnClickListener { selectTab(chat = true) }
        btnTabSetup.setOnClickListener {
            selectTab(chat = false)
            refreshStatuses()
        }

        // Load saved preferences into fields
        etWakeWord.setText(Prefs.getWakeWord(this))
        etApiUrl.setText(Prefs.getApiUrl(this))
        etModel.setText(Prefs.getModel(this))
        etApiKey.setText(Prefs.getApiKey(this))

        etLiveApiUrl.setText(Prefs.getLiveApiUrl(this))
        etLiveModel.setText(Prefs.getLiveModel(this))
        etLiveApiKey.setText(Prefs.getLiveApiKey(this))

        etCloudSttUrl.setText(Prefs.getCloudSttUrl(this))
        etCloudSttModel.setText(Prefs.getCloudSttModel(this))
        etCloudSttApiKey.setText(Prefs.getCloudSttApiKey(this))

        // Live preview of TTS auto-skip policy while typing the Talking Mode model name
        etLiveModel.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateTalkingTtsNote(s?.toString().orEmpty())
            }
        })

        findViewById<TextView>(R.id.btnSaveWakeWord).setOnClickListener {
            val saved = Prefs.setWakeWord(this, etWakeWord.text.toString())
            etWakeWord.setText(saved)
            Toast.makeText(this, "Voice word set to \"$saved\" (live!)", Toast.LENGTH_SHORT).show()
        }

        findViewById<TextView>(R.id.btnOverlayPerm).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }

        findViewById<TextView>(R.id.btnPreviewOverlay).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Allow Display Over Other Apps first.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            JarvisOverlayService.show(this)
            JarvisOverlayService.update(
                this,
                status = "Preview",
                transcript = "Jarvis systems online.",
                autoHideMs = 4_000L
            )
            if (Prefs.isVoiceReplyEnabled(this)) {
                JarvisSpeaker.speak(this, "Jarvis systems online.")
            }
        }

        btnToggleVoiceReply.setOnClickListener {
            Prefs.setVoiceReplyEnabled(this, !Prefs.isVoiceReplyEnabled(this))
            refreshStatuses()
        }

        btnToggleTalkingMode.setOnClickListener {
            Prefs.setTalkingModeEnabled(this, !Prefs.isTalkingModeEnabled(this))
            refreshStatuses()
        }

        findViewById<TextView>(R.id.btnSaveAi).setOnClickListener {
            Prefs.setApiUrl(this, etApiUrl.text.toString())
            Prefs.setModel(this, etModel.text.toString())
            Prefs.setApiKey(this, etApiKey.text.toString())
            Prefs.setLiveApiUrl(this, etLiveApiUrl.text.toString())
            Prefs.setLiveModel(this, etLiveModel.text.toString())
            Prefs.setLiveApiKey(this, etLiveApiKey.text.toString())
            updateTalkingTtsNote(etLiveModel.text.toString())
            Toast.makeText(this, "AI & Talking Mode settings saved", Toast.LENGTH_SHORT).show()
        }

        btnToggleSttMode.setOnClickListener {
            val next = if (Prefs.getSttMode(this) == Prefs.STT_MODE_CLOUD) {
                Prefs.STT_MODE_OFFLINE
            } else {
                Prefs.STT_MODE_CLOUD
            }
            Prefs.setSttMode(this, next)
            refreshStatuses()
        }

        btnSaveStt.setOnClickListener {
            Prefs.setCloudSttUrl(this, etCloudSttUrl.text.toString())
            Prefs.setCloudSttModel(this, etCloudSttModel.text.toString())
            Prefs.setCloudSttApiKey(this, etCloudSttApiKey.text.toString())
            Toast.makeText(this, "Cloud STT settings saved", Toast.LENGTH_SHORT).show()
            refreshStatuses()
        }

        btnOemAppInfo.setOnClickListener { OemPermissionHelper.openAppInfo(this) }
        btnOemPerms.setOnClickListener { OemPermissionHelper.openOemPermissions(this) }
        btnOemBattery.setOnClickListener { OemPermissionHelper.openIgnoreBatteryOptimizations(this) }

        findViewById<TextView>(R.id.btnAddMcpServer).setOnClickListener {
            addMcpServerFromForm()
        }

        val sendAction = {
            val msg = etChatInput.text.toString().trim()
            if (msg.isNotEmpty()) {
                etChatInput.setText("")
                lifecycleScope.launch {
                    JarvisAgent.handleUserRequest(
                        context = this@MainActivity,
                        userText = msg,
                        isTalkingMode = false
                    )
                }
            }
        }
        findViewById<ImageButton>(R.id.btnSendChat).setOnClickListener { sendAction() }
        etChatInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendAction()
                true
            } else false
        }

        btnToggleWake.setOnClickListener { toggleListenerAction() }
        findViewById<ImageView>(R.id.btnMicQuick).setOnClickListener { toggleListenerAction() }

        btnDownloadModel.setOnClickListener { startModelDownload(ModelManager.WhisperVariant.EN) }
        btnDownloadModelMulti.setOnClickListener { startModelDownload(ModelManager.WhisperVariant.MULTI) }

        Shizuku.addRequestPermissionResultListener(shizukuPermListener)
        observeFlows()
        refreshStatuses()
        handleOAuthCallbackIfPresent(intent)
    }

    private fun toggleListenerAction() {
        if (ChatStore.isListening.value) {
            stopService(Intent(this, VoiceWakeService::class.java).apply {
                action = VoiceWakeService.ACTION_STOP
            })
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    perms.add(Manifest.permission.POST_NOTIFICATIONS)
                }
                permLauncher.launch(perms.toTypedArray())
                return
            }
            if (!ModelManager.isModelReady(this)) {
                Toast.makeText(this, "Download offline model in Setup first.", Toast.LENGTH_SHORT).show()
                selectTab(chat = false)
                return
            }
            ContextCompat.startForegroundService(
                this,
                Intent(this, VoiceWakeService::class.java).apply { action = VoiceWakeService.ACTION_START }
            )
        }
    }

    private fun startModelDownload(variant: ModelManager.WhisperVariant) {
        btnDownloadModel.isEnabled = false
        btnDownloadModelMulti.isEnabled = false
        btnDownloadModel.alpha = 0.55f
        btnDownloadModelMulti.alpha = 0.55f
        lifecycleScope.launch {
            val res = ModelManager.downloadAndExtract(this@MainActivity, variant) { msg ->
                runOnUiThread { tvModelStatus.text = "● Offline voice model: $msg" }
            }
            if (res.isFailure) {
                tvModelStatus.text = "○ Download failed: ${res.exceptionOrNull()?.message}"
                tvModelStatus.setTextColor(Color.parseColor("#94A3B8"))
                btnDownloadModel.isEnabled = true
                btnDownloadModelMulti.isEnabled = true
                btnDownloadModel.alpha = 1f
                btnDownloadModelMulti.alpha = 1f
            } else {
                refreshStatuses()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthCallbackIfPresent(intent)
    }

    private fun handleOAuthCallbackIfPresent(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme == "jarvismobile" && uri.host == "oauth" && uri.path == "/callback") {
            lifecycleScope.launch {
                McpOAuthManager.handleRedirectIntent(this@MainActivity, intent)
                    .onSuccess { (serverId, _) ->
                        Toast.makeText(this@MainActivity, "OAuth connected for $serverId", Toast.LENGTH_SHORT).show()
                        renderMcpSection()
                    }
                    .onFailure { err ->
                        Toast.makeText(this@MainActivity, err.message ?: "OAuth failed", Toast.LENGTH_LONG).show()
                    }
            }
        }
    }

    private fun applyHudStyling() {
        val d = resources.displayMetrics.density

        // Chat v2 frames
        findViewById<View>(R.id.heroCard).background = HeroReactorFrameDrawable(d)
        findViewById<View>(R.id.composerDock).background = HudComposerDockDrawable(d)
        findViewById<View>(R.id.btnSendChat).background = HudSendRingDrawable(d)

        // Setup v2 chamfered HUD cards
        val cards = listOf(R.id.cardListener, R.id.cardOverlay, R.id.cardAi, R.id.cardStt, R.id.cardSystem, R.id.cardMcp)
        for (id in cards) {
            findViewById<View>(id).background = HudPanelDrawable(cornerCutPx = 16f * d)
        }

        val primaryBtns = listOf(R.id.btnToggleWake, R.id.btnPreviewOverlay, R.id.btnSaveAi, R.id.btnDownloadModel)
        for (id in primaryBtns) {
            findViewById<View>(id).background = HudButtonDrawable(cornerCutPx = 10f * d, primary = true)
        }

        val secondaryBtns = listOf(
            R.id.btnSaveWakeWord,
            R.id.btnOverlayPerm,
            R.id.btnToggleVoiceReply,
            R.id.btnToggleTalkingMode,
            R.id.btnToggleSttMode,
            R.id.btnSaveStt,
            R.id.btnOemAppInfo,
            R.id.btnOemPerms,
            R.id.btnOemBattery,
            R.id.btnDownloadModelMulti,
            R.id.btnAddMcpServer
        )
        for (id in secondaryBtns) {
            findViewById<View>(id).background = HudButtonDrawable(cornerCutPx = 10f * d, primary = false)
        }
    }

    override fun onResume() {
        super.onResume()
        heroOrb.start()
        refreshStatuses()
    }

    override fun onPause() {
        heroOrb.stop()
        super.onPause()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermListener)
        super.onDestroy()
    }

    private fun selectTab(chat: Boolean) {
        val d = resources.displayMetrics.density
        chatContainer.visibility = if (chat) View.VISIBLE else View.GONE
        setupContainer.visibility = if (chat) View.GONE else View.VISIBLE

        btnTabChat.background = HudTabDrawable(d, active = chat)
        btnTabChat.setTextColor(if (chat) Color.WHITE else Color.parseColor("#9BC4E2"))

        btnTabSetup.background = HudTabDrawable(d, active = !chat)
        btnTabSetup.setTextColor(if (!chat) Color.WHITE else Color.parseColor("#9BC4E2"))
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics
    ).toInt()

    private fun renderChatMessages(list: List<ChatEntry>) {
        val d = resources.displayMetrics.density
        chatMessagesList.removeAllViews()
        for (entry in list) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                gravity = if (entry.role == "user") Gravity.END else Gravity.START
            }

            when (entry.role) {
                "user" -> {
                    val bubble = TextView(this).apply {
                        text = entry.text
                        maxWidth = (resources.displayMetrics.widthPixels * 0.80f).toInt()
                        setTextColor(Color.parseColor("#F0FAFF"))
                        textSize = 14f
                        setPadding(dp(15), dp(11), dp(15), dp(11))
                        background = HudBubbleDrawable(d, isUser = true)
                    }
                    row.addView(bubble)
                }
                "tool" -> {
                    val chip = TextView(this).apply {
                        text = entry.text
                        maxWidth = (resources.displayMetrics.widthPixels * 0.88f).toInt()
                        setTextColor(Color.parseColor("#6CE2FF"))
                        typeface = Typeface.MONOSPACE
                        textSize = 11.5f
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(8).toFloat()
                            setColor(Color.argb(215, 8, 22, 36))
                            setStroke(dp(1), Color.argb(190, 32, 108, 152))
                        }
                    }
                    row.addView(chip)
                }
                else -> {
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = HudBubbleDrawable(d, isUser = false)
                        setPadding(dp(12), dp(12), dp(14), dp(12))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                    }
                    card.addView(
                        BotAvatarBadgeView(this),
                        LinearLayout.LayoutParams(dp(44), dp(44))
                    )
                    card.addView(
                        View(this).apply { setBackgroundColor(Color.parseColor("#5538D8FF")) },
                        LinearLayout.LayoutParams(dp(1), dp(36)).apply {
                            leftMargin = dp(10)
                            rightMargin = dp(10)
                        }
                    )
                    card.addView(
                        TextView(this).apply {
                            text = entry.text
                            setTextColor(Color.parseColor("#EAF7FF"))
                            textSize = 14f
                            setLineSpacing(dp(2).toFloat(), 1f)
                        },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    )
                    row.addView(card)
                }
            }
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
                val ready = status.contains("listen", true) || status.contains("ready", true)
                tvHeaderSubtitle.text = "● ONLINE // ${status.uppercase()}"
                tvHeaderSubtitle.setTextColor(Color.parseColor(if (ready) "#4ADE80" else "#47C8F5"))
                tvSetupWakeBadge.text = if (ready) "● Active" else "● Ready"
                tvSetupWakeBadge.setTextColor(Color.parseColor(if (ready) "#4ADE80" else "#47C8F5"))
            }
        }
        lifecycleScope.launch {
            ChatStore.isListening.collectLatest { active ->
                val d = resources.displayMetrics.density
                btnToggleWake.text = if (active) "■  Stop Silent Listener" else "▶  Start Silent Listener"
                btnToggleWake.background = HudButtonDrawable(
                    cornerCutPx = 10f * d,
                    primary = !active,
                    activeDanger = active
                )
            }
        }
        lifecycleScope.launch {
            ChatStore.orbState.collectLatest { state ->
                heroOrb.setState(state)
            }
        }
        lifecycleScope.launch {
            ChatStore.audioLevel.collectLatest { level ->
                heroOrb.updateAudio(level, ChatStore.audioBands.value)
            }
        }
    }

    private fun updateTalkingTtsNote(modelName: String) {
        val enabled = Prefs.isTalkingModeEnabled(this)
        if (!enabled) {
            tvTalkingTtsNote.text = "Talking Mode OFF — voice uses Normal Chat model + local TTS"
            tvTalkingTtsNote.setTextColor(Color.parseColor("#88A9BF"))
            return
        }
        val nativeLive = VoiceModePolicy.isNativeLiveAudioModel(modelName)
        if (nativeLive) {
            tvTalkingTtsNote.text = "● Native live audio model detected — local TTS skipped automatically"
            tvTalkingTtsNote.setTextColor(Color.parseColor("#4ADE80"))
        } else {
            tvTalkingTtsNote.text = "● Text model — replies spoken via bundled Piper / Android TTS"
            tvTalkingTtsNote.setTextColor(Color.parseColor("#5CEEFF"))
        }
    }

    private fun refreshStatuses() {
        val d = resources.displayMetrics.density
        val selected = ModelManager.getSelectedVariant(this)
        val wakeOk = ModelManager.isVoskReady(this)
        val enReady = wakeOk && ModelManager.isVariantReady(this, ModelManager.WhisperVariant.EN)
        val multiReady = wakeOk && ModelManager.isVariantReady(this, ModelManager.WhisperVariant.MULTI)
        val modelOk = if (selected == ModelManager.WhisperVariant.EN) enReady else multiReady

        tvModelStatus.text = if (modelOk) {
            "● Offline voice model: Ready (${selected.label})"
        } else {
            "○ Offline voice model: Not downloaded"
        }
        tvModelStatus.setTextColor(Color.parseColor(if (modelOk) "#4ADE80" else "#94A3B8"))

        val enActive = enReady && selected == ModelManager.WhisperVariant.EN
        val multiActive = multiReady && selected == ModelManager.WhisperVariant.MULTI

        btnDownloadModel.isEnabled = !enActive
        btnDownloadModel.alpha = if (enActive) 0.6f else 1f
        btnDownloadModel.text = if (enActive) "English-only ✓" else "English-only (~375 MB)"
        btnDownloadModel.background = HudButtonDrawable(
            cornerCutPx = 10f * d,
            primary = !enActive && !multiActive
        )

        btnDownloadModelMulti.isEnabled = !multiActive
        btnDownloadModelMulti.alpha = if (multiActive) 0.6f else 1f
        btnDownloadModelMulti.text = if (multiActive) "Multilingual ✓" else "Multilingual (~375 MB)"
        btnDownloadModelMulti.background = HudButtonDrawable(
            cornerCutPx = 10f * d,
            primary = false
        )

        val overlayOk = Settings.canDrawOverlays(this)
        tvOverlayStatus.text = if (overlayOk) "● Enabled" else "● Optional"
        tvOverlayStatus.setTextColor(Color.parseColor(if (overlayOk) "#4ADE80" else "#FBBF24"))

        btnToggleVoiceReply.text = if (Prefs.isVoiceReplyEnabled(this)) {
            "Jarvis Voice Reply (TTS): ON"
        } else {
            "Jarvis Voice Reply (TTS): OFF"
        }

        btnToggleTalkingMode.text = if (Prefs.isTalkingModeEnabled(this)) {
            "Talking Mode (2nd Model): ON"
        } else {
            "Talking Mode (2nd Model): OFF"
        }
        updateTalkingTtsNote(etLiveModel.text.toString().ifBlank { Prefs.getLiveModel(this) })

        val isCloudStt = Prefs.getSttMode(this) == Prefs.STT_MODE_CLOUD
        btnToggleSttMode.text = if (isCloudStt) {
            "Stage 2 STT: CLOUD (Whisper fallback)"
        } else {
            "Stage 2 STT: OFFLINE (Local Whisper)"
        }

        val oem = OemPermissionHelper.guidance()
        tvOemGuidance.text = "${oem.manufacturer}: ${oem.summary}"

        renderCapabilityRows()
        renderMcpSection()
    }

    private fun renderCapabilityRows() {
        val d = resources.displayMetrics.density
        capabilityRowsContainer.removeAllViews()
        val items = DeviceCapabilities.inspectAll(this)
        for (item in items) {
            val dotColor = when (item.status) {
                DeviceCapabilities.Status.READY -> "#4ADE80"
                DeviceCapabilities.Status.ACTION_NEEDED -> if (item.required) "#F87171" else "#FBBF24"
                DeviceCapabilities.Status.UNAVAILABLE -> "#64748B"
            }
            val dot = if (item.status == DeviceCapabilities.Status.READY) "●" else "○"
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(7) }
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            textCol.addView(
                TextView(this).apply {
                    text = "$dot ${item.title}"
                    setTextColor(Color.parseColor(dotColor))
                    textSize = 11.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                }
            )
            textCol.addView(
                TextView(this).apply {
                    text = item.detail
                    setTextColor(Color.parseColor("#88A9BF"))
                    textSize = 10f
                }
            )
            row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            if (item.status != DeviceCapabilities.Status.UNAVAILABLE) {
                val btnLabel = when (item.id) {
                    "shizuku", "mic", "notifications" -> "Grant"
                    else -> "Settings"
                }
                val btn = TextView(this).apply {
                    text = btnLabel
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#E2F4FF"))
                    textSize = 10.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = HudButtonDrawable(cornerCutPx = 8f * d, primary = false)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    setOnClickListener { handleCapabilityAction(item.id) }
                }
                row.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply {
                    leftMargin = dp(8)
                })
            }
            capabilityRowsContainer.addView(row)
        }
    }

    private fun handleCapabilityAction(id: String) {
        when (id) {
            "mic", "notifications" -> {
                val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    perms.add(Manifest.permission.POST_NOTIFICATIONS)
                }
                permLauncher.launch(perms.toTypedArray())
            }
            "overlay" -> {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
            }
            "accessibility" -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            "shizuku" -> {
                if (!ShizukuHelper.isBinderAlive()) {
                    Toast.makeText(this, "Start Shizuku app first.", Toast.LENGTH_SHORT).show()
                } else {
                    ShizukuHelper.requestPermission()
                }
            }
            "battery" -> {
                val pm = getSystemService(PowerManager::class.java)
                if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                    OemPermissionHelper.openIgnoreBatteryOptimizations(this)
                } else {
                    Toast.makeText(this, "Battery optimization already disabled.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun addMcpServerFromForm() {
        val name = etMcpName.text.toString().trim()
        val url = etMcpUrl.text.toString().trim()
        val token = etMcpToken.text.toString().trim()
        if (name.isBlank() || url.isBlank()) {
            Toast.makeText(this, "Enter both server name and HTTPS URL.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            McpStore.upsertServer(
                ctx = this,
                id = McpStore.sanitizeId(name),
                name = name,
                endpoint = url,
                enabled = false,
                requireApproval = true,
                authToken = token.ifBlank { null }
            )
            etMcpName.setText("")
            etMcpUrl.setText("")
            etMcpToken.setText("")
            Toast.makeText(this, "Saved $name (disabled until you enable it).", Toast.LENGTH_SHORT).show()
            renderMcpSection()
        } catch (t: Throwable) {
            Toast.makeText(this, t.message ?: "Invalid MCP endpoint.", Toast.LENGTH_LONG).show()
        }
    }

    private fun renderMcpSection() {
        val d = resources.displayMetrics.density
        val servers = McpStore.listServers(this)
        val enabledCount = servers.count { it.enabled }
        tvMcpBadge.text = "$enabledCount enabled / ${servers.size} saved"
        tvMcpBadge.setTextColor(Color.parseColor(if (enabledCount > 0) "#4ADE80" else "#88A9BF"))

        mcpServersContainer.removeAllViews()
        for (s in servers) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.parseColor("#B3061626"))
                    setStroke(dp(1), Color.parseColor(if (s.enabled) "#884ADE80" else "#442C5E7E"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(
                TextView(this).apply {
                    text = "${if (s.enabled) "●" else "○"} ${s.name}"
                    setTextColor(Color.parseColor(if (s.enabled) "#4ADE80" else "#D0E8FA"))
                    textSize = 12f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                }
            )
            info.addView(
                TextView(this).apply {
                    text = s.endpoint
                    setTextColor(Color.parseColor("#6E93AD"))
                    textSize = 10f
                    maxLines = 1
                }
            )
            row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            row.addView(
                TextView(this).apply {
                    text = "OAuth"
                    setTextColor(Color.parseColor("#5CEEFF"))
                    textSize = 10.5f
                    gravity = Gravity.CENTER
                    background = HudButtonDrawable(cornerCutPx = 6f * d, primary = false)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    setOnClickListener {
                        lifecycleScope.launch {
                            McpOAuthManager.beginAuthorization(this@MainActivity, s)
                                .onFailure { err ->
                                    Toast.makeText(
                                        this@MainActivity,
                                        err.message ?: "OAuth setup failed",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                        }
                    }
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply {
                    leftMargin = dp(6)
                }
            )

            row.addView(
                TextView(this).apply {
                    text = if (s.enabled) "Disable" else "Enable"
                    setTextColor(Color.WHITE)
                    textSize = 10.5f
                    gravity = Gravity.CENTER
                    background = HudButtonDrawable(cornerCutPx = 6f * d, primary = !s.enabled)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    setOnClickListener {
                        McpStore.setEnabled(this@MainActivity, s.id, !s.enabled)
                        renderMcpSection()
                    }
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply {
                    leftMargin = dp(6)
                }
            )

            row.addView(
                TextView(this).apply {
                    text = "✕"
                    setTextColor(Color.parseColor("#FCA5A5"))
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(4), dp(6), dp(4))
                    setOnClickListener {
                        McpStore.removeServer(this@MainActivity, s.id)
                        renderMcpSection()
                    }
                }
            )
            mcpServersContainer.addView(row)
        }

        val allowed = McpStore.listAlwaysAllowedTools(this).sorted()
        mcpAllowlistContainer.removeAllViews()
        if (allowed.isNotEmpty()) {
            mcpAllowlistContainer.addView(
                TextView(this).apply {
                    text = "ALWAYS-ALLOWED MCP TOOLS (${allowed.size})"
                    setTextColor(Color.parseColor("#FBBF24"))
                    textSize = 10.5f
                    letterSpacing = 0.06f
                    setPadding(0, dp(4), 0, dp(4))
                }
            )
            for (tool in allowed) {
                val r = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(2), 0, dp(2))
                }
                r.addView(
                    TextView(this).apply {
                        text = tool
                        setTextColor(Color.parseColor("#C2DAEB"))
                        textSize = 11f
                        typeface = Typeface.MONOSPACE
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                )
                r.addView(
                    TextView(this).apply {
                        text = "Revoke"
                        setTextColor(Color.parseColor("#FBBF24"))
                        textSize = 11f
                        setPadding(dp(8), dp(2), dp(4), dp(2))
                        setOnClickListener {
                            McpStore.revokeToolAlways(this@MainActivity, tool)
                            renderMcpSection()
                        }
                    }
                )
                mcpAllowlistContainer.addView(r)
            }
            mcpAllowlistContainer.addView(
                TextView(this).apply {
                    text = "Clear all always-allowed tools"
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 10.5f
                    setPadding(0, dp(4), 0, 0)
                    setOnClickListener {
                        McpStore.clearAllAlwaysAllowedTools(this@MainActivity)
                        renderMcpSection()
                    }
                }
            )
        }
    }
}
