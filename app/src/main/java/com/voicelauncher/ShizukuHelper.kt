package com.voicelauncher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader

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

    // Intentionally private: arbitrary shell execution must never be exposed to model tool calls.
    private fun runShell(command: String): Pair<Int, String> {
        if (!hasPermission()) return -1 to "Shizuku permission not granted"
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
        if (!Regex("^[a-zA-Z0-9._]+$").matches(pkg)) return false
        return runShell("am force-stop $pkg").first == 0
    }

    fun launch(context: Context, pkg: String): Boolean {
        if (!Regex("^[a-zA-Z0-9._]+$").matches(pkg)) return false
        if (hasPermission()) {
            val (code, _) = runShell("monkey -p $pkg -c android.intent.category.LAUNCHER 1")
            if (code == 0) return true
        }
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun statusText(): String = when {
        !isBinderAlive() -> "Not running"
        !hasPermission() -> "Running — tap Grant"
        else -> "Ready"
    }
}
