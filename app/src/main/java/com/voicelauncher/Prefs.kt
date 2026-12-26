package com.voicelauncher

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object Prefs {
    private const val NAME = "jarvis_prefs"
    private const val KEY_WAKE_WORD = "wake_word"

    // Model 1: Normal Chat (text / OpenAI-compatible chat completions)
    private const val KEY_API_URL = "api_url"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_MODEL = "model_name"

    // Model 2: Talking Mode (native live audio API or separate voice model)
    private const val KEY_LIVE_API_URL = "live_api_url"
    private const val KEY_LIVE_API_KEY = "live_api_key"
    private const val KEY_LIVE_MODEL = "live_model_name"
    private const val KEY_TALKING_MODE_ENABLED = "talking_mode_enabled"

    private const val KEY_VOICE_REPLY = "voice_reply_enabled"
    private const val KEY_WHISPER_VARIANT = "whisper_variant"

    // Optional pluggable Cloud Speech-to-Text (used when not on a native live audio model)
    private const val KEY_STT_MODE = "stt_mode"
    private const val KEY_CLOUD_STT_URL = "cloud_stt_url"
    private const val KEY_CLOUD_STT_MODEL = "cloud_stt_model"
    private const val KEY_CLOUD_STT_API_KEY = "cloud_stt_api_key"

    private const val KEY_ALIAS = "jarvis_api_key_v1"
    private const val ENC_PREFIX = "enc:"
    private const val GCM_IV_LEN = 12
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    const val DEFAULT_WAKE_WORD = "jarvis"
    const val RECOMMENDED_AI_PROVIDER = "Google AI Studio"
    const val RECOMMENDED_LIVE_MODEL = "gemini-4-live"
    const val LIVE_MODEL_GA = "gemini-live-1"
    const val DEFAULT_LIVE_API_URL =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    const val DEFAULT_API_URL = "https://openrouter.ai/api/v1/chat/completions"
    const val DEFAULT_MODEL = "google/gemini-2.5-flash"

    const val STT_MODE_OFFLINE = "offline"
    const val STT_MODE_CLOUD = "cloud"
    const val DEFAULT_CLOUD_STT_URL = "https://api.openai.com/v1/audio/transcriptions"
    const val DEFAULT_CLOUD_STT_MODEL = "whisper-1"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return gen.generateKey()
    }

    @Synchronized
    private fun getEncryptedSecret(ctx: Context, prefKey: String): String {
        val prefs = sp(ctx)
        val stored = prefs.getString(prefKey, "").orEmpty()
        if (stored.isBlank()) return ""

        // Legacy plaintext key: migrate cleanly without attempting Base64 decode first
        if (!stored.startsWith(ENC_PREFIX)) {
            val plain = stored.trim()
            runCatching { setEncryptedSecret(ctx, prefKey, plain) }
            return plain
        }

        return try {
            val payload = stored.removePrefix(ENC_PREFIX)
            val bytes = Base64.decode(payload, Base64.NO_WRAP)
            if (bytes.size <= GCM_IV_LEN) {
                prefs.edit().remove(prefKey).apply()
                return ""
            }
            val iv = bytes.copyOfRange(0, GCM_IV_LEN)
            val encrypted = bytes.copyOfRange(GCM_IV_LEN, bytes.size)
            Cipher.getInstance(TRANSFORMATION).run {
                init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
                String(doFinal(encrypted), Charsets.UTF_8)
            }
        } catch (_: javax.crypto.AEADBadTagException) {
            // Keystore key regenerated / corrupted ciphertext
            prefs.edit().remove(prefKey).apply()
            ""
        } catch (_: IllegalArgumentException) {
            // Invalid Base64 ciphertext
            prefs.edit().remove(prefKey).apply()
            ""
        } catch (_: Exception) {
            // Transient Keystore failure — do not wipe stored key
            ""
        }
    }

    @Synchronized
    private fun setEncryptedSecret(ctx: Context, prefKey: String, key: String) {
        val trimmed = key.trim()
        if (trimmed.isBlank()) {
            sp(ctx).edit().remove(prefKey).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val packed = cipher.iv + cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        sp(ctx).edit()
            .putString(prefKey, ENC_PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP))
            .apply()
    }

    @Synchronized
    fun getApiKey(ctx: Context): String = getEncryptedSecret(ctx, KEY_API_KEY)

    @Synchronized
    fun setApiKey(ctx: Context, key: String) = setEncryptedSecret(ctx, KEY_API_KEY, key)

    @Synchronized
    fun getLiveApiKey(ctx: Context): String = getEncryptedSecret(ctx, KEY_LIVE_API_KEY)

    @Synchronized
    fun setLiveApiKey(ctx: Context, key: String) = setEncryptedSecret(ctx, KEY_LIVE_API_KEY, key)

    @Synchronized
    fun getCloudSttApiKey(ctx: Context): String = getEncryptedSecret(ctx, KEY_CLOUD_STT_API_KEY)

    @Synchronized
    fun setCloudSttApiKey(ctx: Context, key: String) = setEncryptedSecret(ctx, KEY_CLOUD_STT_API_KEY, key)

    fun getWakeWord(ctx: Context): String =
        RustBridge.nativeNormalize(sp(ctx).getString(KEY_WAKE_WORD, DEFAULT_WAKE_WORD).orEmpty())
            .ifEmpty { DEFAULT_WAKE_WORD }

    fun setWakeWord(ctx: Context, value: String): String {
        val clean = RustBridge.nativeNormalize(value).ifEmpty { DEFAULT_WAKE_WORD }
        sp(ctx).edit().putString(KEY_WAKE_WORD, clean).apply()
        return clean
    }

    fun getApiUrl(ctx: Context): String =
        sp(ctx).getString(KEY_API_URL, DEFAULT_API_URL).orEmpty().ifBlank { DEFAULT_API_URL }

    fun setApiUrl(ctx: Context, url: String) =
        sp(ctx).edit().putString(KEY_API_URL, url.trim()).apply()

    fun getModel(ctx: Context): String =
        sp(ctx).getString(KEY_MODEL, DEFAULT_MODEL).orEmpty().ifBlank { DEFAULT_MODEL }

    fun setModel(ctx: Context, model: String) =
        sp(ctx).edit().putString(KEY_MODEL, model.trim()).apply()

    fun getLiveApiUrl(ctx: Context): String =
        sp(ctx).getString(KEY_LIVE_API_URL, DEFAULT_LIVE_API_URL).orEmpty()
            .ifBlank { DEFAULT_LIVE_API_URL }

    fun setLiveApiUrl(ctx: Context, url: String) =
        sp(ctx).edit().putString(KEY_LIVE_API_URL, url.trim()).apply()

    fun getLiveModel(ctx: Context): String =
        sp(ctx).getString(KEY_LIVE_MODEL, RECOMMENDED_LIVE_MODEL).orEmpty()
            .ifBlank { RECOMMENDED_LIVE_MODEL }

    fun setLiveModel(ctx: Context, model: String) =
        sp(ctx).edit().putString(KEY_LIVE_MODEL, model.trim()).apply()

    fun isTalkingModeEnabled(ctx: Context): Boolean =
        sp(ctx).getBoolean(KEY_TALKING_MODE_ENABLED, true)

    fun setTalkingModeEnabled(ctx: Context, enabled: Boolean) =
        sp(ctx).edit().putBoolean(KEY_TALKING_MODE_ENABLED, enabled).apply()

    fun isVoiceReplyEnabled(ctx: Context): Boolean =
        sp(ctx).getBoolean(KEY_VOICE_REPLY, true)

    fun setVoiceReplyEnabled(ctx: Context, enabled: Boolean) =
        sp(ctx).edit().putBoolean(KEY_VOICE_REPLY, enabled).apply()

    fun getWhisperVariantId(ctx: Context): String =
        sp(ctx).getString(KEY_WHISPER_VARIANT, ModelManager.WhisperVariant.EN.id)
            ?: ModelManager.WhisperVariant.EN.id

    fun setWhisperVariantId(ctx: Context, id: String) =
        sp(ctx).edit().putString(KEY_WHISPER_VARIANT, id).apply()

    fun getSttMode(ctx: Context): String =
        sp(ctx).getString(KEY_STT_MODE, STT_MODE_OFFLINE).orEmpty()
            .takeIf { it == STT_MODE_CLOUD } ?: STT_MODE_OFFLINE

    fun setSttMode(ctx: Context, mode: String) {
        val clean = if (mode == STT_MODE_CLOUD) STT_MODE_CLOUD else STT_MODE_OFFLINE
        sp(ctx).edit().putString(KEY_STT_MODE, clean).apply()
    }

    fun getCloudSttUrl(ctx: Context): String =
        sp(ctx).getString(KEY_CLOUD_STT_URL, DEFAULT_CLOUD_STT_URL).orEmpty()
            .ifBlank { DEFAULT_CLOUD_STT_URL }

    fun setCloudSttUrl(ctx: Context, url: String) =
        sp(ctx).edit().putString(KEY_CLOUD_STT_URL, url.trim()).apply()

    fun getCloudSttModel(ctx: Context): String =
        sp(ctx).getString(KEY_CLOUD_STT_MODEL, DEFAULT_CLOUD_STT_MODEL).orEmpty()
            .ifBlank { DEFAULT_CLOUD_STT_MODEL }

    fun setCloudSttModel(ctx: Context, model: String) =
        sp(ctx).edit().putString(KEY_CLOUD_STT_MODEL, model.trim()).apply()
}
