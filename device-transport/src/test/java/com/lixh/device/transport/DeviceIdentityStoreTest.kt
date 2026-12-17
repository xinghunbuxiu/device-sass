package com.lixh.device.transport

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeviceIdentityStoreTest {
    private lateinit var context: Context
    private lateinit var keys: FakeSigningKeyStore

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteSharedPreferences("lixh_device_identity")
        keys = FakeSigningKeyStore()
    }

    @Test
    fun doesNotCreateIdentityUntilExplicitRequest() {
        val store = DeviceIdentityStore(context, keys) { "Abcdefghijklmnopqrstuv" }

        assertNull(store.getPendingIdentity())
        assertEquals(0, keys.createCalls)
    }

    @Test
    fun createsStablePendingIdentityAndSignsChallenge() {
        val store = DeviceIdentityStore(context, keys) { "Abcdefghijklmnopqrstuv" }
        val created = store.createPendingIdentity()

        val reloaded = DeviceIdentityStore(context, keys).getPendingIdentity()

        assertNotNull(reloaded)
        assertEquals(created, reloaded)
        assertEquals("ECDSA_P256_SHA256_DER", created.algorithm)
        assertEquals(1, keys.createCalls)

        val challenge = "lixh-enrollment-challenge".toByteArray()
        val signature = store.signChallenge(challenge)
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(keys.keyPair!!.public)
        verifier.update(challenge)
        assertTrue(verifier.verify(signature))
    }

    @Test
    fun failsClosedWhenPersistedIdentityHasNoMatchingKey() {
        val store = DeviceIdentityStore(context, keys) { "Abcdefghijklmnopqrstuv" }
        store.createPendingIdentity()
        keys.deleteKeyPair()

        val error = assertThrows(DeviceIdentityException::class.java) {
            DeviceIdentityStore(context, keys).getPendingIdentity()
        }
        assertEquals("identity_key_missing", error.code)
    }

    @Test
    fun clearingIdentityDeletesKeyAndLocalIdentifier() {
        val store = DeviceIdentityStore(context, keys) { "Abcdefghijklmnopqrstuv" }
        store.createPendingIdentity()

        store.clearPendingIdentity()

        assertNull(store.getPendingIdentity())
        assertNull(keys.keyPair)
    }

    @Test
    fun rejectsInvalidGeneratedIdentifierWithoutLeavingAnOrphanKey() {
        val store = DeviceIdentityStore(context, keys) { "not a valid id" }

        val error = assertThrows(DeviceIdentityException::class.java) {
            store.createPendingIdentity()
        }

        assertEquals("invalid_device_id", error.code)
        assertNull(keys.keyPair)
    }

    private class FakeSigningKeyStore : DeviceSigningKeyStore {
        var keyPair: KeyPair? = null
            private set
        var createCalls = 0

        override fun loadKeyPair(): KeyPair? = keyPair

        override fun createKeyPair(): KeyPair {
            createCalls++
            val generator = KeyPairGenerator.getInstance("EC")
            generator.initialize(256)
            return generator.generateKeyPair().also { keyPair = it }
        }

        override fun deleteKeyPair() {
            keyPair = null
        }

        override fun sign(data: ByteArray): ByteArray {
            val privateKey = keyPair?.private ?: throw DeviceIdentityException(
                "identity_key_missing", "Missing fake signing key."
            )
            return Signature.getInstance("SHA256withECDSA").run {
                initSign(privateKey)
                update(data)
                sign()
            }
        }
    }
}
