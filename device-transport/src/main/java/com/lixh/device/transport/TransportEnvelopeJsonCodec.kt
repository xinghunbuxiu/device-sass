package com.lixh.device.transport

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.Instant
import java.time.format.DateTimeParseException

object TransportEnvelopeJsonCodec {
    private const val MAX_PAYLOAD_BYTES = 65_536
    private val ALLOWED_FIELDS = setOf(
        "protocolVersion", "messageId", "type", "sentAt", "deviceId", "payload"
    )

    fun decode(json: String): TransportEnvelope {
        require(json.toByteArray(Charsets.UTF_8).size <= MAX_PAYLOAD_BYTES) {
            "Transport message exceeds the size limit."
        }

        val root = try {
            JsonParser.parseString(json)
        } catch (_: Exception) {
            throw IllegalArgumentException("Transport message JSON is malformed.")
        }
        require(root.isJsonObject) { "Transport message must be a JSON object." }

        val value = root.asJsonObject
        require(value.keySet().all { it in ALLOWED_FIELDS }) {
            "Transport message contains unsupported fields."
        }

        val version = value.requiredInt("protocolVersion")
        val messageId = value.requiredString("messageId")
        val type = TransportMessageType.fromWireName(value.requiredString("type"))
        val sentAt = try {
            Instant.parse(value.requiredString("sentAt"))
        } catch (_: DateTimeParseException) {
            throw IllegalArgumentException("Transport sentAt must be an ISO-8601 UTC timestamp.")
        }
        val deviceId = value.requiredString("deviceId")
        val payloadElement = value.get("payload")
        require(payloadElement != null && payloadElement.isJsonObject) {
            "Transport payload must be a JSON object."
        }

        return TransportEnvelope(
            protocolVersion = version,
            messageId = messageId,
            type = type,
            sentAt = sentAt,
            deviceId = deviceId,
            payload = payloadElement.asJsonObject.deepCopy()
        )
    }

    fun encode(envelope: TransportEnvelope): String {
        val root = JsonObject().apply {
            addProperty("protocolVersion", envelope.protocolVersion)
            addProperty("messageId", envelope.messageId)
            addProperty("type", envelope.type.wireName)
            addProperty("sentAt", envelope.sentAt.toString())
            addProperty("deviceId", envelope.deviceId)
            add("payload", envelope.payload.deepCopy())
        }
        val encoded = root.toString()
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_PAYLOAD_BYTES) {
            "Transport message exceeds the size limit."
        }
        return encoded
    }

    private fun JsonObject.requiredString(name: String): String {
        val element = get(name)
        require(element != null && element.isJsonPrimitive && element.asJsonPrimitive.isString) {
            "Required string field '$name' is missing or invalid."
        }
        return element.asString
    }

    private fun JsonObject.requiredInt(name: String): Int {
        val element = get(name)
        require(element != null && element.isJsonPrimitive && element.asJsonPrimitive.isNumber) {
            "Required integer field '$name' is missing or invalid."
        }
        val number = element.asString.toIntOrNull()
        require(number != null) { "Field '$name' must be an integer." }
        return number
    }
}
