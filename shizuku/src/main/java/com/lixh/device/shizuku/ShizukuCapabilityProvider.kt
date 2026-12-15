package com.lixh.device.shizuku

import com.lixh.device.capability.CapabilityId
import com.lixh.device.capability.CapabilityProvider
import com.lixh.device.capability.CapabilityState

/**
 * Reports Shizuku availability without requesting permission or starting its service.
 */
class ShizukuCapabilityProvider internal constructor(
    private val access: ShizukuAccess
) : CapabilityProvider {

    constructor() : this(PlatformShizukuAccess)

    override val capabilityId = CapabilityId("shizuku")

    override val providerId = "android.shizuku"

    override fun inspect(): CapabilityState {
        if (!access.isBinderAlive()) {
            return CapabilityState.REQUIRES_USER_ACTION
        }

        if (!access.isApiSupported()) {
            return CapabilityState.UNAVAILABLE
        }

        return if (access.hasPermission()) {
            CapabilityState.AVAILABLE
        } else {
            CapabilityState.REQUIRES_USER_ACTION
        }
    }

    override fun reasonCode(state: CapabilityState): String? = when (state) {
        CapabilityState.AVAILABLE -> null
        CapabilityState.REQUIRES_USER_ACTION -> "shizuku_service_or_permission_required"
        CapabilityState.UNAVAILABLE -> "shizuku_api_unsupported"
        CapabilityState.ERROR -> "shizuku_inspection_failed"
    }
}
