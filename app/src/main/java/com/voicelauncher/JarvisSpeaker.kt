package com.voicelauncher

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Offline Piper TTS (vits-piper-en_GB-alan-medium via sherpa-onnx, bundled in APK assets),
 * with Android TextToSpeech as fallback if the bundled voice fails to load or play.
 * Supports both one-shot speak() and low-latency sentence-by-sentence streaming.
 */
object JarvisSpeaker {

    private const val TAG = "JarvisSpeaker"

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "JarvisSpeaker").apply { isDaemon = true }
    }
    private val generation = AtomicInteger(0)

    @Volatile
    private var piperTts: OfflineTts? = null

    @Volatile
    private var currentTrack: AudioTrack? = null

    private var androidTts: TextToSpeech? = null

    @Volatile
    private var androidReady = false

    fun init(context: Context) {
        val appCtx = context.applicationContext
        initAndroidTts(appCtx)
        executor.execute { ensurePiperTts(appCtx) }
    }

    private fun initAndroidTts(appCtx: Context) {
        if (androidTts != null) return
        androidTts = TextToSpeech(appCtx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = androidTts ?: return@TextToSpeech
                val ukResult = engine.setLanguage(Locale.UK)
                if (ukResult == TextToSpeech.LANG_MISSING_DATA ||
                    ukResult == TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    engine.setLanguage(Locale.US)
                }
                val ukVoices = engine.voices?.filter { it.locale == Locale.UK }.orEmpty()
                Log.d(TAG, "en-GB voices: ${ukVoices.joinToString { it.name }}")
                ukVoices
                    .firstOrNull { "rjs" in it.name || "gbd" in it.name }
                    ?.let { engine.voice = it }
                engine.setPitch(0.88f)
                engine.setSpeechRate(1.04f)
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        ChatStore.setOrbState("speaking")
                    }

                    override fun onDone(utteranceId: String?) {
                        ChatStore.setOrbState("idle")
                        JarvisOverlayService.scheduleHide(appCtx, 2500L)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        ChatStore.setOrbState("idle")
                        JarvisOverlayService.scheduleHide(appCtx, 2500L)
                    }
                })
                androidReady = true
            }
        }
    }

    @Synchronized
    private fun ensurePiperTts(appCtx: Context): OfflineTts? {
        piperTts?.let { return it }
        if (!ModelManager.ensurePiperExtracted(appCtx)) {
            Log.w(TAG, "Bundled Piper voice unavailable, falling back to Android TTS")
            return null
        }
        return try {
            val dir = ModelManager.getPiperDir(appCtx)
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = File(dir, ModelManager.PIPER_MODEL_FILE).absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = File(dir, "espeak-ng-data").absolutePath
                    ),
                    numThreads = 2,
                    provider = "cpu"
                )
            )
            OfflineTts(assetManager = null, config = config).also { piperTts = it }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to init Piper TTS, falling back to Android TTS", t)
            null
        }
    }

    /** Starts a new streaming speech session and returns its generation token. */
    fun beginStream(context: Context): Int {
        val myGen = generation.incrementAndGet()
        stopPlaybackOnly()
        if (Prefs.isVoiceReplyEnabled(context)) {
            ChatStore.setOrbState("speaking")
        }
        return myGen
    }

    /** Queues one completed sentence for immediate playback during an active stream. */
    fun enqueueSentence(context: Context, text: String, streamGen: Int, isFirst: Boolean = false) {
        if (!Prefs.isVoiceReplyEnabled(context)) return
        val clean = text.trim()
        if (clean.isEmpty()) return
        val appCtx = context.applicationContext
        ChatStore.setOrbState("speaking")
        executor.execute {
            if (streamGen != generation.get()) return@execute
            val playedWithPiper = trySpeakWithPiper(appCtx, clean, streamGen, finalizeOrb = false)
            if (!playedWithPiper && streamGen == generation.get()) {
                speakWithAndroidTts(appCtx, clean, queueAdd = !isFirst)
            }
        }
    }

    /** Signals no more sentences will arrive for [streamGen] and schedules idle transition. */
    fun finishStream(context: Context, streamGen: Int, spokeAny: Boolean) {
        val appCtx = context.applicationContext
        if (!Prefs.isVoiceReplyEnabled(appCtx) || !spokeAny) {
            if (streamGen == generation.get()) {
                ChatStore.setOrbState("idle")
                JarvisOverlayService.scheduleHide(appCtx, 3000L)
            }
            return
        }
        executor.execute {
            if (streamGen == generation.get()) {
                ChatStore.setOrbState("idle")
                JarvisOverlayService.scheduleHide(appCtx, 2500L)
            }
        }
    }

    fun speak(context: Context, text: String) {
        if (!Prefs.isVoiceReplyEnabled(context)) {
            JarvisOverlayService.scheduleHide(context, 3000L)
            return
        }
        val clean = text.trim()
        if (clean.isEmpty()) return
        val appCtx = context.applicationContext
        val myGen = generation.incrementAndGet()
        stopPlaybackOnly()
        ChatStore.setOrbState("speaking")

        executor.execute {
            if (myGen != generation.get()) return@execute
            val playedWithPiper = trySpeakWithPiper(appCtx, clean, myGen, finalizeOrb = true)
            if (!playedWithPiper && myGen == generation.get()) {
                speakWithAndroidTts(appCtx, clean, queueAdd = false)
            }
        }
    }

    private fun trySpeakWithPiper(
        appCtx: Context,
        text: String,
        myGen: Int,
        finalizeOrb: Boolean
    ): Boolean {
        val engine = ensurePiperTts(appCtx) ?: return false
        var track: AudioTrack? = null
        var finished = false
        try {
            val audio = engine.generate(text = text, sid = 0, speed = 1.0f)
            if (myGen != generation.get()) {
                finished = true
                return true
            }
            val samples = audio.samples
            val sampleRate = audio.sampleRate
            if (samples.isEmpty() || sampleRate <= 0) return false

            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_FLOAT
            )
            val bufferBytes = maxOf(minBuf, samples.size * 4).coerceAtMost(maxOf(minBuf * 4, 65536))
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            currentTrack = track
            track.play()
            var offset = 0
            while (offset < samples.size && myGen == generation.get()) {
                val chunk = minOf(2048, samples.size - offset)
                val written = track.write(samples, offset, chunk, AudioTrack.WRITE_BLOCKING)
                if (written <= 0) break
                offset += written
            }
            finished = true
            return true
        } catch (t: Throwable) {
            Log.w(TAG, "Piper TTS playback failed, falling back to Android TTS", t)
            return false
        } finally {
            try {
                track?.stop()
            } catch (_: Throwable) {}
            try {
                track?.release()
            } catch (_: Throwable) {}
            if (currentTrack === track) currentTrack = null
            if (finalizeOrb && finished && myGen == generation.get()) {
                ChatStore.setOrbState("idle")
                JarvisOverlayService.scheduleHide(appCtx, 2500L)
            }
        }
    }

    private fun speakWithAndroidTts(appCtx: Context, text: String, queueAdd: Boolean) {
        if (androidTts == null) initAndroidTts(appCtx)
        val engine = androidTts
        if (engine != null && androidReady) {
            ChatStore.setOrbState("speaking")
            val mode = if (queueAdd) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH
            engine.speak(text, mode, null, UUID.randomUUID().toString())
        } else {
            ChatStore.setOrbState("idle")
            JarvisOverlayService.scheduleHide(appCtx, 3000L)
        }
    }

    private fun stopPlaybackOnly() {
        try {
            currentTrack?.pause()
            currentTrack?.flush()
            currentTrack?.stop()
        } catch (_: Throwable) {}
        try {
            androidTts?.stop()
        } catch (_: Throwable) {}
    }

    fun stop() {
        generation.incrementAndGet()
        stopPlaybackOnly()
        ChatStore.setOrbState("idle")
    }
}
