package com.lixh.device.vision

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenFrameMetadataTest {
    @Test fun acceptsValidMetadata() {
        val metadata = ScreenFrameMetadata(1_700_000_000_000, 1080, 2400, 90, 1080, 2400)
        assertEquals(1080, metadata.width)
        assertEquals(2400, metadata.height)
        assertEquals(90, metadata.rotationDegrees)
        assertEquals(1080, metadata.displayWidthPx)
        assertEquals(2400, metadata.displayHeightPx)
    }

    @Test fun rejectsInvalidDimensions() {
        listOf(
            { ScreenFrameMetadata(1, 0, 100, 0, 100, 100) },
            { ScreenFrameMetadata(1, 100, -1, 0, 100, 100) },
            { ScreenFrameMetadata(1, 100, 100, 0, 0, 100) }
        ).forEach { factory ->
            try { factory(); throw AssertionError("Invalid dimensions accepted.") }
            catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun rejectsUnsupportedRotation() {
        try { ScreenFrameMetadata(1, 100, 200, 45, 100, 200); throw AssertionError("Invalid rotation accepted.") }
        catch (_: IllegalArgumentException) { }
    }
}
