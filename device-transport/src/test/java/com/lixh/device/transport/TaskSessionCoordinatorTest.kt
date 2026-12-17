package com.lixh.device.transport

import com.google.gson.JsonParser
import com.lixh.device.task.TaskActionExecutor
import com.lixh.device.task.TaskActionResult
import com.lixh.device.task.TaskRunControl
import com.lixh.device.task.TaskSession
import com.lixh.device.task.TaskState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.concurrent.Executor

class TaskSessionCoordinatorTest {
    private val directWorker = Executor { command -> command.run() }

    @Test
    fun persistsLifecycleAndDoesNotExecuteDuplicateOfferTwice() {
        val now = Instant.parse("2026-12-16T12:00:00Z")
        val store = MemoryStore()
        val inbox = TaskInbox(store) { now }
        var factoryCalls = 0
        var actionCalls = 0
        val coordinator = TaskSessionCoordinator(
            inbox = inbox,
            offerValidator = TaskOfferValidator("device-001") { now },
            sessionFactory = {
                factoryCalls++
                TaskSession(
                    TaskActionExecutor { _, _, _ ->
                        actionCalls++
                        TaskActionResult.success()
                    },
                    directWorker
                )
            },
            clock = { now }
        )

        val first = coordinator.receive(validOffer())
        assertTrue(first is InboxReceiveResult.Stored)
        val started = coordinator.acceptAndStart("task-001")
        assertTrue(started is CoordinatorStartResult.Started)
        assertEquals(TaskState.SUCCEEDED, (started as CoordinatorStartResult.Started).completion.get().state)
        assertEquals(InboxTaskStatus.SUCCEEDED, inbox.get("task-001")?.status)
        assertEquals(
            listOf("task.received", "task.accepted", "task.started", "task.completed"),
            inbox.pendingEvents().map { it.event.type }
        )

        val duplicate = coordinator.receive(validOffer())
        assertTrue(duplicate is InboxReceiveResult.Duplicate)
        val duplicateStart = coordinator.acceptAndStart("task-001")
        assertTrue(duplicateStart is CoordinatorStartResult.NotStarted)
        assertEquals(1, factoryCalls)
        assertEquals(1, actionCalls)
        assertEquals(4, inbox.pendingEvents().size)
    }

    @Test
    fun expiresReceivedOfferBeforeAcceptingOrCreatingSession() {
        var now = Instant.parse("2026-12-16T12:00:00Z")
        val store = MemoryStore()
        val inbox = TaskInbox(store) { now }
        var factoryCalled = false
        val coordinator = TaskSessionCoordinator(
            inbox = inbox,
            offerValidator = TaskOfferValidator("device-001") { now },
            sessionFactory = {
                factoryCalled = true
                TaskSession(TaskActionExecutor { _, _, _ -> TaskActionResult.success() }, directWorker)
            },
            clock = { now }
        )
        coordinator.receive(validOffer())
        now = now.plusSeconds(3_601)

        val result = coordinator.acceptAndStart("task-001")

        assertTrue(result is CoordinatorStartResult.NotStarted)
        assertEquals(InboxTaskStatus.EXPIRED, inbox.get("task-001")?.status)
        assertFalse(factoryCalled)
    }

    @Test
    fun expiresAcceptedOfferAfterProcessDelayInsteadOfMarkingItFailed() {
        var now = Instant.parse("2026-12-16T12:00:00Z")
        val store = MemoryStore()
        val inbox = TaskInbox(store) { now }
        var factoryCalled = false
        val coordinator = TaskSessionCoordinator(
            inbox = inbox,
            offerValidator = TaskOfferValidator("device-001") { now },
            sessionFactory = {
                factoryCalled = true
                TaskSession(TaskActionExecutor { _, _, _ -> TaskActionResult.success() }, directWorker)
            },
            clock = { now }
        )
        coordinator.receive(validOffer())
        inbox.accept(validatedOffer(now))
        now = now.plusSeconds(3_601)

        val result = coordinator.acceptAndStart("task-001")

        assertTrue(result is CoordinatorStartResult.NotStarted)
        assertEquals(InboxTaskStatus.EXPIRED, inbox.get("task-001")?.status)
        assertFalse(factoryCalled)
    }

    @Test
    fun expiresOfferIfSessionConstructionCrossesExpiryBoundary() {
        var now = Instant.parse("2026-12-16T12:00:00Z")
        val store = MemoryStore()
        val inbox = TaskInbox(store) { now }
        var actionCalls = 0
        val coordinator = TaskSessionCoordinator(
            inbox = inbox,
            offerValidator = TaskOfferValidator("device-001") { now },
            sessionFactory = {
                now = now.plusSeconds(3_601)
                TaskSession(
                    TaskActionExecutor { _, _, _ ->
                        actionCalls++
                        TaskActionResult.success()
                    },
                    directWorker
                )
            },
            clock = { now }
        )
        coordinator.receive(validOffer())

        val result = coordinator.acceptAndStart("task-001")

        assertTrue(result is CoordinatorStartResult.NotStarted)
        assertEquals(InboxTaskStatus.EXPIRED, inbox.get("task-001")?.status)
        assertEquals(0, actionCalls)
    }

    @Test
    fun failsClosedWhenPersistedOfferNoLongerValidates() {
        val now = Instant.parse("2026-12-16T12:00:00Z")
        val store = MemoryStore()
        val inbox = TaskInbox(store) { now }
        var factoryCalled = false
        val coordinator = TaskSessionCoordinator(
            inbox = inbox,
            offerValidator = TaskOfferValidator("device-001") { now },
            sessionFactory = {
                factoryCalled = true
                TaskSession(TaskActionExecutor { _, _, _ -> TaskActionResult.success() }, directWorker)
            },
            clock = { now }
        )
        coordinator.receive(validOffer())
        store.replacePayload("task-001", "{}")

        val result = coordinator.acceptAndStart("task-001")

        assertTrue(result is CoordinatorStartResult.NotStarted)
        assertEquals(InboxTaskStatus.FAILED, inbox.get("task-001")?.status)
        assertFalse(factoryCalled)
    }

    @Test
    fun recoversStartedTaskAsInterruptedAndNeverReplaysIt() {
        val now = Instant.parse("2026-12-16T12:00:00Z")
        val store = MemoryStore()
        val inbox = TaskInbox(store) { now }
        var factoryCalls = 0
        val coordinator = TaskSessionCoordinator(
            inbox = inbox,
            offerValidator = TaskOfferValidator("device-001") { now },
            sessionFactory = {
                factoryCalls++
                TaskSession(TaskActionExecutor { _, _, _ -> TaskActionResult.success() }, directWorker)
            },
            clock = { now }
        )
        coordinator.receive(validOffer())
        inbox.accept(validatedOffer(now))
        inbox.markStarted("task-001")

        val recovered = coordinator.recoverOnStartup()
        assertEquals(InboxTaskStatus.INTERRUPTED, recovered.single().status)
        val result = coordinator.acceptAndStart("task-001")

        assertTrue(result is CoordinatorStartResult.NotStarted)
        assertEquals(0, factoryCalls)
        assertEquals(InboxTaskStatus.INTERRUPTED, inbox.get("task-001")?.status)
    }

    @Test
    fun resumesAcceptedTaskBecauseExecutorHadNotStartedYet() {
        val now = Instant.parse("2026-12-16T12:00:00Z")
        val store = MemoryStore()
        val inbox = TaskInbox(store) { now }
        var actionCalls = 0
        val coordinator = TaskSessionCoordinator(
            inbox = inbox,
            offerValidator = TaskOfferValidator("device-001") { now },
            sessionFactory = {
                TaskSession(
                    TaskActionExecutor { _, _, _ ->
                        actionCalls++
                        TaskActionResult.success()
                    },
                    directWorker
                )
            },
            clock = { now }
        )
        coordinator.receive(validOffer())
        inbox.accept(validatedOffer(now)) // Simulate process death after ACCEPTED was committed.

        val result = coordinator.acceptAndStart("task-001")

        assertTrue(result is CoordinatorStartResult.Started)
        assertEquals(TaskState.SUCCEEDED, (result as CoordinatorStartResult.Started).completion.get().state)
        assertEquals(1, actionCalls)
        assertEquals(InboxTaskStatus.SUCCEEDED, inbox.get("task-001")?.status)
    }

    private fun validatedOffer(now: Instant) =
        TaskOfferValidator("device-001") { now }
            .validate(JsonParser.parseString(validOffer()).asJsonObject)

    private fun validOffer() =
        """{"taskId":"task-001","deviceId":"device-001","expiresAt":"2026-12-16T13:00:00Z","maxRuntimeMs":60000,"script":{"schemaVersion":1,"scriptId":"coordinator-test","version":1,"steps":[{"id":"capture","action":"capture_screen"},{"id":"finish","action":"finish","resultCode":"done"}]}}"""

    private class MemoryStore : TaskInboxStore {
        private val records = linkedMapOf<String, TaskInboxRecord>()

        fun replacePayload(taskId: String, payload: String) {
            records[taskId] = records.getValue(taskId).copy(payloadJson = payload)
        }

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
