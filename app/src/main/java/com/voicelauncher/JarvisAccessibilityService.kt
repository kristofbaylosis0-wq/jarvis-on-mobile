package com.voicelauncher

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.resume

class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set
    }

    private var snapshotNodeCount = 0

    @Volatile
    var lastEventTimeMs: Long = 0L
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        lastEventTimeMs = System.currentTimeMillis()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        snapshotNodeCount = 0
        instance = null
        super.onDestroy()
    }

    fun dumpScreenJson(maxNodes: Int = 80): String {
        val root = rootInActiveWindow ?: return "{\"error\":\"No active window\"}"
        val array = JSONArray()
        var nextId = 1

        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || nextId > maxNodes) return
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val clickable = node.isClickable
            val editable = node.isEditable

            if (text.isNotEmpty() || desc.isNotEmpty() || clickable || editable) {
                val id = nextId++
                val cls = node.className?.toString()?.substringAfterLast('.').orEmpty()
                val obj = JSONObject().put("id", id)
                if (cls.isNotEmpty()) obj.put("class", cls)
                if (clickable) obj.put("clickable", true)
                if (editable) obj.put("editable", true)
                if (text.isNotEmpty()) obj.put("text", text.take(80))
                if (desc.isNotEmpty()) obj.put("desc", desc.take(80))
                array.put(obj)
            }

            for (i in 0 until node.childCount) {
                walk(node.getChild(i))
            }
        }

        walk(root)
        snapshotNodeCount = nextId - 1
        return JSONObject()
            .put("package", root.packageName?.toString().orEmpty())
            .put("nodes", array)
            .toString()
    }

    private fun findSnapshotNode(id: Int): AccessibilityNodeInfo? {
        if (id !in 1..snapshotNodeCount) return null
        val root = rootInActiveWindow ?: return null
        var next = 1
        fun walk(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            val shown = n.text?.toString()?.trim().orEmpty().isNotEmpty() ||
                n.contentDescription?.toString()?.trim().orEmpty().isNotEmpty() ||
                n.isClickable || n.isEditable
            if (shown && next++ == id) return AccessibilityNodeInfo.obtain(n)
            for (i in 0 until n.childCount) walk(n.getChild(i))?.let { return it }
            return null
        }
        return walk(root)
    }

    fun clickNode(id: Int): Boolean {
        var current = findSnapshotNode(id) ?: return false
        val owned = mutableListOf<AccessibilityNodeInfo>()
        var depth = 0
        while (!current.isClickable && depth++ < 4) {
            val parent = current.parent ?: break
            owned.add(current)
            current = parent
        }
        return try {
            current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } finally {
            owned.forEach { it.recycle() }
            current.recycle()
        }
    }

    fun typeText(id: Int, text: String): Boolean {
        val target = findSnapshotNode(id) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return try {
            target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } finally {
            target.recycle()
        }
    }

    fun submit(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFocusedEditable(root)
            ?: return false
        return focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    private fun findFocusedEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            findFocusedEditable(node.getChild(i))?.let { return it }
        }
        return null
    }

    suspend fun takeScreenshotJpegBase64(maxWidth: Int = 720, quality: Int = 70): Result<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return Result.failure(IllegalStateException("Screenshots require Android 11+"))
        }
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val buffer = screenshot.hardwareBuffer
                            val result = try {
                                val hw = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                    ?: return@onSuccess cont.resume(
                                        Result.failure(IllegalStateException("Failed to wrap screenshot buffer"))
                                    )
                                val soft = hw.copy(Bitmap.Config.ARGB_8888, false)
                                hw.recycle()
                                if (soft == null) {
                                    Result.failure(IllegalStateException("Failed to copy screenshot bitmap"))
                                } else {
                                    val scaled = if (soft.width > maxWidth) {
                                        val h = ((soft.height.toFloat() / soft.width) * maxWidth)
                                            .toInt().coerceAtLeast(1)
                                        Bitmap.createScaledBitmap(soft, maxWidth, h, true).also {
                                            soft.recycle()
                                        }
                                    } else {
                                        soft
                                    }
                                    val out = ByteArrayOutputStream()
                                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                                    scaled.recycle()
                                    val bytes = out.toByteArray()
                                    runCatching {
                                        File(cacheDir, "last_screenshot.jpg").writeBytes(bytes)
                                    }
                                    Result.success(Base64.encodeToString(bytes, Base64.NO_WRAP))
                                }
                            } catch (t: Throwable) {
                                Result.failure(t)
                            } finally {
                                runCatching { buffer.close() }
                            }
                            if (cont.isActive) cont.resume(result)
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) {
                                cont.resume(
                                    Result.failure(
                                        IllegalStateException("takeScreenshot failed with code $errorCode")
                                    )
                                )
                            }
                        }
                    }
                )
            } catch (t: Throwable) {
                if (cont.isActive) cont.resume(Result.failure(t))
            }
        }
    }

    fun scroll(direction: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val action = if (direction == "up") {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        }
        fun tryScroll(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            if (node.isScrollable && node.performAction(action)) return true
            for (i in 0 until node.childCount) {
                if (tryScroll(node.getChild(i))) return true
            }
            return false
        }
        return tryScroll(root)
    }

    fun pressBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
}
