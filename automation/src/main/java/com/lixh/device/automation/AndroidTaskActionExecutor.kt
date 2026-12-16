package com.lixh.device.automation

import android.graphics.Bitmap
import android.os.SystemClock
import com.lixh.device.accessibility.AccessibilityGestureController
import com.lixh.device.accessibility.AccessibilityScreenCaptureProvider
import com.lixh.device.ocr.MlKitOcrProvider
import com.lixh.device.ocr.OcrRecognitionResult
import com.lixh.device.ocr.OcrScript
import com.lixh.device.ocr.OcrProvider
import com.lixh.device.ocr.ScreenCoordinateMapper
import com.lixh.device.ocr.TextObservation
import com.lixh.device.task.AssertTextAction
import com.lixh.device.task.CaptureScreenAction
import com.lixh.device.task.FindTextAction
import com.lixh.device.task.FinishAction
import com.lixh.device.task.TaskAction
import com.lixh.device.task.TaskActionExecutor
import com.lixh.device.task.TaskActionResult
import com.lixh.device.task.TaskRunControl
import com.lixh.device.task.TapTextAction
import com.lixh.device.task.WaitAction
import com.lixh.device.vision.ScreenCaptureProvider
import com.lixh.device.vision.ScreenCaptureResult
import com.lixh.device.vision.ScreenFrame
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * One instance represents one task session and owns its latest screenshot.
 * Call close() when the task finishes or is cancelled.
 */
class AndroidTaskActionExecutor(
    private val captureProvider: ScreenCaptureProvider = AccessibilityScreenCaptureProvider(),
    private val ocrProvider: OcrProvider = MlKitOcrProvider(OcrScript.CHINESE),
    private val gestureController: AccessibilityGestureController = AccessibilityGestureController()
) : TaskActionExecutor, AutoCloseable {
    private var currentFrame: ScreenFrame? = null
    private var closed = false

    @Synchronized
    override fun execute(
        action: TaskAction,
        timeoutMs: Long,
        control: TaskRunControl
    ): TaskActionResult {
        if (closed) return TaskActionResult.failure("task_session_closed")
        if (control.isCancellationRequested()) return TaskActionResult.failure("task_cancelled")

        return when (action) {
            is WaitAction -> waitFor(action.durationMs, timeoutMs, control)
            CaptureScreenAction -> capture(timeoutMs, control)
            is FindTextAction -> recognizeAndMatch(action.text, action.minimumConfidence, timeoutMs, control, requireUnique = false)
            is AssertTextAction -> recognizeAndMatch(action.text, action.minimumConfidence, timeoutMs, control, requireUnique = false)
            is TapTextAction -> tapText(action, timeoutMs, control)
            is FinishAction -> TaskActionResult.failure("finish_action_managed_by_runtime")
        }
    }

    private fun waitFor(durationMs: Long, timeoutMs: Long, control: TaskRunControl): TaskActionResult {
        if (durationMs > timeoutMs) return TaskActionResult.failure("step_timeout")
        val deadline = SystemClock.elapsedRealtime() + durationMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (control.isCancellationRequested()) return TaskActionResult.failure("task_cancelled")
            val remaining = deadline - SystemClock.elapsedRealtime()
            Thread.sleep(remaining.coerceAtMost(POLL_INTERVAL_MS))
        }
        return TaskActionResult.success("wait_completed")
    }

    private fun capture(timeoutMs: Long, control: TaskRunControl): TaskActionResult {
        val result = awaitCallback<ScreenCaptureResult>(timeoutMs, control, { callback ->
            captureProvider.capture(callback)
        }, { late ->
            if (late is ScreenCaptureResult.Success) late.frame.close()
        }) ?: return cancelledOrTimeout(control)

        return when (result) {
            is ScreenCaptureResult.Failure -> TaskActionResult.failure(result.reasonCode)
            is ScreenCaptureResult.Success -> {
                val previous = currentFrame
                currentFrame = result.frame
                previous?.close()
                TaskActionResult.success("screen_captured")
            }
        }
    }

    private fun recognizeAndMatch(
        query: String,
        minimumConfidence: Float,
        timeoutMs: Long,
        control: TaskRunControl,
        requireUnique: Boolean
    ): TaskActionResult {
        val frame = currentFrame ?: return TaskActionResult.failure("screen_frame_missing")
        val result = recognize(frame, timeoutMs, control)
            ?: return cancelledOrTimeout(control)
        val matches = findMatches(result.observations, query, minimumConfidence)
        if (matches.isEmpty()) return TaskActionResult.failure("text_not_found")
        if (requireUnique && matches.size != 1) return TaskActionResult.failure("text_match_ambiguous")
        return TaskActionResult.success("text_found", "matches=${matches.size}")
    }

    private fun tapText(
        action: TapTextAction,
        timeoutMs: Long,
        control: TaskRunControl
    ): TaskActionResult {
        val frame = currentFrame ?: return TaskActionResult.failure("screen_frame_missing")
        val startedAt = SystemClock.elapsedRealtime()
        val ocr = recognize(frame, timeoutMs, control) ?: return cancelledOrTimeout(control)
        val matches = findMatches(ocr.observations, action.text, action.minimumConfidence)
        if (matches.isEmpty()) return TaskActionResult.failure("text_not_found")
        if (matches.size != 1) return TaskActionResult.failure("text_match_ambiguous")

        val point = try {
            ScreenCoordinateMapper(frame.metadata).mapCenter(matches.single().boundingBox)
        } catch (_: IllegalArgumentException) {
            return TaskActionResult.failure("text_bounds_invalid")
        }
        val remaining = timeoutMs - (SystemClock.elapsedRealtime() - startedAt)
        if (remaining <= 0) return TaskActionResult.failure("step_timeout")
        val gestureError = awaitCallback<String?>(remaining, control, { callback ->
            gestureController.tap(point.x, point.y, callback = callback)
        }) { } ?: return cancelledOrTimeout(control)

        return if (gestureError == null) {
            TaskActionResult.success("tap_dispatched")
        } else {
            TaskActionResult.failure(gestureError)
        }
    }

    private fun recognize(
        frame: ScreenFrame,
        timeoutMs: Long,
        control: TaskRunControl
    ): com.lixh.device.ocr.OcrResult? {
        val copy = try {
            frame.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?.let { ScreenFrame(it, frame.metadata) }
        } catch (_: Exception) {
            null
        } ?: return null

        val result = awaitCallback<OcrRecognitionResult>(timeoutMs, control, { callback ->
            ocrProvider.recognize(copy) { recognition ->
                copy.close()
                callback(recognition)
            }
        }) { copy.close() } ?: return null

        return when (result) {
            is OcrRecognitionResult.Success -> result.result
            is OcrRecognitionResult.Failure -> throw OcrProviderException(result.reasonCode)
        }
    }

    private fun findMatches(
        observations: List<TextObservation>,
        query: String,
        minimumConfidence: Float
    ): List<TextObservation> {
        val normalizedQuery = normalize(query)
        return observations.filter { observation ->
            normalize(observation.text) == normalizedQuery &&
                (observation.confidence ?: 0f) >= minimumConfidence
        }
    }

    private fun normalize(value: String): String =
        value.trim().replace(WHITESPACE, " ").lowercase()

    private fun <T> awaitCallback(
        timeoutMs: Long,
        control: TaskRunControl,
        register: ((T) -> Unit) -> Unit,
        onLateResult: (T) -> Unit = {}
    ): T? {
        val latch = CountDownLatch(1)
        val delivered = AtomicBoolean(false)
        val value = AtomicReference<T?>()
        try {
            register { result ->
                if (delivered.compareAndSet(false, true)) {
                    value.set(result)
                    latch.countDown()
                } else {
                    onLateResult(result)
                }
            }
        } catch (_: Exception) {
            delivered.set(true)
            return null
        }

        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            if (control.isCancellationRequested()) {
                if (delivered.compareAndSet(false, true)) return null
                break
            }
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) {
                if (delivered.compareAndSet(false, true)) return null
                break
            }
            if (latch.await(remaining.coerceAtMost(POLL_INTERVAL_MS), TimeUnit.MILLISECONDS)) break
        }
        return value.get()
    }

    private fun cancelledOrTimeout(control: TaskRunControl): TaskActionResult =
        if (control.isCancellationRequested()) TaskActionResult.failure("task_cancelled")
        else TaskActionResult.failure("step_timeout")

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        currentFrame?.close()
        currentFrame = null
        ocrProvider.close()
    }

    private class OcrProviderException(val reasonCode: String) : RuntimeException()

    private companion object {
        const val POLL_INTERVAL_MS = 25L
        val WHITESPACE = Regex("\\s+")
    }
}
