package com.lixh.device.capability

interface CapabilityProvider {
    val capabilityId: CapabilityId
    val providerId: String
    val providerVersion: String?
        get() = null

    /**
     * Inspect current local state only. Implementations must not trigger permission
     * dialogs, start external services, or perform privileged operations.
     */
    fun inspect(): CapabilityState

    fun reasonCode(state: CapabilityState): String? = null
}
