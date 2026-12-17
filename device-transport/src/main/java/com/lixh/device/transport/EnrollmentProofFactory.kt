package com.lixh.device.transport

import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant
import java.util.Base64

data class EnrollmentChallenge(
    val challengeId: String,
    val deviceId: String,
    val organizationId: String,
    val organizationDisplayName: String,
    val nonceBase64Url: String,
    val expiresAt: Instant
)

data class EnrollmentProof(
    val challengeId: String,
    val deviceId: String,
    val organizationId: String,
    val publicKeyBase64: String,
    val signingAlgorithm: String,
    val signatureBase64Url: String,
    val expiresAt: Instant
)

class EnrollmentChallengeException(val code: String, message: String) :
    IllegalArgumentException(message)

/**
 * Creates a proof-of-possession payload from a server challenge.
 * The caller must obtain explicit local user confirmation before invoking this factory.
 */
class EnrollmentProofFactory(
    private val sign: (ByteArray) -> ByteArray,
    private val clock: () -> Instant = Instant::now
) {
    fun create(
        challenge: EnrollmentChallenge,
        identity: DeviceIdentity,
        userConfirmedOrganization: Boolean
    ): EnrollmentProof {
        if (!userConfirmedOrganization) {
            throw EnrollmentChallengeException(
                "user_confirmation_required",
                "Local user confirmation is required before signing an enrollment challenge."
            )
        }
        val now = clock()
        validate(challenge, identity, now)
        val canonicalPayload = canonicalChallengePayload(challenge)
        val signature = try {
            sign(canonicalPayload)
        } catch (_: Exception) {
            throw EnrollmentChallengeException(
                "device_proof_failed",
                "Unable to sign the enrollment challenge."
            )
        }
        if (signature.isEmpty() || signature.size > MAX_SIGNATURE_BYTES) {
            throw EnrollmentChallengeException(
                "invalid_device_signature",
                "Device signature is empty or too large."
            )
        }
        return EnrollmentProof(
            challengeId = challenge.challengeId,
            deviceId = identity.deviceId,
            organizationId = challenge.organizationId,
            publicKeyBase64 = identity.publicKeyBase64,
            signingAlgorithm = identity.algorithm,
            signatureBase64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(signature),
            expiresAt = challenge.expiresAt
        )
    }

    fun canonicalChallengePayload(challenge: EnrollmentChallenge): ByteArray =
        listOf(
            DOMAIN_SEPARATOR,
            challenge.challengeId,
            challenge.deviceId,
            challenge.organizationId,
            challenge.nonceBase64Url,
            challenge.expiresAt.toString()
        ).joinToString("\n").toByteArray(StandardCharsets.UTF_8)

    private fun validate(
        challenge: EnrollmentChallenge,
        identity: DeviceIdentity,
        now: Instant
    ) {
        if (!IDENTIFIER_PATTERN.matches(challenge.challengeId)) {
            throw EnrollmentChallengeException("invalid_challenge_id", "Enrollment challenge ID is invalid.")
        }
        if (challenge.deviceId != identity.deviceId) {
            throw EnrollmentChallengeException("device_mismatch", "Enrollment challenge targets another device.")
        }
        if (!IDENTIFIER_PATTERN.matches(challenge.organizationId)) {
            throw EnrollmentChallengeException("invalid_organization_id", "Organization ID is invalid.")
        }
        if (challenge.organizationDisplayName.isBlank() ||
            challenge.organizationDisplayName.length > MAX_ORGANIZATION_NAME_LENGTH
        ) {
            throw EnrollmentChallengeException("invalid_organization_name", "Organization display name is invalid.")
        }
        if (!challenge.expiresAt.isAfter(now)) {
            throw EnrollmentChallengeException("challenge_expired", "Enrollment challenge has expired.")
        }
        if (challenge.expiresAt.isAfter(now.plus(MAX_CHALLENGE_LIFETIME))) {
            throw EnrollmentChallengeException(
                "challenge_lifetime_exceeded",
                "Enrollment challenge lifetime exceeds the permitted window."
            )
        }
        val nonce = try {
            Base64.getUrlDecoder().decode(challenge.nonceBase64Url)
        } catch (_: Exception) {
            throw EnrollmentChallengeException("invalid_challenge_nonce", "Enrollment challenge nonce is invalid.")
        }
        if (nonce.size !in MIN_NONCE_BYTES..MAX_NONCE_BYTES ||
            Base64.getUrlEncoder().withoutPadding().encodeToString(nonce) != challenge.nonceBase64Url
        ) {
            throw EnrollmentChallengeException("invalid_challenge_nonce", "Enrollment challenge nonce is invalid.")
        }
        if (identity.publicKeyBase64.isBlank() ||
            identity.publicKeyBase64.length > MAX_PUBLIC_KEY_LENGTH ||
            identity.algorithm != DeviceIdentity.SIGNING_ALGORITHM
        ) {
            throw EnrollmentChallengeException("invalid_device_identity", "Device signing identity is invalid.")
        }
    }

    companion object {
        private const val DOMAIN_SEPARATOR = "LIXH-DEVICE-ENROLLMENT-V1"
        private const val MIN_NONCE_BYTES = 16
        private const val MAX_NONCE_BYTES = 64
        private const val MAX_SIGNATURE_BYTES = 256
        private const val MAX_PUBLIC_KEY_LENGTH = 4_096
        private const val MAX_ORGANIZATION_NAME_LENGTH = 128
        private val MAX_CHALLENGE_LIFETIME = Duration.ofMinutes(5)
        private val IDENTIFIER_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
    }
}
