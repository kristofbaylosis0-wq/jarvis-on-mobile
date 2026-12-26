package com.voicelauncher

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bridges Gemini Live (`BidiGenerateContent`) function calling with Jarvis's built-in
 * Android tools, Accessibility actions, optional Shizuku elevated actions, and Remote MCP tools.
 *
 * Kept separate from [JarvisAgent] so live bidirectional audio sessions can invoke tools
 * mid-turn without blocking the WebSocket reader thread or duplicating `JarvisAgent` loops.
 */
object LiveToolBridge {
    private val SKIPPED_LIVE_TOOLS = setOf("shizuku_shell", "see_screen")

    /**
     * Converts the OpenAI-format tool definitions from [RustBridge] + [McpManager] into
     * the Gemini `BidiGenerateContent` `tools` array (`[{ "functionDeclarations": [...] }]`).
     */
    fun buildGeminiToolsArray(context: Context): JSONArray? {
        val builtInRaw = runCatching { RustBridge.nativeGetToolsJson() }.getOrDefault("[]")
        val builtInArr = runCatching { JSONArray(builtInRaw) }.getOrDefault(JSONArray())
        val openAiTools = runCatching {
            runBlocking {
                withTimeoutOrNull(4_000L) {
                    McpManager.mergeWithBuiltInTools(context, builtInArr)
                }
            }
        }.getOrNull() ?: builtInArr

        val declarations = JSONArray()

        for (i in 0 until openAiTools.length()) {
            val item = openAiTools.optJSONObject(i) ?: continue
            val fn = item.optJSONObject("function") ?: item
            val name = fn.optString("name").trim()
            if (name.isEmpty() || name in SKIPPED_LIVE_TOOLS) continue

            val decl = JSONObject()
                .put("name", name)
                .put("description", fn.optString("description", ""))

            val params = fn.optJSONObject("parameters")
            if (params != null && params.length() > 0) {
                decl.put("parameters", sanitizeSchema(params))
            }
            declarations.put(decl)
        }

        if (declarations.length() == 0) return null
        return JSONArray().put(JSONObject().put("functionDeclarations", declarations))
    }

    /** Executes a live tool call and returns a JSON string suitable for Gemini `functionResponse`. */
    suspend fun executeTool(context: Context, name: String, args: JSONObject): String {
        if (runCatching { McpManager.isMcpTool(name) }.getOrDefault(false)) {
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
                val res = if (match == null) {
                    JSONObject().put("ok", false).put("error", "App not found: $appName").toString()
                } else {
                    val ok = ShizukuHelper.launch(context, match.packageName)
                    JSONObject()
                        .put("ok", ok)
                        .put("app", match.label)
                        .put("package", match.packageName)
                        .toString()
                }
                attachScreenSnapshot(res, initialDelayMs = 450L)
            }
            "play_music" -> {
                val query = args.optString("query").trim()
                val intent = Intent("android.media.action.MEDIA_PLAY_FROM_SEARCH").apply {
                    putExtra(SearchManager.QUERY, query)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val ok = runCatching { context.startActivity(intent) }.isSuccess
                JSONObject().put("ok", ok).put("query", query).toString()
            }
            "close_app" -> {
                if (!ShizukuHelper.hasPermission()) {
                    JSONObject()
                        .put("ok", false)
                        .put("error", "close_app requires optional Shizuku elevated permission (enable it in Setup).")
                        .toString()
                } else {
                    val appName = args.optString("app_name")
                    val match = AppMatcher.findBestMatch(appName, AppMatcher.loadLaunchableApps(context))
                    if (match == null) {
                        JSONObject().put("ok", false).put("error", "App not found: $appName").toString()
                    } else {
                        val ok = ShizukuHelper.forceStop(match.packageName)
                        JSONObject().put("ok", ok).put("app", match.label).toString()
                    }
                }
            }
            "tap_xy" -> {
                if (!ShizukuHelper.hasPermission()) {
                    JSONObject()
                        .put("ok", false)
                        .put("error", "tap_xy requires optional Shizuku elevated permission; use click_element via Accessibility instead.")
                        .toString()
                } else {
                    val x = args.optInt("x", -1)
                    val y = args.optInt("y", -1)
                    val ok = ShizukuHelper.tapXY(x, y)
                    attachScreenSnapshot(
                        JSONObject().put("ok", ok).put("x", x).put("y", y).toString()
                    )
                }
            }
            "read_screen" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled").toString()
                svc.dumpScreenJson()
            }
            "click_element" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled").toString()
                val id = args.optInt("id", -1)
                val ok = svc.clickNode(id)
                attachScreenSnapshot(JSONObject().put("ok", ok).put("id", id).toString())
            }
            "type_text" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled").toString()
                val id = args.optInt("id", -1)
                val text = args.optString("text")
                val ok = svc.typeText(id, text)
                attachScreenSnapshot(JSONObject().put("ok", ok).put("id", id).toString())
            }
            "submit" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled").toString()
                val ok = svc.submit()
                attachScreenSnapshot(JSONObject().put("ok", ok).toString(), initialDelayMs = 450L)
            }
            "scroll_screen" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled").toString()
                val direction = args.optString("direction", "down")
                val ok = svc.scroll(direction)
                attachScreenSnapshot(JSONObject().put("ok", ok).put("direction", direction).toString())
            }
            "press_back" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled").toString()
                val ok = svc.pressBack()
                attachScreenSnapshot(JSONObject().put("ok", ok).toString())
            }
            "go_home" -> {
                val svc = JarvisAccessibilityService.instance
                    ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled").toString()
                val ok = svc.goHome()
                attachScreenSnapshot(JSONObject().put("ok", ok).toString())
            }
            "shizuku_shell" -> JSONObject()
                .put("ok", false)
                .put("error", "shizuku_shell is disabled for safety.")
                .toString()
            else -> JSONObject()
                .put("ok", false)
                .put("error", "Unknown tool: $name")
                .toString()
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
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=${Uri.encode(query)}"))
            }
            "youtube_search" -> {
                if (query.isBlank()) {
                    return JSONObject().put("ok", false).put("error", "Empty search query").toString()
                }
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(query)}"))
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
            else -> return JSONObject()
                .put("ok", false)
                .put("error", "Unknown intent kind: $kind")
                .toString()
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

    private suspend fun attachScreenSnapshot(rawJson: String, initialDelayMs: Long = 350L): String {
        val svc = JarvisAccessibilityService.instance ?: return rawJson
        delay(initialDelayMs)
        val screenRaw = runCatching { svc.dumpScreenJson() }.getOrNull() ?: return rawJson
        return runCatching {
            val obj = JSONObject(rawJson)
            val parsedScreen = runCatching { JSONObject(screenRaw) }.getOrNull()
            obj.put("screen", parsedScreen ?: screenRaw)
            obj.toString()
        }.getOrDefault(rawJson)
    }

    private fun sanitizeSchema(src: JSONObject): JSONObject {
        val out = JSONObject()
        val keys = src.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "additionalProperties" || k == "\$schema" || k == "default") continue
            when (val v = src.opt(k)) {
                is JSONObject -> out.put(k, sanitizeSchema(v))
                is JSONArray -> {
                    val arr = JSONArray()
                    for (i in 0 until v.length()) {
                        val el = v.opt(i)
                        if (el is JSONObject) arr.put(sanitizeSchema(el)) else arr.put(el)
                    }
                    out.put(k, arr)
                }
                else -> out.put(k, v)
            }
        }
        return out
    }
}
