package com.lixh.device.shizuku

import com.lixh.device.capability.CapabilityState
import org.junit.Assert.assertEquals
import org.junit.Test

class ShizukuCapabilityProviderTest {

    @Test
    fun requiresUserActionWhenBinderIsNotAlive() {
        val provider = provider(binderAlive = false, supported = true, permission = true)

        assertEquals(CapabilityState.REQUIRES_USER_ACTION, provider.inspect())
    }

    @Test
    fun reportsUnavailableForUnsupportedServerApi() {
        val provider = provider(binderAlive = true, supported = false, permission = false)

        assertEquals(CapabilityState.UNAVAILABLE, provider.inspect())
        assertEquals(
            "shizuku_api_unsupported",
            provider.reasonCode(CapabilityState.UNAVAILABLE)
        )
    }

    @Test
    fun requiresUserActionWhenPermissionIsMissing() {
        val provider = provider(binderAlive = true, supported = true, permission = false)

        assertEquals(CapabilityState.REQUIRES_USER_ACTION, provider.inspect())
    }

    @Test
    fun reportsAvailableWhenServiceAndPermissionAreReady() {
        val provider = provider(binderAlive = true, supported = true, permission = true)

        assertEquals(CapabilityState.AVAILABLE, provider.inspect())
        assertEquals(null, provider.reasonCode(CapabilityState.AVAILABLE))
    }

    @Test
    fun doesNotInspectApiOrPermissionWhenBinderIsUnavailable() {
        var apiChecked = false
        var permissionChecked = false
        val access = object : ShizukuAccess {
            override fun isBinderAlive() = false
            override fun isApiSupported(): Boolean {
                apiChecked = true
                return true
            }
            override fun hasPermission(): Boolean {
                permissionChecked = true
                return true
            }
            override fun requestPermission(requestCode: Int) = Unit
        }

        assertEquals(
            CapabilityState.REQUIRES_USER_ACTION,
            ShizukuCapabilityProvider(access).inspect()
        )
        assertEquals(false, apiChecked)
        assertEquals(false, permissionChecked)
    }

    private fun provider(
        binderAlive: Boolean,
        supported: Boolean,
        permission: Boolean
    ) = ShizukuCapabilityProvider(
        object : ShizukuAccess {
            override fun isBinderAlive() = binderAlive
            override fun isApiSupported() = supported
            override fun hasPermission() = permission
            override fun requestPermission(requestCode: Int) = Unit
        }
    )
}
