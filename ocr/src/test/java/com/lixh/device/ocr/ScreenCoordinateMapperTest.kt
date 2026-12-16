package com.lixh.device.ocr

import com.lixh.device.vision.ScreenFrameMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ScreenCoordinateMapperTest {
    @Test
    fun scalesScreenshotCoordinatesIntoDisplayPixelCoordinates() {
        val metadata = ScreenFrameMetadata(
            capturedAtEpochMillis = 1000,
            width = 540,
            height = 1200,
            rotationDegrees = 0,
            displayWidthPx = 1080,
            displayHeightPx = 2400
        )

        val point = ScreenCoordinateMapper(metadata).mapCenter(
            OcrBoundingBox(50, 100, 150, 200)
        )

        assertEquals(200f, point.x, 0.001f)
        assertEquals(300f, point.y, 0.001f)
    }

    @Test
    fun mapsCoordinatesAgainstCurrentLandscapeDisplayGeometry() {
        val metadata = ScreenFrameMetadata(
            capturedAtEpochMillis = 1000,
            width = 1200,
            height = 540,
            rotationDegrees = 90,
            displayWidthPx = 2400,
            displayHeightPx = 1080
        )

        val point = ScreenCoordinateMapper(metadata).mapCenter(
            OcrBoundingBox(100, 50, 300, 150)
        )

        assertEquals(400f, point.x, 0.001f)
        assertEquals(200f, point.y, 0.001f)
    }

    @Test
    fun rejectsBoundsOutsideSourceFrame() {
        val metadata = ScreenFrameMetadata(1000, 100, 200, 0, 100, 200)
        assertThrows(IllegalArgumentException::class.java) {
            ScreenCoordinateMapper(metadata).mapCenter(OcrBoundingBox(90, 10, 110, 30))
        }
    }
}
