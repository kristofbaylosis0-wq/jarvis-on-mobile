package com.voicelauncher

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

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
        JarvisSpeaker.init(this)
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
            JarvisOverlayService.hide(this)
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

                audio.startRecording()
                showIdle(wakeWord)

                while (running.get() && !Thread.currentThread().isInterrupted) {
                    val read = audio.read(buf, 0, buf.size)
                    if (read <= 0) continue
                    pushAudioMetrics(buf, read)

                    // Do not listen to Jarvis's own voice
                    if (ChatStore.orbState.value == "speaking") {
                        preRoll.clear()
                        wakeUtterance.clear()
                        wakeCapturing = false
                        wakeSilent = 0
                        continue
                    }

                    val chunk = buf.copyOf(read)
                    val (rms, _) = loudness(chunk)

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

                        val wakeText = wakeWhisper.transcribe(toFloats(wakeUtterance), SAMPLE_RATE)
                        val confirmed = confirmAndStripWakeWord(wakeText, wakeWord)
                        if (confirmed == null) {
                            wakeUtterance.clear()
                            continue
                        }

                        onWakeActivated()
                        if (confirmed.isNotBlank()) {
                            // Wake word + command spoken together: refine with Stage 2 medium
                            ChatStore.setStatus("Understanding…")
                            JarvisOverlayService.update(this, status = "Understanding…")
                            val fullText = whisper.transcribe(toFloats(wakeUtterance), SAMPLE_RATE)
                            wakeUtterance.clear()
                            preRoll.clear()
                            val refined = confirmAndStripWakeWord(fullText, wakeWord) ?: confirmed
                            if (refined.isNotBlank()) {
                                runCommand(refined)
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

                    // Stop after 1.2 s of quiet, 5 s of nothing, or 10 s in total
                    val done = (heardSpeech && silent >= 12) || (!heardSpeech && total >= 50) || total >= 100
                    if (!done) continue

                    ChatStore.setStatus("Understanding…")
                    JarvisOverlayService.update(this, status = "Understanding…")
                    val text = whisper.transcribe(toFloats(command), SAMPLE_RATE)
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
                            JarvisOverlayService.update(this, status = "Listening")
                            continue
                        }
                        capturing = false
                        runCommand(confirmed)
                        continue
                    }

                    val cmd = stripWakeWord(text, wakeWord)
                    capturing = false
                    if (cmd.isBlank()) {
                        ChatStore.setOrbState("idle")
                        JarvisOverlayService.scheduleHide(this, 800L)
                        showIdle(wakeWord)
                    } else {
                        runCommand(cmd)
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

    private fun showIdle(wakeWord: String) {
        ChatStore.setStatus("Listening silently for \"$wakeWord\"")
        updateNotification("Listening silently for \"$wakeWord\"")
    }

    private fun runCommand(cmd: String) {
        ChatStore.setStatus("Running: \"$cmd\"")
        JarvisOverlayService.update(this, status = "Thinking", transcript = cmd)
        serviceScope.launch {
            JarvisAgent.handleUserRequest(this@VoiceWakeService, cmd)
            val reply = ChatStore.messages.value.lastOrNull()?.text
            val hideAfter = if (Prefs.isVoiceReplyEnabled(this@VoiceWakeService)) 15_000L else 4_000L
            JarvisOverlayService.update(
                this@VoiceWakeService, status = "Done", transcript = reply, autoHideMs = hideAfter
            )
            showIdle(Prefs.getWakeWord(this@VoiceWakeService))
        }
    }

    /**
     * Verifies Whisper actually heard [wakeWord] (or a close spelling).
     * Returns null if not heard, "" if only the wake word was heard, or the remaining command.
     */
    private fun confirmAndStripWakeWord(text: String, wakeWord: String): String? {
        val norm = text.lowercase()
            .replace(Regex("[,.!?\"']"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (norm.isEmpty()) return null
        val words = norm.split(" ")
        val idx = words.indexOfFirst { matchesWakeWord(it, wakeWord) }
        if (idx == -1) return null

        val after = words.subList(idx + 1, words.size).joinToString(" ").trim()
        val beforeTokens = if (idx > 0 && words[idx - 1] in listOf("hey", "hi", "ok", "okay")) {
            words.subList(0, idx - 1)
        } else {
            words.subList(0, idx)
        }
        val before = beforeTokens.joinToString(" ").trim()
        val cmd = after.ifBlank { before }
        return if (cmd in listOf("hey", "hi", "ok", "okay")) "" else cmd
    }

    private fun stripWakeWord(text: String, wakeWord: String): String {
        val confirmed = confirmAndStripWakeWord(text, wakeWord)
        if (confirmed != null) return confirmed
        val norm = text.lowercase()
            .replace(Regex("[,.!?\"']"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (norm in listOf("hey", "hi", "ok", "okay")) "" else norm
    }

    private fun matchesWakeWord(token: String, wakeWord: String): Boolean {
        if (token == wakeWord) return true
        if (wakeWord == "jarvis" && token in setOf(
                "jarves", "jarvus", "jervis", "jarviz", "jarviss",
                "jarvas", "jervus", "garvis", "javis", "charvis", "harvis"
            )
        ) return true
        val maxDist = if (wakeWord.length >= 6) 2 else 1
        return token.length >= maxOf(3, wakeWord.length - 2) &&
            editDistance(token, wakeWord) <= maxDist
    }

    private fun editDistance(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                prev = temp
            }
        }
        return dp[b.length]
    }

    private fun sampleAt(b: ByteArray, i: Int): Int =
        (b[i * 2 + 1].toInt() shl 8) or (b[i * 2].toInt() and 0xFF)

    /** Returns RMS and peak, both from 0 to 1. */
    private fun loudness(b: ByteArray): Pair<Float, Float> {
        val n = b.size / 2
        if (n == 0) return 0f to 0f
        var sum = 0.0
        var max = 0
        for (i in 0 until n) {
            val s = sampleAt(b, i)
            sum += s.toDouble() * s
            max = maxOf(max, abs(s))
        }
        return (sqrt(sum / n) / 32768.0).toFloat() to max / 32768f
    }

    /** Joins the chunks and gently normalizes a quiet command (capped at 2x). */
    private fun toFloats(chunks: List<ByteArray>): FloatArray {
        val out = FloatArray(chunks.sumOf { it.size / 2 })
        var n = 0
        for (c in chunks) for (i in 0 until c.size / 2) out[n++] = sampleAt(c, i) / 32768f
        var max = 0.01f
        for (v in out) max = maxOf(max, abs(v))
        val gain = (0.9f / max).coerceIn(1f, 2f)
        for (i in out.indices) out[i] *= gain
        return out
    }

    private fun onWakeActivated() {
        ChatStore.setOrbState("listening")
        ChatStore.setOverlayCaption("Listening…")
        ChatStore.setStatus("Wake word heard — listening…")
        updateNotification("Listening for command…")
        JarvisOverlayService.show(this)
    }

    private fun pushAudioMetrics(buf: ByteArray, length: Int) {
        val sampleCount = length / 2
        if (sampleCount <= 0) return

        var sumSq = 0.0
        val bands = FloatArray(8)
        val bandSize = maxOf(1, sampleCount / 8)

        var prevSample = 0
        for (i in 0 until sampleCount) {
            val lo = buf[i * 2].toInt() and 0xFF
            val hi = buf[i * 2 + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample / 32768.0
            sumSq += norm * norm

            // Mix amplitude & delta so higher-tone speech lights up outer wave bands
            val delta = abs(sample - prevSample) / 32768.0
            prevSample = sample
            val bandIdx = (i / bandSize).coerceAtMost(7)
            val energy = (abs(norm) * 0.65 + delta * 0.85).toFloat()
            if (energy > bands[bandIdx]) bands[bandIdx] = energy
        }

        val rms = sqrt(sumSq / sampleCount).toFloat()
        val boostedLevel = (rms * 5.2f).coerceIn(0f, 1f)
        for (b in bands.indices) {
            bands[b] = (bands[b] * 2.6f).coerceIn(0f, 1f)
        }
        ChatStore.setAudioMetrics(boostedLevel, bands)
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
