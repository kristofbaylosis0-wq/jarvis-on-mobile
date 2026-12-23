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
        private const val COMMAND_WINDOW_MS = 6000L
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
            try {
                if (!ModelManager.isModelReady(this)) {
                    ChatStore.setStatus("Download offline model in Setup first")
                    stopSelf()
                    return@Thread
                }
                ChatStore.setStatus("Loading offline model…")
                model = Model(ModelManager.getModelDir(this).absolutePath)
                rec = Recognizer(model, SAMPLE_RATE.toFloat())

                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                val bufSize = maxOf(minBuf * 2, 4096)
                audio = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize
                )
                if (audio.state != AudioRecord.STATE_INITIALIZED) {
                    ChatStore.setStatus("Microphone init failed")
                    stopSelf()
                    return@Thread
                }

                var armedUntil = 0L
                val buf = ByteArray(bufSize)
                audio.startRecording()

                val wakeInitial = Prefs.getWakeWord(this)
                ChatStore.setStatus("Listening silently for \"$wakeInitial\"")
                updateNotification("Listening silently for \"$wakeInitial\"")

                while (running.get() && !Thread.currentThread().isInterrupted) {
                    val read = audio.read(buf, 0, buf.size)
                    if (read <= 0) continue

                    // Stream live loudness + 8 tone bands for the blue Jarvis waveform orb
                    pushAudioMetrics(buf, read)

                    val wakeWord = Prefs.getWakeWord(this)
                    val now = System.currentTimeMillis()
                    if (rec.acceptWaveForm(buf, read)) {
                        val text = extractField(rec.result, "text")
                        if (text.isNotBlank()) {
                            val parsed = JSONObject(
                                RustBridge.nativeExtractCommand(text, wakeWord, now <= armedUntil)
                            )
                            when (parsed.optString("action")) {
                                "arm" -> {
                                    armedUntil = now + COMMAND_WINDOW_MS
                                    onWakeActivated()
                                }
                                "command" -> {
                                    val cmd = parsed.optString("command")
                                    armedUntil = 0L
                                    ChatStore.setStatus("Running: \"$cmd\"")
                                    JarvisOverlayService.show(this)
                                    ChatStore.setOverlayCaption("\"$cmd\"")
                                    serviceScope.launch {
                                        JarvisAgent.handleUserRequest(this@VoiceWakeService, cmd)
                                        val w = Prefs.getWakeWord(this@VoiceWakeService)
                                        ChatStore.setStatus("Listening silently for \"$w\"")
                                        updateNotification("Listening silently for \"$w\"")
                                    }
                                    rec.reset()
                                }
                            }
                        }
                    } else if (now > armedUntil) {
                        val partial = extractField(rec.partialResult, "partial")
                        if (partial.isNotBlank() && partial.lowercase().contains(wakeWord)) {
                            armedUntil = now + COMMAND_WINDOW_MS
                            onWakeActivated()
                        }
                    } else {
                        val partial = extractField(rec.partialResult, "partial")
                        if (partial.isNotBlank()) {
                            ChatStore.setOverlayCaption(partial)
                        }
                    }

                    if (armedUntil != 0L && now > armedUntil) {
                        armedUntil = 0L
                        ChatStore.setOrbState("idle")
                        ChatStore.setStatus("Listening silently for \"$wakeWord\"")
                        updateNotification("Listening silently for \"$wakeWord\"")
                        JarvisOverlayService.scheduleHide(this, 800L)
                    }
                }
            } catch (t: Throwable) {
                ChatStore.setStatus("Error: ${t.message}")
            } finally {
                try { audio?.stop() } catch (_: Throwable) {}
                try { audio?.release() } catch (_: Throwable) {}
                try { rec?.close() } catch (_: Throwable) {}
                try { model?.close() } catch (_: Throwable) {}
                running.set(false)
                ChatStore.setListening(false)
            }
        }, "JarvisWakeWorker").also { it.start() }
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
