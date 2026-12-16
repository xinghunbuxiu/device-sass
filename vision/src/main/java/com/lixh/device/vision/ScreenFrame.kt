package com.lixh.device.vision

import android.graphics.Bitmap

data class ScreenFrameMetadata(
    val capturedAtEpochMillis: Long,
    /** Pixel dimensions of the returned screenshot bitmap. */
    val width: Int,
    val height: Int,
    /** Rotation of the display when the screenshot was requested. */
    val rotationDegrees: Int,
    /** Physical pixel dimensions of the same display at capture time. */
    val displayWidthPx: Int,
    val displayHeightPx: Int
) {
    init {
        require(capturedAtEpochMillis > 0)
        require(width > 0 && height > 0)
        require(rotationDegrees in setOf(0, 90, 180, 270))
        require(displayWidthPx > 0 && displayHeightPx > 0)
    }
}

/** Owns a software bitmap; consumers must close it after processing. */
class ScreenFrame(val bitmap: Bitmap, val metadata: ScreenFrameMetadata) : AutoCloseable {
    init {
        require(bitmap.width == metadata.width && bitmap.height == metadata.height)
    }
    override fun close() {
        if (!bitmap.isRecycled) bitmap.recycle()
    }
}

sealed interface ScreenCaptureResult {
    data class Success(val frame: ScreenFrame) : ScreenCaptureResult
    data class Failure(val reasonCode: String) : ScreenCaptureResult {
        init { require(reasonCode.isNotBlank() && reasonCode.length <= 64) }
    }
}

fun interface ScreenCaptureProvider {
    fun capture(callback: (ScreenCaptureResult) -> Unit)
}
