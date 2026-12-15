package com.lixh.device

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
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
import com.lixh.device.shizuku.ShizukuPermissionController
import com.lixh.device.shizuku.ShizukuPermissionRequestResult
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private lateinit var deviceStatus: TextView
    private lateinit var accessibilityStatus: TextView
    private lateinit var shizukuStatus: TextView
    private lateinit var shizukuFeedback: TextView

    private val shizukuPermissionController = ShizukuPermissionController()

    private val shizukuPermissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
                shizukuFeedback.text = if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    "Shizuku access granted."
                } else {
                    "Shizuku access was not granted."
                }
                refreshStatus()
            }
        }

    private val shizukuBinderReceivedListener =
        Shizuku.OnBinderReceivedListener { refreshStatus() }

    private val shizukuBinderDeadListener =
        Shizuku.OnBinderDeadListener {
            shizukuFeedback.text = "Shizuku service disconnected."
            refreshStatus()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        deviceStatus = TextView(this).apply { textSize = 16f }
        accessibilityStatus = TextView(this).apply { textSize = 16f }
        shizukuStatus = TextView(this).apply { textSize = 16f }
        shizukuFeedback = TextView(this).apply { textSize = 14f }

        val accessibilitySettingsButton = Button(this).apply {
            text = "Open Accessibility Settings"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val shizukuPermissionButton = Button(this).apply {
            text = "Grant Shizuku Access"
            setOnClickListener { requestShizukuPermission() }
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            val horizontalPadding = dp(24)
            setPadding(horizontalPadding, dp(32), horizontalPadding, dp(24))
            addView(TextView(this@MainActivity).apply {
                text = "Lixh Device"
                textSize = 24f
            })
            addView(deviceStatus)
            addView(TextView(this@MainActivity).apply {
                text = "Capabilities"
                textSize = 20f
            })
            addView(accessibilityStatus)
            addView(shizukuStatus)
            addView(
                accessibilitySettingsButton,
                buttonLayoutParams()
            )
            addView(
                shizukuPermissionButton,
                buttonLayoutParams()
            )
            addView(shizukuFeedback)
        }

        setContentView(content)
        Shizuku.addRequestPermissionResultListener(shizukuPermissionResultListener)
        refreshStatus()
    }

    override fun onStart() {
        super.onStart()
        Shizuku.addBinderReceivedListenerSticky(shizukuBinderReceivedListener)
        Shizuku.addBinderDeadListener(shizukuBinderDeadListener)
    }

    override fun onStop() {
        Shizuku.removeBinderReceivedListener(shizukuBinderReceivedListener)
        Shizuku.removeBinderDeadListener(shizukuBinderDeadListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (::deviceStatus.isInitialized) refreshStatus()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionResultListener)
        super.onDestroy()
    }

    private fun requestShizukuPermission() {
        try {
            when (shizukuPermissionController.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)) {
                ShizukuPermissionRequestResult.REQUESTED -> {
                    shizukuFeedback.text = "Waiting for the Shizuku permission result..."
                }
                ShizukuPermissionRequestResult.ALREADY_GRANTED -> {
                    shizukuFeedback.text = "Shizuku access is already granted."
                    refreshStatus()
                }
                ShizukuPermissionRequestResult.BINDER_UNAVAILABLE -> {
                    shizukuFeedback.text =
                        "Start Shizuku or Sui, then return to Lixh Device."
                    refreshStatus()
                }
                ShizukuPermissionRequestResult.API_UNSUPPORTED -> {
                    shizukuFeedback.text =
                        "This Shizuku service version is unsupported. Version 11 or newer is required."
                    refreshStatus()
                }
            }
        } catch (_: IllegalStateException) {
            shizukuFeedback.text =
                "Shizuku became unavailable. Start the service and try again."
            refreshStatus()
        } catch (_: SecurityException) {
            shizukuFeedback.text =
                "The Shizuku permission request was blocked by the service."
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

        val snapshot = CapabilityRegistry(
            listOf(
                AccessibilityCapabilityProvider(this),
                ShizukuCapabilityProvider()
            )
        ).snapshot()

        accessibilityStatus.text = "Accessibility  ·  " +
            snapshot.find(CapabilityId("accessibility"))?.state.displayLabel()
        shizukuStatus.text = "Shizuku  ·  " +
            snapshot.find(CapabilityId("shizuku"))?.state.displayLabel()
    }

    private fun CapabilityState?.displayLabel(): String = when (this) {
        CapabilityState.AVAILABLE -> "Ready"
        CapabilityState.REQUIRES_USER_ACTION -> "Action required"
        CapabilityState.UNAVAILABLE -> "Unavailable"
        CapabilityState.ERROR -> "Status unavailable"
        null -> "Unknown"
    }

    private fun buttonLayoutParams() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(8) }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val SHIZUKU_PERMISSION_REQUEST_CODE = 7301
    }
}
