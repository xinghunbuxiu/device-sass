package com.lixh.device.transport

import com.google.gson.JsonParser
import com.lixh.device.task.TaskExecutionResult
import com.lixh.device.task.TaskSession
import com.lixh.device.task.TaskState
import com.lixh.device.task.TaskStepEvent
import java.time.Instant
import java.util.concurrent.CompletableFuture

/**
 * Connects validated offers, durable inbox transitions and one local TaskSession.
 *
 * Network acknowledgements are intentionally outside this class. A caller may only
 * acknowledge ACCEPTED/STARTED after the corresponding durable transition returns.
 * A durable event outbox is required before acknowledgements can be replayed.
 */
class TaskSessionCoordinator(
    private val inbox: TaskInbox,
    private val offerValidator: TaskOfferValidator,
    private val sessionFactory: (ValidatedTaskOffer) -> TaskSession,
    private val observer: (TaskInboxRecord) -> Unit = {},
    private val clock: () -> Instant = Instant::now
) : AutoCloseable {
    private val activeSessions = mutableMapOf<String, TaskSession>()
    private var closed = false

    @Synchronized
    fun receive(payloadJson: String): InboxReceiveResult {
        check(!closed) { "Task coordinator is closed." }
        val payload = try {
            JsonParser.parseString(payloadJson).asJsonObject
        } catch (_: Exception) {
            throw TaskOfferValidationException("invalid_task_offer", "Task offer JSON is invalid.")
        }
        val offer = offerValidator.validate(payload)
        return inbox.receive(offer).also { result ->
            notifyObserver(
                when (result) {
                    is InboxReceiveResult.Stored -> result.record
                    is InboxReceiveResult.Duplicate -> result.record
                }
            )
        }
    }

    /**
     * Accepts a RECEIVED offer, or resumes an ACCEPTED offer whose process stopped
     * before STARTED was committed. STARTED/INTERRUPTED/terminal offers are never replayed.
     */
    @Synchronized
    fun acceptAndStart(
        taskId: String,
        onStepEvent: (TaskStepEvent) -> Unit = {}
    ): CoordinatorStartResult {
        check(!closed) { "Task coordinator is closed." }
        val stored = inbox.get(taskId) ?: return CoordinatorStartResult.NotFound(taskId)
        if (stored.status != InboxTaskStatus.RECEIVED && stored.status != InboxTaskStatus.ACCEPTED) {
            return CoordinatorStartResult.NotStarted(stored)
        }

        val offer = try {
            validateStoredOffer(stored)
        } catch (_: TaskOfferValidationException) {
            val failed = if (stored.status == InboxTaskStatus.RECEIVED) {
                inbox.markReceivedFailure(taskId)
            } else {
                inbox.markAcceptedFailure(taskId)
            }
            notifyObserver(failed)
            return CoordinatorStartResult.NotStarted(failed)
        }
        if (!offer.expiresAt.isAfter(clock())) {
            val expired = if (stored.status == InboxTaskStatus.RECEIVED) {
                inbox.accept(offer)
            } else {
                inbox.markAcceptedExpired(taskId)
            }
            notifyObserver(expired)
            return CoordinatorStartResult.NotStarted(expired)
        }

        val accepted = if (stored.status == InboxTaskStatus.RECEIVED) {
            inbox.accept(offer).also(::notifyObserver)
        } else {
            stored
        }
        if (accepted.status != InboxTaskStatus.ACCEPTED) {
            return CoordinatorStartResult.NotStarted(accepted)
        }

        val session = try {
            sessionFactory(offer)
        } catch (_: Exception) {
            val failed = inbox.markAcceptedFailure(taskId)
            notifyObserver(failed)
            return CoordinatorStartResult.NotStarted(failed)
        }

        // Session construction may take time. Recheck expiry immediately before
        // committing STARTED so an offer cannot begin after its validity window.
        if (!offer.expiresAt.isAfter(clock())) {
            session.close()
            val expired = inbox.markAcceptedExpired(taskId)
            notifyObserver(expired)
            return CoordinatorStartResult.NotStarted(expired)
        }

        // Commit STARTED before invoking any action provider. A crash after this
        // point is recovered as INTERRUPTED and is never automatically replayed.
        val started = try {
            inbox.markStarted(taskId).also(::notifyObserver)
        } catch (error: Exception) {
            session.close()
            throw error
        }
        activeSessions[taskId] = session

        val completion = try {
            session.start(
                script = offer.script,
                maxRuntimeMs = offer.maxRuntimeMs,
                onEvent = onStepEvent
            )
        } catch (_: Exception) {
            activeSessions.remove(taskId)
            session.close()
            val failed = inbox.markTerminal(taskId, InboxTaskStatus.FAILED)
            notifyObserver(failed)
            return CoordinatorStartResult.NotStarted(failed)
        }

        completion.whenComplete { result, error ->
            synchronized(this) {
                activeSessions.remove(taskId)
                val terminal = when {
                    error != null || result == null -> InboxTaskStatus.FAILED
                    result.state == TaskState.SUCCEEDED -> InboxTaskStatus.SUCCEEDED
                    result.state == TaskState.CANCELLED -> InboxTaskStatus.CANCELLED
                    result.state == TaskState.EXPIRED -> InboxTaskStatus.EXPIRED
                    else -> InboxTaskStatus.FAILED
                }
                try {
                    val resultCode = when {
                        error != null -> "task_session_exception"
                        result == null -> "task_session_missing_result"
                        else -> result.resultCode
                    }
                    notifyObserver(inbox.markTerminal(taskId, terminal, resultCode))
                } catch (_: Exception) {
                    // STARTED remains durable and will recover as INTERRUPTED.
                    // Never replay execution because terminal persistence failed.
                }
            }
        }
        return CoordinatorStartResult.Started(started, completion)
    }

    /** Cooperative cancellation; the terminal state is committed on completion. */
    @Synchronized
    fun cancel(taskId: String): Boolean = activeSessions[taskId]?.cancel() ?: false

    /** Run once on process startup before accepting new work. */
    @Synchronized
    fun recoverOnStartup(): List<TaskInboxRecord> {
        check(!closed) { "Task coordinator is closed." }
        return inbox.recoverInterruptedTasks().onEach(::notifyObserver)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        activeSessions.values.forEach { it.close() }
        activeSessions.clear()
    }

    private fun validateStoredOffer(record: TaskInboxRecord): ValidatedTaskOffer {
        val offer = try {
            offerValidator.validate(JsonParser.parseString(record.payloadJson).asJsonObject, allowExpired = true)
        } catch (_: Exception) {
            throw TaskOfferValidationException(
                "stored_task_offer_invalid",
                "Persisted task offer failed validation."
            )
        }
        if (offer.taskId != record.taskId || offer.payloadSha256 != record.payloadSha256) {
            throw TaskOfferValidationException(
                "stored_task_offer_mismatch",
                "Persisted task offer does not match its inbox identity."
            )
        }
        return offer
    }

    private fun notifyObserver(record: TaskInboxRecord) {
        try {
            observer(record)
        } catch (_: Exception) {
            // Observability cannot alter the durable lifecycle.
        }
    }
}

sealed interface CoordinatorStartResult {
    data class Started(
        val record: TaskInboxRecord,
        val completion: CompletableFuture<TaskExecutionResult>
    ) : CoordinatorStartResult

    data class NotStarted(val record: TaskInboxRecord) : CoordinatorStartResult
    data class NotFound(val taskId: String) : CoordinatorStartResult
}
