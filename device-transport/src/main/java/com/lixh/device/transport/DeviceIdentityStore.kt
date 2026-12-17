package com.lixh.device.transport

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec

data class DeviceIdentity(
    val deviceId: String,
    val publicKeyBase64: String,
    val algorithm: String = SIGNING_ALGORITHM
) {
    companion object {
        const val SIGNING_ALGORITHM = "ECDSA_P256_SHA256_DER"
    }
}

class DeviceIdentityException(val code: String, message: String) : IllegalStateException(message)

/** Private-key operations stay behind this boundary; private key bytes are never exported. */
interface DeviceSigningKeyStore {
    fun loadKeyPair(): KeyPair?
    fun createKeyPair(): KeyPair
    fun deleteKeyPair()
    fun sign(data: ByteArray): ByteArray
}

class AndroidKeystoreDeviceSigningKeyStore : DeviceSigningKeyStore {
    override fun loadKeyPair(): KeyPair? {
        val keyStore = loadKeyStore()
        val certificate = keyStore.getCertificate(KEY_ALIAS) ?: return null
        val privateKey = keyStore.getKey(KEY_ALIAS, null) as? PrivateKey ?: return null
        return KeyPair(certificate.publicKey, privateKey)
    }

    override fun createKeyPair(): KeyPair {
        deleteKeyPair()
        val generator = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_EC,
            ANDROID_KEYSTORE
        )
        generator.initialize(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec(EC_CURVE))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKeyPair()
    }

    override fun deleteKeyPair() {
        val keyStore = loadKeyStore()
        if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
    }

    override fun sign(data: ByteArray): ByteArray {
        require(data.isNotEmpty() && data.size <= MAX_SIGNED_CHALLENGE_BYTES) {
            "Signing challenge size is invalid."
        }
        val keyPair = loadKeyPair()
            ?: throw DeviceIdentityException("identity_key_missing", "Device signing key is unavailable.")
        return Signature.getInstance(SIGNATURE_ALGORITHM).run {
            initSign(keyPair.private)
            update(data)
            sign()
        }
    }

    private fun loadKeyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "com.lixh.device.transport.identity.v1"
        private const val EC_CURVE = "secp256r1"
        private const val SIGNATURE_ALGORITHM = "SHA256withECDSA"
        private const val MAX_SIGNED_CHALLENGE_BYTES = 4_096
    }
}

/**
 * Creates a local pending identity only when explicitly requested by the user.
 * It does not imply server enrollment or grant permission to receive remote tasks.
 */
class DeviceIdentityStore(
    context: Context,
    private val signingKeys: DeviceSigningKeyStore = AndroidKeystoreDeviceSigningKeyStore(),
    private val deviceIdGenerator: () -> String = ::generateDeviceId
) {
    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun getPendingIdentity(): DeviceIdentity? {
        val deviceId = preferences.getString(KEY_DEVICE_ID, null) ?: return null
        val keyPair = signingKeys.loadKeyPair()
            ?: throw DeviceIdentityException(
                "identity_key_missing",
                "Stored device identity has no matching Android Keystore key; re-enrollment is required."
            )
        return keyPair.toIdentity(deviceId)
    }

    @Synchronized
    fun createPendingIdentity(): DeviceIdentity {
        preferences.getString(KEY_DEVICE_ID, null)?.let { return requireExistingIdentity(it) }

        val deviceId = deviceIdGenerator()
        if (!DEVICE_ID_PATTERN.matches(deviceId)) {
            throw DeviceIdentityException("invalid_device_id", "Generated device identity is invalid.")
        }

        val keyPair = try {
            signingKeys.createKeyPair()
        } catch (_: Exception) {
            throw DeviceIdentityException("identity_key_creation_failed", "Unable to create device signing key.")
        }

        val saved = preferences.edit().putString(KEY_DEVICE_ID, deviceId).commit()
        if (!saved) {
            signingKeys.deleteKeyPair()
            throw DeviceIdentityException("identity_persistence_failed", "Unable to persist device identity.")
        }
        return keyPair.toIdentity(deviceId)
    }

    @Synchronized
    fun signChallenge(challenge: ByteArray): ByteArray {
        if (preferences.getString(KEY_DEVICE_ID, null) == null) {
            throw DeviceIdentityException("identity_not_created", "Create a local device identity first.")
        }
        if (challenge.isEmpty() || challenge.size > MAX_SIGNED_CHALLENGE_BYTES) {
            throw DeviceIdentityException("invalid_challenge", "Signing challenge size is invalid.")
        }
        return try {
            signingKeys.sign(challenge)
        } catch (error: DeviceIdentityException) {
            throw error
        } catch (_: Exception) {
            throw DeviceIdentityException("identity_sign_failed", "Unable to sign device challenge.")
        }
    }

    @Synchronized
    fun clearPendingIdentity() {
        signingKeys.deleteKeyPair()
        if (!preferences.edit().remove(KEY_DEVICE_ID).commit()) {
            throw DeviceIdentityException("identity_clear_failed", "Unable to clear local device identity.")
        }
    }

    private fun requireExistingIdentity(deviceId: String): DeviceIdentity =
        getPendingIdentity()
            ?: throw DeviceIdentityException("identity_not_created", "Device identity is unavailable.")

    private fun KeyPair.toIdentity(deviceId: String): DeviceIdentity =
        DeviceIdentity(
            deviceId = deviceId,
            publicKeyBase64 = Base64.encodeToString(public.encoded, Base64.NO_WRAP)
        )

    companion object {
        private const val PREFERENCES_NAME = "lixh_device_identity"
        private const val KEY_DEVICE_ID = "device_id"
        private const val MAX_SIGNED_CHALLENGE_BYTES = 4_096
        private val DEVICE_ID_PATTERN = Regex("[A-Za-z0-9_-]{20,64}")

        private fun generateDeviceId(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return Base64.encodeToString(
                bytes,
                Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
            )
        }
    }
}
