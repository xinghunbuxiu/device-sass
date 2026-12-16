package com.lixh.device.task

import java.util.concurrent.atomic.AtomicBoolean

/**
 * A cooperative cancellation signal shared by the runtime and action providers.
 * Providers must check it before and during any operation that can be interrupted.
 */
class TaskRunControl {
    private val cancelled = AtomicBoolean(false)

    fun cancel(): Boolean = cancelled.compareAndSet(false, true)

    fun isCancellationRequested(): Boolean = cancelled.get()
}

data class TaskActionResult(
    val succeeded: Boolean,
    val resultCode: String,
    val detail: String? = null
) {
    init {
        require(resultCode.isNotBlank() && resultCode.length <= 64) {
            "Action result code is invalid."
        }
        require(detail == null || detail.length <= MAX_ACTION_DETAIL_LENGTH) {
            "Action detail is too long."
        }
    }

    companion object {
        private const val MAX_ACTION_DETAIL_LENGTH = 512

        fun success(resultCode: String = "ok", detail: String? = null) =
            TaskActionResult(true, resultCode, detail)

        fun failure(resultCode: String, detail: String? = null) =
            TaskActionResult(false, resultCode, detail)
    }
}

/**
 * Platform adapters implement this interface. Implementations must enforce timeoutMs
 * themselves for blocking platform calls and check control cooperatively.
 */
fun interface TaskActionExecutor {
    fun execute(
        action: TaskAction,
        timeoutMs: Long,
        control: TaskRunControl
    ): TaskActionResult
}

fun interface TaskMonotonicClock {
    fun nowMillis(): Long
}

enum class TaskStepEventType {
    STARTED,
    SUCCEEDED,
    FAILED,
    RETRYING,
    CANCELLED
}

data class TaskStepEvent(
    val stepId: String,
    val attempt: Int,
    val type: TaskStepEventType,
    val resultCode: String? = null,
    val detail: String? = null
)

data class TaskExecutionResult(
    val state: TaskState,
    val resultCode: String,
    val completedStepCount: Int,
    val failedStepId: String? = null
) {
    val succeeded: Boolean
        get() = state == TaskState.SUCCEEDED
}

/**
 * Executes a validated script locally. This engine owns only execution semantics;
 * validation and remote transport lifecycle are coordinated by their respective layers.
 */
class TaskExecutionEngine(
    private val executor: TaskActionExecutor,
    private val clock: TaskMonotonicClock = TaskMonotonicClock { System.nanoTime() / NANOS_PER_MILLISECOND }
) {
    fun run(
        script: TaskScript,
        control: TaskRunControl = TaskRunControl(),
        onEvent: (TaskStepEvent) -> Unit = {},
        maxRuntimeMs: Long? = null
    ): TaskExecutionResult {
        require(maxRuntimeMs == null || maxRuntimeMs in 1_000L..1_800_000L) {
            "Task runtime limit is outside the permitted range."
        }
        val taskStartedAt = clock.nowMillis()
        fun remainingRuntimeMs(): Long? = maxRuntimeMs?.let {
            (it - (clock.nowMillis() - taskStartedAt).coerceAtLeast(0)).coerceAtLeast(0)
        }
        val emit: (TaskStepEvent) -> Unit = { event ->
            try {
                onEvent(event)
            } catch (_: Exception) {
                // Observability must not alter task execution semantics.
            }
        }
        var completedSteps = 0
        for (step in script.steps) {
            if (control.isCancellationRequested()) {
                return TaskExecutionResult(
                    state = TaskState.CANCELLED,
                    resultCode = "task_cancelled",
                    completedStepCount = completedSteps
                )
            }

            if (remainingRuntimeMs() == 0L) {
                return TaskExecutionResult(
                    state = TaskState.EXPIRED,
                    resultCode = "task_runtime_exceeded",
                    completedStepCount = completedSteps
                )
            }

            if (step.action is FinishAction) {
                return TaskExecutionResult(
                    state = TaskState.SUCCEEDED,
                    resultCode = step.action.resultCode,
                    completedStepCount = completedSteps
                )
            }

            var attempt = 0
            var stepSucceeded = false
            var lastResultCode = "action_failed"

            while (attempt <= step.retryLimit && !stepSucceeded) {
                val remainingBeforeAttempt = remainingRuntimeMs()
                if (remainingBeforeAttempt == 0L) {
                    return TaskExecutionResult(
                        state = TaskState.EXPIRED,
                        resultCode = "task_runtime_exceeded",
                        completedStepCount = completedSteps,
                        failedStepId = step.id
                    )
                }
                if (control.isCancellationRequested()) {
                    emit(
                        TaskStepEvent(
                            stepId = step.id,
                            attempt = attempt + 1,
                            type = TaskStepEventType.CANCELLED,
                            resultCode = "task_cancelled"
                        )
                    )
                    return TaskExecutionResult(
                        state = TaskState.CANCELLED,
                        resultCode = "task_cancelled",
                        completedStepCount = completedSteps
                    )
                }

                attempt += 1
                emit(TaskStepEvent(step.id, attempt, TaskStepEventType.STARTED))

                val startedAt = clock.nowMillis()
                val effectiveTimeoutMs = remainingBeforeAttempt?.let { minOf(step.timeoutMs, it) }
                    ?: step.timeoutMs
                val actionResult = try {
                    executor.execute(step.action, effectiveTimeoutMs, control)
                } catch (_: Exception) {
                    TaskActionResult.failure("action_provider_exception")
                }
                val elapsed = (clock.nowMillis() - startedAt).coerceAtLeast(0)

                val runtimeAfterAttempt = remainingRuntimeMs()
                if (runtimeAfterAttempt == 0L) {
                    return TaskExecutionResult(
                        state = TaskState.EXPIRED,
                        resultCode = "task_runtime_exceeded",
                        completedStepCount = completedSteps,
                        failedStepId = step.id
                    )
                }
                val effectiveResult = if (elapsed > effectiveTimeoutMs) {
                    TaskActionResult.failure(
                        if (remainingBeforeAttempt != null && effectiveTimeoutMs < step.timeoutMs) {
                            "task_runtime_exceeded"
                        } else {
                            "step_timeout"
                        }
                    )
                } else {
                    actionResult
                }
                if (effectiveResult.resultCode == "task_runtime_exceeded") {
                    return TaskExecutionResult(
                        state = TaskState.EXPIRED,
                        resultCode = "task_runtime_exceeded",
                        completedStepCount = completedSteps,
                        failedStepId = step.id
                    )
                }

                lastResultCode = effectiveResult.resultCode
                if (effectiveResult.succeeded) {
                    stepSucceeded = true
                    completedSteps += 1
                    emit(
                        TaskStepEvent(
                            step.id,
                            attempt,
                            TaskStepEventType.SUCCEEDED,
                            effectiveResult.resultCode,
                            effectiveResult.detail
                        )
                    )
                } else if (control.isCancellationRequested()) {
                    emit(
                        TaskStepEvent(
                            step.id,
                            attempt,
                            TaskStepEventType.CANCELLED,
                            "task_cancelled"
                        )
                    )
                    return TaskExecutionResult(
                        TaskState.CANCELLED,
                        "task_cancelled",
                        completedSteps
                    )
                } else if (attempt <= step.retryLimit) {
                    emit(
                        TaskStepEvent(
                            step.id,
                            attempt,
                            TaskStepEventType.RETRYING,
                            effectiveResult.resultCode,
                            effectiveResult.detail
                        )
                    )
                } else {
                    emit(
                        TaskStepEvent(
                            step.id,
                            attempt,
                            TaskStepEventType.FAILED,
                            effectiveResult.resultCode,
                            effectiveResult.detail
                        )
                    )
                }
            }

            if (!stepSucceeded) {
                return TaskExecutionResult(
                    state = TaskState.FAILED,
                    resultCode = lastResultCode,
                    completedStepCount = completedSteps,
                    failedStepId = step.id
                )
            }
        }

        // TaskScript validation requires a final FinishAction, so this is defensive.
        return TaskExecutionResult(
            state = TaskState.FAILED,
            resultCode = "finish_action_missing",
            completedStepCount = completedSteps
        )
    }

    private companion object {
        const val NANOS_PER_MILLISECOND = 1_000_000L
    }
}
