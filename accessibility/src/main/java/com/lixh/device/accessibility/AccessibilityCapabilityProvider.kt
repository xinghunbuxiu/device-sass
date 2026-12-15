package com.lixh.device.accessibility

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.lixh.device.capability.CapabilityId
import com.lixh.device.capability.CapabilityProvider
import com.lixh.device.capability.CapabilityState

class AccessibilityCapabilityProvider internal constructor(
    private val readEnabledServices: () -> String?,
    private val expectedComponent: String
) : CapabilityProvider {

    constructor(context: Context) : this(
        readEnabledServices = {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
        },
        expectedComponent = ComponentName(
            context,
            LixhAccessibilityService::class.java
        ).flattenToString()
    )

    override val capabilityId = CapabilityId("accessibility")

    override val providerId = "android.accessibility"

    override fun inspect(): CapabilityState {
        val enabledServices = try {
            readEnabledServices()
        } catch (_: Exception) {
            return CapabilityState.ERROR
        }

        val isEnabled = enabledServices
            ?.split(':')
            ?.any { it.trim() == expectedComponent }
            ?: false

        return if (isEnabled) {
            CapabilityState.AVAILABLE
        } else {
            CapabilityState.REQUIRES_USER_ACTION
        }
    }

    override fun reasonCode(state: CapabilityState): String? = when (state) {
        CapabilityState.AVAILABLE -> null
        CapabilityState.REQUIRES_USER_ACTION -> "accessibility_service_not_enabled"
        CapabilityState.UNAVAILABLE -> "accessibility_service_unavailable"
        CapabilityState.ERROR -> "accessibility_state_unreadable"
    }
}
