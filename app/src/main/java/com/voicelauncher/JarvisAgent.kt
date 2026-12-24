package com.voicelauncher

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object JarvisAgent {

    private const val MAX_TOOL_STEPS = 20
    private const val SCREENSHOT_MARKER = "Current screen screenshot:"

    @Volatile
    private var pendingShellCommand: String? = null

    suspend fun handleUserRequest(context: Context, userText: String) = withContext(Dispatchers.IO) {
        ChatStore.add("user", userText)
        ChatStore.setOrbState("thinking")
        ChatStore.setOverlayCaption("\"$userText\"")

        val normReply = RustBridge.nativeNormalize(userText)
        val pendingCmd = pendingShellCommand
        if (pendingCmd != null) {
            val approved = normReply in setOf(
                "yes", "yeah", "yep", "sure", "ok", "okay", "confirm", "confirmed",
                "go ahead", "do it", "proceed", "run it"
            )
            val cancelled = normReply in setOf(
                "no", "nope", "cancel", "stop", "never mind", "nevermind", "abort", "dont", "don t"
            )
            if (approved) {
                pendingShellCommand = null
                val (code, out) = ShizukuHelper.runShell(pendingCmd)
                val msg = if (code == 0) {
                    val trimmed = out.trim().take(200)
                    if (trimmed.isNotEmpty()) "Done. $trimmed" else "Done."
                } else {
                    "Command exited with code $code: ${out.trim().take(160)}"
                }
                finishReply(context, msg)
                return@withContext
            } else if (cancelled) {
                pendingShellCommand = null
                finishReply(context, "Cancelled.")
                return@withContext
            }
        }

        val apiKey = Prefs.getApiKey(context)
        if (apiKey.isBlank()) {
            val quick = tryLocalQuickCommand(context, userText)
            finishReply(context, quick)
            return@withContext
        }

        val wakeWord = Prefs.getWakeWord(context)
        val systemPrompt = RustBridge.nativeBuildSystemPrompt(wakeWord)
        val toolsArray = JSONArray(RustBridge.nativeGetToolsJson())

        val conversation = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", userText))

        for (step in 1..MAX_TOOL_STEPS) {
            val responseJson = callOpenAICompatible(
                apiUrl = Prefs.getApiUrl(context),
                apiKey = apiKey,
                model = Prefs.getModel(context),
                messages = conversation,
                tools = toolsArray
            ) ?: run {
                finishReply(context, "Couldn't reach the AI endpoint. Check URL and API key in Setup.")
                return@withContext
            }

            val choices = responseJson.optJSONArray("choices")
            val message = choices?.optJSONObject(0)?.optJSONObject("message") ?: run {
                val err = responseJson.optJSONObject("error")?.optString("message") ?: responseJson.toString()
                finishReply(context, "API error: ${err.take(160)}")
                return@withContext
            }

            conversation.put(message)
            val toolCalls = message.optJSONArray("tool_calls")
            if (toolCalls == null || toolCalls.length() == 0) {
                val reply = message.optString("content", "Done.").trim().ifEmpty { "Done." }
                finishReply(context, reply)
                return@withContext
            }

            var pendingScreenshot: String? = null
            for (i in 0 until toolCalls.length()) {
                val tc = toolCalls.getJSONObject(i)
                val callId = tc.getString("id")
                val fn = tc.getJSONObject("function")
                val name = fn.getString("name")
                val argsRaw = fn.optString("arguments", "{}")
                val args = try { JSONObject(argsRaw) } catch (_: Throwable) { JSONObject() }

                ChatStore.add("tool", "→ $name($argsRaw)")
                ChatStore.setOverlayCaption("Running $name…")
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
                if (name == "click_element" || name == "submit") {
                    waitForScreenToLoad()
                } else {
                    delay(350)
                }
            }
            pendingScreenshot?.let { replaceScreenshotMessage(conversation, it) }
        }

        finishReply(context, "Reached max tool steps for this request.")
    }

    private fun finishReply(context: Context, text: String) {
        ChatStore.add("assistant", text)
        ChatStore.setOverlayCaption(text)
        JarvisSpeaker.speak(context, text)
    }

    private fun tryLocalQuickCommand(context: Context, text: String): String {
        val norm = RustBridge.nativeNormalize(text)
        val apps = AppMatcher.loadLaunchableApps(context)

        // Quick music command offline
        val playPrefixes = listOf("play ", "put on ", "put up ", "music ")
        playPrefixes.firstOrNull { norm.startsWith(it) }?.let { prefix ->
            val q = norm.removePrefix(prefix).trim()
            if (q.isNotEmpty()) {
                return if (startMusicSearch(context, q)) {
                    "Playing $q."
                } else {
                    "Couldn't launch a music player for $q."
                }
            }
        }

        val closePrefixes = listOf("close ", "stop ", "kill ", "force stop ")
        val openPrefixes = listOf("open ", "launch ", "start ", "run ")

        closePrefixes.firstOrNull { norm.startsWith(it) }?.let { prefix ->
            val target = norm.removePrefix(prefix).trim()
            val match = AppMatcher.findBestMatch(target, apps)
                ?: return "No app matched \"$target\"."
            return if (ShizukuHelper.forceStop(match.packageName)) {
                "Closed ${match.label}."
            } else {
                "Couldn't close ${match.label}. Enable Shizuku in Setup."
            }
        }

        val query = openPrefixes.firstOrNull { norm.startsWith(it) }?.let {
            norm.removePrefix(it).trim()
        } ?: norm
        val match = AppMatcher.findBestMatch(query, apps)
            ?: return "No app matched \"$query\". Add an API key in Setup for full Jarvis AI."
        return if (ShizukuHelper.launch(context, match.packageName)) {
            "Opening ${match.label}."
        } else {
            "Failed to open ${match.label}."
        }
    }

    private fun startMusicSearch(context: Context, query: String): Boolean {
        return try {
            val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                putExtra(SearchManager.QUERY, query)
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun waitForScreenToLoad(
        initialDelayMs: Long = 400L,
        settleQuietMs: Long = 450L,
        maxWaitMs: Long = 3_000L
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
            delay(150L)
        }
    }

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

    private suspend fun executeTool(
        context: Context,
        name: String,
        args: JSONObject
    ): Pair<String, String?> {
        return when (name) {
            "open_app" -> {
                val appName = args.optString("app_name")
                val match = AppMatcher.findBestMatch(appName, AppMatcher.loadLaunchableApps(context))
                val res = if (match == null) "{\"ok\":false,\"error\":\"App not found: $appName\"}"
                else {
                    val ok = ShizukuHelper.launch(context, match.packageName)
                    "{\"ok\":$ok,\"label\":\"${match.label}\",\"package\":\"${match.packageName}\"}"
                }
                res to null
            }
            "play_music" -> {
                val q = args.optString("query")
                val ok = startMusicSearch(context, q)
                "{\"ok\":$ok,\"query\":\"$q\"}" to null
            }
            "close_app" -> {
                val appName = args.optString("app_name")
                val match = AppMatcher.findBestMatch(appName, AppMatcher.loadLaunchableApps(context))
                val res = if (match == null) "{\"ok\":false,\"error\":\"App not found: $appName\"}"
                else {
                    val ok = ShizukuHelper.forceStop(match.packageName)
                    "{\"ok\":$ok,\"label\":\"${match.label}\"}"
                }
                res to null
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
                "{\"ok\":$ok}" to null
            }
            "type_text" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}" to null
                val ok = svc.typeText(args.optInt("id", -1), args.optString("text"))
                "{\"ok\":$ok}" to null
            }
            "submit" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}" to null
                val ok = svc.submit()
                "{\"ok\":$ok}" to null
            }
            "scroll_screen" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return "{\"ok\":false,\"error\":\"Accessibility Service not enabled\"}" to null
                val ok = svc.scroll(args.optString("direction", "down"))
                "{\"ok\":$ok}" to null
            }
            "press_back" -> {
                val ok = JarvisAccessibilityService.instance?.pressBack() ?: false
                "{\"ok\":$ok}" to null
            }
            "go_home" -> {
                val ok = JarvisAccessibilityService.instance?.goHome() ?: false
                "{\"ok\":$ok}" to null
            }
            "shizuku_shell" -> {
                val cmd = args.optString("command")
                pendingShellCommand = cmd
                JSONObject()
                    .put("ok", false)
                    .put("needs_confirmation", true)
                    .put("command", cmd)
                    .put("message", "Ask the user to confirm before running this shell command: $cmd")
                    .toString() to null
            }
            else -> "{\"ok\":false,\"error\":\"Unknown tool: $name\"}" to null
        }
    }

    private fun callOpenAICompatible(
        apiUrl: String,
        apiKey: String,
        model: String,
        messages: JSONArray,
        tools: JSONArray
    ): JSONObject? {
        return try {
            val payload = JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("tools", tools)
                .put("tool_choice", "auto")

            val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }

            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }

            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val body = stream.bufferedReader().use { it.readText() }
            conn.disconnect()
            JSONObject(body)
        } catch (_: Throwable) {
            null
        }
    }
}
