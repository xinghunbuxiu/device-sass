package com.lixh.device.transport

import com.google.gson.JsonObject
import java.time.Instant

enum class TransportMessageType(val wireName: String) {
    TASK_OFFER("task.offer"),
    TASK_RECEIVED("task.received"),
    TASK_ACCEPTED("task.accepted"),
    TASK_REJECTED("task.rejected"),
    TASK_STARTED("task.started"),
    TASK_COMPLETED("task.completed"),
    TASK_CANCEL("task.cancel"),
    TASK_CANCELLED("task.cancelled"),
    TASK_FAILED("task.failed"),
    HEARTBEAT("heartbeat"),
    HEARTBEAT_ACK("heartbeat.ack"),
    EVENT_ACK("event.ack"),
    ARTIFACT_AUTHORIZE("artifact.authorize"),
    ARTIFACT_UPLOADED("artifact.uploaded");

    companion object {
        fun fromWireName(value: String): TransportMessageType =
            entries.firstOrNull { it.wireName == value }
                ?: throw IllegalArgumentException("Unsupported transport message type.")
    }
}

data class TransportEnvelope(
    val protocolVersion: Int,
    val messageId: String,
    val type: TransportMessageType,
    val sentAt: Instant,
    val deviceId: String,
    val payload: JsonObject
) {
    init {
        require(protocolVersion == CURRENT_PROTOCOL_VERSION) {
            "Unsupported transport protocol version."
        }
        require(IDENTIFIER_PATTERN.matches(messageId)) { "Invalid transport message ID." }
        require(IDENTIFIER_PATTERN.matches(deviceId)) { "Invalid device ID." }
    }

    companion object {
        const val CURRENT_PROTOCOL_VERSION = 1
        private val IDENTIFIER_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
    }
}
