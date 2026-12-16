package com.lixh.device.transport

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
    }

    @Test
    fun rejectsSameTaskIdWithDifferentPayload() {
        inbox.receive(offer)
        val changed = offer.copy(payloadSha256 = "b".repeat(64))
        assertThrows(TaskIdPayloadConflictException::class.java) { inbox.receive(changed) }
    }

    @Test
    fun enforcesDurableStateSequence() {
        inbox.receive(offer)
        assertEquals(InboxTaskStatus.ACCEPTED, inbox.accept("task-001").status)
        assertEquals(InboxTaskStatus.STARTED, inbox.markStarted("task-001").status)
        assertEquals(InboxTaskStatus.SUCCEEDED, inbox.markTerminal("task-001", InboxTaskStatus.SUCCEEDED).status)
        assertThrows(TaskInboxStateException::class.java) { inbox.markStarted("task-001") }
    }

    @Test
    fun recoversStartedTasksAsInterruptedInsteadOfReplaying() {
        inbox.receive(offer)
        inbox.accept("task-001")
        inbox.markStarted("task-001")
        val recovered = inbox.recoverInterruptedTasks()
        assertEquals(1, recovered.size)
        assertEquals(InboxTaskStatus.INTERRUPTED, recovered.single().status)
        assertNotNull(inbox.get("task-001"))
    }

    private class MemoryTaskInboxStore : TaskInboxStore {
        val records = linkedMapOf<String, TaskInboxRecord>()

        override fun insertIfAbsent(record: TaskInboxRecord): Pair<TaskInboxRecord, Boolean> {
            val existing = records[record.taskId]
            if (existing != null) return existing to false
            records[record.taskId] = record
            return record to true
        }

        override fun get(taskId: String): TaskInboxRecord? = records[taskId]

        override fun transition(
            taskId: String,
            expected: InboxTaskStatus,
            next: InboxTaskStatus,
            updatedAt: Instant
        ): TaskInboxRecord? {
            val current = records[taskId] ?: return null
            if (current.status != expected) return null
            return current.copy(status = next, updatedAt = updatedAt).also { records[taskId] = it }
        }

        override fun recoverStarted(updatedAt: Instant): List<TaskInboxRecord> =
            records.values.filter { it.status == InboxTaskStatus.STARTED }.map {
                it.copy(status = InboxTaskStatus.INTERRUPTED, updatedAt = updatedAt)
                    .also { recovered -> records[recovered.taskId] = recovered }
            }
    }
}
