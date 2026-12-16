package com.lixh.device.accessibility

import com.lixh.device.vision.ScreenCaptureProvider
import com.lixh.device.vision.ScreenCaptureResult

/** Requests a screenshot only when explicitly invoked by the app or task runtime. */
class AccessibilityScreenCaptureProvider : ScreenCaptureProvider {
    override fun capture(callback: (ScreenCaptureResult) -> Unit) {
        LixhAccessibilityService.requestScreenCapture(callback)
    }
}
