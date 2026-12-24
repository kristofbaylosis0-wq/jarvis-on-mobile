package com.voicelauncher

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

/**
 * Zero-dependency MCP Streamable HTTP client (JSON-RPC 2.0).
 * Supports both `application/json` and `text/event-stream` responses,
 * preserves `Mcp-Session-Id` across requests, enforces HTTPS (localhost HTTP only),
 * and caps response size to protect memory on mobile devices.
 */
class McpClient(
    private val endpoint: String,
    private val authToken: String = "",
    private val timeoutMs: Int = 20_000
) {
    private val idCounter = AtomicInteger(1)
    @Volatile
    private var sessionId: String? = null
    @Volatile
    private var initialized = false

    fun ensureInitialized(): Result<JSONObject> {
        if (initialized) return Result.success(JSONObject().put("cached", true))
        val params = JSONObject()
            .put("protocolVersion", PROTOCOL_VERSION)
            .put("capabilities", JSONObject())
            .put(
                "clientInfo",
                JSONObject()
                    .put("name", "jarvis-on-mobile")
                    .put("version", "0.1.0")
            )
        val initRes = postJsonRpc("initialize", params, expectResponse = true)
        if (initRes.isFailure) return initRes

        // Best-effort initialized notification
        postJsonRpc("notifications/initialized", JSONObject(), expectResponse = false)
        initialized = true
        return initRes
    }

    fun listTools(): Result<JSONArray> {
        val init = ensureInitialized()
        if (init.isFailure) return Result.failure(init.exceptionOrNull()!!)

        val res = postJsonRpc("tools/list", JSONObject(), expectResponse = true)
        return res.mapCatching { rpc ->
            val error = rpc.optJSONObject("error")
            if (error != null) {
                throw IllegalStateException("MCP tools/list error: ${error.optString("message", error.toString())}")
            }
            rpc.optJSONObject("result")?.optJSONArray("tools") ?: JSONArray()
        }
    }

    fun callTool(toolName: String, arguments: JSONObject): Result<String> {
        val init = ensureInitialized()
        if (init.isFailure) return Result.failure(init.exceptionOrNull()!!)

        val params = JSONObject()
            .put("name", toolName)
            .put("arguments", arguments)

        val res = postJsonRpc("tools/call", params, expectResponse = true)
        return res.mapCatching { rpc ->
            val error = rpc.optJSONObject("error")
            if (error != null) {
                return@mapCatching JSONObject()
                    .put("ok", false)
                    .put("error", error.optString("message", error.toString()))
                    .toString()
            }
            val result = rpc.optJSONObject("result") ?: JSONObject()
            val isError = result.optBoolean("isError", false)
            val content = result.optJSONArray("content")
            val textParts = mutableListOf<String>()
            if (content != null) {
                for (i in 0 until content.length()) {
                    val item = content.optJSONObject(i) ?: continue
                    when (item.optString("type")) {
                        "text" -> textParts.add(item.optString("text"))
                        else -> textParts.add(item.toString().take(500))
                    }
                }
            }
            JSONObject()
                .put("ok", !isError)
                .put("content", textParts.joinToString("\n").ifBlank { result.toString() }.take(MAX_TOOL_OUTPUT_CHARS))
                .toString()
        }
    }

    private fun postJsonRpc(
        method: String,
        params: JSONObject,
        expectResponse: Boolean
    ): Result<JSONObject> {
        var conn: HttpURLConnection? = null
        return try {
            val validated = McpStore.validateEndpoint(endpoint)
            val reqId = if (expectResponse) idCounter.getAndIncrement() else null
            val payload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("method", method)
                .put("params", params)
            if (reqId != null) payload.put("id", reqId)

            conn = (URL(validated).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                doOutput = true
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json, text/event-stream")
                setRequestProperty("User-Agent", "JarvisMobile-MCP/0.1")
                if (authToken.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $authToken")
                }
                sessionId?.let { setRequestProperty("Mcp-Session-Id", it) }
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload.toString())
            }

            val code = conn.responseCode
            conn.getHeaderField("Mcp-Session-Id")?.takeIf { it.isNotBlank() }?.let {
                sessionId = it.trim()
            }

            if (!expectResponse && code in 200..299) {
                return Result.success(JSONObject())
            }

            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = readBoundedUtf8(stream, MAX_RESPONSE_BYTES)
            if (code !in 200..299) {
                return Result.failure(IllegalStateException("MCP HTTP $code: ${body.take(260)}"))
            }
            if (body.isBlank()) {
                return if (expectResponse) {
                    Result.failure(IllegalStateException("MCP server returned an empty response."))
                } else {
                    Result.success(JSONObject())
                }
            }

            val contentType = conn.contentType.orEmpty().lowercase()
            val json = if (contentType.contains("text/event-stream")) {
                parseSseJsonRpc(body, reqId)
            } else {
                JSONObject(body.trim())
            }
            Result.success(json)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun parseSseJsonRpc(body: String, expectedId: Int?): JSONObject {
        val dataLines = mutableListOf<String>()
        var lastJson: JSONObject? = null
        val lines = body.lineSequence() + sequenceOf("")

        for (rawLine in lines) {
            val line = rawLine.trimEnd('\r')
            when {
                line.startsWith("data:") -> {
                    dataLines.add(line.removePrefix("data:").trim())
                }
                line.isEmpty() && dataLines.isNotEmpty() -> {
                    val eventPayload = dataLines.joinToString("\n").trim()
                    dataLines.clear()
                    if (eventPayload.startsWith("{")) {
                        val obj = runCatching { JSONObject(eventPayload) }.getOrNull() ?: continue
                        lastJson = obj
                        if (expectedId != null && obj.optInt("id", -1) == expectedId) {
                            return obj
                        }
                    }
                }
            }
        }
        return lastJson ?: throw IllegalStateException("No JSON-RPC payload found in MCP SSE stream.")
    }

    private fun readBoundedUtf8(stream: java.io.InputStream?, maxBytes: Int): String {
        if (stream == null) return ""
        BufferedInputStream(stream).use { input ->
            val buf = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalStateException("MCP response exceeded maximum allowed size ($maxBytes bytes).")
                }
                out.write(buf, 0, read)
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }

    companion object {
        const val PROTOCOL_VERSION = "2025-03-26"
        private const val MAX_RESPONSE_BYTES = 1_048_576
        private const val MAX_TOOL_OUTPUT_CHARS = 4_000
    }
}
