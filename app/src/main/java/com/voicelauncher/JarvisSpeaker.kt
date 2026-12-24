package com.voicelauncher

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.UUID

/**
 * Offline Android Text-To-Speech voice tuned to feel crisp and Jarvis-like
 * (prefers UK English when available on the device, with clean default fallback).
 */
object JarvisSpeaker {

    private var tts: TextToSpeech? = null
    @Volatile
    private var ready = false

    fun init(context: Context) {
        if (tts != null) return
        val appCtx = context.applicationContext
        tts = TextToSpeech(appCtx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts ?: return@TextToSpeech
                val ukResult = engine.setLanguage(Locale.UK)
                if (ukResult == TextToSpeech.LANG_MISSING_DATA ||
                    ukResult == TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    engine.setLanguage(Locale.US)
                }
                val ukVoices = engine.voices?.filter { it.locale == Locale.UK }.orEmpty()
                Log.d("JarvisSpeaker", "en-GB voices: ${ukVoices.joinToString { it.name }}")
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
                ready = true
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
        if (tts == null) init(context)
        val engine = tts
        if (engine != null && ready) {
            ChatStore.setOrbState("speaking")
            engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
        } else {
            JarvisOverlayService.scheduleHide(context, 3000L)
        }
    }

    fun stop() {
        try {
            tts?.stop()
        } catch (_: Throwable) {}
    }
}
