package com.voicelauncher

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class VoiceWakeService : Service() {

    companion object {
        private const val CHANNEL_ID = "jarvis_wake_channel"
        private const val NOTIFICATION_ID = 42
        const val ACTION_START = "com.voicelauncher.START"
        const val ACTION_STOP = "com.voicelauncher.STOP"
        private const val SAMPLE_RATE = 16000
    }

    private val running = AtomicBoolean(false)
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Jarvis Silent Wake Listener",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setSound(null, null)
                enableVibration(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            running.set(false)
            worker?.interrupt()
            stopSelf()
            return START_NOT_STICKY
        }

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification("Listening silently…"),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else 0
        )

        if (running.compareAndSet(false, true)) {
            ChatStore.setListening(true)
            startWorker()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running.set(false)
        worker?.interrupt()
        runCatching { JarvisOverlayService.hide(this) }
        ChatStore.setListening(false)
        ChatStore.setStatus("Stopped")
        ChatStore.setOrbState("idle")
        super.onDestroy()
    }

    @SuppressLint("MissingPermission")
    private fun startWorker() {
        worker = Thread({
            var audio: AudioRecord? = null
            var wakeWhisper: WhisperTranscriber? = null
            var whisper: WhisperTranscriber? = null
            try {
                if (!ModelManager.isModelReady(this)) {
                    ChatStore.setStatus("Download offline model in Setup first")
                    stopSelf()
                    return@Thread
                }
                ChatStore.setStatus("Loading offline models…")
                wakeWhisper = WhisperTranscriber.forWakeWord(this)
                whisper = WhisperTranscriber(this)
                val cachedApps = AppMatcher.loadLaunchableApps(this)

                var wakeWord = Prefs.getWakeWord(this).lowercase()

                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                audio = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf * 2, 8192)
                )
                if (audio.state != AudioRecord.STATE_INITIALIZED) {
                    ChatStore.setStatus("Microphone init failed")
                    stopSelf()
                    return@Thread
                }

                val buf = ByteArray(3200) // 0.1 s of audio
                val metricsBuf = FloatArray(9) // reused in Rust: [level, band0..band7]
                val bandsBuf = FloatArray(8)
                val preRoll = ArrayDeque<ByteArray>() // last 2 s of audio
                val wakeUtterance = ArrayList<ByteArray>()
                val command = ArrayList<ByteArray>()
                var noise = 0.003f
                var wakeCapturing = false
                var wakeSilent = 0
                var capturing = false
                var retried = false
                var heardSpeech = false
                var total = 0
                var silent = 0
                var lastPartialAt = 0
                var lastTinyMs = 200L // adaptive CPU throttle for streaming partials
                var earlyOpenedLabel: String? = null

                audio.startRecording()
                showIdle(wakeWord)

                while (running.get() && !Thread.currentThread().isInterrupted) {
                    val read = audio.read(buf, 0, buf.size)
                    if (read <= 0) continue

                    // Single zero-allocation Rust pass computes RMS, orb level, and 8 bands
                    val rms = RustBridge.nativeAnalyzePcmChunk(buf, read, metricsBuf)

                    // Only push orb StateFlow updates when active or audio isn't dead quiet
                    if (capturing || ChatStore.orbState.value != "idle" || rms > 0.008f) {
                        System.arraycopy(metricsBuf, 1, bandsBuf, 0, 8)
                        ChatStore.setAudioMetrics(metricsBuf[0], bandsBuf)
                    }

                    // Do not listen to Jarvis's own voice
                    if (ChatStore.orbState.value == "speaking") {
                        preRoll.clear()
                        wakeUtterance.clear()
                        wakeCapturing = false
                        wakeSilent = 0
                        continue
                    }

                    val chunk = buf.copyOf(read)

                    if (!capturing) {
                        val current = Prefs.getWakeWord(this).lowercase()
                        if (current != wakeWord) {
                            wakeWord = current
                            showIdle(wakeWord)
                        }
                        preRoll.addLast(chunk)
                        if (preRoll.size > 20) preRoll.removeFirst()

                        val isSpeech = rms > maxOf(noise * 3.0f, 0.012f)
                        if (!wakeCapturing) {
                            if (rms < noise * 3f) noise = noise * 0.95f + rms * 0.05f
                            if (isSpeech) {
                                wakeCapturing = true
                                wakeSilent = 0
                                wakeUtterance.clear()
                                // Include 0.4 s lead-in so the first syllable isn't clipped
                                wakeUtterance.addAll(preRoll.takeLast(4))
                                wakeUtterance.add(chunk)
                            }
                            continue
                        }

                        wakeUtterance.add(chunk)
                        if (isSpeech) {
                            wakeSilent = 0
                        } else {
                            wakeSilent++
                        }

                        // Run tiny.en after 0.6 s pause or 3.0 s max utterance
                        val wakeReady = wakeSilent >= 6 || wakeUtterance.size >= 30
                        if (!wakeReady) continue

                        wakeCapturing = false
                        wakeSilent = 0
                        if (wakeUtterance.size < 5) {
                            wakeUtterance.clear()
                            continue
                        }

                        val wakeSamples = toFloats(wakeUtterance)
                        val t0 = SystemClock.elapsedRealtime()
                        val wakeText = wakeWhisper.transcribe(wakeSamples, SAMPLE_RATE)
                        lastTinyMs = SystemClock.elapsedRealtime() - t0
                        val confirmed = confirmAndStripWakeWord(wakeText, wakeWord)
                        if (confirmed == null) {
                            wakeUtterance.clear()
                            continue
                        }

                        onWakeActivated()
                        if (confirmed.isNotBlank()) {
                            // Fast-path: check for safe early open_app before Stage 2 / live audio runs
                            val earlyLabel = tryEarlyLaunch(confirmed, cachedApps)

                            // Native live audio mode: bypass Stage 2 STT & local TTS completely
                            if (GeminiLiveClient.isConfigured(this)) {
                                val pcmSnapshot = ArrayList(wakeUtterance)
                                wakeUtterance.clear()
                                preRoll.clear()
                                if (runLiveAudioTurn(pcmSnapshot, wakeWord, confirmed)) {
                                    continue
                                }
                            }

                            // Fallback / standard path: Cloud STT -> local Whisper -> JarvisAgent
                            ChatStore.setStatus("Understanding…")
                            JarvisOverlayService.update(this, status = "Understanding…")
                            val fullText = transcribeStage2(wakeSamples, whisper)
                            wakeUtterance.clear()
                            preRoll.clear()
                            val refined = confirmAndStripWakeWord(fullText, wakeWord) ?: confirmed
                            if (refined.isNotBlank()) {
                                runCommand(refined, earlyLabel)
                                continue
                            }
                        } else {
                            wakeUtterance.clear()
                            preRoll.clear()
                        }

                        command.clear()
                        capturing = true
                        // Stage 1 already confirmed the wake word, so accept follow-up directly
                        retried = true
                        heardSpeech = false
                        total = 0
                        silent = 0
                        lastPartialAt = 0
                        earlyOpenedLabel = null
                        continue
                    }

                    command.add(chunk)
                    total++
                    if (rms > maxOf(noise * 2.5f, 0.006f)) {
                        heardSpeech = true
                        silent = 0
                    } else {
                        silent++
                    }

                    // Adaptive streaming partials while speaking (only on fast enough CPUs)
                    val partialIntervalChunks = when {
                        lastTinyMs < 250L -> 6   // fast CPU: poll every 0.6 s
                        lastTinyMs < 550L -> 10  // mid CPU: poll every 1.0 s
                        else -> 0                // slow CPU: skip mid-sentence partials
                    }
                    if (partialIntervalChunks > 0 &&
                        heardSpeech &&
                        silent < 6 &&
                        earlyOpenedLabel == null &&
                        total - lastPartialAt >= partialIntervalChunks &&
                        total >= 8
                    ) {
                        lastPartialAt = total
                        val t0 = SystemClock.elapsedRealtime()
                        val partial = wakeWhisper.transcribe(toFloats(command), SAMPLE_RATE)
                        lastTinyMs = SystemClock.elapsedRealtime() - t0
                        if (partial.isNotBlank()) {
                            JarvisOverlayService.update(this, transcript = partial)
                            earlyOpenedLabel = tryEarlyLaunch(partial, cachedApps)
                        }
                    }

                    // Stop after 1.0 s of quiet, 5 s of nothing, or 10 s in total
                    val done = (heardSpeech && silent >= 10) || (!heardSpeech && total >= 50) || total >= 100
                    if (!done) continue

                    // Native live audio mode: stream raw PCM-16 directly to Gemini Live & play native audio
                    if (heardSpeech && GeminiLiveClient.isConfigured(this)) {
                        val pcmSnapshot = ArrayList(command)
                        command.clear()
                        earlyOpenedLabel = null
                        capturing = false
                        if (runLiveAudioTurn(pcmSnapshot, wakeWord)) {
                            continue
                        }
                        // If live audio failed to connect, fall back to Stage 2 STT using the same PCM
                        ChatStore.setStatus("Understanding…")
                        JarvisOverlayService.update(this, status = "Understanding…")
                        val fallbackText = transcribeStage2(toFloats(pcmSnapshot), whisper)
                        val cmd = confirmAndStripWakeWord(fallbackText, wakeWord)
                            ?: RustBridge.nativeNormalize(fallbackText).let {
                                if (it in listOf("hey", "hi", "ok", "okay")) "" else it
                            }
                        if (cmd.isBlank()) {
                            ChatStore.setOrbState("idle")
                            JarvisOverlayService.scheduleHide(this, 800L)
                            showIdle(wakeWord)
                        } else {
                            runCommand(cmd, null)
                        }
                        continue
                    }

                    ChatStore.setStatus("Understanding…")
                    JarvisOverlayService.update(this, status = "Understanding…")
                    val text = transcribeStage2(toFloats(command), whisper)
                    command.clear()

                    if (!retried) {
                        val confirmed = confirmAndStripWakeWord(text, wakeWord)
                        if (confirmed == null) {
                            capturing = false
                            ChatStore.setOrbState("idle")
                            JarvisOverlayService.scheduleHide(this, 800L)
                            showIdle(wakeWord)
                            continue
                        }
                        if (confirmed.isBlank()) {
                            retried = true
                            heardSpeech = false
                            total = 0
                            silent = 0
                            lastPartialAt = 0
                            earlyOpenedLabel = null
                            JarvisOverlayService.update(this, status = "Listening")
                            continue
                        }
                        capturing = false
                        runCommand(confirmed, earlyOpenedLabel)
                        earlyOpenedLabel = null
                        continue
                    }

                    val cmd = confirmAndStripWakeWord(text, wakeWord)
                        ?: RustBridge.nativeNormalize(text).let {
                            if (it in listOf("hey", "hi", "ok", "okay")) "" else it
                        }
                    val prelaunched = earlyOpenedLabel
                    earlyOpenedLabel = null
                    capturing = false
                    if (cmd.isBlank()) {
                        ChatStore.setOrbState("idle")
                        JarvisOverlayService.scheduleHide(this, 800L)
                        showIdle(wakeWord)
                    } else {
                        runCommand(cmd, prelaunched)
                    }
                }
            } catch (t: Throwable) {
                ChatStore.setStatus("Error: ${t.message}")
            } finally {
                try { audio?.stop() } catch (_: Throwable) {}
                try { audio?.release() } catch (_: Throwable) {}
                try { wakeWhisper?.release() } catch (_: Throwable) {}
                try { whisper?.release() } catch (_: Throwable) {}
                running.set(false)
                ChatStore.setListening(false)
            }
        }, "JarvisWakeWorker").also { it.start() }
    }

    /**
     * Streams captured 16 kHz PCM-16 audio directly to the configured native live audio model
     * (`gemini-4-live` / `gemini-live-1`) and plays back its 24 kHz PCM-16 voice reply via [AudioTrack],
     * bypassing Stage 2 STT and local Piper TTS completely.
     *
     * Returns `true` if handled live, or `false` if the live connection failed so the caller can
     * cleanly fall back to Stage 2 STT + `JarvisAgent`.
     */
    private fun runLiveAudioTurn(
        pcmChunks: List<ByteArray>,
        wakeWord: String,
        displayTranscript: String? = null
    ): Boolean {
        val doneLatch = CountDownLatch(1)
        val receivedAny = AtomicBoolean(false)
        val failed = AtomicBoolean(false)
        val replyBuf = StringBuilder()

        val minOutBuf = AudioTrack.getMinBufferSize(
            GeminiLiveClient.OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)

        var track: AudioTrack? = null
        val client = GeminiLiveClient.fromPrefs(
            context = this,
            systemInstruction = RustBridge.nativeBuildSystemPrompt(wakeWord),
            onAudioChunk = { pcm ->
                if (receivedAny.compareAndSet(false, true)) {
                    ChatStore.setOrbState("speaking")
                    ChatStore.setStatus("Speaking (Live)…")
                    JarvisOverlayService.update(this, status = "Speaking")
                }
                val t = track ?: return@fromPrefs
                try {
                    t.write(pcm, 0, pcm.size)
                } catch (_: Throwable) {}
            },
            onTextDelta = { delta ->
                receivedAny.set(true)
                synchronized(replyBuf) { replyBuf.append(delta) }
                val preview = synchronized(replyBuf) { replyBuf.toString().trim() }
                if (preview.isNotEmpty()) {
                    JarvisOverlayService.update(this, status = "Speaking", transcript = preview)
                }
            },
            onTurnComplete = {
                doneLatch.countDown()
            },
            onError = { err ->
                failed.set(true)
                ChatStore.setStatus("Live error: ${err.take(60)} — falling back")
                doneLatch.countDown()
            }
        ) ?: return false

        ChatStore.setStatus("Streaming live audio…")
        JarvisOverlayService.update(
            this,
            status = "Thinking (Live)",
            transcript = displayTranscript ?: "…"
        )

        return try {
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(GeminiLiveClient.OUTPUT_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minOutBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()

            val connectRes = client.connect()
            if (connectRes.isFailure) {
                return false
            }

            if (!displayTranscript.isNullOrBlank()) {
                ChatStore.add("user", displayTranscript)
            } else {
                ChatStore.add("user", "[Live voice turn]")
            }

            for (c in pcmChunks) {
                client.sendPcmAudio(c, SAMPLE_RATE)
            }
            client.sendAudioStreamEnd()

            doneLatch.await(25, TimeUnit.SECONDS)

            val finalText = synchronized(replyBuf) { replyBuf.toString().trim() }
            if (finalText.isNotEmpty()) {
                ChatStore.add("assistant", finalText)
            } else if (receivedAny.get()) {
                ChatStore.add("assistant", "[Live audio reply]")
            }

            if (failed.get() && !receivedAny.get()) {
                return false
            }

            JarvisOverlayService.update(
                this,
                status = "Done",
                transcript = finalText.ifEmpty { "Done." },
                autoHideMs = 4_000L
            )
            true
        } catch (_: Throwable) {
            receivedAny.get()
        } finally {
            try { client.close() } catch (_: Throwable) {}
            try { track?.stop() } catch (_: Throwable) {}
            try { track?.release() } catch (_: Throwable) {}
            ChatStore.setOrbState("idle")
            showIdle(Prefs.getWakeWord(this))
        }
    }

    /** Uses Cloud STT when enabled and reachable, falling back cleanly to local Whisper. */
    private fun transcribeStage2(samples: FloatArray, localWhisper: WhisperTranscriber): String {
        return CloudSttClient.transcribe(this, samples, SAMPLE_RATE)
            ?: localWhisper.transcribe(samples, SAMPLE_RATE)
    }

    /**
     * Speculatively launches a safe, clearly requested app while the user is still talking.
     * Uses Rust for fast intent extraction and skips on negations/corrections.
     */
    private fun tryEarlyLaunch(partialText: String, apps: List<InstalledApp>): String? {
        val candidate = RustBridge.nativeExtractEarlyOpenApp(partialText)
        if (candidate.isBlank()) return null
        val match = AppMatcher.findBestMatch(candidate, apps) ?: return null
        if (!ShizukuHelper.launch(this, match.packageName)) return null
        JarvisOverlayService.update(this, status = "Opening ${match.label}…", transcript = partialText)
        return match.label
    }

    private fun showIdle(wakeWord: String) {
        ChatStore.setStatus("Listening silently for \"$wakeWord\"")
        updateNotification("Listening silently for \"$wakeWord\"")
    }

    private fun runCommand(cmd: String, prelaunchedAppLabel: String? = null) {
        ChatStore.setStatus("Running: \"$cmd\"")
        JarvisOverlayService.update(this, status = "Thinking", transcript = cmd)
        serviceScope.launch {
            JarvisAgent.handleUserRequest(
                context = this@VoiceWakeService,
                userText = cmd,
                prelaunchedAppLabel = prelaunchedAppLabel,
                isTalkingMode = Prefs.isTalkingModeEnabled(this@VoiceWakeService)
            )
            val reply = ChatStore.messages.value.lastOrNull()?.text
            val hideAfter = if (Prefs.isVoiceReplyEnabled(this@VoiceWakeService)) 15_000L else 4_000L
            JarvisOverlayService.update(
                this@VoiceWakeService, status = "Done", transcript = reply, autoHideMs = hideAfter
            )
            showIdle(Prefs.getWakeWord(this@VoiceWakeService))
        }
    }

    /** Delegates wake-word confirmation and stripping to Rust. */
    private fun confirmAndStripWakeWord(text: String, wakeWord: String): String? {
        return try {
            val obj = JSONObject(RustBridge.nativeConfirmWakeWord(text, wakeWord))
            if (obj.optBoolean("matched", false)) obj.optString("command", "") else null
        } catch (_: Throwable) {
            null
        }
    }

    /** Joins PCM chunks and normalizes them in Rust (capped at 2x gain). */
    private fun toFloats(chunks: List<ByteArray>): FloatArray {
        var total = 0
        for (c in chunks) total += c.size
        val joined = ByteArray(total)
        var offset = 0
        for (c in chunks) {
            System.arraycopy(c, 0, joined, offset, c.size)
            offset += c.size
        }
        return RustBridge.nativeNormalizePcmToFloats(joined)
    }

    private fun onWakeActivated() {
        ChatStore.setOrbState("listening")
        ChatStore.setOverlayCaption("Listening…")
        ChatStore.setStatus("Wake word heard — listening…")
        updateNotification("Listening for command…")
        JarvisOverlayService.show(this)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, VoiceWakeService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Jarvis")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(text))
    }
}
