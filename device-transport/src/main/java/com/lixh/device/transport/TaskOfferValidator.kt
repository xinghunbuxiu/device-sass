package com.lixh.device.transport

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.lixh.device.task.TaskScript
import com.lixh.device.task.TaskScriptJsonCodec
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant

data class ValidatedTaskOffer(
    val taskId: String,
    val deviceId: String,
    val expiresAt: Instant,
    val maxRuntimeMs: Long,
    val script: TaskScript,
    val canonicalPayload: String,
    val payloadSha256: String
)

class TaskOfferValidationException(val code: String, message: String) :
    IllegalArgumentException(message)

/** Strictly validates an untrusted task.offer before it enters the durable inbox. */
class TaskOfferValidator(
    private val enrolledDeviceId: String,
    private val clock: () -> Instant = Instant::now
) {
    init {
        require(IDENTIFIER_PATTERN.matches(enrolledDeviceId)) { "Invalid enrolled device ID." }
    }

    fun validate(payload: JsonObject, allowExpired: Boolean = false): ValidatedTaskOffer {
        try {
            require(payload.keySet().all { it in OFFER_FIELDS }) {
                "Task offer contains unsupported fields."
            }
            val taskId = requiredString(payload, "taskId")
            val deviceId = requiredString(payload, "deviceId")
            val expiryText = requiredString(payload, "expiresAt")
            val runtime = requiredLong(payload, "maxRuntimeMs")
            val scriptValue = payload.get("script")
            require(scriptValue != null && scriptValue.isJsonObject) {
                "Task script must be an object."
            }
            require(IDENTIFIER_PATTERN.matches(taskId)) { "Invalid task ID." }
            require(deviceId == enrolledDeviceId) { "Task is addressed to another device." }
            require(runtime in MIN_RUNTIME_MS..MAX_RUNTIME_MS) {
                "Task runtime limit is outside the permitted range."
            }
            val now = clock()
            val expiry = try {
                Instant.parse(expiryText)
            } catch (_: Exception) {
                throw TaskOfferValidationException("invalid_expiry", "Task expiry timestamp is invalid.")
            }
            require(allowExpired || expiry.isAfter(now)) { "Task offer has expired." }
            if (expiry.isAfter(now)) {
                require(!expiry.isAfter(now.plus(MAX_OFFER_LIFETIME))) {
                    "Task offer expiry is too far in the future."
                }
            }
            val script = TaskScriptJsonCodec.decode(scriptValue.asJsonObject.toString())
            val canonical = canonicalize(payload).toString()
            require(canonical.toByteArray(StandardCharsets.UTF_8).size <= MAX_OFFER_BYTES) {
                "Task offer payload is too large."
            }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            return ValidatedTaskOffer(taskId, deviceId, expiry, runtime, script, canonical, digest)
        } catch (error: TaskOfferValidationException) {
            throw error
        } catch (error: Exception) {
            val message = error.message ?: "Task offer is invalid."
            val code = when {
                message.contains("another device") -> "device_mismatch"
                message.contains("expired") -> "task_expired"
                message.contains("runtime") -> "invalid_runtime_limit"
                message.contains("script") || message.contains("schema") || message.contains("step") ->
                    "invalid_task_script"
                else -> "invalid_task_offer"
            }
            throw TaskOfferValidationException(code, message)
        }
    }

    private fun canonicalize(value: JsonElement): JsonElement = when {
        value.isJsonObject -> JsonObject().apply {
            value.asJsonObject.entrySet().sortedBy { it.key }.forEach { (key, child) ->
                add(key, canonicalize(child))
            }
        }
        value.isJsonArray -> JsonArray().apply {
            value.asJsonArray.forEach { add(canonicalize(it)) }
        }
        value.isJsonPrimitive -> value.asJsonPrimitive.deepCopy()
        else -> throw IllegalArgumentException("Task offer contains an invalid JSON value.")
    }

    private fun requiredString(value: JsonObject, key: String): String {
        val element = value.get(key)
        require(element != null && element.isJsonPrimitive && element.asJsonPrimitive.isString) {
            "Required field '$key' is missing or invalid."
        }
        return element.asString
    }

    private fun requiredLong(value: JsonObject, key: String): Long {
        val element = value.get(key)
        require(element != null && element.isJsonPrimitive && element.asJsonPrimitive.isNumber) {
            "Required field '$key' is missing or invalid."
        }
        return element.asString.toLongOrNull()
            ?: throw IllegalArgumentException("Field '$key' must be an integer.")
    }

    companion object {
        const val MIN_RUNTIME_MS = 1_000L
        const val MAX_RUNTIME_MS = 1_800_000L
        private const val MAX_OFFER_BYTES = 65_536
        private val MAX_OFFER_LIFETIME: Duration = Duration.ofHours(24)
        private val IDENTIFIER_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
        private val OFFER_FIELDS = setOf("taskId", "deviceId", "expiresAt", "maxRuntimeMs", "script")
    }
}
