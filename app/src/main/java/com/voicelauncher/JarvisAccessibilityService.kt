package com.voicelauncher

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set
    }

    private val nodeMap = HashMap<Int, AccessibilityNodeInfo>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        nodeMap.clear()
        instance = null
        super.onDestroy()
    }

    fun dumpScreenJson(maxNodes: Int = 80): String {
        nodeMap.clear()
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
                nodeMap[id] = node
                val obj = JSONObject()
                    .put("id", id)
                    .put("class", node.className?.toString()?.substringAfterLast('.') ?: "")
                    .put("clickable", clickable)
                    .put("editable", editable)
                if (text.isNotEmpty()) obj.put("text", text.take(80))
                if (desc.isNotEmpty()) obj.put("desc", desc.take(80))
                array.put(obj)
            }

            for (i in 0 until node.childCount) {
                walk(node.getChild(i))
            }
        }

        walk(root)
        return JSONObject()
            .put("package", root.packageName?.toString().orEmpty())
            .put("nodes", array)
            .toString()
    }

    fun clickNode(id: Int): Boolean {
        var target = nodeMap[id] ?: return false
        var steps = 0
        while (!target.isClickable && target.parent != null && steps < 4) {
            target = target.parent
            steps++
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    fun typeText(id: Int, text: String): Boolean {
        val target = nodeMap[id] ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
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
