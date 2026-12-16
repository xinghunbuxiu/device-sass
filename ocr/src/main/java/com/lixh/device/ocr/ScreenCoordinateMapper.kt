package com.lixh.device.ocr

import com.lixh.device.vision.ScreenFrameMetadata

/** A point in the default display's physical pixel coordinate space. */
data class DisplayPoint(
    val x: Float,
    val y: Float
) {
    init {
        require(x.isFinite() && y.isFinite())
        require(x >= 0f && y >= 0f)
    }
}

/**
 * Maps OCR coordinates from the returned screenshot bitmap to display pixels.
 *
 * Screenshot pixels are already in the captured display's current orientation. Rotation is
 * retained as capture metadata; it is not applied a second time here. Independent X/Y scaling
 * accounts for screenshot and display buffers with different pixel dimensions.
 */
class ScreenCoordinateMapper(
    private val frame: ScreenFrameMetadata
) {
    fun mapCenter(bounds: OcrBoundingBox): DisplayPoint {
        require(bounds.right <= frame.width && bounds.bottom <= frame.height) {
            "OCR bounds exceed the source screenshot."
        }

        val sourceCenterX = bounds.centerX
        val sourceCenterY = bounds.centerY
        val displayX = sourceCenterX * frame.displayWidthPx / frame.width
        val displayY = sourceCenterY * frame.displayHeightPx / frame.height

        return DisplayPoint(
            x = displayX.coerceIn(0f, frame.displayWidthPx.toFloat().minus(0.001f)),
            y = displayY.coerceIn(0f, frame.displayHeightPx.toFloat().minus(0.001f))
        )
    }
}
