package com.lixh.device.capability

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CapabilitySnapshotTest {
    @Test
    fun findsCapabilityByStableId() {
        val accessibility = CapabilityDescriptor(
            id = CapabilityId("accessibility"),
            state = CapabilityState.REQUIRES_USER_ACTION,
            providerId = "android.accessibility"
        )
        val snapshot = CapabilitySnapshot(listOf(accessibility))

        assertEquals(accessibility, snapshot.find(CapabilityId("accessibility")))
        assertNull(snapshot.find(CapabilityId("shizuku")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateCapabilityIds() {
        val descriptor = CapabilityDescriptor(
            id = CapabilityId("accessibility"),
            state = CapabilityState.UNAVAILABLE,
            providerId = "android.accessibility"
        )

        CapabilitySnapshot(listOf(descriptor, descriptor.copy(state = CapabilityState.AVAILABLE)))
    }
}
