package com.lixh.device

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.lixh.device.accessibility.AccessibilityCapabilityProvider
import com.lixh.device.capability.CapabilityId
import com.lixh.device.capability.CapabilityRegistry
import com.lixh.device.capability.CapabilityState
import com.lixh.device.core.DeviceInfoProvider

class MainActivity : Activity() {
    private lateinit var deviceStatus: TextView
    private lateinit var accessibilityStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        deviceStatus = TextView(this).apply {
            textSize = 16f
        }
        accessibilityStatus = TextView(this).apply {
            textSize = 16f
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(24, 32, 24, 24)
            addView(
                TextView(this@MainActivity).apply {
                    text = "Lixh Device"
                    textSize = 24f
                }
            )
            addView(deviceStatus)
            addView(
                TextView(this@MainActivity).apply {
                    text = "Capabilities"
                    textSize = 20f
                }
            )
            addView(accessibilityStatus)
        }

        setContentView(content)
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::deviceStatus.isInitialized) {
            refreshStatus()
        }
    }

    private fun refreshStatus() {
        val device = DeviceInfoProvider.read()
        deviceStatus.text = buildString {
            append(device.manufacturer)
            append(' ')
            append(device.model)
            append('\n')
            append("Android ")
            append(device.androidRelease)
            append(" (API ")
            append(device.apiLevel)
            append(')')
        }

        val capability = CapabilityRegistry(
            listOf(AccessibilityCapabilityProvider(this))
        ).snapshot().find(CapabilityId("accessibility"))

        accessibilityStatus.text = when (capability?.state) {
            CapabilityState.AVAILABLE -> "Accessibility  ·  Enabled"
            CapabilityState.REQUIRES_USER_ACTION -> "Accessibility  ·  Not enabled"
            CapabilityState.UNAVAILABLE -> "Accessibility  ·  Unavailable"
            CapabilityState.ERROR -> "Accessibility  ·  Status unavailable"
            null -> "Accessibility  ·  Unknown"
        }
    }
}
