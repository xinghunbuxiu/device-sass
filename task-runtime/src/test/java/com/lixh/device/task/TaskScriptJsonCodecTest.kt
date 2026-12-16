package com.lixh.device.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TaskScriptJsonCodecTest {
    @Test
    fun decodesAndEncodesSupportedActions() {
        val json = """
            {
              "schemaVersion": 1,
              "scriptId": "onboarding",
              "version": 3,
              "steps": [
                {"id":"wait","action":"wait","durationMs":250},
                {"id":"capture","action":"capture_screen"},
                {"id":"find","action":"find_text","text":"Continue","minimumConfidence":0.91},
                {"id":"tap","action":"tap_text","text":"Continue"},
                {"id":"assert","action":"assert_text","text":"Welcome"},
                {"id":"finish","action":"finish","resultCode":"complete"}
              ]
            }
        """.trimIndent()

        val decoded = TaskScriptJsonCodec.decode(json)
        val encoded = TaskScriptJsonCodec.encode(decoded)
        val decodedAgain = TaskScriptJsonCodec.decode(encoded)

        assertEquals(decoded.scriptId, decodedAgain.scriptId)
        assertEquals(decoded.version, decodedAgain.version)
        assertEquals(decoded.steps, decodedAgain.steps)
    }

    @Test
    fun rejectsUnknownAction() {
        val json = scriptJson(step = """{"id":"x","action":"run_shell","command":"id"}""")

        assertThrows(IllegalArgumentException::class.java) {
            TaskScriptJsonCodec.decode(json)
        }
    }

    @Test
    fun rejectsUnknownFields() {
        val json = scriptJson(step = """{"id":"x","action":"capture_screen","shell":"true"}""")

        assertThrows(IllegalArgumentException::class.java) {
            TaskScriptJsonCodec.decode(json)
        }
    }

    @Test
    fun rejectsMalformedJson() {
        assertThrows(IllegalArgumentException::class.java) {
            TaskScriptJsonCodec.decode("{not-json")
        }
    }

    @Test
    fun rejectsPayloadAboveSizeLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            TaskScriptJsonCodec.decode(" ".repeat(65_537))
        }
    }

    @Test
    fun rejectsFloatingPointTimeout() {
        val json = scriptJson(
            step = """{"id":"x","action":"capture_screen","timeoutMs":1.5}"""
        )

        assertThrows(IllegalArgumentException::class.java) {
            TaskScriptJsonCodec.decode(json)
        }
    }

    @Test
    fun rejectsMissingRequiredField() {
        val json = """
            {"schemaVersion":1,"scriptId":"missing-version","steps":[
              {"id":"finish","action":"finish"}
            ]}
        """.trimIndent()

        assertThrows(IllegalArgumentException::class.java) {
            TaskScriptJsonCodec.decode(json)
        }
    }

    private fun scriptJson(step: String) = """
        {"schemaVersion":1,"scriptId":"codec-test","version":1,"steps":[
          $step,
          {"id":"finish","action":"finish"}
        ]}
    """.trimIndent()
}
