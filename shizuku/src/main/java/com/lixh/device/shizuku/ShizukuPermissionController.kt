package com.lixh.device.shizuku

/**
 * Result of attempting a user-initiated Shizuku permission request.
 */
enum class ShizukuPermissionRequestResult {
    REQUESTED,
    ALREADY_GRANTED,
    BINDER_UNAVAILABLE,
    API_UNSUPPORTED
}

/**
 * Starts a permission request only after the caller has received an explicit user action.
 *
 * This controller never starts Shizuku and never requests permission during capability inspection.
 */
class ShizukuPermissionController internal constructor(
    private val access: ShizukuAccess
) {
    constructor() : this(PlatformShizukuAccess)

    fun requestPermission(requestCode: Int): ShizukuPermissionRequestResult {
        if (!access.isBinderAlive()) {
            return ShizukuPermissionRequestResult.BINDER_UNAVAILABLE
        }

        if (!access.isApiSupported()) {
            return ShizukuPermissionRequestResult.API_UNSUPPORTED
        }

        if (access.hasPermission()) {
            return ShizukuPermissionRequestResult.ALREADY_GRANTED
        }

        access.requestPermission(requestCode)
        return ShizukuPermissionRequestResult.REQUESTED
    }
}
