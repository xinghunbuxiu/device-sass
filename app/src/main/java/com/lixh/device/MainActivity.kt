package com.lixh.device

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
import com.lixh.device.shizuku.ShizukuEventMonitor
import com.lixh.device.shizuku.ShizukuPermissionController
import com.lixh.device.shizuku.ShizukuPermissionRequestResult

class MainActivity : Activity() {
    private lateinit var deviceStatus: TextView
    private lateinit var accessibilityStatus: TextView
    private lateinit var shizukuStatus: TextView
    private lateinit var shizukuFeedback: TextView

    private val shizukuPermissionController = ShizukuPermissionController()
    private val shizukuEventMonitor = ShizukuEventMonitor()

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
            text = "Enable Shizuku"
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
        shizukuEventMonitor.registerPermissionResultListener { requestCode, granted ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
                shizukuFeedback.text = if (granted) {
                    "Shizuku access granted."
                } else {
                    "Shizuku access was not granted."
                }
                refreshStatus()
            }
        }
        refreshStatus()
    }

    override fun onStart() {
        super.onStart()
        shizukuEventMonitor.registerBinderListeners(
            onReceived = { refreshStatus() },
            onDead = {
                shizukuFeedback.text = "Shizuku service disconnected."
                refreshStatus()
            }
        )
    }

    override fun onStop() {
        shizukuEventMonitor.unregisterBinderListeners()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (::deviceStatus.isInitialized) refreshStatus()
    }

    override fun onDestroy() {
        shizukuEventMonitor.unregisterPermissionResultListener()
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
                    shizukuFeedback.text = "Shizuku is not connected. Opening setup..."
                    openShizukuSetup()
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
                "Shizuku became unavailable. Open Shizuku, start its service, and try again."
            refreshStatus()
        } catch (_: SecurityException) {
            shizukuFeedback.text =
                "The Shizuku permission request was blocked by the service."
            refreshStatus()
        }
    }

    /**
     * Opens the installed Shizuku manager, or its official download page when it is absent.
     * Installation and service startup remain explicit user actions.
     */
    private fun openShizukuSetup() {
        val managerInstalled = try {
            packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: SecurityException) {
            shizukuFeedback.text = "Unable to verify whether Shizuku is installed."
            return
        }

        val setupIntent = if (managerInstalled) {
            packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: run {
                shizukuFeedback.text =
                    "Shizuku is installed, but Android could not find an activity to open. Open Shizuku manually."
                return
            }
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_DOWNLOAD_URL))
        }

        try {
            startActivity(setupIntent)
        } catch (_: ActivityNotFoundException) {
            shizukuFeedback.text = "Unable to open Shizuku setup. Visit $SHIZUKU_DOWNLOAD_URL"
        } catch (_: SecurityException) {
            shizukuFeedback.text = "Android blocked opening Shizuku setup. Open it manually."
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
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val SHIZUKU_DOWNLOAD_URL = "https://shizuku.rikka.app/download/"
    }
}
