package com.voicelauncher

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock

/**
 * Zero-LLM fast path for instant (~10-50 ms) execution of common Android commands.
 * Inspired by fast Skydive alternatives (Freefall, Airglide, Versailles) that bypass
 * the model round-trip for simple navigation, intents, and barge-in stops.
 */
object LocalFastPath {

    data class FastResult(
        val handled: Boolean,
        val reply: String = ""
    )

    /**
     * Attempts to execute [rawText] locally without calling an AI model.
     * Returns [FastResult.handled] = false when the request needs full LLM reasoning.
     */
    fun tryExecute(context: Context, rawText: String): FastResult {
        val norm = RustBridge.nativeNormalize(rawText).trim()
        if (norm.isBlank()) return FastResult(false)

        // Bail out to the LLM if the user gives a compound/multi-step instruction
        if (norm.contains(" and ") || norm.contains(" then ")) {
            return FastResult(false)
        }

        // Instant barge-in / stop
        if (norm in setOf("stop", "quiet", "shut up", "be quiet", "stop talking", "cancel")) {
            JarvisSpeaker.stop()
            return FastResult(true, "Stopped.")
        }

        // Direct navigation commands
        when (norm) {
            "go home", "home", "home screen" -> {
                val ok = JarvisAccessibilityService.instance?.goHome() ?: false
                return if (ok) FastResult(true, "Home.") else FastResult(false)
            }
            "go back", "back" -> {
                val ok = JarvisAccessibilityService.instance?.pressBack() ?: false
                return if (ok) FastResult(true, "Back.") else FastResult(false)
            }
            "scroll down", "page down" -> {
                val ok = JarvisAccessibilityService.instance?.scroll("down") ?: false
                return if (ok) FastResult(true, "Scrolling down.") else FastResult(false)
            }
            "scroll up", "page up" -> {
                val ok = JarvisAccessibilityService.instance?.scroll("up") ?: false
                return if (ok) FastResult(true, "Scrolling up.") else FastResult(false)
            }
        }

        // One-jump Google Search
        Regex("""^(?:search(?: google)? for|google)\s+(.+)$""").find(norm)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotBlank()) {
                val ok = startIntentSafe(
                    context,
                    Intent(Intent.ACTION_WEB_SEARCH).apply {
                        putExtra(SearchManager.QUERY, q)
                    }
                )
                if (ok) return FastResult(true, "Searching Google for $q.")
            }
        }

        // One-jump YouTube Search
        Regex("""^(?:search youtube for|youtube search)\s+(.+)$""").find(norm)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotBlank()) {
                val uri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))
                val ok = startIntentSafe(context, Intent(Intent.ACTION_VIEW, uri))
                if (ok) return FastResult(true, "Searching YouTube for $q.")
            }
        }

        // One-jump Maps Navigation
        Regex("""^(?:navigate to|directions to)\s+(.+)$""").find(norm)?.let { m ->
            val dest = m.groupValues[1].trim()
            if (dest.isNotBlank()) {
                val uri = Uri.parse("google.navigation:q=" + Uri.encode(dest))
                val ok = startIntentSafe(context, Intent(Intent.ACTION_VIEW, uri))
                if (ok) return FastResult(true, "Navigating to $dest.")
            }
        }

        // One-jump Timer
        Regex("""^(?:set a? ?timer for|timer for)\s+(\d+)\s*(second|seconds|sec|secs|minute|minutes|min|mins|hour|hours|hr|hrs)$""")
            .find(norm)?.let { m ->
                val amount = m.groupValues[1].toIntOrNull() ?: return@let
                val unit = m.groupValues[2]
                val seconds = when {
                    unit.startsWith("h") -> amount * 3600
                    unit.startsWith("m") -> amount * 60
                    else -> amount
                }
                val ok = startIntentSafe(
                    context,
                    Intent(AlarmClock.ACTION_SET_TIMER).apply {
                        putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                        putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    }
                )
                if (ok) return FastResult(true, "Timer set for $amount $unit.")
            }

        // Direct app launch ("open X", "launch X", "start X")
        Regex("""^(?:open|launch|start)\s+(?:the\s+)?(.+)$""").find(norm)?.let { m ->
            val appQuery = m.groupValues[1].trim()
            if (appQuery.isNotBlank()) {
                val apps = AppMatcher.loadLaunchableApps(context)
                val match = AppMatcher.findBestMatch(appQuery, apps)
                if (match != null && ShizukuHelper.launch(context, match.packageName)) {
                    return FastResult(true, "Opened ${match.label}.")
                }
            }
        }

        return FastResult(false)
    }

    private fun startIntentSafe(context: Context, intent: Intent): Boolean = try {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (_: Throwable) {
        false
    }
}
