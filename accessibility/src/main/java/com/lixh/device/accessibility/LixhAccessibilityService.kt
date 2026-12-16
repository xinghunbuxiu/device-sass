package com.lixh.device.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import com.lixh.device.vision.ScreenCaptureResult
import com.lixh.device.vision.ScreenFrame
import com.lixh.device.vision.ScreenFrameMetadata
import java.lang.ref.WeakReference

/** User-enabled service; screen capture and point taps are explicit, on-demand operations. */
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

        val display = getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
        if (display == null) {
            callback(ScreenCaptureResult.Failure("screen_capture_invalid_display"))
            return
        }
        val capturedGeometry = display.readGeometry()
        if (capturedGeometry == null) {
            callback(ScreenCaptureResult.Failure("screen_capture_display_geometry_unavailable"))
            return
        }

        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                val buffer = screenshot.hardwareBuffer
                val frame = try {
                    val currentGeometry = display.readGeometry()
                    if (currentGeometry != capturedGeometry) {
                        null
                    } else {
                        val hardwareBitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                        val bitmap = hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                        hardwareBitmap?.recycle()
                        if (bitmap == null) null else {
                            ScreenFrame(
                                bitmap,
                                ScreenFrameMetadata(
                                    capturedAtEpochMillis = System.currentTimeMillis(),
                                    width = bitmap.width,
                                    height = bitmap.height,
                                    rotationDegrees = capturedGeometry.rotationDegrees,
                                    displayWidthPx = capturedGeometry.widthPx,
                                    displayHeightPx = capturedGeometry.heightPx
                                )
                            )
                        }
                    }
                } catch (_: Exception) {
                    null
                } finally {
                    buffer.close()
                }
                callback(
                    if (frame == null) ScreenCaptureResult.Failure("screen_capture_display_changed_or_conversion_failed")
                    else ScreenCaptureResult.Success(frame)
                )
            }

            override fun onFailure(errorCode: Int) {
                callback(ScreenCaptureResult.Failure(errorCode.toReasonCode()))
            }
        })
    }

    private fun tapPoint(x: Float, y: Float, durationMs: Long, callback: (String?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            callback("gesture_api_unsupported")
            return
        }
        if (!x.isFinite() || !y.isFinite() || x < 0f || y < 0f || durationMs !in 1L..1_000L) {
            callback("gesture_invalid_arguments")
            return
        }
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                callback(null)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                callback("gesture_cancelled")
            }
        }, null)
        if (!accepted) callback("gesture_dispatch_rejected")
    }

    private data class DisplayGeometry(
        val widthPx: Int,
        val heightPx: Int,
        val rotationDegrees: Int
    )

    private fun Display.readGeometry(): DisplayGeometry? {
        val size = Point()
        getRealSize(size)
        if (size.x <= 0 || size.y <= 0) return null
        val degrees = when (rotation) {
            SurfaceRotation.ROTATION_0 -> 0
            SurfaceRotation.ROTATION_90 -> 90
            SurfaceRotation.ROTATION_180 -> 180
            SurfaceRotation.ROTATION_270 -> 270
            else -> return null
        }
        return DisplayGeometry(size.x, size.y, degrees)
    }

    companion object {
        @Volatile private var activeService: WeakReference<LixhAccessibilityService>? = null

        internal fun requestScreenCapture(callback: (ScreenCaptureResult) -> Unit) {
            val service = activeService?.get()
            if (service == null) callback(ScreenCaptureResult.Failure("accessibility_service_not_connected"))
            else service.captureScreen(callback)
        }

        internal fun requestTap(x: Float, y: Float, durationMs: Long, callback: (String?) -> Unit) {
            val service = activeService?.get()
            if (service == null) {
                callback("accessibility_service_not_connected")
            } else {
                service.mainExecutor.execute {
                    if (activeService?.get() !== service) callback("accessibility_service_not_connected")
                    else service.tapPoint(x, y, durationMs, callback)
                }
            }
        }
    }
}

private object SurfaceRotation {
    const val ROTATION_0 = 0
    const val ROTATION_90 = 1
    const val ROTATION_180 = 2
    const val ROTATION_270 = 3
}

private fun Int.toReasonCode(): String = when (this) {
    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR -> "screen_capture_internal_error"
    AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "screen_capture_access_denied"
    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "screen_capture_rate_limited"
    AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY -> "screen_capture_invalid_display"
    else -> "screen_capture_failed"
}
