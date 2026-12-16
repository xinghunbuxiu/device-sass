package com.lixh.device.transport

import com.google.gson.JsonObject
import com.lixh.device.task.TaskActionExecutor
import com.lixh.device.task.TaskExecutionResult
import com.lixh.device.task.TaskSession
import com.lixh.device.task.TaskState
import com.lixh.device.task.TaskStepEvent
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

enum class TaskLifecycleEventType {
    ACCEPTED,
    STARTED,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    EXPIRED,
    INTERRUPTED
}

data class TaskLifecycleEvent(
    val taskId: String,
    val type: TaskLifecycleEventType,
    val status: InboxTaskStatus
)

sealed interface TaskDispatchResult {
    data class Started(
        val taskId: String,
        val completion: CompletableFuture<TaskExecutionResult>
    ) : TaskDispatchResult

    data class Duplicate(val record: TaskInboxRecord) : TaskDispatchResult
    data class Expired(val record: TaskInboxRecord) : TaskDispatchResult
    data class Rejected(val reasonCode: String) : TaskDispatchResult
}

/**
 * Coordinates durable offer acceptance with one local TaskSession.
 *
 * The inbox transition is committed before ACCEPTED/STARTED lifecycle callbacks.
 * A STARTED task recovered after process death is marked INTERRUPTED and is never
 * automatically replayed, because the coordinator cannot know which device actions
 * completed before the process stopped.
 */
class TaskSessionCoordinator(
    private val validator: TaskOfferValidator,
    private val inbox: TaskInbox,
    private val worker: Executor,
    private val actionExecutorFactory: (ValidatedTaskOffer) -> TaskActionExecutor,
    private val clock: () -> Instant = Instant::now
) {
    private val activeSessions = ConcurrentHashMap<String, TaskSession>()

    fun submit(
        payload: JsonObject,
        onStep: (TaskStepEvent) -> Unit = {},
        onLifecycle: (TaskLifecycleEvent) -> Unit = {}
    ): TaskDispatchResult {
        val offer = try {
            validator.validate(payload)
        } catch (error: TaskOfferValidationException) {
            return TaskDispatchResult.Rejected(error.code)
        } catch (_: Exception) {
            return TaskDispatchResult.Rejected("invalid_task_offer")
        }

        val received = try {
            inbox.receive(offer)
        } catch (_: TaskIdPayloadConflictException) {
            return TaskDispatchResult.Rejected("task_id_payload_conflict")
        } catch (_: Exception) {
            return TaskDispatchResult.Rejected("task_inbox_unavailable")
        }

        if (received is InboxReceiveResult.Duplicate) {
            return TaskDispatchResult.Duplicate(received.record)
        }

        val accepted = try {
            inbox.accept(offer.taskId, offer.expiresAt)
        } catch (_: Exception) {
            return TaskDispatchResult.Rejected("task_acceptance_failed")
        }
        if (accepted.status == InboxTaskStatus.EXPIRED) {
            emit(onLifecycle, TaskLifecycleEvent(
                offer.taskId, TaskLifecycleEventType.EXPIRED, accepted.status
            ))
            return TaskDispatchResult.Expired(accepted)
        }
        emit(onLifecycle, TaskLifecycleEvent(
            offer.taskId, TaskLifecycleEventType.ACCEPTED, accepted.status
        ))

        val actionExecutor = try {
            actionExecutorFactory(offer)
        } catch (_: Exception) {
            val failed = runCatching { inbox.markAcceptedFailure(offer.taskId) }.getOrNull()
            if (failed != null) {
                emit(onLifecycle, TaskLifecycleEvent(
                    offer.taskId, TaskLifecycleEventType.FAILED, failed.status
                ))
            }
            return TaskDispatchResult.Rejected("task_executor_unavailable")
        }

        val started = try {
            inbox.markStarted(offer.taskId)
        } catch (_: Exception) {
            (actionExecutor as? AutoCloseable)?.let { runCatching { it.close() } }
            return TaskDispatchResult.Rejected("task_start_persistence_failed")
        }
        emit(onLifecycle, TaskLifecycleEvent(
            offer.taskId, TaskLifecycleEventType.STARTED, started.status
        ))

        val session = TaskSession(actionExecutor, worker)
        activeSessions[offer.taskId] = session
        val sessionFuture = try {
            session.start(
                script = offer.script,
                onEvent = onStep,
                maxRuntimeMs = offer.maxRuntimeMs
            )
        } catch (_: Exception) {
            activeSessions.remove(offer.taskId, session)
            session.close()
            val failed = runCatching {
                inbox.markTerminal(offer.taskId, InboxTaskStatus.FAILED)
            }.getOrNull()
            if (failed != null) {
                emit(onLifecycle, TaskLifecycleEvent(
                    offer.taskId, TaskLifecycleEventType.FAILED, failed.status
                ))
            }
            return TaskDispatchResult.Rejected("task_session_start_failed")
        }

        val completion = CompletableFuture<TaskExecutionResult>()
        sessionFuture.whenComplete { result, error ->
            activeSessions.remove(offer.taskId, session)
            val terminalStatus = if (error != null) {
                InboxTaskStatus.FAILED
            } else {
                result.toInboxStatus()
            }
            try {
                val terminal = inbox.markTerminal(offer.taskId, terminalStatus)
                emit(onLifecycle, TaskLifecycleEvent(
                    offer.taskId, terminalStatus.toLifecycleType(), terminal.status
                ))
                if (error != null) completion.completeExceptionally(error)
                else completion.complete(result)
            } catch (persistenceError: Exception) {
                completion.completeExceptionally(persistenceError)
            }
        }
        return TaskDispatchResult.Started(offer.taskId, completion)
    }

    /** Requests cooperative cancellation; the current provider operation must observe it. */
    fun cancel(taskId: String): Boolean = activeSessions[taskId]?.cancel() ?: false

    /** Call once at Agent startup before accepting new work. Recovered tasks are not replayed. */
    fun recoverAfterProcessRestart(
        onLifecycle: (TaskLifecycleEvent) -> Unit = {}
    ): List<TaskInboxRecord> {
        val recovered = inbox.recoverInterruptedTasks()
        recovered.forEach { record ->
            emit(onLifecycle, TaskLifecycleEvent(
                record.taskId, TaskLifecycleEventType.INTERRUPTED, record.status
            ))
        }
        return recovered
    }

    private fun TaskExecutionResult?.toInboxStatus(): InboxTaskStatus = when (this?.state) {
        TaskState.SUCCEEDED -> InboxTaskStatus.SUCCEEDED
        TaskState.CANCELLED -> InboxTaskStatus.CANCELLED
        TaskState.EXPIRED -> InboxTaskStatus.EXPIRED
        TaskState.FAILED, TaskState.CREATED, TaskState.VALIDATED,
        TaskState.QUEUED, TaskState.DELIVERED, TaskState.ACCEPTED,
        TaskState.RUNNING, null -> InboxTaskStatus.FAILED
    }

    private fun InboxTaskStatus.toLifecycleType(): TaskLifecycleEventType = when (this) {
        InboxTaskStatus.SUCCEEDED -> TaskLifecycleEventType.SUCCEEDED
        InboxTaskStatus.CANCELLED -> TaskLifecycleEventType.CANCELLED
        InboxTaskStatus.EXPIRED -> TaskLifecycleEventType.EXPIRED
        InboxTaskStatus.FAILED -> TaskLifecycleEventType.FAILED
        InboxTaskStatus.INTERRUPTED -> TaskLifecycleEventType.INTERRUPTED
        InboxTaskStatus.RECEIVED, InboxTaskStatus.ACCEPTED, InboxTaskStatus.STARTED ->
            TaskLifecycleEventType.FAILED
    }

    private fun emit(
        sink: (TaskLifecycleEvent) -> Unit,
        event: TaskLifecycleEvent
    ) {
        try {
            sink(event)
        } catch (_: Exception) {
            // Lifecycle observers cannot roll back durable task state.
        }
    }
}
