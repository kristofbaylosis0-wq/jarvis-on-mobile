package com.voicelauncher

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.OutputStream
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocketFactory

/**
 * Zero-dependency RFC 6455 WebSocket client for Google AI Studio `BidiGenerateContent`
 * (`gemini-4-live`, `gemini-live-1`, and compatible live audio APIs).
 *
 * Security:
 * - Enforces `wss://` for all remote endpoints (`ws://` permitted only for localhost dev).
 * - Rejects embedded URL credentials (`user:pass@host`).
 */
class GeminiLiveClient(
    private val endpointUrl: String,
    private val apiKey: String,
    private val modelName: String,
    private val systemInstruction: String = "",
    private val onAudioChunk: (pcmBytes: ByteArray) -> Unit = {},
    private val onTextDelta: (text: String) -> Unit = {},
    private val onTurnComplete: () -> Unit = {},
    private val onError: (message: String) -> Unit = {}
) {
    private val random = SecureRandom()
    private val connected = AtomicBoolean(false)
    private val writeLock = Any()

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var output: OutputStream? = null

    @Volatile
    private var readerThread: Thread? = null

    val isConnected: Boolean
        get() = connected.get()

    companion object {
        const val OUTPUT_SAMPLE_RATE = 24_000

        /** True when Talking Mode is enabled and resolved to a native live audio model with a key. */
        fun isConfigured(context: Context): Boolean {
            if (!Prefs.isTalkingModeEnabled(context)) return false
            val cfg = VoiceModePolicy.resolveTalkingConfig(context)
            return cfg.transport == VoiceModePolicy.TalkingTransport.NATIVE_LIVE_AUDIO &&
                cfg.apiKey.isNotBlank() &&
                cfg.endpointUrl.isNotBlank()
        }

        /** Creates a client from the active Talking Mode preferences, or null if not configured. */
        fun fromPrefs(
            context: Context,
            systemInstruction: String = "",
            onAudioChunk: (pcmBytes: ByteArray) -> Unit = {},
            onTextDelta: (text: String) -> Unit = {},
            onTurnComplete: () -> Unit = {},
            onError: (message: String) -> Unit = {}
        ): GeminiLiveClient? {
            if (!isConfigured(context)) return null
            val cfg = VoiceModePolicy.resolveTalkingConfig(context)
            return GeminiLiveClient(
                endpointUrl = cfg.endpointUrl,
                apiKey = cfg.apiKey,
                modelName = cfg.model,
                systemInstruction = systemInstruction,
                onAudioChunk = onAudioChunk,
                onTextDelta = onTextDelta,
                onTurnComplete = onTurnComplete,
                onError = onError
            )
        }
    }

    /** Opens the TLS/WebSocket connection, sends the Gemini Live setup message, and starts reading. */
    fun connect(): Result<Unit> = runCatching {
        val rawUri = URI(endpointUrl.trim())
        val scheme = rawUri.scheme?.lowercase() ?: throw IllegalArgumentException("Missing WebSocket scheme")
        val host = rawUri.host ?: throw IllegalArgumentException("Missing WebSocket host")
        require(rawUri.userInfo.isNullOrBlank()) { "Endpoint URL must not contain embedded credentials." }

        val isLocal = host.equals("localhost", true) || host == "127.0.0.1" || host == "::1" || host == "[::1]"
        val useTls = when (scheme) {
            "wss" -> true
            "ws" -> {
                require(isLocal) { "Remote live endpoints must use WSS. WS is allowed only for localhost." }
                false
            }
            else -> throw IllegalArgumentException("Live endpoint must use wss:// (or ws:// for localhost).")
        }

        val port = if (rawUri.port != -1) rawUri.port else if (useTls) 443 else 80
        val basePath = rawUri.rawPath.orEmpty().ifEmpty { "/" }
        val existingQuery = rawUri.rawQuery.orEmpty()
        val keyParam = if (apiKey.isNotBlank()) "key=${URLEncoder.encode(apiKey, "UTF-8")}" else ""
        val fullQuery = listOf(existingQuery, keyParam).filter { it.isNotBlank() }.joinToString("&")
        val requestTarget = if (fullQuery.isNotBlank()) "$basePath?$fullQuery" else basePath

        val sock = if (useTls) {
            SSLSocketFactory.getDefault().createSocket(host, port)
        } else {
            Socket(host, port)
        }
        sock.soTimeout = 0
        sock.tcpNoDelay = true
        socket = sock

        val out = sock.getOutputStream()
        val input = BufferedInputStream(sock.getInputStream())
        output = out

        val keyBytes = ByteArray(16).also(random::nextBytes)
        val wsKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
        val hostHeader = if ((useTls && port == 443) || (!useTls && port == 80)) host else "$host:$port"

        val handshake = buildString {
            append("GET ").append(requestTarget).append(" HTTP/1.1\r\n")
            append("Host: ").append(hostHeader).append("\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            append("\r\n")
        }
        out.write(handshake.toByteArray(Charsets.US_ASCII))
        out.flush()

        val statusLine = readHttpLine(input) ?: throw EOFException("Server closed connection during handshake")
        if (!statusLine.contains(" 101 ")) {
            throw IllegalStateException("WebSocket upgrade failed: $statusLine")
        }
        while (true) {
            val line = readHttpLine(input) ?: break
            if (line.isEmpty()) break
        }

        connected.set(true)
        sendSetupMessage()

        readerThread = Thread({ readLoop(input) }, "GeminiLiveReader").also {
            it.isDaemon = true
            it.start()
        }
    }.onFailure { err ->
        close()
        onError(err.message ?: "Live WebSocket connection failed")
    }

    private fun sendSetupMessage() {
        val fullModel = if (modelName.startsWith("models/")) modelName else "models/$modelName"
        val setup = JSONObject()
            .put("model", fullModel)
            .put(
                "generationConfig",
                JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
            )
        if (systemInstruction.isNotBlank()) {
            setup.put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
            )
        }
        sendTextFrame(JSONObject().put("setup", setup).toString())
    }

    /** Streams a chunk of 16-bit mono PCM audio (default 16 kHz) to the live session. */
    fun sendPcmAudio(pcm16: ByteArray, sampleRate: Int = 16_000) {
        if (!connected.get()) return
        val b64 = Base64.encodeToString(pcm16, Base64.NO_WRAP)
        val payload = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "mediaChunks",
                JSONArray().put(
                    JSONObject()
                        .put("mimeType", "audio/pcm;rate=$sampleRate")
                        .put("data", b64)
                )
            )
        )
        sendTextFrame(payload.toString())
    }

    /** Signals the live session that the user finished speaking so the model replies promptly. */
    fun sendAudioStreamEnd() {
        if (!connected.get()) return
        val payload = JSONObject().put(
            "realtimeInput",
            JSONObject().put("audioStreamEnd", true)
        )
        sendTextFrame(payload.toString())
    }

    /** Sends a user text turn over the active live WebSocket session. */
    fun sendClientText(text: String) {
        if (!connected.get() || text.isBlank()) return
        val payload = JSONObject().put(
            "clientContent",
            JSONObject()
                .put(
                    "turns",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", text)))
                    )
                )
                .put("turnComplete", true)
        )
        sendTextFrame(payload.toString())
    }

    /** Gracefully closes the WebSocket session and releases the socket. */
    fun close() {
        if (connected.compareAndSet(true, false)) {
            runCatching { sendFrame(opcode = 0x8, payload = ByteArray(0)) }
        }
        runCatching { socket?.close() }
        socket = null
        output = null
        readerThread = null
    }

    private fun readLoop(input: BufferedInputStream) {
        try {
            while (connected.get()) {
                val b0 = input.read()
                if (b0 == -1) break
                val b1 = input.read()
                if (b1 == -1) break

                val opcode = b0 and 0x0F
                val masked = (b1 and 0x80) != 0
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) {
                    val hi = input.read()
                    val lo = input.read()
                    if (hi == -1 || lo == -1) break
                    len = ((hi shl 8) or lo).toLong()
                } else if (len == 127L) {
                    var v = 0L
                    for (i in 0 until 8) {
                        val b = input.read()
                        if (b == -1) return
                        v = (v shl 8) or b.toLong()
                    }
                    len = v
                }
                if (len < 0 || len > 16L * 1024L * 1024L) {
                    onError("WebSocket frame too large")
                    break
                }

                val maskKey = if (masked) readExact(input, 4) else null
                val payload = readExact(input, len.toInt())
                if (maskKey != null) {
                    for (i in payload.indices) {
                        payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
                    }
                }

                when (opcode) {
                    0x1 -> handleServerJson(String(payload, Charsets.UTF_8))
                    0x8 -> break // close
                    0x9 -> runCatching { sendFrame(opcode = 0xA, payload = payload) } // ping -> pong
                }
            }
        } catch (t: Throwable) {
            if (connected.get()) {
                onError(t.message ?: "Live WebSocket read error")
            }
        } finally {
            close()
        }
    }

    private fun handleServerJson(raw: String) {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val serverContent = json.optJSONObject("serverContent") ?: return
        val modelTurn = serverContent.optJSONObject("modelTurn")
        val parts = modelTurn?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                val text = part.optString("text", "")
                if (text.isNotEmpty()) onTextDelta(text)

                val inlineData = part.optJSONObject("inlineData")
                val mime = inlineData?.optString("mimeType", "").orEmpty()
                val data = inlineData?.optString("data", "").orEmpty()
                if (mime.startsWith("audio/pcm") && data.isNotBlank()) {
                    val bytes = runCatching { Base64.decode(data, Base64.DEFAULT) }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) onAudioChunk(bytes)
                }
            }
        }
        if (serverContent.optBoolean("turnComplete", false)) {
            onTurnComplete()
        }
    }

    private fun sendTextFrame(text: String) {
        sendFrame(opcode = 0x1, payload = text.toByteArray(Charsets.UTF_8))
    }

    private fun sendFrame(opcode: Int, payload: ByteArray) {
        val out = output ?: return
        val mask = ByteArray(4).also(random::nextBytes)
        val header = ByteArrayOutputStream(14)
        header.write(0x80 or (opcode and 0x0F))
        val len = payload.size
        when {
            len <= 125 -> header.write(0x80 or len)
            len <= 65535 -> {
                header.write(0x80 or 126)
                header.write((len shr 8) and 0xFF)
                header.write(len and 0xFF)
            }
            else -> {
                header.write(0x80 or 127)
                val l = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    header.write(((l shr shift) and 0xFFL).toInt())
                }
            }
        }
        header.write(mask)
        val maskedPayload = ByteArray(len) { i ->
            (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        }
        synchronized(writeLock) {
            out.write(header.toByteArray())
            out.write(maskedPayload)
            out.flush()
        }
    }

    private fun readHttpLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        var sawAny = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (sawAny) buf.toString("US-ASCII") else null
            sawAny = true
            if (b == '\n'.code) {
                val str = buf.toString("US-ASCII")
                return str.trimEnd('\r')
            }
            buf.write(b)
            if (buf.size() > 8192) throw IllegalStateException("HTTP header line too long")
        }
    }

    private fun readExact(input: BufferedInputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val r = input.read(out, offset, count - offset)
            if (r == -1) throw EOFException("Unexpected EOF while reading WebSocket frame")
            offset += r
        }
        return out
    }
}
