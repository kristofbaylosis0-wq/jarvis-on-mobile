package com.voicelauncher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Optional Shizuku bridge for elevated Android permissions:
 * force-stopping apps, raw coordinate taps/swipes, and fallback app launches.
 * Core app launching and Accessibility UI actions work without Shizuku.
 */
object ShizukuHelper {
    const val REQUEST_CODE = 1001

    fun isBinderAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun hasPermission(): Boolean = isBinderAlive() && try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun requestPermission() {
        if (isBinderAlive() && !hasPermission()) {
            Shizuku.requestPermission(REQUEST_CODE)
        }
    }

    fun runShell(command: String): Pair<Int, String> {
        if (!hasPermission()) return -1 to "Optional Shizuku elevated permission not active"
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val proc = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
            val err = BufferedReader(InputStreamReader(proc.errorStream)).use { it.readText() }
            val code = proc.waitFor()
            code to (out + if (err.isNotBlank()) "\n$err" else "").trim()
        } catch (t: Throwable) {
            -1 to (t.message ?: "Shizuku error")
        }
    }

    fun forceStop(pkg: String): Boolean {
        if (!hasPermission()) return false
        if (!Regex("^[a-zA-Z0-9._]+$").matches(pkg)) return false
        return runShell("am force-stop $pkg").first == 0
    }

    /** Elevated raw coordinate tap (optional Shizuku only; for stubborn UI/games). */
    fun tapXY(x: Int, y: Int): Boolean {
        if (!hasPermission() || x < 0 || y < 0) return false
        return runShell("input tap $x $y").first == 0
    }

    /**
     * Launches an app using a direct Android Intent first (fastest, zero shell spawn,
     * works without Shizuku). Falls back to Shizuku only if the standard launch fails.
     */
    fun launch(context: Context, pkg: String): Boolean {
        if (!Regex("^[a-zA-Z0-9._]+$").matches(pkg)) return false
        val directOk = try {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                context.startActivity(intent)
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
        if (directOk) return true
        if (hasPermission()) {
            return runShell("monkey -p $pkg -c android.intent.category.LAUNCHER 1").first == 0
        }
        return false
    }

    fun statusText(): String = when {
        !isBinderAlive() -> "Not running (optional)"
        !hasPermission() -> "Running — tap Grant (optional)"
        else -> "Ready (elevated perms enabled)"
    }
}
