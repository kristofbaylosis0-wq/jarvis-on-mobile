package com.voicelauncher

import android.content.Context

object Prefs {
    private const val NAME = "jarvis_prefs"
    private const val KEY_WAKE_WORD = "wake_word"
    private const val KEY_API_URL = "api_url"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_MODEL = "model_name"
    private const val KEY_VOICE_REPLY = "voice_reply_enabled"

    const val DEFAULT_WAKE_WORD = "jarvis"
    const val DEFAULT_API_URL = "https://openrouter.ai/api/v1/chat/completions"
    const val DEFAULT_MODEL = "google/gemini-2.5-flash"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun getWakeWord(ctx: Context): String {
        val raw = sp(ctx).getString(KEY_WAKE_WORD, DEFAULT_WAKE_WORD).orEmpty()
        return RustBridge.nativeNormalize(raw).ifEmpty { DEFAULT_WAKE_WORD }
    }

    fun setWakeWord(ctx: Context, value: String): String {
        val cleaned = RustBridge.nativeNormalize(value).ifEmpty { DEFAULT_WAKE_WORD }
        sp(ctx).edit().putString(KEY_WAKE_WORD, cleaned).apply()
        return cleaned
    }

    fun getApiUrl(ctx: Context): String =
        sp(ctx).getString(KEY_API_URL, DEFAULT_API_URL).orEmpty().ifBlank { DEFAULT_API_URL }

    fun setApiUrl(ctx: Context, url: String) =
        sp(ctx).edit().putString(KEY_API_URL, url.trim()).apply()

    fun getApiKey(ctx: Context): String =
        sp(ctx).getString(KEY_API_KEY, "").orEmpty().trim()

    fun setApiKey(ctx: Context, key: String) =
        sp(ctx).edit().putString(KEY_API_KEY, key.trim()).apply()

    fun getModel(ctx: Context): String =
        sp(ctx).getString(KEY_MODEL, DEFAULT_MODEL).orEmpty().ifBlank { DEFAULT_MODEL }

    fun setModel(ctx: Context, model: String) =
        sp(ctx).edit().putString(KEY_MODEL, model.trim()).apply()

    fun isVoiceReplyEnabled(ctx: Context): Boolean =
        sp(ctx).getBoolean(KEY_VOICE_REPLY, true)

    fun setVoiceReplyEnabled(ctx: Context, enabled: Boolean) =
        sp(ctx).edit().putBoolean(KEY_VOICE_REPLY, enabled).apply()
}
