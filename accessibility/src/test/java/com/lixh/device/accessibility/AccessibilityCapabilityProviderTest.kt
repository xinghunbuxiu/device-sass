package com.lixh.device.accessibility

import com.lixh.device.capability.CapabilityState
import org.junit.Assert.assertEquals
import org.junit.Test

class AccessibilityCapabilityProviderTest {
    private val expectedComponent = "com.lixh.device/com.lixh.device.accessibility.LixhAccessibilityService"

    @Test
    fun reportsAvailableWhenOwnServiceIsEnabled() {
        val provider = provider("$expectedComponent:com.example/.OtherService")

        assertEquals(CapabilityState.AVAILABLE, provider.inspect())
    }

    @Test
    fun requiresUserActionWhenOwnServiceIsNotEnabled() {
        val provider = provider("com.example/.OtherService")

        assertEquals(CapabilityState.REQUIRES_USER_ACTION, provider.inspect())
    }

    @Test
    fun requiresUserActionWhenSettingIsMissing() {
        val provider = provider(null)

        assertEquals(CapabilityState.REQUIRES_USER_ACTION, provider.inspect())
    }

    @Test
    fun doesNotMatchAnotherPackageWithSimilarServiceName() {
        val provider = provider(
            "com.example/com.lixh.device.accessibility.LixhAccessibilityService"
        )

        assertEquals(CapabilityState.REQUIRES_USER_ACTION, provider.inspect())
    }

    @Test
    fun reportsErrorWhenSecureSettingCannotBeRead() {
        val provider = AccessibilityCapabilityProvider(
            readEnabledServices = { throw SecurityException("not readable") },
            expectedComponent = expectedComponent
        )

        assertEquals(CapabilityState.ERROR, provider.inspect())
        assertEquals(
            "accessibility_state_unreadable",
            provider.reasonCode(CapabilityState.ERROR)
        )
    }

    private fun provider(enabledServices: String?) = AccessibilityCapabilityProvider(
        readEnabledServices = { enabledServices },
        expectedComponent = expectedComponent
    )
}
