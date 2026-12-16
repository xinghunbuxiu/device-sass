package com.lixh.device.automation

import android.graphics.Bitmap
import android.os.SystemClock
import com.lixh.device.accessibility.AccessibilityGestureController
import com.lixh.device.accessibility.AccessibilityScreenCaptureProvider
import com.lixh.device.ocr.MlKitOcrProvider
import com.lixh.device.ocr.OcrProvider
import com.lixh.device.ocr.OcrRecognitionResult
import com.lixh.device.ocr.OcrResult
import com.lixh.device.ocr.OcrScript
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
 * Call close() when the task finishes or is cancelled. The executor owns and closes its OCR provider.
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

        return try {
            when (action) {
                is WaitAction -> waitFor(action.durationMs, timeoutMs, control)
                CaptureScreenAction -> capture(timeoutMs, control)
                is FindTextAction -> recognizeAndMatch(action.text, action.minimumConfidence, timeoutMs, control)
                is AssertTextAction -> assertText(action, timeoutMs, control)
                is TapTextAction -> tapText(action, timeoutMs, control)
                is FinishAction -> TaskActionResult.failure("finish_action_managed_by_runtime")
            }
        } catch (_: OcrProviderException) {
            TaskActionResult.failure("ocr_recognition_failed")
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            TaskActionResult.failure(if (control.isCancellationRequested()) "task_cancelled" else "action_interrupted")
        }
    }

    private fun waitFor(durationMs: Long, timeoutMs: Long, control: TaskRunControl): TaskActionResult {
        if (durationMs > timeoutMs) return TaskActionResult.failure("step_timeout")
        val deadline = SystemClock.elapsedRealtime() + durationMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (control.isCancellationRequested()) return TaskActionResult.failure("task_cancelled")
            Thread.sleep((deadline - SystemClock.elapsedRealtime()).coerceAtMost(POLL_INTERVAL_MS))
        }
        return TaskActionResult.success("wait_completed")
    }

    private fun capture(timeoutMs: Long, control: TaskRunControl): TaskActionResult {
        return when (val outcome = awaitCallback<ScreenCaptureResult>(timeoutMs, control, { callback ->
            captureProvider.capture(callback)
        }, { late ->
            if (late is ScreenCaptureResult.Success) late.frame.close()
        })) {
            is AwaitOutcome.Completed -> when (val result = outcome.value) {
                is ScreenCaptureResult.Failure -> TaskActionResult.failure(result.reasonCode)
                is ScreenCaptureResult.Success -> {
                    val previous = currentFrame
                    currentFrame = result.frame
                    previous?.close()
                    TaskActionResult.success("screen_captured")
                }
            }
            AwaitOutcome.Cancelled -> TaskActionResult.failure("task_cancelled")
            AwaitOutcome.TimedOut -> TaskActionResult.failure("step_timeout")
            is AwaitOutcome.Failed -> TaskActionResult.failure(outcome.reasonCode)
        }
    }

    private fun assertText(
        action: AssertTextAction,
        timeoutMs: Long,
        control: TaskRunControl
    ): TaskActionResult {
        val startedAt = SystemClock.elapsedRealtime()
        val captureResult = capture(timeoutMs, control)
        if (!captureResult.succeeded) return captureResult
        val remaining = timeoutMs - (SystemClock.elapsedRealtime() - startedAt)
        if (remaining <= 0) return TaskActionResult.failure("step_timeout")
        return recognizeAndMatch(action.text, action.minimumConfidence, remaining, control)
    }

    private fun recognizeAndMatch(
        query: String,
        minimumConfidence: Float,
        timeoutMs: Long,
        control: TaskRunControl
    ): TaskActionResult {
        val frame = currentFrame ?: return TaskActionResult.failure("screen_frame_missing")
        val result = when (val outcome = recognize(frame, timeoutMs, control)) {
            is AwaitOutcome.Completed -> outcome.value
            AwaitOutcome.Cancelled -> return TaskActionResult.failure("task_cancelled")
            AwaitOutcome.TimedOut -> return TaskActionResult.failure("step_timeout")
            is AwaitOutcome.Failed -> return TaskActionResult.failure(outcome.reasonCode)
        }
        val matches = TextMatcher.find(result.observations, query, minimumConfidence)
        if (matches.isEmpty()) return TaskActionResult.failure("text_not_found")
        return TaskActionResult.success("text_found", "matches=${matches.size}")
    }

    private fun tapText(
        action: TapTextAction,
        timeoutMs: Long,
        control: TaskRunControl
    ): TaskActionResult {
        val frame = currentFrame ?: return TaskActionResult.failure("screen_frame_missing")
        val startedAt = SystemClock.elapsedRealtime()
        val ocrOutcome = recognize(frame, timeoutMs, control)
        val ocr = when (ocrOutcome) {
            is AwaitOutcome.Completed -> ocrOutcome.value
            AwaitOutcome.Cancelled -> return TaskActionResult.failure("task_cancelled")
            AwaitOutcome.TimedOut -> return TaskActionResult.failure("step_timeout")
            AwaitOutcome.Failed -> return TaskActionResult.failure("ocr_provider_exception")
        }
        val matches = TextMatcher.find(ocr.observations, action.text, action.minimumConfidence)
        if (matches.isEmpty()) return TaskActionResult.failure("text_not_found")
        if (matches.size != 1) return TaskActionResult.failure("text_match_ambiguous")

        val point = try {
            ScreenCoordinateMapper(frame.metadata).mapCenter(matches.single().boundingBox)
        } catch (_: IllegalArgumentException) {
            return TaskActionResult.failure("text_bounds_invalid")
        }
        val remaining = timeoutMs - (SystemClock.elapsedRealtime() - startedAt)
        if (remaining <= 0) return TaskActionResult.failure("step_timeout")

        return when (val outcome = awaitCallback<String>(remaining, control, { callback ->
            gestureController.tap(point.x, point.y, callback = callback)
        })) {
            is AwaitOutcome.Completed -> if (outcome.value == "gesture_completed") {
                TaskActionResult.success("tap_dispatched")
            } else {
                TaskActionResult.failure(outcome.value)
            }
            AwaitOutcome.Cancelled -> TaskActionResult.failure("task_cancelled")
            AwaitOutcome.TimedOut -> TaskActionResult.failure("step_timeout")
            is AwaitOutcome.Failed -> TaskActionResult.failure(outcome.reasonCode)
        }
    }

    private fun recognize(
        frame: ScreenFrame,
        timeoutMs: Long,
        control: TaskRunControl
    ): AwaitOutcome<OcrResult> {
        val copy = try {
            frame.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?.let { ScreenFrame(it, frame.metadata) }
        } catch (_: Exception) {
            null
        } ?: return AwaitOutcome.Failed("ocr_input_unavailable")

        return awaitCallback<OcrRecognitionResult>(timeoutMs, control, { callback ->
            ocrProvider.recognize(copy) { recognition ->
                copy.close()
                callback(recognition)
            }
        }, { copy.close() }).let { outcome ->
            when (outcome) {
                is AwaitOutcome.Completed -> when (val result = outcome.value) {
                    is OcrRecognitionResult.Success -> AwaitOutcome.Completed(result.result)
                    is OcrRecognitionResult.Failure -> AwaitOutcome.Failed(result.reasonCode)
                }
                AwaitOutcome.Cancelled -> AwaitOutcome.Cancelled
                AwaitOutcome.TimedOut -> AwaitOutcome.TimedOut
                is AwaitOutcome.Failed -> outcome
            }
        }
    }

    private fun <T> awaitCallback(
        timeoutMs: Long,
        control: TaskRunControl,
        register: ((T) -> Unit) -> Unit,
        onLateResult: (T) -> Unit = {}
    ): AwaitOutcome<T> {
        val latch = CountDownLatch(1)
        val delivered = AtomicBoolean(false)
        val outcome = AtomicReference<AwaitOutcome<T>?>()
        try {
            register { result ->
                if (delivered.compareAndSet(false, true)) {
                    outcome.set(AwaitOutcome.Completed(result))
                    latch.countDown()
                } else {
                    onLateResult(result)
                }
            }
        } catch (_: Exception) {
            delivered.set(true)
            return AwaitOutcome.Failed("callback_registration_failed")
        }

        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            if (control.isCancellationRequested()) {
                if (delivered.compareAndSet(false, true)) return AwaitOutcome.Cancelled
                latch.await(1, TimeUnit.MILLISECONDS)
                break
            }
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) {
                if (delivered.compareAndSet(false, true)) return AwaitOutcome.TimedOut
                latch.await(1, TimeUnit.MILLISECONDS)
                break
            }
            if (latch.await(remaining.coerceAtMost(POLL_INTERVAL_MS), TimeUnit.MILLISECONDS)) break
        }
        return outcome.get() ?: AwaitOutcome.Failed
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        currentFrame?.close()
        currentFrame = null
        ocrProvider.close()
    }

    private sealed interface AwaitOutcome<out T> {
        data class Completed<T>(val value: T) : AwaitOutcome<T>
        data object Cancelled : AwaitOutcome<Nothing>
        data object TimedOut : AwaitOutcome<Nothing>
        data class Failed(val reasonCode: String) : AwaitOutcome<Nothing>
    }

    private companion object {
        const val POLL_INTERVAL_MS = 25L
    }
}

/** Deterministic exact matching; unknown OCR confidence never satisfies a threshold. */
object TextMatcher {
    fun find(
        observations: List<TextObservation>,
        query: String,
        minimumConfidence: Float
    ): List<TextObservation> {
        require(query.isNotBlank() && minimumConfidence.isFinite() && minimumConfidence in 0f..1f)
        val expected = normalize(query)
        return observations.filter { observation ->
            normalize(observation.text) == expected &&
                (observation.confidence ?: 0f) >= minimumConfidence
        }
    }

    private fun normalize(value: String): String =
        value.trim().replace(Regex("\\s+"), " ").lowercase()
}
