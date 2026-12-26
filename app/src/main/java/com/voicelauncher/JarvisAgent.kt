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
import java.util.TreeMap

object JarvisAgent {

    private const val MAX_TOOL_STEPS = 50
    private const val SCREENSHOT_MARKER = "Current screen screenshot:"

    suspend fun handleUserRequest(
        context: Context,
        userText: String,
        prelaunchedAppLabel: String? = null,
        isTalkingMode: Boolean = false
    ) = withContext(Dispatchers.IO) {
        ChatStore.add("user", userText)

        // Gate local Piper / Android TTS automatically when Talking Mode uses a native live audio model
        val useLocalTts = VoiceModePolicy.shouldUseLocalTts(context, isTalkingMode)

        // Zero-LLM fast path for instant (~10-50 ms) navigation, intents, app launches, and "stop" barge-in
        if (prelaunchedAppLabel == null) {
            val fast = LocalFastPath.tryExecute(context, userText)
            if (fast.handled) {
                val reply = fast.reply.ifBlank { "Done." }
                ChatStore.add("assistant", reply)
                if (useLocalTts && reply != "Stopped.") {
                    JarvisSpeaker.speak(context, reply)
                }
                return@withContext
            }
        }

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
            if (useLocalTts) {
                JarvisSpeaker.speak(context, quick)
            }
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
            var streamGen: Int? = null
            var spokeCount = 0
            val sentenceBuf = StringBuilder()

            val onTextDelta: (String) -> Unit = { delta ->
                if (useLocalTts) {
                    sentenceBuf.append(delta)
                    val ready = drainCompletedSentences(sentenceBuf)
                    if (ready.isNotEmpty()) {
                        val gen = streamGen ?: JarvisSpeaker.beginStream(context).also { streamGen = it }
                        for (s in ready) {
                            JarvisSpeaker.enqueueSentence(context, s, gen, isFirst = (spokeCount == 0))
                            spokeCount++
                        }
                    }
                }
            }

            val (message, errText) = callOpenAICompatibleStreaming(
                apiUrl = apiUrl,
                apiKey = apiKey,
                model = model,
                messages = conversation,
                tools = toolsArray,
                onTextDelta = onTextDelta
            )
            if (message == null) {
                if (useLocalTts) {
                    streamGen?.let { JarvisSpeaker.finishStream(context, it, spokeCount > 0) }
                }
                val msg = errText ?: "Couldn't reach the AI endpoint. Check URL / API key in Setup."
                ChatStore.add("assistant", msg)
                if (useLocalTts && spokeCount == 0) {
                    JarvisSpeaker.speak(context, msg.take(180))
                }
                return@withContext
            }

            // Preserve full assistant message JSON (keeps Gemini thought_signature for tool loops)
            conversation.put(message)
            val toolCalls = message.optJSONArray("tool_calls")
            if (toolCalls == null || toolCalls.length() == 0) {
                val reply = message.optString("content", "Done.").trim().ifEmpty { "Done." }
                ChatStore.add("assistant", reply)
                if (useLocalTts) {
                    val trailing = sentenceBuf.toString().trim()
                    if (streamGen != null) {
                        if (trailing.isNotEmpty()) {
                            JarvisSpeaker.enqueueSentence(context, trailing, streamGen!!, isFirst = (spokeCount == 0))
                            spokeCount++
                        }
                        JarvisSpeaker.finishStream(context, streamGen!!, spokeCount > 0)
                    } else {
                        JarvisSpeaker.speak(context, reply)
                    }
                }
                return@withContext
            }

            // Flush any buffered speech state when moving into tool execution
            if (useLocalTts) {
                streamGen?.let { JarvisSpeaker.finishStream(context, it, spokeCount > 0) }
            }

            var pendingScreenshot: String? = null
            for (i in 0 until toolCalls.length()) {
                val tc = toolCalls.getJSONObject(i)
                val callId = tc.optString("id", "call_$i")
                val fn = tc.getJSONObject("function")
                val name = fn.getString("name")
                val argsRaw = fn.optString("arguments", "{}")
                val args = try { JSONObject(argsRaw) } catch (_: Throwable) { JSONObject() }

                ChatStore.add("tool", "→ $name($argsRaw)")
                val (result, screenshotBase64) = executeTool(context, name, args)
                conversation.put(
                    JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", callId)
                        .put("content", result)
                )
                if (screenshotBase64 != null) {
                    pendingScreenshot = screenshotBase64
                }
            }
            pendingScreenshot?.let { replaceScreenshotMessage(conversation, it) }
        }

        val maxMsg = "Reached max tool steps for this request."
        ChatStore.add("assistant", maxMsg)
        if (useLocalTts) {
            JarvisSpeaker.speak(context, maxMsg)
        }
    }

    /** Extracts finished sentences from [buf] so TTS can start speaking before generation completes. */
    private fun drainCompletedSentences(buf: StringBuilder): List<String> {
        val out = mutableListOf<String>()
        var cut = -1
        for (i in buf.indices) {
            val ch = buf[i]
            val isEnd = (ch == '.' || ch == '!' || ch == '?' || ch == '\n')
            val hasBoundaryAfter = (i == buf.length - 1 || buf[i + 1] == ' ' || buf[i + 1] == '\n')
            if (isEnd && hasBoundaryAfter) {
                val candidate = buf.substring(cut + 1, i + 1).trim()
                if (candidate.length >= 20 || ch == '\n') {
                    if (candidate.isNotEmpty()) out.add(candidate)
                    cut = i
                }
            }
        }
        if (cut >= 0) {
            buf.delete(0, cut + 1)
        }
        return out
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

    /** Keeps only the latest opt-in screenshot in context to stay fast and token-efficient. */
    private fun replaceScreenshotMessage(conversation: JSONArray, base64Jpeg: String) {
        val filtered = ArrayList<Any>(conversation.length())
        for (i in 0 until conversation.length()) {
            val item = conversation.optJSONObject(i)
            val content = item?.optJSONArray("content")
            val isOldScreenshot = item?.optString("role") == "user" &&
                content != null &&
                content.length() > 0 &&
                content.optJSONObject(0)?.optString("text") == SCREENSHOT_MARKER
            if (!isOldScreenshot) {
                filtered.add(conversation.get(i))
            }
        }
        while (conversation.length() > 0) {
            conversation.remove(conversation.length() - 1)
        }
        for (item in filtered) {
            conversation.put(item)
        }
        val contentArr = JSONArray()
            .put(JSONObject().put("type", "text").put("text", SCREENSHOT_MARKER))
            .put(
                JSONObject()
                    .put("type", "image_url")
                    .put(
                        "image_url",
                        JSONObject().put("url", "data:image/jpeg;base64,$base64Jpeg")
                    )
            )
        conversation.put(JSONObject().put("role", "user").put("content", contentArr))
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
                "Couldn't close ${match.label} — enable optional Shizuku in Setup for elevated force-stop."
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

    private suspend fun executeTool(
        context: Context,
        name: String,
        args: JSONObject
    ): Pair<String, String?> {
        if (McpManager.isMcpTool(name)) {
            return McpManager.executeTool(context, name, args) to null
        }
        return when (name) {
            "open_intent" -> {
                val res = launchIntent(context, args)
                attachScreenSnapshot(res, initialDelayMs = 450L) to null
            }
            "open_app" -> {
                val appName = args.optString("app_name")
                val match = AppMatcher.findBestMatch(appName, AppMatcher.loadLaunchableApps(context))
                val res = if (match == null) "{\"ok\":false,\"error\":\"App not found: $appName\"}"
                else {
                    val ok = ShizukuHelper.launch(context, match.packageName)
                    "{\"ok\":$ok,\"label\":\"${match.label}\",\"package\":\"${match.packageName}\"}"
                }
                attachScreenSnapshot(res, initialDelayMs = 450L) to null
            }
            "play_music" -> {
                val query = args.optString("query").trim().take(200)
                if (query.isBlank()) {
                    return JSONObject().put("ok", false).put("error", "Empty search query").toString() to null
                }
                val intent = Intent("android.media.action.MEDIA_PLAY_FROM_SEARCH").apply {
                    putExtra(SearchManager.QUERY, query)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val ok = runCatching { context.startActivity(intent); true }.getOrDefault(false)
                JSONObject().put("ok", ok).put("query", query).toString() to null
            }
            "close_app" -> {
                val appName = args.optString("app_name")
                if (!ShizukuHelper.hasPermission()) {
                    return JSONObject()
                        .put("ok", false)
                        .put("error", "close_app requires optional Shizuku elevated permission (enable it in Setup).")
                        .toString() to null
                }
                val match = AppMatcher.findBestMatch(appName, AppMatcher.loadLaunchableApps(context))
                val res = if (match == null) "{\"ok\":false,\"error\":\"App not found: $appName\"}"
                else {
                    val ok = ShizukuHelper.forceStop(match.packageName)
                    "{\"ok\":$ok,\"label\":\"${match.label}\"}"
                }
                res to null
            }
            "tap_xy" -> {
                if (!ShizukuHelper.hasPermission()) {
                    return JSONObject()
                        .put("ok", false)
                        .put("error", "tap_xy requires optional Shizuku elevated permission; use click_element via Accessibility instead.")
                        .toString() to null
                }
                val x = args.optInt("x", -1)
                val y = args.optInt("y", -1)
                val ok = ShizukuHelper.tapXY(x, y)
                attachScreenSnapshot("{\"ok\":$ok,\"x\":$x,\"y\":$y}") to null
            }
            "read_screen" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}" to null
                svc.dumpScreenJson() to null
            }
            "see_screen" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}" to null
                val shot = svc.takeScreenshotJpegBase64()
                shot.fold(
                    onSuccess = { b64 ->
                        "{\"ok\":true,\"note\":\"Screenshot attached in the next message.\"}" to b64
                    },
                    onFailure = { err ->
                        JSONObject()
                            .put("ok", false)
                            .put("error", err.message ?: "Screenshot failed")
                            .toString() to null
                    }
                )
            }
            "click_element" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}" to null
                val ok = svc.clickNode(args.optInt("id", -1))
                attachScreenSnapshot("{\"ok\":$ok}") to null
            }
            "type_text" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}" to null
                val ok = svc.typeText(args.optInt("id", -1), args.optString("text"))
                attachScreenSnapshot("{\"ok\":$ok}", initialDelayMs = 150L) to null
            }
            "submit" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}" to null
                val ok = svc.submit()
                attachScreenSnapshot("{\"ok\":$ok}", initialDelayMs = 300L) to null
            }
            "scroll_screen" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}" to null
                val ok = svc.scroll(args.optString("direction", "down"))
                attachScreenSnapshot("{\"ok\":$ok}", initialDelayMs = 250L) to null
            }
            "press_back" -> {
                val ok = JarvisAccessibilityService.instance?.pressBack() ?: false
                attachScreenSnapshot("{\"ok\":$ok}") to null
            }
            "go_home" -> {
                val ok = JarvisAccessibilityService.instance?.goHome() ?: false
                attachScreenSnapshot("{\"ok\":$ok}", initialDelayMs = 300L) to null
            }
            "shizuku_shell" -> JSONObject()
                .put("ok", false)
                .put("error", "Arbitrary shell execution is disabled for security.")
                .toString() to null
            else -> "{\"ok\":false,\"error\":\"Unknown tool: $name\"}" to null
        }
    }

    /**
     * Calls an OpenAI-compatible chat completions endpoint with SSE streaming enabled.
     * Falls back transparently to standard JSON parsing if the server returns a non-stream body.
     */
    private fun callOpenAICompatibleStreaming(
        apiUrl: String,
        apiKey: String,
        model: String,
        messages: JSONArray,
        tools: JSONArray,
        onTextDelta: (String) -> Unit
    ): Pair<JSONObject?, String?> {
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("stream", true)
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
                connectTimeout = 15_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "text/event-stream, application/json")
                setRequestProperty("Connection", "keep-alive")
                setRequestProperty("User-Agent", "JarvisMobile/1.0")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload.toString())
            }

            val code = conn.responseCode
            val contentType = conn.contentType.orEmpty().lowercase()
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream

            if (code !in 200..299) {
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                val trimmed = body.trim()
                val errMsg = runCatching {
                    val obj = if (trimmed.startsWith("[")) JSONArray(trimmed).optJSONObject(0)
                    else JSONObject(trimmed)
                    obj?.optJSONObject("error")?.optString("message")
                }.getOrNull()
                return null to (errMsg?.let { "API error: ${it.take(260)}" }
                    ?: "HTTP $code: ${trimmed.take(260)}")
            }

            if (contentType.contains("text/event-stream")) {
                val contentBuilder = StringBuilder()
                val toolCallsMap = TreeMap<Int, JSONObject>()
                val toolArgsMap = TreeMap<Int, StringBuilder>()
                var extraContent: Any? = null

                stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data.isEmpty() || data == "[DONE]") break
                        val chunk = runCatching { JSONObject(data) }.getOrNull() ?: continue
                        val choices = chunk.optJSONArray("choices") ?: continue
                        if (choices.length() == 0) continue
                        val delta = choices.optJSONObject(0)?.optJSONObject("delta") ?: continue

                        if (delta.has("extra_content")) {
                            extraContent = delta.opt("extra_content")
                        }
                        if (delta.has("content") && !delta.isNull("content")) {
                            val text = delta.optString("content", "")
                            if (text.isNotEmpty()) {
                                contentBuilder.append(text)
                                if (toolCallsMap.isEmpty()) {
                                    onTextDelta(text)
                                }
                            }
                        }

                        val tcArr = delta.optJSONArray("tool_calls") ?: continue
                        for (i in 0 until tcArr.length()) {
                            val part = tcArr.optJSONObject(i) ?: continue
                            val idx = part.optInt("index", i)
                            val acc = toolCallsMap.getOrPut(idx) {
                                JSONObject()
                                    .put("type", "function")
                                    .put("function", JSONObject().put("name", "").put("arguments", ""))
                            }
                            if (part.has("id") && !part.isNull("id")) {
                                acc.put("id", part.optString("id"))
                            }
                            if (part.has("extra_content")) {
                                acc.put("extra_content", part.opt("extra_content"))
                            }
                            val fnPart = part.optJSONObject("function")
                            if (fnPart != null) {
                                val fnAcc = acc.getJSONObject("function")
                                if (fnPart.has("name") && !fnPart.isNull("name")) {
                                    val prev = fnAcc.optString("name", "")
                                    fnAcc.put("name", prev + fnPart.optString("name", ""))
                                }
                                if (fnPart.has("arguments") && !fnPart.isNull("arguments")) {
                                    val sb = toolArgsMap.getOrPut(idx) { StringBuilder() }
                                    sb.append(fnPart.optString("arguments", ""))
                                }
                            }
                        }
                    }
                }

                val assembled = JSONObject().put("role", "assistant")
                if (contentBuilder.isNotEmpty()) {
                    assembled.put("content", contentBuilder.toString())
                }
                if (extraContent != null) {
                    assembled.put("extra_content", extraContent)
                }
                if (toolCallsMap.isNotEmpty()) {
                    val outArr = JSONArray()
                    for ((idx, tc) in toolCallsMap) {
                        val argsStr = toolArgsMap[idx]?.toString().orEmpty()
                        tc.getJSONObject("function").put("arguments", argsStr.ifEmpty { "{}" })
                        outArr.put(tc)
                    }
                    assembled.put("tool_calls", outArr)
                }
                return assembled to null
            }

            // Fallback: non-streaming JSON body
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (body.isBlank()) return null to "HTTP $code with empty response body."
            val trimmed = body.trim()
            val parsed = when {
                trimmed.startsWith("{") -> JSONObject(trimmed)
                trimmed.startsWith("[") -> JSONArray(trimmed).optJSONObject(0)
                    ?: return null to "HTTP $code: ${trimmed.take(260)}"
                else -> return null to "HTTP $code: ${trimmed.take(260)}"
            }
            val message = parsed.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                ?: return null to "API error: ${(parsed.optJSONObject("error")?.optString("message") ?: parsed.toString()).take(260)}"
            return message to null
        } catch (t: Throwable) {
            null to "Endpoint error (${t.javaClass.simpleName}): ${t.message ?: "unknown"}"
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}
