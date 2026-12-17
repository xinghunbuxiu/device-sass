package com.lixh.device.transport

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant

class EnrollmentChallengeJsonCodecTest {
    private val validJson = """{"challengeId":"challenge-001","deviceId":"device-001","organizationId":"org-001","organizationDisplayName":"Example Org","nonce":"AAAAAAAAAAAAAAAAAAAAAA","expiresAt":"2026-12-17T10:04:00Z"}"""

    @Test
    fun decodesStrictChallengePayload() {
        val challenge = EnrollmentChallengeJsonCodec.decodeChallenge(validJson)

        assertEquals("challenge-001", challenge.challengeId)
        assertEquals("device-001", challenge.deviceId)
        assertEquals("org-001", challenge.organizationId)
        assertEquals("Example Org", challenge.organizationDisplayName)
        assertEquals(Instant.parse("2026-12-17T10:04:00Z"), challenge.expiresAt)
    }

    @Test
    fun rejectsUnknownFieldsAndWrongFieldTypes() {
        val unknown = validJson.dropLast(1) + ",\"unexpected\":true}"
        val unknownError = assertThrows(EnrollmentChallengeCodecException::class.java) {
            EnrollmentChallengeJsonCodec.decodeChallenge(unknown)
        }
        assertEquals("invalid_enrollment_schema", unknownError.code)

        val wrongType = validJson.replace(
            "\"deviceId\":\"device-001\"",
            "\"deviceId\":123"
        )
        val typeError = assertThrows(EnrollmentChallengeCodecException::class.java) {
            EnrollmentChallengeJsonCodec.decodeChallenge(wrongType)
        }
        assertEquals("invalid_enrollment_schema", typeError.code)
    }

    @Test
    fun rejectsInvalidJsonExpiryAndOversizedPayload() {
        val invalidJson = assertThrows(EnrollmentChallengeCodecException::class.java) {
            EnrollmentChallengeJsonCodec.decodeChallenge("[]")
        }
        assertEquals("invalid_enrollment_json", invalidJson.code)

        val invalidExpiry = validJson.replace("2026-12-17T10:04:00Z", "tomorrow")
        val expiryError = assertThrows(EnrollmentChallengeCodecException::class.java) {
            EnrollmentChallengeJsonCodec.decodeChallenge(invalidExpiry)
        }
        assertEquals("invalid_enrollment_expiry", expiryError.code)

        val oversized = validJson.dropLast(1) + ",\"padding\":\"" + "x".repeat(9_000) + "\"}"
        val sizeError = assertThrows(EnrollmentChallengeCodecException::class.java) {
            EnrollmentChallengeJsonCodec.decodeChallenge(oversized)
        }
        assertEquals("enrollment_payload_too_large", sizeError.code)
    }

    @Test
    fun encodesProofUsingExplicitFieldNames() {
        val proof = EnrollmentProof(
            challengeId = "challenge-001",
            deviceId = "device-001",
            organizationId = "org-001",
            publicKeyBase64 = "public-key",
            signingAlgorithm = DeviceIdentity.SIGNING_ALGORITHM,
            signatureBase64Url = "signature",
            expiresAt = Instant.parse("2026-12-17T10:04:00Z")
        )

        val encoded = EnrollmentChallengeJsonCodec.encodeProof(proof)
        val json = JsonParser.parseString(encoded).asJsonObject

        assertEquals("challenge-001", json.get("challengeId").asString)
        assertEquals("device-001", json.get("deviceId").asString)
        assertEquals("public-key", json.get("publicKey").asString)
        assertEquals(DeviceIdentity.SIGNING_ALGORITHM, json.get("signingAlgorithm").asString)
        assertEquals("signature", json.get("signature").asString)
    }
}
