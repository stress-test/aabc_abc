package com.example.pianobot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

class PianoService : AccessibilityService() {
    companion object {
        @Volatile var instance: PianoService? = null
    }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun tap(points: List<Pt>) {
        if (points.isEmpty()) return
        val b = GestureDescription.Builder()
        points.take(minOf(10, GestureDescription.getMaxStrokeCount())).forEach { p ->
            val path = Path().apply { moveTo(p.x, p.y) }
            b.addStroke(GestureDescription.StrokeDescription(path, 0, 30))
        }
        dispatchGesture(b.build(), null, null)
    }
}
