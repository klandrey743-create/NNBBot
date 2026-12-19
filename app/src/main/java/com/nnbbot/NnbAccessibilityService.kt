package com.nbbbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

class NnbAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* No window content is inspected. */ }
    override fun onInterrupt() { DiagnosticStore.event("accessibility_interrupted") }

    fun dispatchTap(x: Float, y: Float, callback: (Boolean) -> Unit) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80)).build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                DiagnosticStore.event("gesture_completed", mapOf("x" to x, "y" to y))
                callback(true)
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                DiagnosticStore.event("gesture_cancelled")
                callback(false)
            }
        }, null)
        if (!accepted) callback(false)
    }
}
