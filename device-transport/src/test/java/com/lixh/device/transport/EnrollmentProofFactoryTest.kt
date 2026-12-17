package com.lixh.device.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Base64

class EnrollmentProofFactoryTest {
    private val now = Instant.parse("2026-12-17T10:00:00Z")
    private val identity = DeviceIdentity(
        deviceId = "Abcdefghijklmnopqrstuv",
        publicKeyBase64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE"
    )
    private val challenge = EnrollmentChallenge(
        challengeId = "challenge-001",
        deviceId = identity.deviceId,
        organizationId = "org-001",
        organizationDisplayName = "Example Organization",
        nonceBase64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { it.toByte() }),
        expiresAt = now.plusSeconds(240)
    )

    @Test
    fun createsProofBoundToDeviceOrganizationAndServerNonce() {
        var signedPayload: ByteArray? = null
        val signatureBytes = byteArrayOf(1, 2, 3, 4)
        val factory = EnrollmentProofFactory(
            sign = { bytes ->
                signedPayload = bytes
                signatureBytes
            },
            clock = { now }
        )

        val proof = factory.create(challenge, identity, userConfirmedOrganization = true)

        assertEquals(challenge.challengeId, proof.challengeId)
        assertEquals(identity.deviceId, proof.deviceId)
        assertEquals(challenge.organizationId, proof.organizationId)
        assertEquals(identity.publicKeyBase64, proof.publicKeyBase64)
        assertEquals(identity.algorithm, proof.signingAlgorithm)
        assertEquals(
            Base64.getUrlEncoder().withoutPadding().encodeToString(signatureBytes),
            proof.signatureBase64Url
        )
        val canonical = signedPayload!!.toString(Charsets.UTF_8)
        assertTrue(canonical.startsWith("LIXH-DEVICE-ENROLLMENT-V1\n"))
        assertTrue(canonical.contains("\n" + identity.deviceId + "\n" + challenge.organizationId + "\n"))
        assertTrue(canonical.endsWith(challenge.expiresAt.toString()))
    }

    @Test
    fun requiresExplicitUserConfirmationBeforeSigning() {
        var signCalls = 0
        val factory = EnrollmentProofFactory({ signCalls++; byteArrayOf(1) }) { now }

        val error = assertThrows(EnrollmentChallengeException::class.java) {
            factory.create(challenge, identity, userConfirmedOrganization = false)
        }

        assertEquals("user_confirmation_required", error.code)
        assertEquals(0, signCalls)
    }

    @Test
    fun rejectsChallengeForAnotherDeviceBeforeSigning() {
        var signCalls = 0
        val factory = EnrollmentProofFactory({ signCalls++; byteArrayOf(1) }) { now }

        val error = assertThrows(EnrollmentChallengeException::class.java) {
            factory.create(challenge.copy(deviceId = "other-device"), identity, userConfirmedOrganization = true)
        }

        assertEquals("device_mismatch", error.code)
        assertEquals(0, signCalls)
    }

    @Test
    fun rejectsExpiredAndOverlongChallenges() {
        val factory = EnrollmentProofFactory({ byteArrayOf(1) }) { now }

        val expired = assertThrows(EnrollmentChallengeException::class.java) {
            factory.create(challenge.copy(expiresAt = now), identity, userConfirmedOrganization = true)
        }
        assertEquals("challenge_expired", expired.code)

        val tooLong = assertThrows(EnrollmentChallengeException::class.java) {
            factory.create(challenge.copy(expiresAt = now.plusSeconds(301)), identity, userConfirmedOrganization = true)
        }
        assertEquals("challenge_lifetime_exceeded", tooLong.code)
    }

    @Test
    fun rejectsMalformedOrShortNonce() {
        val factory = EnrollmentProofFactory({ byteArrayOf(1) }) { now }

        val error = assertThrows(EnrollmentChallengeException::class.java) {
            factory.create(challenge.copy(nonceBase64Url = "short"), identity, userConfirmedOrganization = true)
        }

        assertEquals("invalid_challenge_nonce", error.code)
    }

    @Test
    fun mapsSigningFailureToStableErrorCode() {
        val factory = EnrollmentProofFactory({ throw IllegalStateException("private detail") }) { now }

        val error = assertThrows(EnrollmentChallengeException::class.java) {
            factory.create(challenge, identity, userConfirmedOrganization = true)
        }

        assertEquals("device_proof_failed", error.code)
    }
}
