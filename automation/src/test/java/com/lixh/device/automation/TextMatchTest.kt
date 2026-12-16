package com.lixh.device.automation

import com.lixh.device.ocr.OcrBoundingBox
import com.lixh.device.ocr.TextObservation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextMatchTest {
    @Test
    fun normalizedExactMatchIgnoresCaseAndRepeatedWhitespace() {
        val matches = TextMatcher.find(
            listOf(TextObservation("  Sign   IN ", OcrBoundingBox(0, 0, 20, 10), 0.95f)),
            "SIGN IN",
            0.8f
        )
        assertEquals(1, matches.size)
    }

    @Test
    fun matchingIsExactAndConfidenceBounded() {
        val observations = listOf(
            TextObservation("Open settings", OcrBoundingBox(0, 0, 20, 10), 0.99f),
            TextObservation("Open", OcrBoundingBox(0, 10, 20, 20), 0.5f),
            TextObservation("Open", OcrBoundingBox(0, 20, 20, 30), null)
        )
        assertTrue(TextMatcher.find(observations, "Open", 0.8f).isEmpty())
        assertEquals(1, TextMatcher.find(observations, "Open", 0.4f).size)
    }

    @Test
    fun duplicateExactMatchesRemainAmbiguousForTapCaller() {
        val observations = listOf(
            TextObservation("Continue", OcrBoundingBox(0, 0, 20, 10), 0.95f),
            TextObservation("Continue", OcrBoundingBox(0, 20, 20, 30), 0.96f)
        )
        assertEquals(2, TextMatcher.find(observations, "Continue", 0.8f).size)
    }
}
