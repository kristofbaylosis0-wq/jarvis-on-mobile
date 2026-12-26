package com.voicelauncher

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.OutputStream
import java.net.Socket
import java.net.URI
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocketFactory

/**
 * Zero-dependency RFC 6455 WebSocket client for Google AI Studio `BidiGenerateContent`
 * (`gemini-4-live`, `gemini-live-1`, and compatible live audio APIs) with full
 * bidirectional function calling (`functionDeclarations` / `toolCall` / `toolResponse`).
 *
 * Security:
 * - Enforces `wss://` for all remote endpoints (`ws://` permitted only for localhost dev).
 * - Rejects embedded URL credentials (`user:pass@host`).
 * - Sends the API key via the `x-goog-api-key` HTTP header (required for newer `AQ.` auth keys).
 */
class GeminiLiveClient(
    private val endpointUrl: String,
    private val apiKey: String,
    private val modelName: String,
    private val systemInstruction: String = "",
    private val toolsJson: JSONArray? = null,
    private val onAudioChunk: (pcmBytes: ByteArray) -> Unit = {},
    private val onTextDelta: (text: String) -> Unit = {},
    private val onToolCall: (callId: String, name: String, args: JSONObject, respond: (String) -> Unit) -> Unit = { _, _, _, _ -> },
    private val onTurnComplete: () -> Unit = {},
    private val onError: (message: String) -> Unit = {}
) {
    private val random = SecureRandom()
    private val connected = AtomicBoolean(false)
    private val closingByClient = AtomicBoolean(false)
    private val errorReported = AtomicBoolean(false)
    private val setupCompleteFlag = AtomicBoolean(false)
    private val setupLatch = CountDownLatch(1)
    private val writeLock = Any()

    @Volatile
    private var lastError: String? = null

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
        private const val SETUP_TIMEOUT_SECONDS = 10L

        /** True when Talking Mode is enabled and resolved to a native live audio model with a key. */
        fun isConfigured(context: Context): Boolean {
            if (!Prefs.isTalkingModeEnabled(context)) return false
            val cfg = VoiceModePolicy.resolveTalkingConfig(context)
            return cfg.transport == VoiceModePolicy.TalkingTransport.NATIVE_LIVE_AUDIO &&
                cfg.apiKey.isNotBlank() &&
                cfg.endpointUrl.isNotBlank()
        }

        /**
         * Creates a client from the active Talking Mode preferences, or null if not configured.
         * Automatically wires [LiveToolBridge] for Android, Accessibility, optional Shizuku,
         * and Remote MCP tool calls unless a custom [onToolCall] handler is provided.
         */
        fun fromPrefs(
            context: Context,
            systemInstruction: String = "",
            toolsJson: JSONArray? = LiveToolBridge.buildGeminiToolsArray(context),
            onAudioChunk: (pcmBytes: ByteArray) -> Unit = {},
            onTextDelta: (text: String) -> Unit = {},
            onToolCall: ((callId: String, name: String, args: JSONObject, respond: (String) -> Unit) -> Unit)? = null,
            onTurnComplete: () -> Unit = {},
            onError: (message: String) -> Unit = {}
        ): GeminiLiveClient? {
            if (!isConfigured(context)) return null
            val cfg = VoiceModePolicy.resolveTalkingConfig(context)
            val appContext = context.applicationContext
            val toolScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

            val resolvedToolHandler: (String, String, JSONObject, (String) -> Unit) -> Unit =
                onToolCall ?: { callId, name, args, respond ->
                    val argsPreview = args.toString().take(80)
                    ChatStore.add("tool", "→ $name($argsPreview)")
                    ChatStore.setStatus("Running $name…")
                    JarvisOverlayService.update(appContext, status = "Running $name…")
                    toolScope.launch {
                        val result = runCatching {
                            LiveToolBridge.executeTool(appContext, name, args)
                        }.getOrElse { err ->
                            JSONObject()
                                .put("ok", false)
                                .put("error", err.message ?: "Tool execution failed")
                                .toString()
                        }
                        respond(result)
                    }
                }

            return GeminiLiveClient(
                endpointUrl = cfg.endpointUrl,
                apiKey = cfg.apiKey,
                modelName = cfg.model,
                systemInstruction = systemInstruction,
                toolsJson = toolsJson,
                onAudioChunk = onAudioChunk,
                onTextDelta = onTextDelta,
                onToolCall = resolvedToolHandler,
                onTurnComplete = onTurnComplete,
                onError = { err ->
                    toolScope.cancel()
                    ChatStore.add("tool", "Live fallback: $err")
                    onError(err)
                }
            )
        }
    }

    /**
     * Opens the TLS/WebSocket connection, sends the Gemini Live `setup` frame,
     * starts the reader thread, and waits for `setupComplete` before returning so
     * audio frames are never sent before the server initializes the session.
     */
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
        val requestTarget = if (existingQuery.isNotBlank()) "$basePath?$existingQuery" else basePath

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
            if (apiKey.isNotBlank()) {
                append("x-goog-api-key: ").append(apiKey).append("\r\n")
            }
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

        closingByClient.set(false)
        errorReported.set(false)
        connected.set(true)

        readerThread = Thread({ readLoop(input) }, "GeminiLiveReader").also {
            it.isDaemon = true
            it.start()
        }

        sendSetupMessage()

        val gotSetup = setupLatch.await(SETUP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        if (!setupCompleteFlag.get()) {
            val reason = lastError ?: if (!gotSetup) {
                "Timed out waiting for Gemini Live setupComplete"
            } else {
                "Server closed connection during setup"
            }
            throw IllegalStateException(reason)
        }
    }.onFailure { err ->
        close()
        reportErrorOnce(err.message ?: "Live WebSocket connection failed")
    }

    private fun sendSetupMessage() {
        val fullModel = if (modelName.startsWith("models/")) modelName else "models/$modelName"
        val setup = JSONObject()
            .put("model", fullModel)
            .put(
                "generationConfig",
                JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
            )
            .put("outputAudioTranscription", JSONObject())
        if (systemInstruction.isNotBlank()) {
            setup.put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
            )
        }
        if (toolsJson != null && toolsJson.length() > 0) {
            setup.put("tools", toolsJson)
        }
        sendTextFrame(JSONObject().put("setup", setup).toString())
    }

    /** Streams a chunk of 16-bit mono PCM audio (default 16 kHz) using `realtimeInput.audio`. */
    fun sendPcmAudio(pcm16: ByteArray, sampleRate: Int = 16_000) {
        if (!connected.get()) return
        val b64 = Base64.encodeToString(pcm16, Base64.NO_WRAP)
        val payload = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject()
                    .put("mimeType", "audio/pcm;rate=$sampleRate")
                    .put("data", b64)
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

    /** Sends a `toolResponse` frame back to Gemini Live for a previously requested `toolCall`. */
    fun sendToolResponse(callId: String, name: String, resultJson: String) {
        if (!connected.get()) return
        val parsed = runCatching { JSONObject(resultJson) }.getOrNull()
        val responseObj = JSONObject().put("result", parsed ?: resultJson)
        val fnResp = JSONObject()
            .put("id", callId)
            .put("name", name)
            .put("response", responseObj)
        val payload = JSONObject().put(
            "toolResponse",
            JSONObject().put("functionResponses", JSONArray().put(fnResp))
        )
        sendTextFrame(payload.toString())
    }

    /** Gracefully closes the WebSocket session and releases the socket. */
    fun close() {
        closingByClient.set(true)
        if (connected.compareAndSet(true, false)) {
            runCatching { sendFrame(opcode = 0x8, payload = ByteArray(0)) }
        }
        setupLatch.countDown()
        runCatching { socket?.close() }
        socket = null
        output = null
        readerThread = null
    }

    private fun reportErrorOnce(message: String) {
        if (errorReported.compareAndSet(false, true)) {
            onError(message)
        }
    }

    private fun failAndClose(message: String) {
        lastError = message
        setupLatch.countDown()
        if (!closingByClient.get()) {
            reportErrorOnce(message)
        }
    }

    private fun readLoop(input: BufferedInputStream) {
        var sawCloseFrame = false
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
                    failAndClose("WebSocket frame too large")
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
                    0x8 -> {
                        sawCloseFrame = true
                        val closeCode = if (payload.size >= 2) {
                            ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
                        } else {
                            1000
                        }
                        val closeReason = if (payload.size > 2) {
                            String(payload, 2, payload.size - 2, Charsets.UTF_8).trim()
                        } else {
                            ""
                        }
                        val msg = "Live WS closed ($closeCode): ${closeReason.ifBlank { "no reason" }}"
                        failAndClose(msg)
                        break
                    }
                    0x9 -> runCatching { sendFrame(opcode = 0xA, payload = payload) } // ping -> pong
                }
            }
            if (!sawCloseFrame && !closingByClient.get()) {
                failAndClose("Live connection closed unexpectedly")
            }
        } catch (t: Throwable) {
            if (!closingByClient.get()) {
                failAndClose(t.message ?: "Live WebSocket read error")
            }
        } finally {
            connected.set(false)
            setupLatch.countDown()
            runCatching { socket?.close() }
            socket = null
            output = null
            readerThread = null
        }
    }

    private fun handleServerJson(raw: String) {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return

        if (json.has("setupComplete")) {
            setupCompleteFlag.set(true)
            setupLatch.countDown()
            return
        }

        // Handle Gemini Live function calling requests (toolCall arrives without serverContent)
        val toolCall = json.optJSONObject("toolCall")
        val fnCalls = toolCall?.optJSONArray("functionCalls")
        if (fnCalls != null) {
            for (i in 0 until fnCalls.length()) {
                val call = fnCalls.optJSONObject(i) ?: continue
                val callId = call.optString("id", "")
                val name = call.optString("name", "")
                if (name.isBlank()) continue
                val args = call.optJSONObject("args") ?: JSONObject()
                onToolCall(callId, name, args) { resultJson ->
                    sendToolResponse(callId, name, resultJson)
                }
            }
        }

        val serverContent = json.optJSONObject("serverContent") ?: return

        // Live audio output transcription text
        val outTranscript = serverContent.optJSONObject("outputTranscription")?.optString("text", "").orEmpty()
        if (outTranscript.isNotEmpty()) {
            onTextDelta(outTranscript)
        }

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
