package com.lixh.device.transport

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant

class TaskInboxTest {
    private val now = Instant.parse("2026-12-16T12:00:00Z")
    private val store = MemoryTaskInboxStore()
    private val inbox = TaskInbox(store) { now }
    private val offer = ValidatedTaskOffer(
        taskId = "task-001",
        deviceId = "device-001",
        expiresAt = now.plusSeconds(300),
        maxRuntimeMs = 60_000,
        script = com.lixh.device.task.TaskScript(
            1, "demo", 1,
            listOf(com.lixh.device.task.TaskStep("finish", com.lixh.device.task.FinishAction()))
        ),
        canonicalPayload = """{"taskId":"task-001"}""",
        payloadSha256 = "a".repeat(64)
    )

    @Test
    fun storesOfferBeforeAcceptanceAndMakesDuplicateIdempotent() {
        val first = inbox.receive(offer)
        assertEquals(InboxTaskStatus.RECEIVED, (first as InboxReceiveResult.Stored).record.status)
        val duplicate = inbox.receive(offer)
        assertEquals(InboxTaskStatus.RECEIVED, (duplicate as InboxReceiveResult.Duplicate).record.status)
        assertEquals(1, store.records.size)
        assertEquals(1, inbox.pendingEvents().size)
        assertEquals("task.received", inbox.pendingEvents().single().event.type)
    }

    @Test
    fun rejectsSameTaskIdWithDifferentPayload() {
        inbox.receive(offer)
        val changed = offer.copy(payloadSha256 = "b".repeat(64))
        assertThrows(TaskIdPayloadConflictException::class.java) { inbox.receive(changed) }
        assertEquals(1, inbox.pendingEvents().size)
    }

    @Test
    fun persistsEveryLifecycleTransitionToOutbox() {
        inbox.receive(offer)
        inbox.accept(offer)
        inbox.markStarted("task-001")
        inbox.markTerminal("task-001", InboxTaskStatus.SUCCEEDED)

        assertEquals(
            listOf("task.received", "task.accepted", "task.started", "task.completed"),
            inbox.pendingEvents().map { it.event.type }
        )
        assertEquals(listOf(1L, 2L, 3L, 4L), inbox.pendingEvents().map { it.sequence })
    }

    @Test
    fun acknowledgementAdvancesMonotonicallyAndReplaysOnlyUnackedEvents() {
        inbox.receive(offer)
        inbox.accept(offer)
        inbox.markStarted("task-001")

        assertEquals(0L, inbox.acknowledgedSequence())
        assertEquals(2L, inbox.acknowledgeEventsThrough(2))
        assertEquals(listOf(3L), inbox.pendingEvents().map { it.sequence })
        assertEquals(2L, inbox.acknowledgeEventsThrough(2))
        assertThrows(IllegalArgumentException::class.java) { inbox.acknowledgeEventsThrough(1) }
        assertThrows(IllegalArgumentException::class.java) { inbox.acknowledgeEventsThrough(4) }
    }

    @Test
    fun recoversStartedTasksAsInterruptedAndPersistsRecoveryEvent() {
        inbox.receive(offer)
        inbox.accept(offer)
        inbox.markStarted("task-001")
        val recovered = inbox.recoverInterruptedTasks()

        assertEquals(1, recovered.size)
        assertEquals(InboxTaskStatus.INTERRUPTED, recovered.single().status)
        assertNotNull(inbox.get("task-001"))
        val last = inbox.pendingEvents().last()
        assertEquals("task.failed", last.event.type)
        assertEquals("INTERRUPTED", JsonParser.parseString(last.event.payloadJson).asJsonObject.get("status").asString)
    }

    private class MemoryTaskInboxStore : TaskInboxStore {
        val records = linkedMapOf<String, TaskInboxRecord>()
        private val events = mutableListOf<TaskOutboxRecord>()
        private var acknowledged = 0L

        override fun insertIfAbsent(
            record: TaskInboxRecord,
            event: TaskOutboxEvent
        ): Pair<TaskInboxRecord, Boolean> {
            val existing = records[record.taskId]
            if (existing != null) return existing to false
            records[record.taskId] = record
            events += TaskOutboxRecord(events.size + 1L, event)
            return record to true
        }

        override fun get(taskId: String): TaskInboxRecord? = records[taskId]

        override fun transition(
            taskId: String,
            expected: InboxTaskStatus,
            next: InboxTaskStatus,
            updatedAt: Instant,
            event: TaskOutboxEvent
        ): TaskInboxRecord? {
            val current = records[taskId] ?: return null
            if (current.status != expected) return null
            return current.copy(status = next, updatedAt = updatedAt).also {
                records[taskId] = it
                events += TaskOutboxRecord(events.size + 1L, event)
            }
        }

        override fun recoverStarted(
            updatedAt: Instant,
            eventFactory: (TaskInboxRecord) -> TaskOutboxEvent
        ): List<TaskInboxRecord> =
            records.values.filter { it.status == InboxTaskStatus.STARTED }.map { current ->
                current.copy(status = InboxTaskStatus.INTERRUPTED, updatedAt = updatedAt).also {
                    records[it.taskId] = it
                    events += TaskOutboxRecord(events.size + 1L, eventFactory(it))
                }
            }

        override fun pendingEvents(limit: Int): List<TaskOutboxRecord> =
            events.filter { it.sequence > acknowledged }.take(limit)

        override fun acknowledgedSequence(): Long = acknowledged

        override fun acknowledgeThrough(sequence: Long): Long {
            require(sequence >= acknowledged)
            require(sequence <= (events.lastOrNull()?.sequence ?: 0L))
            acknowledged = sequence
            return acknowledged
        }
    }
}
