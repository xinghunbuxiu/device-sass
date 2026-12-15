package com.lixh.device.capability

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CapabilityDescriptorTest {
    @Test
    fun descriptorPreservesCapabilityAndProviderState() {
        val descriptor = CapabilityDescriptor(
            id = CapabilityId("accessibility"),
            state = CapabilityState.REQUIRES_USER_ACTION,
            providerId = "android.accessibility",
            providerVersion = "1",
            reasonCode = "service_not_enabled"
        )

        assertEquals("accessibility", descriptor.id.value)
        assertEquals(CapabilityState.REQUIRES_USER_ACTION, descriptor.state)
        assertEquals("android.accessibility", descriptor.providerId)
        assertEquals("1", descriptor.providerVersion)
        assertEquals("service_not_enabled", descriptor.reasonCode)
    }

    @Test
    fun optionalMetadataCanBeAbsent() {
        val descriptor = CapabilityDescriptor(
            id = CapabilityId("shizuku"),
            state = CapabilityState.UNAVAILABLE,
            providerId = "shizuku"
        )

        assertNull(descriptor.providerVersion)
        assertNull(descriptor.reasonCode)
    }

    @Test(expected = IllegalArgumentException::class)
    fun capabilityIdRejectsUnstableFormatting() {
        CapabilityId("Accessibility")
    }

    @Test(expected = IllegalArgumentException::class)
    fun providerIdCannotBeBlank() {
        CapabilityDescriptor(
            id = CapabilityId("accessibility"),
            state = CapabilityState.ERROR,
            providerId = " "
        )
    }
}
