package com.lixh.device.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OcrModelTest {
    @Test
    fun boundingBoxExposesPixelDimensionsAndCenter() {
        val box = OcrBoundingBox(10, 20, 50, 60)

        assertEquals(40, box.width)
        assertEquals(40, box.height)
        assertEquals(30f, box.centerX)
        assertEquals(40f, box.centerY)
    }

    @Test
    fun boundingBoxRejectsEmptyOrNegativeCoordinates() {
        assertThrows(IllegalArgumentException::class.java) {
            OcrBoundingBox(-1, 0, 10, 10)
        }
        assertThrows(IllegalArgumentException::class.java) {
            OcrBoundingBox(5, 5, 5, 10)
        }
    }

    @Test
    fun observationRejectsInvalidConfidenceAndLanguageCode() {
        assertThrows(IllegalArgumentException::class.java) {
            TextObservation("Hello", OcrBoundingBox(0, 0, 10, 10), 1.1f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TextObservation("Hello", OcrBoundingBox(0, 0, 10, 10), Float.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TextObservation("Hello", OcrBoundingBox(0, 0, 10, 10), null, "x".repeat(36))
        }
    }

    @Test
    fun resultCopiesObservationsAndValidatesFrameBounds() {
        val source = mutableListOf(
            TextObservation("Lixh", OcrBoundingBox(1, 2, 20, 12), 0.95f, "en")
        )
        val result = OcrResult(
            providerId = "test.ocr",
            script = OcrScript.LATIN,
            sourceWidth = 100,
            sourceHeight = 80,
            sourceCapturedAtEpochMillis = 1000,
            recognizedAtEpochMillis = 1100,
            processingDurationMillis = 100,
            observations = source
        )

        source.clear()
        assertEquals(1, result.observations.size)
        assertEquals("en", result.observations.single().languageCode)
        assertThrows(UnsupportedOperationException::class.java) {
            (result.observations as MutableList).clear()
        }
        assertThrows(IllegalArgumentException::class.java) {
            OcrResult(
                providerId = "test.ocr",
                script = OcrScript.LATIN,
                sourceWidth = 10,
                sourceHeight = 10,
                sourceCapturedAtEpochMillis = 1000,
                recognizedAtEpochMillis = 1100,
                processingDurationMillis = 100,
                observations = listOf(
                    TextObservation("out", OcrBoundingBox(0, 0, 11, 5), null)
                )
            )
        }
    }
}
