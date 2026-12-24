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
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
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
            var model: Model? = null
            var rec: Recognizer? = null
            var audio: AudioRecord? = null
            var whisper: WhisperTranscriber? = null
            try {
                if (!ModelManager.isModelReady(this)) {
                    ChatStore.setStatus("Download offline model in Setup first")
                    stopSelf()
                    return@Thread
                }
                ChatStore.setStatus("Loading offline models…")
                model = Model(ModelManager.getModelDir(this).absolutePath)
                whisper = WhisperTranscriber(this)

                var wakeWord = Prefs.getWakeWord(this).lowercase()
                rec = wakeRecognizer(model, wakeWord)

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
                val preRoll = ArrayDeque<ByteArray>() // last 2 s, so "Jarvis open…" is not cut
                val command = ArrayList<ByteArray>()
                var noise = 0.003f
                var peak = 0.1f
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
                        rec?.reset()
                        continue
                    }

                    val chunk = buf.copyOf(read)
                    val (rms, chunkPeak) = loudness(chunk)

                    if (!capturing) {
                        val current = Prefs.getWakeWord(this).lowercase()
                        if (current != wakeWord) {
                            wakeWord = current
                            rec?.close()
                            rec = wakeRecognizer(model, wakeWord)
                            showIdle(wakeWord)
                        }
                        preRoll.addLast(chunk)
                        if (preRoll.size > 20) preRoll.removeFirst()
                        if (rms < noise * 3f) noise = noise * 0.95f + rms * 0.05f
                        peak = maxOf(chunkPeak, peak * 0.97f)

                        // Boost a quiet voice before the wake word check
                        val boosted = amplify(chunk, (0.5f / maxOf(peak, 0.01f)).coerceIn(1f, 6f))
                        val r = rec ?: continue
                        val heard = if (r.acceptWaveForm(boosted, boosted.size)) {
                            extractField(r.result, "text")
                        } else {
                            extractField(r.partialResult, "partial")
                        }
                        if (heard.contains(wakeWord)) {
                            r.reset()
                            command.clear()
                            command.addAll(preRoll)
                            preRoll.clear()
                            capturing = true
                            retried = false
                            heardSpeech = false
                            total = 0
                            silent = 0
                            onWakeActivated()
                        }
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
                    val cmd = stripWakeWord(text, wakeWord)

                    if (cmd.isBlank() && !retried) {
                        // Only the wake word so far: give one more chance to speak
                        retried = true
                        heardSpeech = false
                        total = 0
                        silent = 0
                        JarvisOverlayService.update(this, status = "Listening")
                        continue
                    }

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
                try { rec?.close() } catch (_: Throwable) {}
                try { model?.close() } catch (_: Throwable) {}
                try { whisper?.release() } catch (_: Throwable) {}
                running.set(false)
                ChatStore.setListening(false)
            }
        }, "JarvisWakeWorker").also { it.start() }
    }

    /** Small recognizer that only needs to spot the wake word. */
    private fun wakeRecognizer(model: Model, wakeWord: String): Recognizer {
        val grammar = JSONArray(listOf(wakeWord, "hey $wakeWord", "[unk]")).toString()
        return Recognizer(model, SAMPLE_RATE.toFloat(), grammar)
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

    private fun stripWakeWord(text: String, wakeWord: String): String {
        val norm = text.lowercase().replace(Regex("[,.!?\"]"), " ").replace(Regex("\\s+"), " ").trim()
        val cmd = if (norm.contains(wakeWord)) {
            norm.substringAfter(wakeWord).trim().ifBlank { norm.substringBefore(wakeWord).trim() }
        } else {
            norm.replaceFirst(Regex("^(hey|hi|ok|okay) \\S+ ?"), "")
        }
        return if (cmd in listOf("hey", "hi", "ok", "okay")) "" else cmd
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

    private fun amplify(b: ByteArray, gain: Float): ByteArray {
        val out = ByteArray(b.size)
        for (i in 0 until b.size / 2) {
            val s = (sampleAt(b, i) * gain).toInt().coerceIn(-32768, 32767)
            out[i * 2] = s.toByte()
            out[i * 2 + 1] = (s shr 8).toByte()
        }
        return out
    }

    /** Joins the chunks and raises a quiet command to a normal level. */
    private fun toFloats(chunks: List<ByteArray>): FloatArray {
        val out = FloatArray(chunks.sumOf { it.size / 2 })
        var n = 0
        for (c in chunks) for (i in 0 until c.size / 2) out[n++] = sampleAt(c, i) / 32768f
        var max = 0.01f
        for (v in out) max = maxOf(max, abs(v))
        val gain = (0.9f / max).coerceIn(1f, 10f)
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

    private fun extractField(json: String, field: String): String = try {
        JSONObject(json).optString(field, "").trim()
    } catch (_: Throwable) { "" }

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
