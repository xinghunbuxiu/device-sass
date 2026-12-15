package com.lixh.device.capability

import org.junit.Assert.assertEquals
import org.junit.Test

class CapabilityRegistryTest {
    @Test
    fun snapshotIsSortedAndReflectsProviderState() {
        val registry = CapabilityRegistry(
            listOf(
                FakeProvider("shizuku", CapabilityState.UNAVAILABLE),
                FakeProvider("accessibility", CapabilityState.REQUIRES_USER_ACTION)
            )
        )

        val snapshot = registry.snapshot()

        assertEquals(
            listOf("accessibility", "shizuku"),
            snapshot.capabilities.map { it.id.value }
        )
        assertEquals(
            CapabilityState.REQUIRES_USER_ACTION,
            snapshot.find(CapabilityId("accessibility"))?.state
        )
    }

    @Test
    fun providerExceptionBecomesSafeErrorState() {
        val provider = object : CapabilityProvider {
            override val capabilityId = CapabilityId("accessibility")
            override val providerId = "android.accessibility"
            override fun inspect(): CapabilityState {
                throw IllegalStateException("sensitive implementation detail")
            }
        }

        val descriptor = CapabilityRegistry(listOf(provider)).snapshot().capabilities.single()

        assertEquals(CapabilityState.ERROR, descriptor.state)
        assertEquals("provider_inspection_failed", descriptor.reasonCode)
    }

    @Test
    fun reasonCodeExceptionBecomesSafeErrorState() {
        val provider = object : CapabilityProvider {
            override val capabilityId = CapabilityId("accessibility")
            override val providerId = "android.accessibility"
            override fun inspect() = CapabilityState.AVAILABLE
            override fun reasonCode(state: CapabilityState): String? {
                throw IllegalStateException("sensitive reason detail")
            }
        }

        val descriptor = CapabilityRegistry(listOf(provider)).snapshot().capabilities.single()

        assertEquals(CapabilityState.ERROR, descriptor.state)
        assertEquals("provider_reason_code_failed", descriptor.reasonCode)
    }

    @Test
    fun blankReasonCodeBecomesSafeErrorState() {
        val provider = object : CapabilityProvider {
            override val capabilityId = CapabilityId("accessibility")
            override val providerId = "android.accessibility"
            override fun inspect() = CapabilityState.AVAILABLE
            override fun reasonCode(state: CapabilityState) = " "
        }

        val descriptor = CapabilityRegistry(listOf(provider)).snapshot().capabilities.single()

        assertEquals(CapabilityState.ERROR, descriptor.state)
        assertEquals("provider_reason_code_invalid", descriptor.reasonCode)
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateProviderIdsAreRejected() {
        CapabilityRegistry(
            listOf(
                FakeProvider("accessibility", CapabilityState.AVAILABLE),
                FakeProvider("accessibility", CapabilityState.UNAVAILABLE)
            )
        )
    }

    private class FakeProvider(
        id: String,
        private val state: CapabilityState
    ) : CapabilityProvider {
        override val capabilityId = CapabilityId(id)
        override val providerId = "test.$id"
        override fun inspect(): CapabilityState = state
    }
}
