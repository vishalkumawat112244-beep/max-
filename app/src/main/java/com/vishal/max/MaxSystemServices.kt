package com.vishal.max

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

// ---------------------------------------------------------------
// Screen padhna aur control karna (tap, type, scroll, back, home)
// ---------------------------------------------------------------
class MaxAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    }

    override fun onInterrupt() {
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun readScreen(): String {
        val root = rootInActiveWindow ?: return "Screen padh nahi pa rahi"
        val sb = StringBuilder()
        collect(root, sb)
        val text = sb.toString().trim()
        return if (text.isEmpty()) "Screen par koi text nahi mila" else text.take(3000)
    }

    private fun collect(node: AccessibilityNodeInfo?, sb: StringBuilder) {
        if (node == null || sb.length > 3000) {
            return
        }
        val t = node.text
        val d = node.contentDescription
        if (!t.isNullOrEmpty()) {
            sb.append(t).append("\n")
        } else if (!d.isNullOrEmpty()) {
            sb.append(d).append("\n")
        }
        for (i in 0 until node.childCount) {
            collect(node.getChild(i), sb)
        }
    }

    fun clickText(target: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val node = findNode(root, target.lowercase()) ?: return false
        var cur: AccessibilityNodeInfo? = node
        while (cur != null) {
            if (cur.isClickable) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
        }
        return false
    }

    private fun findNode(node: AccessibilityNodeInfo?, target: String): AccessibilityNodeInfo? {
        if (node == null) {
            return null
        }
        val t = node.text?.toString()?.lowercase() ?: ""
        val d = node.contentDescription?.toString()?.lowercase() ?: ""
        if (t.contains(target) || d.contains(target)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findNode(node.getChild(i), target)
            if (found != null) {
                return found
            }
        }
        return null
    }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditable(root) ?: return false
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) {
            return null
        }
        if (node.isEditable) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findEditable(node.getChild(i))
            if (found != null) {
                return found
            }
        }
        return null
    }

    fun scroll(down: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val node = findScrollable(root) ?: return false
        val action = if (down) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        return node.performAction(action)
    }

    private fun findScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) {
            return null
        }
        if (node.isScrollable) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findScrollable(node.getChild(i))
            if (found != null) {
                return found
            }
        }
        return null
    }

    fun goBack(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    fun goHome(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_HOME)
    }

    companion object {
        @Volatile
        var instance: MaxAccessibilityService? = null
    }
}

// ---------------------------------------------------------------
// Notifications padhna
// ---------------------------------------------------------------
class MaxNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        instance = this
    }

    override fun onListenerDisconnected() {
        instance = null
    }

    fun recent(): String {
        val list = activeNotifications ?: return "Koi notification nahi"
        val sb = StringBuilder()
        var count = 0
        for (item in list) {
            if (item.packageName == packageName) {
                continue
            }
            val extras = item.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
            if (title.isEmpty() && text.isEmpty()) {
                continue
            }
            sb.append(appLabel(item.packageName)).append(": ").append(title).append(" - ").append(text).append("\n")
            count++
            if (count >= 8) {
                break
            }
        }
        return if (count == 0) "Koi notification nahi" else sb.toString()
    }

    private fun appLabel(pkg: String): String {
        return try {
            val pm = packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
    }

    companion object {
        @Volatile
        var instance: MaxNotificationListener? = null
    }
}
