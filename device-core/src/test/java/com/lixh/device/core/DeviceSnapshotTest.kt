package com.lixh.device.core

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceSnapshotTest {
    @Test
    fun snapshotPreservesProvidedDeviceMetadata() {
        val snapshot = DeviceSnapshot(
            manufacturer = "Example",
            model = "Model X",
            androidRelease = "16",
            apiLevel = 36
        )

        assertEquals("Example", snapshot.manufacturer)
        assertEquals("Model X", snapshot.model)
        assertEquals("16", snapshot.androidRelease)
        assertEquals(36, snapshot.apiLevel)
    }
}
