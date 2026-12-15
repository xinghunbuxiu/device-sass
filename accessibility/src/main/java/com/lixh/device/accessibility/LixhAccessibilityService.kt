package com.lixh.device.accessibility

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Minimal service declaration used to let the user explicitly enable Lixh accessibility.
 *
 * This initial implementation intentionally performs no UI inspection, gestures,
 * navigation, or task execution.
 */
class LixhAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit
}
