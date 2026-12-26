package com.voicelauncher

import android.content.Context

/**
 * Dual-model routing policy for Jarvis v2.0:
 * - **Normal Chat model** (`Prefs.getModel`): standard text / tool-calling chat completions.
 * - **Talking Mode model** (`Prefs.getLiveModel`): defaults to `gemini-4-live` (Google AI Studio).
 *
 * When Talking Mode uses a native live audio API model (e.g. `gemini-4-live`, `gemini-live-1`,
 * `gpt-live-1.2`, `gpt-realtime-*`, `*-omni-realtime*`), local TTS (Piper / Android TTS) is
 * automatically skipped because the model streams native speech directly.
 */
object VoiceModePolicy {

    enum class TalkingTransport {
        /** Streams audio in/out natively via the model's live API (no local TTS needed). */
        NATIVE_LIVE_AUDIO,

        /** Text-based model reply spoken locally via bundled Piper TTS / Android TTS. */
        TEXT_WITH_TTS
    }

    data class TalkingModelConfig(
        val model: String,
        val endpointUrl: String,
        val apiKey: String,
        val transport: TalkingTransport,
        val needsLocalTts: Boolean
    )

    /**
     * Returns true when [modelName] is a native live audio API model that streams speech output
     * directly without requiring a separate TTS model (e.g. `gemini-4-live`, `gemini-live-1`,
     * `gpt-live-1.2`, `gpt-realtime-2.1`, `qwen-omni-realtime`).
     */
    fun isNativeLiveAudioModel(modelName: String): Boolean {
        val m = modelName.trim().lowercase()
        if (m.isBlank()) return false
        return m.startsWith("gemini-live-") ||
            m.startsWith("gemini-4-live") ||
            m.contains("-live-") ||
            m.endsWith("-live") ||
            m.startsWith("gpt-live") ||
            m.contains("realtime") ||
            m.contains("native-audio") ||
            m.contains("omni-realtime")
    }

    /** Resolves the active Talking Mode model configuration and whether local TTS is needed. */
    fun resolveTalkingConfig(context: Context): TalkingModelConfig {
        val model = Prefs.getLiveModel(context).trim()
        val isLive = isNativeLiveAudioModel(model)
        val endpoint = if (isLive) Prefs.getLiveApiUrl(context) else Prefs.getApiUrl(context)
        val apiKey = Prefs.getLiveApiKey(context).ifBlank { Prefs.getApiKey(context) }
        return TalkingModelConfig(
            model = model,
            endpointUrl = endpoint,
            apiKey = apiKey,
            transport = if (isLive) TalkingTransport.NATIVE_LIVE_AUDIO else TalkingTransport.TEXT_WITH_TTS,
            needsLocalTts = !isLive
        )
    }

    /**
     * Returns true if Jarvis should run bundled Piper TTS / Android TTS for the current turn.
     * Automatically skips local TTS during Talking Mode when a native live audio model is active.
     */
    fun shouldUseLocalTts(context: Context, isTalkingMode: Boolean): Boolean {
        if (!Prefs.isVoiceReplyEnabled(context)) return false
        if (!isTalkingMode) return true
        return resolveTalkingConfig(context).needsLocalTts
    }
}
