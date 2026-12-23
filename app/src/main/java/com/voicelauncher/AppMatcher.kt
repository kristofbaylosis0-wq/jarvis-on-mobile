package com.voicelauncher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

data class InstalledApp(val label: String, val packageName: String)

object AppMatcher {
    fun loadLaunchableApps(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        val infos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }

        val seen = HashSet<String>()
        return infos.mapNotNull { info ->
            val pkg = info.activityInfo.packageName ?: return@mapNotNull null
            if (!seen.add(pkg)) return@mapNotNull null
            val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
            if (label.isEmpty()) null else InstalledApp(label, pkg)
        }
    }

    fun findBestMatch(query: String, apps: List<InstalledApp>): InstalledApp? {
        val arr = JSONArray()
        for (app in apps) {
            arr.put(JSONObject().put("label", app.label).put("package_name", app.packageName))
        }
        val raw = RustBridge.nativeMatchApp(query, arr.toString())
        val obj = JSONObject(raw)
        if (!obj.optBoolean("matched", false)) return null
        return InstalledApp(obj.getString("label"), obj.getString("package_name"))
    }
}
