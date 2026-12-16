package com.lixh.device.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import com.lixh.device.vision.ScreenCaptureResult
import com.lixh.device.vision.ScreenFrame
import com.lixh.device.vision.ScreenFrameMetadata
import java.lang.ref.WeakReference

/** User-enabled service; no window-tree retrieval or gestures. Capture is explicit and on demand. */
class LixhAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (activeService?.get() === this) activeService = null
        super.onDestroy()
    }

    private fun captureScreen(callback: (ScreenCaptureResult) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            callback(ScreenCaptureResult.Failure("screen_capture_api_unsupported"))
            return
        }
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                val buffer = screenshot.hardwareBuffer
                val frame = try {
                    val hardwareBitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                    val bitmap = hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                    if (bitmap == null) null else {
                        val rotation = getSystemService(DisplayManager::class.java)
                            ?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: 0
                        ScreenFrame(
                            bitmap,
                            ScreenFrameMetadata(
                                System.currentTimeMillis(),
                                bitmap.width,
                                bitmap.height,
                                rotation.toDegrees()
                            )
                        )
                    }
                } catch (_: Exception) {
                    null
                } finally {
                    buffer.close()
                }
                callback(
                    if (frame == null) ScreenCaptureResult.Failure("screen_capture_bitmap_conversion_failed")
                    else ScreenCaptureResult.Success(frame)
                )
            }

            override fun onFailure(errorCode: Int) {
                callback(ScreenCaptureResult.Failure(errorCode.toReasonCode()))
            }
        })
    }

    companion object {
        @Volatile private var activeService: WeakReference<LixhAccessibilityService>? = null

        internal fun requestScreenCapture(callback: (ScreenCaptureResult) -> Unit) {
            val service = activeService?.get()
            if (service == null) callback(ScreenCaptureResult.Failure("accessibility_service_not_connected"))
            else service.captureScreen(callback)
        }
    }
}

private fun Int.toDegrees(): Int = when (this) {
    0 -> 0
    1 -> 90
    2 -> 180
    3 -> 270
    else -> 0
}

private fun Int.toReasonCode(): String = when (this) {
    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR -> "screen_capture_internal_error"
    AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "screen_capture_access_denied"
    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "screen_capture_rate_limited"
    AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY -> "screen_capture_invalid_display"
    else -> "screen_capture_failed"
}
