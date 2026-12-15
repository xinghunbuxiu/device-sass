package com.lixh.device.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuPermissionControllerTest {

    @Test
    fun doesNotRequestWhenBinderIsUnavailable() {
        var requested = false
        val controller = controller(
            binderAlive = false,
            supported = true,
            granted = false
        ) { requested = true }

        assertEquals(
            ShizukuPermissionRequestResult.BINDER_UNAVAILABLE,
            controller.requestPermission(7)
        )
        assertFalse(requested)
    }

    @Test
    fun doesNotRequestWhenApiIsUnsupported() {
        var requested = false
        val controller = controller(
            binderAlive = true,
            supported = false,
            granted = false
        ) { requested = true }

        assertEquals(
            ShizukuPermissionRequestResult.API_UNSUPPORTED,
            controller.requestPermission(7)
        )
        assertFalse(requested)
    }

    @Test
    fun doesNotRequestAgainWhenPermissionIsAlreadyGranted() {
        var requested = false
        val controller = controller(
            binderAlive = true,
            supported = true,
            granted = true
        ) { requested = true }

        assertEquals(
            ShizukuPermissionRequestResult.ALREADY_GRANTED,
            controller.requestPermission(7)
        )
        assertFalse(requested)
    }

    @Test
    fun requestsPermissionOnlyWhenPrerequisitesAreReady() {
        var requestedCode: Int? = null
        val controller = controller(
            binderAlive = true,
            supported = true,
            granted = false
        ) { requestedCode = it }

        assertEquals(
            ShizukuPermissionRequestResult.REQUESTED,
            controller.requestPermission(42)
        )
        assertEquals(42, requestedCode)
    }

    private fun controller(
        binderAlive: Boolean,
        supported: Boolean,
        granted: Boolean,
        onRequest: (Int) -> Unit
    ) = ShizukuPermissionController(
        object : ShizukuAccess {
            override fun isBinderAlive() = binderAlive
            override fun isApiSupported() = supported
            override fun hasPermission() = granted
            override fun requestPermission(requestCode: Int) = onRequest(requestCode)
        }
    )
}
