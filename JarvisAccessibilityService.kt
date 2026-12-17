package com.anshu.jarvis

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Presses WhatsApp's Send button, but ONLY for a short window (15 s) after the user
 * confirmed a message inside JARVIS (see Bridge.whatsapp). It never reads chat content.
 */
class JarvisAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile private var armedUntil = 0L
        fun arm() { armedUntil = System.currentTimeMillis() + 15_000 }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null || System.currentTimeMillis() > armedUntil) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") return
        val root = rootInActiveWindow ?: return
        val btn: AccessibilityNodeInfo? =
            root.findAccessibilityNodeInfosByViewId("$pkg:id/send").firstOrNull()
                ?: listOf("Send", "भेजें").firstNotNullOfOrNull { label ->
                    root.findAccessibilityNodeInfosByText(label).firstOrNull { it.isClickable }
                }
        if (btn != null && btn.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            armedUntil = 0L
        }
    }

    override fun onInterrupt() {}
}
