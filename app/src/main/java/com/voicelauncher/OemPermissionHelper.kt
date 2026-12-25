package com.voicelauncher

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * OEM-aware helper for Android 13+ Restricted Settings and Chinese OEM permission gates
 * (HyperOS/MIUI, ColorOS/Realme/OnePlus, OriginOS/FuntouchOS, MagicOS, XOS/Transsion).
 */
object OemPermissionHelper {

    data class OemGuidance(
        val manufacturer: String,
        val summary: String,
        val dontKillMyAppUrl: String
    )

    fun guidance(): OemGuidance {
        val m = Build.MANUFACTURER.lowercase()
        val restrictedHint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            "On Android 13+, open App Info → ⋮ → Allow restricted settings before turning on Accessibility. "
        } else {
            ""
        }

        return when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> OemGuidance(
                manufacturer = "Xiaomi / HyperOS / MIUI",
                summary = restrictedHint +
                    "Enable Autostart, set Battery to No restrictions, and turn on both Display over other apps and Display pop-up windows in the background.",
                dontKillMyAppUrl = "https://dontkillmyapp.com/xiaomi"
            )
            m.contains("oppo") || m.contains("realme") || m.contains("oneplus") -> OemGuidance(
                manufacturer = "Oppo / OnePlus / Realme (ColorOS)",
                summary = restrictedHint +
                    "Allow Background activity / Auto-launch and disable battery optimization. If using Shizuku taps, disable Permission Monitoring in Developer Options.",
                dontKillMyAppUrl = "https://dontkillmyapp.com/oneplus"
            )
            m.contains("vivo") || m.contains("iqoo") -> OemGuidance(
                manufacturer = "Vivo / iQOO (FuntouchOS / OriginOS)",
                summary = restrictedHint +
                    "Allow Autostart, enable High background power consumption, and grant floating window permission if the overlay is blocked.",
                dontKillMyAppUrl = "https://dontkillmyapp.com/vivo"
            )
            m.contains("huawei") || m.contains("honor") -> OemGuidance(
                manufacturer = "Huawei / Honor (MagicOS)",
                summary = restrictedHint +
                    "Switch App launch to Manage manually (enable Auto-launch, Secondary launch, and Run in background).",
                dontKillMyAppUrl = "https://dontkillmyapp.com/huawei"
            )
            m.contains("infinix") || m.contains("tecno") || m.contains("itel") -> OemGuidance(
                manufacturer = "Transsion (XOS / HiOS)",
                summary = restrictedHint +
                    "Enable Auto-start and set Battery usage to Unrestricted so the wake listener and Accessibility stay bound.",
                dontKillMyAppUrl = "https://dontkillmyapp.com/"
            )
            else -> OemGuidance(
                manufacturer = Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
                summary = restrictedHint +
                    "Set Battery usage to Unrestricted so Android Doze doesn't stop the silent wake listener.",
                dontKillMyAppUrl = "https://dontkillmyapp.com/"
            )
        }
    }

    /** Opens App Info (where Android 13+ "Allow restricted settings" lives). */
    fun openAppInfo(context: Context): Boolean = startSafe(
        context,
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
    )

    /** Opens MIUI/HyperOS permission editor when available, falling back to App Info. */
    fun openOemPermissions(context: Context): Boolean {
        val miuiIntent = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
            putExtra("extra_pkgname", context.packageName)
        }
        return startSafe(context, miuiIntent) || openAppInfo(context)
    }

    /** Requests unrestricted battery optimization for the silent wake-word service. */
    @SuppressLint("BatteryLife")
    fun openIgnoreBatteryOptimizations(context: Context): Boolean {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
        return startSafe(context, direct) ||
            startSafe(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    private fun startSafe(context: Context, intent: Intent): Boolean = try {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (_: Throwable) {
        false
    }
}
