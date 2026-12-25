package com.voicelauncher

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Zero-dependency OpenAI-compatible Cloud Speech-to-Text client (`/v1/audio/transcriptions`).
 * Lets users plug in cloud STT providers (Groq, OpenAI, hosted Whisper, etc.) or local servers.
 * Remote endpoints must use HTTPS (`http://` is permitted only for localhost development).
 */
object CloudSttClient {

    private const val TIMEOUT_MS = 20_000

    /**
     * Transcribes 16 kHz mono PCM float audio using the configured cloud STT endpoint.
     * Returns null if cloud STT is disabled, misconfigured, insecure, or fails so callers can
     * cleanly fall back to offline Whisper.
     */
    fun transcribe(context: Context, samples: FloatArray, sampleRate: Int = 16_000): String? {
        if (Prefs.getSttMode(context) != Prefs.STT_MODE_CLOUD) return null
        val endpoint = Prefs.getCloudSttUrl(context).trim()
        val model = Prefs.getCloudSttModel(context).trim()
        val apiKey = Prefs.getCloudSttApiKey(context).trim()
        if (endpoint.isBlank() || model.isBlank()) return null

        val url = runCatching { URL(endpoint) }.getOrNull() ?: return null
        if (!isAllowedEndpoint(url)) return null
        if (!isLocalHost(url.host) && apiKey.isBlank()) return null

        val wavBytes = encodeWavPcm16(samples, sampleRate)
        val boundary = "----JarvisSttBoundary${UUID.randomUUID().toString().replace("-", "")}"

        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            if (apiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
        }

        return try {
            DataOutputStream(conn.outputStream).use { out ->
                // model field
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"model\"\r\n\r\n")
                out.write(model.toByteArray(Charsets.UTF_8))
                out.writeBytes("\r\n")

                // audio file field
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\n")
                out.writeBytes("Content-Type: audio/wav\r\n\r\n")
                out.write(wavBytes)
                out.writeBytes("\r\n")

                out.writeBytes("--$boundary--\r\n")
                out.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) return null

            val text = runCatching { JSONObject(body).optString("text", "") }
                .getOrElse { "" }
                .replace(Regex("""\[[^\]]*]|\([^)]*\)"""), "")
                .trim()
            text.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun isAllowedEndpoint(url: URL): Boolean {
        if (!url.userInfo.isNullOrBlank()) return false
        return when (url.protocol.lowercase()) {
            "https" -> true
            "http" -> isLocalHost(url.host)
            else -> false
        }
    }

    private fun isLocalHost(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h == "localhost" || h == "127.0.0.1" || h == "::1" || h == "[::1]"
    }

    /** Encodes mono PCM float samples (-1.0..1.0) into a standard 16-bit PCM WAV byte array. */
    private fun encodeWavPcm16(samples: FloatArray, sampleRate: Int): ByteArray {
        val dataSize = samples.size * 2
        val byteRate = sampleRate * 2
        val out = ByteArrayOutputStream(44 + dataSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1) // AudioFormat = 1 (PCM)
            putShort(1) // NumChannels = 1 (mono)
            putInt(sampleRate)
            putInt(byteRate)
            putShort(2) // BlockAlign
            putShort(16) // BitsPerSample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }
        out.write(header.array())
        val pcm = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            val v = (s.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            pcm.putShort(v)
        }
        out.write(pcm.array())
        return out.toByteArray()
    }
}
