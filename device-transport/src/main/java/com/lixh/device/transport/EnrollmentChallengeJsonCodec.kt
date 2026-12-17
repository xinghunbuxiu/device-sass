package com.lixh.device.transport

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.charset.StandardCharsets
import java.time.Instant

class EnrollmentChallengeCodecException(val code: String, message: String) :
    IllegalArgumentException(message)

/** Strict, size-bounded JSON boundary for untrusted enrollment challenges and local proofs. */
object EnrollmentChallengeJsonCodec {
    private const val MAX_JSON_BYTES = 8_192
    private val CHALLENGE_FIELDS = setOf(
        "challengeId", "deviceId", "organizationId",
        "organizationDisplayName", "nonce", "expiresAt"
    )

    fun decodeChallenge(json: String): EnrollmentChallenge {
        if (json.toByteArray(StandardCharsets.UTF_8).size > MAX_JSON_BYTES) {
            throw EnrollmentChallengeCodecException(
                "enrollment_payload_too_large",
                "Enrollment challenge payload exceeds the permitted size."
            )
        }
        val root = try {
            JsonParser.parseString(json)
        } catch (_: Exception) {
            throw EnrollmentChallengeCodecException(
                "invalid_enrollment_json",
                "Enrollment challenge JSON is invalid."
            )
        }
        if (!root.isJsonObject) {
            throw EnrollmentChallengeCodecException(
                "invalid_enrollment_json",
                "Enrollment challenge must be a JSON object."
            )
        }
        val value = root.asJsonObject
        if (value.keySet() != CHALLENGE_FIELDS) {
            throw EnrollmentChallengeCodecException(
                "invalid_enrollment_schema",
                "Enrollment challenge fields do not match the protocol schema."
            )
        }
        val expiryText = requiredString(value, "expiresAt")
        val expiresAt = try {
            Instant.parse(expiryText)
        } catch (_: Exception) {
            throw EnrollmentChallengeCodecException(
                "invalid_enrollment_expiry",
                "Enrollment challenge expiry is invalid."
            )
        }
        return EnrollmentChallenge(
            challengeId = requiredString(value, "challengeId"),
            deviceId = requiredString(value, "deviceId"),
            organizationId = requiredString(value, "organizationId"),
            organizationDisplayName = requiredString(value, "organizationDisplayName"),
            nonceBase64Url = requiredString(value, "nonce"),
            expiresAt = expiresAt
        )
    }

    fun encodeProof(proof: EnrollmentProof): String {
        val json = JsonObject().apply {
            addProperty("challengeId", proof.challengeId)
            addProperty("deviceId", proof.deviceId)
            addProperty("organizationId", proof.organizationId)
            addProperty("publicKey", proof.publicKeyBase64)
            addProperty("signingAlgorithm", proof.signingAlgorithm)
            addProperty("signature", proof.signatureBase64Url)
            addProperty("expiresAt", proof.expiresAt.toString())
        }.toString()
        if (json.toByteArray(StandardCharsets.UTF_8).size > MAX_JSON_BYTES) {
            throw EnrollmentChallengeCodecException(
                "enrollment_payload_too_large",
                "Enrollment proof payload exceeds the permitted size."
            )
        }
        return json
    }

    private fun requiredString(value: JsonObject, field: String): String {
        val element = value.get(field)
        if (element == null || !element.isJsonPrimitive || !element.asJsonPrimitive.isString) {
            throw EnrollmentChallengeCodecException(
                "invalid_enrollment_schema",
                "Enrollment challenge field '$field' is missing or invalid."
            )
        }
        return element.asString
    }
}
