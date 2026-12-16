package com.lixh.device.transport

import java.time.Instant

enum class InboxTaskStatus {
    RECEIVED,
    ACCEPTED,
    STARTED,
    INTERRUPTED,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    EXPIRED;

    val isTerminal: Boolean
        get() = this in setOf(SUCCEEDED, FAILED, CANCELLED, EXPIRED)
}

data class TaskInboxRecord(
    val taskId: String,
    val payloadSha256: String,
    val payloadJson: String,
    val status: InboxTaskStatus,
    val receivedAt: Instant,
    val updatedAt: Instant
)

sealed interface InboxReceiveResult {
    data class Stored(val record: TaskInboxRecord) : InboxReceiveResult
    data class Duplicate(val record: TaskInboxRecord) : InboxReceiveResult
}

class TaskIdPayloadConflictException(taskId: String) :
    IllegalStateException("Task ID '$taskId' was reused with a different payload.")

class TaskInboxStateException(taskId: String, from: InboxTaskStatus, to: InboxTaskStatus) :
    IllegalStateException("Task '$taskId' cannot transition from $from to $to.")

interface TaskInboxStore {
    fun insertIfAbsent(record: TaskInboxRecord): Pair<TaskInboxRecord, Boolean>
    fun get(taskId: String): TaskInboxRecord?
    fun transition(
        taskId: String,
        expected: InboxTaskStatus,
        next: InboxTaskStatus,
        updatedAt: Instant
    ): TaskInboxRecord?
    fun recoverStarted(updatedAt: Instant): List<TaskInboxRecord>
}

/**
 * Durable inbox policy. Store operations must be transactional and enforce taskId uniqueness.
 * A duplicate offer never creates a second execution record.
 */
class TaskInbox(
    private val store: TaskInboxStore,
    private val clock: () -> Instant = Instant::now
) {
    fun receive(offer: ValidatedTaskOffer): InboxReceiveResult {
        val now = clock()
        if (!offer.expiresAt.isAfter(now)) {
            throw TaskOfferValidationException("task_expired", "Task offer has expired.")
        }
        val candidate = TaskInboxRecord(
            taskId = offer.taskId,
            payloadSha256 = offer.payloadSha256,
            payloadJson = offer.canonicalPayload,
            status = InboxTaskStatus.RECEIVED,
            receivedAt = now,
            updatedAt = now
        )
        val (stored, inserted) = store.insertIfAbsent(candidate)
        if (stored.payloadSha256 != offer.payloadSha256) {
            throw TaskIdPayloadConflictException(offer.taskId)
        }
        return if (inserted) InboxReceiveResult.Stored(stored) else InboxReceiveResult.Duplicate(stored)
    }

    fun accept(offer: ValidatedTaskOffer): TaskInboxRecord {
        val stored = store.get(offer.taskId)
            ?: throw TaskInboxStateException(
                offer.taskId, InboxTaskStatus.RECEIVED, InboxTaskStatus.ACCEPTED
            )
        if (stored.payloadSha256 != offer.payloadSha256) {
            throw TaskIdPayloadConflictException(offer.taskId)
        }
        return if (!offer.expiresAt.isAfter(clock())) {
            transition(offer.taskId, InboxTaskStatus.RECEIVED, InboxTaskStatus.EXPIRED)
        } else {
            transition(offer.taskId, InboxTaskStatus.RECEIVED, InboxTaskStatus.ACCEPTED)
        }
    }

    fun markReceivedFailure(taskId: String): TaskInboxRecord =
        transition(taskId, InboxTaskStatus.RECEIVED, InboxTaskStatus.FAILED)

    fun markAcceptedFailure(taskId: String): TaskInboxRecord =
        transition(taskId, InboxTaskStatus.ACCEPTED, InboxTaskStatus.FAILED)

    fun markAcceptedExpired(taskId: String): TaskInboxRecord =
        transition(taskId, InboxTaskStatus.ACCEPTED, InboxTaskStatus.EXPIRED)

    fun markStarted(taskId: String): TaskInboxRecord =
        transition(taskId, InboxTaskStatus.ACCEPTED, InboxTaskStatus.STARTED)

    fun markTerminal(taskId: String, terminal: InboxTaskStatus): TaskInboxRecord {
        require(terminal.isTerminal) { "A terminal inbox status is required." }
        return transition(taskId, InboxTaskStatus.STARTED, terminal)
    }

    fun get(taskId: String): TaskInboxRecord? = store.get(taskId)

    /** Must run once during Agent process startup, before dispatching newly received tasks. */
    fun recoverInterruptedTasks(): List<TaskInboxRecord> = store.recoverStarted(clock())

    private fun transition(
        taskId: String,
        expected: InboxTaskStatus,
        next: InboxTaskStatus
    ): TaskInboxRecord = store.transition(taskId, expected, next, clock())
        ?: throw TaskInboxStateException(taskId, expected, next)
}
