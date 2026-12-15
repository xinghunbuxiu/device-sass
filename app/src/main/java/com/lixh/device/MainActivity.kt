package com.lixh.device

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.lixh.device.accessibility.AccessibilityCapabilityProvider
import com.lixh.device.capability.CapabilityId
import com.lixh.device.capability.CapabilityRegistry
import com.lixh.device.capability.CapabilityState
import com.lixh.device.core.DeviceInfoProvider
import com.lixh.device.shizuku.ShizukuCapabilityProvider

class MainActivity : Activity() {
    private lateinit var deviceStatus: TextView
    private lateinit var accessibilityStatus: TextView
    private lateinit var shizukuStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        deviceStatus = TextView(this).apply {
            textSize = 16f
        }
        accessibilityStatus = TextView(this).apply {
            textSize = 16f
        }
        shizukuStatus = TextView(this).apply {
            textSize = 16f
        }

        val accessibilitySettingsButton = Button(this).apply {
            text = "Open Accessibility Settings"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            val horizontalPadding = dp(24)
            setPadding(horizontalPadding, dp(32), horizontalPadding, dp(24))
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
            addView(shizukuStatus)
            addView(
                accessibilitySettingsButton,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(8)
                }
            )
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
            append('\\n')
            append("Android ")
            append(device.androidRelease)
            append(" (API ")
            append(device.apiLevel)
            append(')')
        }

        val snapshot = CapabilityRegistry(
            listOf(
                AccessibilityCapabilityProvider(this),
                ShizukuCapabilityProvider()
            )
        ).snapshot()

        accessibilityStatus.text = "Accessibility  ·  ${snapshot.find(CapabilityId("accessibility"))?.state.displayLabel()}"
        shizukuStatus.text = "Shizuku  ·  ${snapshot.find(CapabilityId("shizuku"))?.state.displayLabel()}"
    }

    private fun CapabilityState?.displayLabel(): String = when (this) {
        CapabilityState.AVAILABLE -> "Ready"
        CapabilityState.REQUIRES_USER_ACTION -> "Action required"
        CapabilityState.UNAVAILABLE -> "Unavailable"
        CapabilityState.ERROR -> "Status unavailable"
        null -> "Unknown"
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
