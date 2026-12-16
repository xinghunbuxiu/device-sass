package com.lixh.device.transport

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant

class TaskOfferValidatorTest {
    private val now = Instant.parse("2026-12-16T12:00:00Z")
    private val validator = TaskOfferValidator("device-001") { now }

    @Test fun validatesOfferAndHashesCanonicalPayload() {
        val result = validator.validate(JsonParser.parseString(validOffer()).asJsonObject)
        assertEquals("task-001", result.taskId)
        assertEquals("device-001", result.deviceId)
        assertEquals(60_000L, result.maxRuntimeMs)
        assertEquals(64, result.payloadSha256.length)
    }

    @Test fun canonicalHashDoesNotDependOnObjectKeyOrder() {
        val first = validator.validate(JsonParser.parseString(validOffer()).asJsonObject)
        val reordered = """{"script":{"steps":[{"resultCode":"ok","action":"finish","id":"finish"}],"version":1,"scriptId":"demo","schemaVersion":1},"maxRuntimeMs":60000,"expiresAt":"2026-12-16T13:00:00Z","deviceId":"device-001","taskId":"task-001"}"""
        val second = validator.validate(JsonParser.parseString(reordered).asJsonObject)
        assertEquals(first.payloadSha256, second.payloadSha256)
    }

    @Test fun rejectsOfferForAnotherDevice() {
        val payload = validOffer().replace("device-001", "device-002")
        val error = assertThrows(TaskOfferValidationException::class.java) {
            validator.validate(JsonParser.parseString(payload).asJsonObject)
        }
        assertEquals("device_mismatch", error.code)
    }

    @Test fun rejectsExpiredOffer() {
        val payload = validOffer().replace("2026-12-16T13:00:00Z", "2026-12-16T11:59:59Z")
        val error = assertThrows(TaskOfferValidationException::class.java) {
            validator.validate(JsonParser.parseString(payload).asJsonObject)
        }
        assertEquals("task_expired", error.code)
    }

    @Test fun rejectsUnknownOfferFields() {
        val payload = validOffer().replace("\"taskId\":", "\"unexpected\":true,\"taskId\":")
        assertThrows(TaskOfferValidationException::class.java) {
            validator.validate(JsonParser.parseString(payload).asJsonObject)
        }
    }

    @Test fun rejectsExcessiveRuntime() {
        val payload = validOffer().replace("\"maxRuntimeMs\":60000", "\"maxRuntimeMs\":1800001")
        val error = assertThrows(TaskOfferValidationException::class.java) {
            validator.validate(JsonParser.parseString(payload).asJsonObject)
        }
        assertEquals("invalid_runtime_limit", error.code)
    }

    private fun validOffer() = """{"taskId":"task-001","deviceId":"device-001","expiresAt":"2026-12-16T13:00:00Z","maxRuntimeMs":60000,"script":{"schemaVersion":1,"scriptId":"demo","version":1,"steps":[{"id":"finish","action":"finish","resultCode":"ok"}]}}"""
}
