package com.lixh.device.transport

import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant

class TransportEnvelopeJsonCodecTest {
    @Test
    fun roundTripsTypedEnvelope() {
        val envelope = TransportEnvelope(
            protocolVersion = 1,
            messageId = "msg-001",
            type = TransportMessageType.TASK_OFFER,
            sentAt = Instant.parse("2026-12-16T12:00:00Z"),
            deviceId = "device-001",
            payload = JsonObject().apply { addProperty("taskId", "task-001") }
        )

        val decoded = TransportEnvelopeJsonCodec.decode(TransportEnvelopeJsonCodec.encode(envelope))

        assertEquals(envelope.protocolVersion, decoded.protocolVersion)
        assertEquals(envelope.messageId, decoded.messageId)
        assertEquals(envelope.type, decoded.type)
        assertEquals(envelope.sentAt, decoded.sentAt)
        assertEquals(envelope.deviceId, decoded.deviceId)
        assertEquals(envelope.payload, decoded.payload)
    }

    @Test
    fun rejectsUnknownMessageType() {
        val json = validJson().replace("task.offer", "run.shell")
        assertThrows(IllegalArgumentException::class.java) {
            TransportEnvelopeJsonCodec.decode(json)
        }
    }

    @Test
    fun rejectsUnknownEnvelopeField() {
        val json = validJson().replace("\"payload\"", "\"unexpected\":true,\"payload\"")
        assertThrows(IllegalArgumentException::class.java) {
            TransportEnvelopeJsonCodec.decode(json)
        }
    }

    @Test
    fun rejectsUnsupportedProtocolVersion() {
        val json = validJson().replace("\"protocolVersion\": 1", "\"protocolVersion\": 2")
        assertThrows(IllegalArgumentException::class.java) {
            TransportEnvelopeJsonCodec.decode(json)
        }
    }

    @Test
    fun rejectsInvalidTimestamp() {
        val json = validJson().replace("2026-12-16T12:00:00Z", "yesterday")
        assertThrows(IllegalArgumentException::class.java) {
            TransportEnvelopeJsonCodec.decode(json)
        }
    }

    @Test
    fun rejectsOversizedPayload() {
        val json = validJson().replace("\"task-001\"", "\"" + "x".repeat(65_536) + "\"")
        assertThrows(IllegalArgumentException::class.java) {
            TransportEnvelopeJsonCodec.decode(json)
        }
    }

    private fun validJson() = """
        {
          "protocolVersion": 1,
          "messageId": "msg-001",
          "type": "task.offer",
          "sentAt": "2026-12-16T12:00:00Z",
          "deviceId": "device-001",
          "payload": {"taskId": "task-001"}
        }
    """.trimIndent()
}
