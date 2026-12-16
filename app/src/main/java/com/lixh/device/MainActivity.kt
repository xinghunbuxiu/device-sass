package com.lixh.device

import android.app.Activity
import android.graphics.Bitmap
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.lixh.device.accessibility.AccessibilityCapabilityProvider
import com.lixh.device.accessibility.AccessibilityScreenCaptureProvider
import com.lixh.device.capability.CapabilityId
import com.lixh.device.capability.CapabilityRegistry
import com.lixh.device.capability.CapabilityState
import com.lixh.device.core.DeviceInfoProvider
import com.lixh.device.shizuku.ShizukuCapabilityProvider
import com.lixh.device.shizuku.ShizukuEventMonitor
import com.lixh.device.shizuku.ShizukuPermissionController
import com.lixh.device.shizuku.ShizukuPermissionRequestResult
import com.lixh.device.vision.ScreenCaptureResult
import com.lixh.device.vision.ScreenFrame
import com.lixh.device.ocr.MlKitOcrProvider
import com.lixh.device.ocr.OcrRecognitionResult
import com.lixh.device.ocr.OcrScript
import com.lixh.device.automation.AndroidTaskActionExecutor
import com.lixh.device.task.CaptureScreenAction
import com.lixh.device.task.FinishAction
import com.lixh.device.task.TaskScript
import com.lixh.device.task.TaskSession
import com.lixh.device.task.TaskSessionState
import com.lixh.device.task.TaskStep
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var deviceStatus: TextView
    private lateinit var accessibilityStatus: TextView
    private lateinit var shizukuStatus: TextView
    private lateinit var shizukuFeedback: TextView
    private lateinit var captureFeedback: TextView
    private lateinit var ocrFeedback: TextView
    private lateinit var ocrOutput: TextView
    private lateinit var recognizeTextButton: Button
    private lateinit var screenshotPreview: ImageView
    private lateinit var taskStatus: TextView
    private lateinit var taskStartButton: Button
    private lateinit var taskCancelButton: Button
    private val taskWorker = Executors.newSingleThreadExecutor()
    private var activeTaskSession: TaskSession? = null
    private var displayedFrame: ScreenFrame? = null
    private val screenCaptureProvider = AccessibilityScreenCaptureProvider()
    private val ocrProvider = MlKitOcrProvider(OcrScript.CHINESE)

    private val shizukuPermissionController = ShizukuPermissionController()
    private val shizukuEventMonitor = ShizukuEventMonitor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        deviceStatus = TextView(this).apply { textSize = 16f }
        accessibilityStatus = TextView(this).apply { textSize = 16f }
        shizukuStatus = TextView(this).apply { textSize = 16f }
        shizukuFeedback = TextView(this).apply { textSize = 14f }
        captureFeedback = TextView(this).apply { textSize = 14f }
        ocrFeedback = TextView(this).apply { textSize = 14f }
        ocrOutput = TextView(this).apply { textSize = 14f }
        recognizeTextButton = Button(this).apply {
            text = "Recognize Text (Chinese)"
            isEnabled = false
            setOnClickListener { recognizeScreen() }
        }
        taskStatus = TextView(this).apply { textSize = 14f }
        taskStartButton = Button(this).apply {
            text = "Run Local Capture Task"
            setOnClickListener { startLocalTask() }
        }
        taskCancelButton = Button(this).apply {
            text = "Cancel Task"
            isEnabled = false
            setOnClickListener { cancelLocalTask() }
        }
        screenshotPreview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
        }

        val accessibilitySettingsButton = Button(this).apply {
            text = "Open Accessibility Settings"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val captureScreenButton = Button(this).apply {
            text = "Capture Screen"
            setOnClickListener { captureScreen() }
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
            addView(captureScreenButton, buttonLayoutParams())
            addView(captureFeedback)
            addView(recognizeTextButton, buttonLayoutParams())
            addView(ocrFeedback)
            addView(ocrOutput)
            addView(TextView(this@MainActivity).apply {
                text = "Local Task Runtime"
                textSize = 20f
            })
            addView(taskStartButton, buttonLayoutParams())
            addView(taskCancelButton, buttonLayoutParams())
            addView(taskStatus)
            addView(screenshotPreview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(320)))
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
        displayedFrame?.close()
        displayedFrame = null
        ocrProvider.close()
        activeTaskSession?.close()
        activeTaskSession = null
        taskWorker.shutdown()
        super.onDestroy()
    }


    /**
     * Runs a small on-device integration task. Screen capture still requires the
     * user to enable this app's Accessibility service in Android settings.
     */
    private fun startLocalTask() {
        if (activeTaskSession?.state == TaskSessionState.RUNNING) return

        val session = TaskSession(AndroidTaskActionExecutor(), taskWorker)
        activeTaskSession = session
        taskStartButton.isEnabled = false
        taskCancelButton.isEnabled = true
        taskStatus.text = "Starting local task..."

        val script = TaskScript(
            schemaVersion = TaskScript.CURRENT_SCHEMA_VERSION,
            scriptId = "local-capture-check",
            version = 1,
            steps = listOf(
                TaskStep(
                    id = "capture-screen",
                    action = CaptureScreenAction,
                    timeoutMs = 20_000
                ),
                TaskStep(
                    id = "finish",
                    action = FinishAction("capture_completed")
                )
            )
        )

        session.start(script, onEvent = { event ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    val suffix = event.resultCode?.let { " ($it)" }.orEmpty()
                    taskStatus.text = "Step ${event.stepId}: ${event.type}$suffix"
                }
            }
        }).whenComplete { result, error ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val completed = result?.completedStepCount ?: 0
                taskStatus.text = if (error != null) {
                    "Local task failed: execution_error"
                } else {
                    "Local task ${result.state}: ${result.resultCode}; completed steps: $completed"
                }
                taskCancelButton.isEnabled = false
                taskStartButton.isEnabled = true
                if (activeTaskSession === session) activeTaskSession = null
            }
        }
    }

    private fun cancelLocalTask() {
        val session = activeTaskSession ?: return
        if (session.cancel()) {
            taskStatus.text = "Cancellation requested; waiting for the current operation to stop..."
            taskCancelButton.isEnabled = false
        }
    }

    private fun captureScreen() {
        captureFeedback.text = "Capturing the default display..."
        screenCaptureProvider.capture { result ->
            runOnUiThread {
                when (result) {
                    is ScreenCaptureResult.Success -> {
                        if (isFinishing || isDestroyed) result.frame.close() else {
                            displayedFrame?.close()
                            displayedFrame = result.frame
                            recognizeTextButton.isEnabled = true
                            ocrOutput.text = ""
                            ocrFeedback.text = "Screenshot ready for local OCR."
                            screenshotPreview.setImageBitmap(result.frame.bitmap)
                            val m = result.frame.metadata
                            captureFeedback.text = "Captured ${m.width} × ${m.height}, rotation ${m.rotationDegrees}°."
                        }
                    }
                    is ScreenCaptureResult.Failure -> captureFeedback.text = "Screen capture unavailable: ${result.reasonCode}"
                }
            }
        }
    }

    private fun recognizeScreen() {
        val source = displayedFrame
        if (source == null) {
            ocrFeedback.text = "Capture a screen before running OCR."
            return
        }

        val bitmapCopy = source.bitmap.copy(Bitmap.Config.ARGB_8888, false)
        if (bitmapCopy == null) {
            ocrFeedback.text = "Unable to prepare the screenshot for OCR."
            return
        }

        val processingFrame = ScreenFrame(bitmapCopy, source.metadata)
        recognizeTextButton.isEnabled = false
        ocrFeedback.text = "Recognizing text locally..."
        ocrOutput.text = ""

        ocrProvider.recognize(processingFrame) { result ->
            processingFrame.close()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                recognizeTextButton.isEnabled = displayedFrame != null
                when (result) {
                    is OcrRecognitionResult.Success -> {
                        val observations = result.result.observations
                        ocrFeedback.text =
                            "Found ${observations.size} text regions in ${result.result.processingDurationMillis} ms."
                        ocrOutput.text = observations.joinToString("\n") { it.text }
                    }
                    is OcrRecognitionResult.Failure -> {
                        ocrFeedback.text = "OCR unavailable: ${result.reasonCode}"
                    }
                }
            }
        }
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
