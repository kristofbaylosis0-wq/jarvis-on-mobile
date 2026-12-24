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
    private const val KEY_API_KEY = "api_key" // Legacy plaintext key; migrated on read.
    private const val KEY_API_KEY_ENCRYPTED = "api_key_encrypted"
    private const val KEY_MODEL = "model_name"
    private const val KEY_VOICE_REPLY = "voice_reply_enabled"
    private const val KEYSTORE_ALIAS = "jarvis_api_key_v1"

    const val DEFAULT_WAKE_WORD = "jarvis"
    const val DEFAULT_API_URL = "https://openrouter.ai/api/v1/chat/completions"
    const val DEFAULT_MODEL = "google/gemini-2.5-flash"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val packed = Base64.decode(value, Base64.NO_WRAP)
        require(packed.size > 12) { "Invalid encrypted API key" }
        val iv = packed.copyOfRange(0, 12)
        val ciphertext = packed.copyOfRange(12, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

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

    @Synchronized
    fun getApiKey(ctx: Context): String {
        val prefs = sp(ctx)
        val encrypted = prefs.getString(KEY_API_KEY_ENCRYPTED, null)
        if (!encrypted.isNullOrBlank()) {
            return try { decrypt(encrypted) } catch (_: Exception) { "" }
        }
        // One-time migration from older releases. Remove plaintext after successful encryption.
        val legacy = prefs.getString(KEY_API_KEY, "").orEmpty()
        if (legacy.isBlank()) return ""
        return try {
            val ciphertext = encrypt(legacy)
            prefs.edit().putString(KEY_API_KEY_ENCRYPTED, ciphertext).remove(KEY_API_KEY).commit()
            legacy
        } catch (_: Exception) {
            ""
        }
    }

    @Synchronized
    fun setApiKey(ctx: Context, key: String) {
        val prefs = sp(ctx)
        if (key.isBlank()) {
            prefs.edit().remove(KEY_API_KEY_ENCRYPTED).remove(KEY_API_KEY).apply()
            return
        }
        val ciphertext = encrypt(key.trim())
        prefs.edit().putString(KEY_API_KEY_ENCRYPTED, ciphertext).remove(KEY_API_KEY).apply()
    }

    fun getModel(ctx: Context): String =
        sp(ctx).getString(KEY_MODEL, DEFAULT_MODEL).orEmpty().ifBlank { DEFAULT_MODEL }

    fun setModel(ctx: Context, model: String) =
        sp(ctx).edit().putString(KEY_MODEL, model.trim()).apply()

    fun isVoiceReplyEnabled(ctx: Context): Boolean =
        sp(ctx).getBoolean(KEY_VOICE_REPLY, true)

    fun setVoiceReplyEnabled(ctx: Context, enabled: Boolean) =
        sp(ctx).edit().putBoolean(KEY_VOICE_REPLY, enabled).apply()
}
