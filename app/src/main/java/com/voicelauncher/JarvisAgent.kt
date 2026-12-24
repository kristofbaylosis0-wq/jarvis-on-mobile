package com.voicelauncher

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object JarvisAgent {

    private const val MAX_TOOL_STEPS = 50

    suspend fun handleUserRequest(context: Context, userText: String) = withContext(Dispatchers.IO) {
        ChatStore.add("user", userText)

        // Instant local fallback when no API key is configured
        val apiKey = Prefs.getApiKey(context).trim()
        if (apiKey.isBlank()) {
            val quick = tryLocalQuickCommand(context, userText)
            ChatStore.add("assistant", quick)
            JarvisSpeaker.speak(context, quick)
            return@withContext
        }

        val apiUrl = Prefs.getApiUrl(context).trim()
        val model = Prefs.getModel(context).trim()
        val wakeWord = Prefs.getWakeWord(context)
        val systemPrompt = RustBridge.nativeBuildSystemPrompt(wakeWord)
        val builtInTools = try {
            JSONArray(RustBridge.nativeGetToolsJson())
        } catch (_: Throwable) {
            JSONArray()
        }
        val toolsArray = try {
            McpManager.mergeWithBuiltInTools(context, builtInTools)
        } catch (_: Throwable) {
            builtInTools
        }

        val conversation = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", userText))

        for (step in 1..MAX_TOOL_STEPS) {
            val (responseJson, errText) = callOpenAICompatible(
                apiUrl = apiUrl,
                apiKey = apiKey,
                model = model,
                messages = conversation,
                tools = toolsArray
            )
            if (responseJson == null) {
                val msg = errText ?: "Couldn't reach the AI endpoint. Check URL / API key in Setup."
                ChatStore.add("assistant", msg)
                JarvisSpeaker.speak(context, msg.take(180))
                return@withContext
            }

            val choices = responseJson.optJSONArray("choices")
            val message = choices?.optJSONObject(0)?.optJSONObject("message") ?: run {
                val err = responseJson.optJSONObject("error")?.optString("message")
                    ?: responseJson.toString()
                val msg = "API error: ${err.take(260)}"
                ChatStore.add("assistant", msg)
                JarvisSpeaker.speak(context, "I hit an API error.")
                return@withContext
            }

            // Preserve full assistant message JSON (keeps Gemini thought_signature for tool loops)
            conversation.put(message)
            val toolCalls = message.optJSONArray("tool_calls")
            if (toolCalls == null || toolCalls.length() == 0) {
                val reply = message.optString("content", "Done.").trim().ifEmpty { "Done." }
                ChatStore.add("assistant", reply)
                JarvisSpeaker.speak(context, reply)
                return@withContext
            }

            for (i in 0 until toolCalls.length()) {
                val tc = toolCalls.getJSONObject(i)
                val callId = tc.optString("id", "call_$i")
                val fn = tc.getJSONObject("function")
                val name = fn.getString("name")
                val argsRaw = fn.optString("arguments", "{}")
                val args = try { JSONObject(argsRaw) } catch (_: Throwable) { JSONObject() }

                ChatStore.add("tool", "→ $name($argsRaw)")
                val result = executeTool(context, name, args)
                conversation.put(
                    JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", callId)
                        .put("content", result)
                )
                delay(350)
            }
        }

        val maxMsg = "Reached max tool steps for this request."
        ChatStore.add("assistant", maxMsg)
        JarvisSpeaker.speak(context, maxMsg)
    }

    private fun tryLocalQuickCommand(context: Context, text: String): String {
        val norm = RustBridge.nativeNormalize(text)
        val apps = AppMatcher.loadLaunchableApps(context)
        val closePrefixes = listOf("close ", "stop ", "kill ", "force stop ")
        val openPrefixes = listOf("open ", "launch ", "start ", "run ")

        closePrefixes.firstOrNull { norm.startsWith(it) }?.let { prefix ->
            val target = norm.removePrefix(prefix).trim()
            val match = AppMatcher.findBestMatch(target, apps)
                ?: return "No app matched \"$target\"."
            return if (ShizukuHelper.forceStop(match.packageName)) {
                "Closed ${match.label} (Shizuku)."
            } else {
                "Couldn't close ${match.label} — enable Shizuku in Setup."
            }
        }

        val query = openPrefixes.firstOrNull { norm.startsWith(it) }?.let {
            norm.removePrefix(it).trim()
        } ?: norm
        val match = AppMatcher.findBestMatch(query, apps)
            ?: return "No app matched \"$query\". Add an API key in Setup for full Jarvis AI tool calling."
        return if (ShizukuHelper.launch(context, match.packageName)) {
            "Opened ${match.label}."
        } else {
            "Failed to open ${match.label}."
        }
    }

    private suspend fun executeTool(context: Context, name: String, args: JSONObject): String {
        if (McpManager.isMcpTool(name)) {
            return McpManager.executeTool(context, name, args)
        }
        return when (name) {
            "open_app" -> {
                val appName = args.optString("app_name")
                val match = AppMatcher.findBestMatch(appName, AppMatcher.loadLaunchableApps(context))
                if (match == null) "{\"ok\":false,\"error\":\"App not found: $appName\"}"
                else {
                    val ok = ShizukuHelper.launch(context, match.packageName)
                    "{\"ok\":$ok,\"label\":\"${match.label}\",\"package\":\"${match.packageName}\"}"
                }
            }
            "play_music" -> {
                val query = args.optString("query").trim().take(200)
                if (query.isBlank()) return JSONObject().put("ok", false).put("error", "Empty search query").toString()
                val intent = Intent("android.media.action.MEDIA_PLAY_FROM_SEARCH").apply {
                    putExtra(SearchManager.QUERY, query)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val ok = runCatching { context.startActivity(intent); true }.getOrDefault(false)
                JSONObject().put("ok", ok).put("query", query).toString()
            }
            "close_app" -> {
                val appName = args.optString("app_name")
                val match = AppMatcher.findBestMatch(appName, AppMatcher.loadLaunchableApps(context))
                if (match == null) "{\"ok\":false,\"error\":\"App not found: $appName\"}"
                else {
                    val ok = ShizukuHelper.forceStop(match.packageName)
                    "{\"ok\":$ok,\"label\":\"${match.label}\"}"
                }
            }
            "read_screen" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}"
                svc.dumpScreenJson()
            }
            "click_element" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}"
                val ok = svc.clickNode(args.optInt("id", -1))
                "{\"ok\":$ok}"
            }
            "type_text" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}"
                val ok = svc.typeText(args.optInt("id", -1), args.optString("text"))
                "{\"ok\":$ok}"
            }
            "scroll_screen" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}"
                val ok = svc.scroll(args.optString("direction", "down"))
                "{\"ok\":$ok}"
            }
            "press_back" -> {
                val ok = JarvisAccessibilityService.instance?.pressBack() ?: false
                "{\"ok\":$ok}"
            }
            "go_home" -> {
                val ok = JarvisAccessibilityService.instance?.goHome() ?: false
                "{\"ok\":$ok}"
            }
            "shizuku_shell" -> JSONObject()
                .put("ok", false)
                .put("error", "Arbitrary shell execution is disabled for security.")
                .toString()
            else -> "{\"ok\":false,\"error\":\"Unknown tool: $name\"}"
        }
    }

    private fun callOpenAICompatible(
        apiUrl: String,
        apiKey: String,
        model: String,
        messages: JSONArray,
        tools: JSONArray
    ): Pair<JSONObject?, String?> {
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject()
                .put("model", model)
                .put("messages", messages)
            if (tools.length() > 0) {
                payload.put("tools", tools)
                payload.put("tool_choice", "auto")
            }

            val endpoint = URL(apiUrl)
            require(
                endpoint.protocol.equals("https", true) ||
                    (endpoint.protocol.equals("http", true) &&
                        (endpoint.host.equals("localhost", true) || endpoint.host == "127.0.0.1" || endpoint.host == "::1"))
            ) {
                "Remote AI endpoints must use HTTPS. HTTP is allowed only for localhost."
            }
            require(endpoint.userInfo == null) { "Endpoint URL must not contain embedded credentials." }

            conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "JarvisMobile/1.0")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload.toString())
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (body.isBlank()) {
                return null to "HTTP $code with empty response body."
            }

            val trimmed = body.trim()
            val parsed = when {
                trimmed.startsWith("{") -> JSONObject(trimmed)
                trimmed.startsWith("[") -> {
                    val arr = JSONArray(trimmed)
                    val first = arr.optJSONObject(0)
                    first ?: return null to "HTTP $code: ${trimmed.take(260)}"
                }
                else -> return null to "HTTP $code: ${trimmed.take(260)}"
            }

            if (code !in 200..299 && parsed.optJSONObject("error") == null) {
                return null to "HTTP $code: ${trimmed.take(260)}"
            }

            parsed to null
        } catch (t: Throwable) {
            null to "Endpoint error (${t.javaClass.simpleName}): ${t.message ?: "unknown"}"
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}
