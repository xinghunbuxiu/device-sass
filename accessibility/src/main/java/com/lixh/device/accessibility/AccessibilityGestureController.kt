package com.lixh.device.accessibility

/** Narrow, point-tap-only interface; it deliberately exposes no shell or arbitrary gesture API. */
class AccessibilityGestureController {
    fun tap(x: Float, y: Float, durationMs: Long = 80L, callback: (String) -> Unit) {
        LixhAccessibilityService.requestTap(x, y, durationMs) { error ->
            callback(error ?: "gesture_completed")
        }
    }
}
