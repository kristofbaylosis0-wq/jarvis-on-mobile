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
    private const val KEY_API_URL = "api_url"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_MODEL = "model_name"
    private const val KEY_VOICE_REPLY = "voice_reply_enabled"
    private const val KEY_WHISPER_VARIANT = "whisper_variant"
    private const val KEY_ALIAS = "jarvis_api_key_v1"
    private const val ENC_PREFIX = "enc:"
    private const val GCM_IV_LEN = 12
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    const val DEFAULT_WAKE_WORD = "jarvis"
    const val DEFAULT_API_URL = "https://openrouter.ai/api/v1/chat/completions"
    const val DEFAULT_MODEL = "google/gemini-2.5-flash"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }\n        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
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
    fun getApiKey(ctx: Context): String {
        val prefs = sp(ctx)
        val stored = prefs.getString(KEY_API_KEY, "").orEmpty()
        if (stored.isBlank()) return ""

        // Legacy plaintext key: migrate cleanly without attempting Base64 decode first
        if (!stored.startsWith(ENC_PREFIX)) {
            val plain = stored.trim()
            runCatching { setApiKey(ctx, plain) }
            return plain
        }

        return try {
            val payload = stored.removePrefix(ENC_PREFIX)
            val bytes = Base64.decode(payload, Base64.NO_WRAP)
            if (bytes.size <= GCM_IV_LEN) {
                prefs.edit().remove(KEY_API_KEY).apply()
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
            prefs.edit().remove(KEY_API_KEY).apply()
            ""
        } catch (_: IllegalArgumentException) {
            // Invalid Base64 ciphertext
            prefs.edit().remove(KEY_API_KEY).apply()
            ""
        } catch (_: Exception) {
            // Transient Keystore failure — do not wipe stored key
            ""
        }
    }

    @Synchronized
    fun setApiKey(ctx: Context, key: String) {
        val trimmed = key.trim()
        if (trimmed.isBlank()) {
            sp(ctx).edit().remove(KEY_API_KEY).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val packed = cipher.iv + cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        sp(ctx).edit()
            .putString(KEY_API_KEY, ENC_PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP))
            .apply()
    }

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

    fun isVoiceReplyEnabled(ctx: Context): Boolean =
        sp(ctx).getBoolean(KEY_VOICE_REPLY, true)

    fun setVoiceReplyEnabled(ctx: Context, enabled: Boolean) =
        sp(ctx).edit().putBoolean(KEY_VOICE_REPLY, enabled).apply()

    fun getWhisperVariantId(ctx: Context): String =
        sp(ctx).getString(KEY_WHISPER_VARIANT, ModelManager.WhisperVariant.EN.id)
            ?: ModelManager.WhisperVariant.EN.id

    fun setWhisperVariantId(ctx: Context, id: String) =
        sp(ctx).edit().putString(KEY_WHISPER_VARIANT, id).apply()
}
