package com.voicelauncher

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Universal Android-only capability detector for the Setup screen.
 * Distinguishes required vs. optional permissions/features and degrades gracefully
 * across Android 8.0+ (API 26+) devices with zero OEM-specific assumptions.
 */
object DeviceCapabilities {

    const val PLATFORM_LABEL = "Android Only (API 26+)"

    enum class Status {
        READY,
        ACTION_NEEDED,
        UNAVAILABLE
    }

    data class CapabilityItem(
        val id: String,
        val title: String,
        val required: Boolean,
        val status: Status,
        val detail: String
    )

    fun inspectAll(ctx: Context): List<CapabilityItem> = listOf(
        checkMicrophone(ctx),
        checkNotifications(ctx),
        checkOverlay(ctx),
        checkAccessibility(),
        checkShizuku(ctx),
        checkBatteryOptimization(ctx)
    )

    fun checkMicrophone(ctx: Context): CapabilityItem {
        val hasHardware = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
        if (!hasHardware) {
            return CapabilityItem(
                id = "mic",
                title = "Microphone",
                required = true,
                status = Status.UNAVAILABLE,
                detail = "No microphone hardware detected. Text chat remains available."
            )
        }
        val granted = ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        return CapabilityItem(
            id = "mic",
            title = "Microphone",
            required = true,
            status = if (granted) Status.READY else Status.ACTION_NEEDED,
            detail = if (granted) "Ready (required for wake word)" else "Grant permission for voice input"
        )
    }

    fun checkNotifications(ctx: Context): CapabilityItem {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return CapabilityItem(
                id = "notifications",
                title = "Notifications",
                required = false,
                status = Status.READY,
                detail = "Granted automatically on Android 12 and below"
            )
        }
        val granted = ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        return CapabilityItem(
            id = "notifications",
            title = "Notifications",
            required = false,
            status = if (granted) Status.READY else Status.ACTION_NEEDED,
            detail = if (granted) "Enabled (foreground listener status)" else "Optional: shows active listener status"
        )
    }

    fun checkOverlay(ctx: Context): CapabilityItem {
        val allowed = Settings.canDrawOverlays(ctx)
        return CapabilityItem(
            id = "overlay",
            title = "Display Over Other Apps",
            required = false,
            status = if (allowed) Status.READY else Status.ACTION_NEEDED,
            detail = if (allowed) "Enabled" else "Optional: needed for floating listening HUD"
        )
    }

    fun checkAccessibility(): CapabilityItem {
        val enabled = JarvisAccessibilityService.instance != null
        return CapabilityItem(
            id = "accessibility",
            title = "Accessibility Service",
            required = false,
            status = if (enabled) Status.READY else Status.ACTION_NEEDED,
            detail = if (enabled) "Enabled" else "Optional: needed for on-screen taps/typing"
        )
    }

    fun checkShizuku(ctx: Context): CapabilityItem {
        val installed = runCatching {
            ctx.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        }.getOrDefault(false)
        if (!installed) {
            return CapabilityItem(
                id = "shizuku",
                title = "Shizuku (Optional)",
                required = false,
                status = Status.UNAVAILABLE,
                detail = "Optional elevated perms: force-stop & raw tap_xy (not required)"
            )
        }
        val alive = runCatching { ShizukuHelper.isBinderAlive() }.getOrDefault(false)
        val granted = alive && runCatching { ShizukuHelper.hasPermission() }.getOrDefault(false)
        return CapabilityItem(
            id = "shizuku",
            title = "Shizuku (Optional)",
            required = false,
            status = if (granted) Status.READY else Status.ACTION_NEEDED,
            detail = when {
                !alive -> "Optional: start Shizuku for elevated perms (force-stop & tap_xy)"
                !granted -> "Running — tap Grant for optional elevated perms"
                else -> "Ready (optional elevated perms: force-stop & tap_xy)"
            }
        )
    }

    fun checkBatteryOptimization(ctx: Context): CapabilityItem {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoring = pm?.isIgnoringBatteryOptimizations(ctx.packageName) ?: false
        return CapabilityItem(
            id = "battery",
            title = "Battery Optimization",
            required = false,
            status = if (ignoring) Status.READY else Status.ACTION_NEEDED,
            detail = if (ignoring) "Unrestricted" else "Optional: helps keep listener running"
        )
    }
}
