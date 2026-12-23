package com.voicelauncher

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object JarvisAgent {

    private const val MAX_TOOL_STEPS = 8

    suspend fun handleUserRequest(context: Context, userText: String) = withContext(Dispatchers.IO) {
        ChatStore.add("user", userText)

        val apiKey = Prefs.getApiKey(context)
        if (apiKey.isBlank()) {
            val quick = tryLocalQuickCommand(context, userText)
            ChatStore.add("assistant", quick)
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
                ChatStore.add("assistant", "Couldn't reach the AI endpoint. Check URL / API key in Setup.")
                return@withContext
            }

            val choices = responseJson.optJSONArray("choices")
            val message = choices?.optJSONObject(0)?.optJSONObject("message") ?: run {
                val err = responseJson.optJSONObject("error")?.optString("message") ?: responseJson.toString()
                ChatStore.add("assistant", "API error: ${err.take(200)}")
                return@withContext
            }

            conversation.put(message)
            val toolCalls = message.optJSONArray("tool_calls")
            if (toolCalls == null || toolCalls.length() == 0) {
                val reply = message.optString("content", "Done.").trim()
                ChatStore.add("assistant", reply.ifEmpty { "Done." })
                return@withContext
            }

            for (i in 0 until toolCalls.length()) {
                val tc = toolCalls.getJSONObject(i)
                val callId = tc.getString("id")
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

        ChatStore.add("assistant", "Reached max tool steps for this request.")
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

    private fun executeTool(context: Context, name: String, args: JSONObject): String {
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
            "shizuku_shell" -> {
                val cmd = args.optString("command")
                val (code, out) = ShizukuHelper.runShell(cmd)
                JSONObject().put("exit_code", code).put("output", out.take(1000)).toString()
            }
            else -> "{\"ok\":false,\"error\":\"Unknown tool: $name\"}"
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
