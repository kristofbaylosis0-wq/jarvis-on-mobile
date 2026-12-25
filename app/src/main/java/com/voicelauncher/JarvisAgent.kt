package com.voicelauncher

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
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

    suspend fun handleUserRequest(
        context: Context,
        userText: String,
        prelaunchedAppLabel: String? = null
    ) = withContext(Dispatchers.IO) {
        ChatStore.add("user", userText)

        // Instant local fallback when no API key is configured
        val apiKey = Prefs.getApiKey(context).trim()
        if (apiKey.isBlank()) {
            val quick = if (prelaunchedAppLabel != null &&
                RustBridge.nativeNormalize(userText).let {
                    it.startsWith("open ") || it.startsWith("launch ") || it.startsWith("start ")
                }
            ) {
                "Opened $prelaunchedAppLabel."
            } else {
                tryLocalQuickCommand(context, userText)
            }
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

        val userContent = if (prelaunchedAppLabel != null) {
            waitForScreenToLoad(initialDelayMs = 200L, settleQuietMs = 280L, maxWaitMs = 1_500L)
            val screenDump = JarvisAccessibilityService.instance?.dumpScreenJson()
            val note = buildString {
                append(userText)
                append("\n\n[Fast-path: ")
                append(prelaunchedAppLabel)
                append(" was already launched while the user was speaking.")
                if (screenDump != null) {
                    append(" Current screen: ")
                    append(screenDump)
                }
                append("]")
            }
            note
        } else {
            userText
        }

        val conversation = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", userContent))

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
            }
        }

        val maxMsg = "Reached max tool steps for this request."
        ChatStore.add("assistant", maxMsg)
        JarvisSpeaker.speak(context, maxMsg)
    }

    private suspend fun waitForScreenToLoad(
        initialDelayMs: Long = 220L,
        settleQuietMs: Long = 300L,
        maxWaitMs: Long = 1_800L
    ) {
        val svc = JarvisAccessibilityService.instance
        if (svc == null) {
            delay(initialDelayMs)
            return
        }
        val start = System.currentTimeMillis()
        delay(initialDelayMs)
        while (System.currentTimeMillis() - start < maxWaitMs) {
            val quietFor = System.currentTimeMillis() - svc.lastEventTimeMs
            if (quietFor >= settleQuietMs) return
            delay(100L)
        }
    }

    /** Appends a fresh Accessibility screen dump to action tool results to halve LLM round-trips. */
    private suspend fun attachScreenSnapshot(baseJson: String, initialDelayMs: Long = 220L): String {
        val svc = JarvisAccessibilityService.instance ?: return baseJson
        waitForScreenToLoad(initialDelayMs = initialDelayMs)
        return try {
            val obj = JSONObject(baseJson)
            if (obj.optBoolean("ok", true)) {
                obj.put("screen", JSONObject(svc.dumpScreenJson()))
            }
            obj.toString()
        } catch (_: Throwable) {
            baseJson
        }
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

    private fun launchIntent(context: Context, args: JSONObject): String {
        val kind = args.optString("kind").trim().lowercase()
        val query = args.optString("query").trim().take(400)
        val intent: Intent = when (kind) {
            "google_search" -> {
                if (query.isBlank()) {
                    return JSONObject().put("ok", false).put("error", "Empty search query").toString()
                }
                val url = "https://www.google.com/search?q=${Uri.encode(query)}"
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
            }
            "youtube_search" -> {
                if (query.isBlank()) {
                    return JSONObject().put("ok", false).put("error", "Empty search query").toString()
                }
                val url = "https://www.youtube.com/results?search_query=${Uri.encode(query)}"
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
            }
            "maps_search" -> {
                if (query.isBlank()) {
                    return JSONObject().put("ok", false).put("error", "Empty maps query").toString()
                }
                Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(query)}"))
            }
            "maps_navigate" -> {
                if (query.isBlank()) {
                    return JSONObject().put("ok", false).put("error", "Empty destination").toString()
                }
                Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${Uri.encode(query)}"))
            }
            "open_url" -> {
                val uri = runCatching { Uri.parse(query) }.getOrNull()
                if (uri == null || !uri.scheme.equals("https", true) || uri.host.isNullOrBlank()) {
                    return JSONObject()
                        .put("ok", false)
                        .put("error", "Only valid https:// URLs are allowed")
                        .toString()
                }
                Intent(Intent.ACTION_VIEW, uri)
            }
            "settings" -> {
                val action = when (query.lowercase()) {
                    "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
                    "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                    "display", "brightness", "screen" -> Settings.ACTION_DISPLAY_SETTINGS
                    "sound", "volume", "audio" -> Settings.ACTION_SOUND_SETTINGS
                    "battery", "power" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
                    "apps", "applications" -> Settings.ACTION_APPLICATION_SETTINGS
                    "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                    else -> Settings.ACTION_SETTINGS
                }
                Intent(action)
            }
            "set_timer" -> {
                val seconds = args.optInt("duration_seconds", 0)
                if (seconds <= 0) {
                    return JSONObject()
                        .put("ok", false)
                        .put("error", "duration_seconds must be positive")
                        .toString()
                }
                Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    if (query.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, query)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }
            }
            "set_alarm" -> {
                val hour = args.optInt("hour", -1)
                val minutes = args.optInt("minutes", -1)
                if (hour !in 0..23 || minutes !in 0..59) {
                    return JSONObject()
                        .put("ok", false)
                        .put("error", "hour (0-23) and minutes (0-59) required")
                        .toString()
                }
                Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hour)
                    putExtra(AlarmClock.EXTRA_MINUTES, minutes)
                    if (query.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, query)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }
            }
            else -> {
                return JSONObject()
                    .put("ok", false)
                    .put("error", "Unknown intent kind: $kind")
                    .toString()
            }
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            JSONObject()
                .put("ok", true)
                .put("kind", kind)
                .put("query", query)
                .toString()
        } catch (t: Throwable) {
            JSONObject()
                .put("ok", false)
                .put("kind", kind)
                .put("error", t.message ?: "No app could handle this intent")
                .toString()
        }
    }

    private suspend fun executeTool(context: Context, name: String, args: JSONObject): String {
        if (McpManager.isMcpTool(name)) {
            return McpManager.executeTool(context, name, args)
        }
        return when (name) {
            "open_intent" -> {
                val res = launchIntent(context, args)
                attachScreenSnapshot(res, initialDelayMs = 450L)
            }
            "open_app" -> {
                val appName = args.optString("app_name")
                val match = AppMatcher.findBestMatch(appName, AppMatcher.loadLaunchableApps(context))
                val res = if (match == null) "{\"ok\":false,\"error\":\"App not found: $appName\"}"
                else {
                    val ok = ShizukuHelper.launch(context, match.packageName)
                    "{\"ok\":$ok,\"label\":\"${match.label}\",\"package\":\"${match.packageName}\"}"
                }
                attachScreenSnapshot(res, initialDelayMs = 450L)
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
                attachScreenSnapshot("{\"ok\":$ok}")
            }
            "type_text" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}"
                val ok = svc.typeText(args.optInt("id", -1), args.optString("text"))
                attachScreenSnapshot("{\"ok\":$ok}", initialDelayMs = 150L)
            }
            "submit" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}"
                val ok = svc.submit()
                attachScreenSnapshot("{\"ok\":$ok}", initialDelayMs = 300L)
            }
            "scroll_screen" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}"
                val ok = svc.scroll(args.optString("direction", "down"))
                attachScreenSnapshot("{\"ok\":$ok}", initialDelayMs = 250L)
            }
            "press_back" -> {
                val ok = JarvisAccessibilityService.instance?.pressBack() ?: false
                attachScreenSnapshot("{\"ok\":$ok}")
            }
            "go_home" -> {
                val ok = JarvisAccessibilityService.instance?.goHome() ?: false
                attachScreenSnapshot("{\"ok\":$ok}", initialDelayMs = 300L)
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
