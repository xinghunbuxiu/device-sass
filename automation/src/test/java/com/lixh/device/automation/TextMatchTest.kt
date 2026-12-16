package com.lixh.device.automation

import com.lixh.device.ocr.OcrBoundingBox
import com.lixh.device.ocr.TextObservation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextMatchTest {
    @Test
    fun normalizedExactMatchIgnoresCaseAndRepeatedWhitespace() {
        val observation = TextObservation("  Sign   IN ", OcrBoundingBox(0, 0, 20, 10), 0.95f)
        assertEquals("sign in", normalize(observation.text))
        assertEquals(normalize("SIGN IN"), normalize(observation.text))
    }

    @Test
    fun matchingIsExactRatherThanSubstringOrFuzzy() {
        val query = normalize("Open")
        assertTrue(normalize("Open settings") != query)
        assertTrue(normalize("O pen") != query)
    }

    private fun normalize(value: String): String =
        value.trim().replace(Regex("\\s+"), " ").lowercase()
}
