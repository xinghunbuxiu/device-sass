package com.lixh.device.transport

import com.google.gson.JsonObject
import java.time.Instant
import java.util.UUID

enum class InboxTaskStatus {
    RECEIVED, ACCEPTED, STARTED, INTERRUPTED, SUCCEEDED, FAILED, CANCELLED, EXPIRED;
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

data class TaskOutboxEvent(
    val eventId: String,
    val taskId: String,
    val type: String,
    val payloadJson: String,
    val createdAt: Instant
) {
    init {
        require(eventId.isNotBlank() && eventId.length <= 128)
        require(taskId.isNotBlank() && taskId.length <= 128)
        require(type in EVENT_TYPES)
        require(payloadJson.isNotBlank() && payloadJson.length <= 16_384)
    }

    companion object {
        val EVENT_TYPES = setOf(
            "task.received", "task.accepted", "task.started",
            "task.completed", "task.failed", "task.cancelled"
        )
    }
}

data class TaskOutboxRecord(val sequence: Long, val event: TaskOutboxEvent)

sealed interface InboxReceiveResult {
    data class Stored(val record: TaskInboxRecord) : InboxReceiveResult
    data class Duplicate(val record: TaskInboxRecord) : InboxReceiveResult
}

class TaskIdPayloadConflictException(taskId: String) :
    IllegalStateException("Task ID '$taskId' was reused with a different payload.")

class TaskInboxStateException(taskId: String, from: InboxTaskStatus, to: InboxTaskStatus) :
    IllegalStateException("Task '$taskId' cannot transition from $from to $to.")

interface TaskInboxStore {
    fun insertIfAbsent(record: TaskInboxRecord, event: TaskOutboxEvent): Pair<TaskInboxRecord, Boolean>
    fun get(taskId: String): TaskInboxRecord?
    fun transition(
        taskId: String,
        expected: InboxTaskStatus,
        next: InboxTaskStatus,
        updatedAt: Instant,
        event: TaskOutboxEvent
    ): TaskInboxRecord?
    fun recoverStarted(
        updatedAt: Instant,
        eventFactory: (TaskInboxRecord) -> TaskOutboxEvent
    ): List<TaskInboxRecord>
    fun pendingEvents(limit: Int): List<TaskOutboxRecord>
    fun acknowledgedSequence(): Long
    fun acknowledgeThrough(sequence: Long): Long
}

/** Durable inbox policy. State transitions and outbox events must be atomic in the store. */
class TaskInbox(
    private val store: TaskInboxStore,
    private val eventId: () -> String = { UUID.randomUUID().toString() },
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
        val (stored, inserted) = store.insertIfAbsent(candidate, event(candidate, now))
        if (stored.payloadSha256 != offer.payloadSha256) {
            throw TaskIdPayloadConflictException(offer.taskId)
        }
        return if (inserted) InboxReceiveResult.Stored(stored) else InboxReceiveResult.Duplicate(stored)
    }

    fun accept(offer: ValidatedTaskOffer): TaskInboxRecord {
        val stored = store.get(offer.taskId)
            ?: throw TaskInboxStateException(offer.taskId, InboxTaskStatus.RECEIVED, InboxTaskStatus.ACCEPTED)
        if (stored.payloadSha256 != offer.payloadSha256) throw TaskIdPayloadConflictException(offer.taskId)
        val now = clock()
        val next = if (offer.expiresAt.isAfter(now)) InboxTaskStatus.ACCEPTED else InboxTaskStatus.EXPIRED
        return transition(offer.taskId, InboxTaskStatus.RECEIVED, next, now)
    }

    fun markReceivedFailure(taskId: String) =
        transition(taskId, InboxTaskStatus.RECEIVED, InboxTaskStatus.FAILED)

    fun markAcceptedFailure(taskId: String) =
        transition(taskId, InboxTaskStatus.ACCEPTED, InboxTaskStatus.FAILED)

    fun markAcceptedExpired(taskId: String) =
        transition(taskId, InboxTaskStatus.ACCEPTED, InboxTaskStatus.EXPIRED)

    fun markStarted(taskId: String) =
        transition(taskId, InboxTaskStatus.ACCEPTED, InboxTaskStatus.STARTED)

    fun markTerminal(
        taskId: String,
        terminal: InboxTaskStatus,
        resultCode: String? = null
    ): TaskInboxRecord {
        require(terminal.isTerminal) { "A terminal inbox status is required." }
        require(resultCode == null || (resultCode.isNotBlank() && resultCode.length <= 64)) {
            "Terminal result code is invalid."
        }
        return transition(taskId, InboxTaskStatus.STARTED, terminal, resultCode = resultCode)
    }

    fun get(taskId: String): TaskInboxRecord? = store.get(taskId)

    fun pendingEvents(limit: Int = DEFAULT_OUTBOX_BATCH_SIZE): List<TaskOutboxRecord> {
        require(limit in 1..MAX_OUTBOX_BATCH_SIZE)
        return store.pendingEvents(limit)
    }

    fun acknowledgedSequence(): Long = store.acknowledgedSequence()

    fun acknowledgeEventsThrough(sequence: Long): Long = store.acknowledgeThrough(sequence)

    fun recoverInterruptedTasks(): List<TaskInboxRecord> =
        store.recoverStarted(clock()) { record ->
            event(record.copy(status = InboxTaskStatus.INTERRUPTED), clock())
        }

    private fun transition(
        taskId: String,
        expected: InboxTaskStatus,
        next: InboxTaskStatus,
        updatedAt: Instant = clock(),
        resultCode: String? = null
    ): TaskInboxRecord {
        val eventRecord = TaskInboxRecord(taskId, "", "", next, updatedAt, updatedAt)
        return store.transition(taskId, expected, next, updatedAt, event(eventRecord, updatedAt, resultCode))
            ?: throw TaskInboxStateException(taskId, expected, next)
    }

    private fun event(record: TaskInboxRecord, at: Instant, resultCode: String? = null): TaskOutboxEvent {
        val type = when (record.status) {
            InboxTaskStatus.RECEIVED -> "task.received"
            InboxTaskStatus.ACCEPTED -> "task.accepted"
            InboxTaskStatus.STARTED -> "task.started"
            InboxTaskStatus.SUCCEEDED -> "task.completed"
            InboxTaskStatus.CANCELLED -> "task.cancelled"
            InboxTaskStatus.INTERRUPTED, InboxTaskStatus.FAILED, InboxTaskStatus.EXPIRED -> "task.failed"
        }
        val payload = JsonObject().apply {
            addProperty("taskId", record.taskId)
            addProperty("status", record.status.name)
            addProperty("occurredAt", at.toString())
            val stableResultCode = resultCode ?: when (record.status) {
                InboxTaskStatus.INTERRUPTED -> "process_interrupted"
                InboxTaskStatus.EXPIRED -> "task_expired"
                else -> null
            }
            if (stableResultCode != null) addProperty("resultCode", stableResultCode)
        }
        return TaskOutboxEvent(eventId(), record.taskId, type, payload.toString(), at)
    }

    companion object {
        const val DEFAULT_OUTBOX_BATCH_SIZE = 100
        const val MAX_OUTBOX_BATCH_SIZE = 500
    }
}
