package com.lixh.device.task

import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns one local task execution. It deliberately does not model transport states:
 * QUEUED/DELIVERED/ACCEPTED belong to a future transport coordinator.
 *
 * The supplied worker must be a background executor. The session does not own or
 * shut it down; it does own [actionExecutor] when that object is AutoCloseable.
 */
class TaskSession(
    private val actionExecutor: TaskActionExecutor,
    private val worker: Executor
) : AutoCloseable {
    private val control = TaskRunControl()
    private val resourceClosed = AtomicBoolean(false)

    @Volatile
    var state: TaskSessionState = TaskSessionState.CREATED
        private set

    @Synchronized
    fun start(
        script: TaskScript,
        maxRuntimeMs: Long? = null,
        onEvent: (TaskStepEvent) -> Unit = {}
    ): CompletableFuture<TaskExecutionResult> {
        check(state == TaskSessionState.CREATED) { "Task session can only be started once." }
        require(maxRuntimeMs == null || maxRuntimeMs in 1_000L..1_800_000L) {
            "Task runtime limit is outside the permitted range."
        }
        state = TaskSessionState.RUNNING
        val resultFuture = CompletableFuture<TaskExecutionResult>()

        try {
            worker.execute {
                val result = try {
                    TaskExecutionEngine(actionExecutor).run(
                        script = script,
                        control = control,
                        onEvent = onEvent,
                        maxRuntimeMs = maxRuntimeMs
                    )
                } catch (_: Exception) {
                    TaskExecutionResult(TaskState.FAILED, "task_session_exception", 0)
                } finally {
                    closeOwnedResource()
                }
                synchronized(this) {
                    state = when (result.state) {
                        TaskState.SUCCEEDED -> TaskSessionState.SUCCEEDED
                        TaskState.FAILED, TaskState.EXPIRED -> TaskSessionState.FAILED
                        TaskState.CANCELLED -> TaskSessionState.CANCELLED
                        else -> TaskSessionState.FAILED
                    }
                }
                resultFuture.complete(result)
            }
        } catch (_: Exception) {
            closeOwnedResource()
            state = TaskSessionState.FAILED
            resultFuture.complete(TaskExecutionResult(TaskState.FAILED, "task_worker_rejected", 0))
        }
        return resultFuture
    }

    /** Returns true only when this call newly requests cancellation. */
    @Synchronized
    fun cancel(): Boolean {
        if (state.isTerminal()) return false
        val requested = control.cancel()
        if (state == TaskSessionState.CREATED) {
            state = TaskSessionState.CANCELLED
            closeOwnedResource()
        }
        return requested
    }

    /**
     * Closing before start releases resources immediately. Closing during execution
     * requests cooperative cancellation; the worker releases resources in its finally.
     */
    @Synchronized
    override fun close() {
        when (state) {
            TaskSessionState.CREATED -> {
                state = TaskSessionState.CLOSED
                closeOwnedResource()
            }
            TaskSessionState.RUNNING -> control.cancel()
            else -> Unit
        }
    }

    private fun closeOwnedResource() {
        if (!resourceClosed.compareAndSet(false, true)) return
        try {
            (actionExecutor as? AutoCloseable)?.close()
        } catch (_: Exception) {
            // Resource cleanup failure must not replace the task's execution result.
        }
    }
}

enum class TaskSessionState {
    CREATED,
    RUNNING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    CLOSED;

    fun isTerminal(): Boolean = this in setOf(SUCCEEDED, FAILED, CANCELLED, CLOSED)
}
