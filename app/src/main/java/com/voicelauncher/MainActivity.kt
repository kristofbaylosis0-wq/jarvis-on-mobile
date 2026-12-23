package com.voicelauncher

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private lateinit var chatContainer: View
    private lateinit var setupContainer: ScrollView
    private lateinit var tvChatLog: TextView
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
        setContentView(R.layout.activity_main)
        JarvisSpeaker.init(this)

        chatContainer = findViewById(R.id.chatContainer)
        setupContainer = findViewById(R.id.setupContainer)
        tvChatLog = findViewById(R.id.tvChatLog)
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

        findViewById<Button>(R.id.btnTabChat).setOnClickListener {
            chatContainer.visibility = View.VISIBLE
            setupContainer.visibility = View.GONE
        }
        findViewById<Button>(R.id.btnTabSetup).setOnClickListener {
            chatContainer.visibility = View.GONE
            setupContainer.visibility = View.VISIBLE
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
            val next = !Prefs.isVoiceReplyEnabled(this)
            Prefs.setVoiceReplyEnabled(this, next)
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

        findViewById<Button>(R.id.btnSendChat).setOnClickListener {
            val msg = etChatInput.text.toString().trim()
            if (msg.isEmpty()) return@setOnClickListener
            etChatInput.setText("")
            lifecycleScope.launch { JarvisAgent.handleUserRequest(this@MainActivity, msg) }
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

    private fun observeFlows() {
        lifecycleScope.launch {
            ChatStore.messages.collectLatest { list ->
                val text = list.joinToString("\n\n") { entry ->
                    when (entry.role) {
                        "user" -> "You: ${entry.text}"
                        "tool" -> "  [Tool] ${entry.text}"
                        else -> "Jarvis: ${entry.text}"
                    }
                }
                tvChatLog.text = text
                chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
        lifecycleScope.launch {
            ChatStore.listenerStatus.collectLatest { status ->
                tvListenerStatus.text = "Wake listener: $status"
            }
        }
        lifecycleScope.launch {
            ChatStore.isListening.collectLatest { active ->
                btnToggleWake.text = if (active) "Stop Silent Listener" else "Start Silent Listener"
            }
        }
    }

    private fun refreshStatuses() {
        val modelOk = ModelManager.isModelReady(this)
        tvModelStatus.text = if (modelOk) "Offline voice model: Ready (zero chime)" else "Offline voice model: Not downloaded"
        btnDownloadModel.isEnabled = !modelOk

        val overlayOk = Settings.canDrawOverlays(this)
        tvOverlayStatus.text = if (overlayOk) "Blue Jarvis Overlay: Enabled" else "Blue Jarvis Overlay: Disabled (tap below)"

        btnToggleVoiceReply.text = if (Prefs.isVoiceReplyEnabled(this)) {
            "Jarvis Voice Reply (TTS): ON"
        } else {
            "Jarvis Voice Reply (TTS): OFF"
        }

        tvShizukuStatus.text = "Shizuku: ${ShizukuHelper.statusText()}"
        tvAccessStatus.text = if (JarvisAccessibilityService.instance != null) {
            "Accessibility Service: Enabled"
        } else {
            "Accessibility Service: Disabled (tap below)"
        }
    }
}
