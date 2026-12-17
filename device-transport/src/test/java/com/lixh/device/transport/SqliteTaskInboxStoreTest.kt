package com.lixh.device.transport

import android.content.Context
import com.google.gson.JsonParser
import com.lixh.device.task.TaskScriptJsonCodec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SqliteTaskInboxStoreTest {
    private lateinit var context: Context
    private var store: SqliteTaskInboxStore? = null

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(DATABASE_NAME)
    }

    @After
    fun tearDown() {
        store?.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun persistsInboxAndOutboxAcrossStoreRecreation() {
        val now = Instant.parse("2026-12-16T12:00:00Z")
        val firstStore = SqliteTaskInboxStore(context)
        store = firstStore
        val inbox = TaskInbox(firstStore) { now }
        val offer = validatedOffer(now)

        inbox.receive(offer)
        inbox.accept(offer)
        inbox.markStarted("task-001")
        assertEquals(3, inbox.pendingEvents().size)
        firstStore.close()

        val reopened = SqliteTaskInboxStore(context)
        store = reopened
        val reopenedInbox = TaskInbox(reopened) { now }
        assertEquals(InboxTaskStatus.STARTED, reopenedInbox.get("task-001")?.status)
        assertEquals(listOf(1L, 2L, 3L), reopenedInbox.pendingEvents().map { it.sequence })
        assertEquals(
            listOf("task.received", "task.accepted", "task.started"),
            reopenedInbox.pendingEvents().map { it.event.type }
        )
        reopened.close()
    }

    @Test
    fun duplicateInsertDoesNotAppendEventOrReplaceCurrentState() {
        val now = Instant.parse("2026-12-16T12:00:00Z")
        val db = SqliteTaskInboxStore(context)
        store = db
        val inbox = TaskInbox(db) { now }
        val offer = validatedOffer(now)

        inbox.receive(offer)
        inbox.accept(offer)
        val duplicate = inbox.receive(offer)

        assertEquals(true, duplicate is InboxReceiveResult.Duplicate)
        assertEquals(InboxTaskStatus.ACCEPTED, inbox.get("task-001")?.status)
        assertEquals(2, inbox.pendingEvents().size)
    }

    @Test
    fun rollsBackStateTransitionWhenOutboxInsertFails() {
        val now = Instant.parse("2026-12-16T12:00:00Z")
        val db = SqliteTaskInboxStore(context)
        store = db
        val inbox = TaskInbox(db, eventId = { "same-event-id" }) { now }
        val offer = validatedOffer(now)
        inbox.receive(offer)

        assertThrows(Exception::class.java) { inbox.accept(offer) }

        assertEquals(InboxTaskStatus.RECEIVED, inbox.get("task-001")?.status)
        assertEquals(1, inbox.pendingEvents().size)
    }

    @Test
    fun acknowledgementCursorSurvivesReopenAndRejectsInvalidValues() {
        val now = Instant.parse("2026-12-16T12:00:00Z")
        val first = SqliteTaskInboxStore(context)
        store = first
        val inbox = TaskInbox(first) { now }
        val offer = validatedOffer(now)
        inbox.receive(offer)
        inbox.accept(offer)
        inbox.markStarted("task-001")

        assertEquals(2L, inbox.acknowledgeEventsThrough(2))
        assertEquals(listOf(3L), inbox.pendingEvents().map { it.sequence })
        first.close()

        val reopened = SqliteTaskInboxStore(context)
        store = reopened
        val reopenedInbox = TaskInbox(reopened) { now }
        assertEquals(2L, reopenedInbox.acknowledgedSequence())
        assertEquals(listOf(3L), reopenedInbox.pendingEvents().map { it.sequence })
        assertThrows(IllegalArgumentException::class.java) { reopenedInbox.acknowledgeEventsThrough(1) }
        assertThrows(IllegalArgumentException::class.java) { reopenedInbox.acknowledgeEventsThrough(99) }
    }

    @Test
    fun recoveryAndInterruptedEventCommitTogether() {
        val now = Instant.parse("2026-12-16T12:00:00Z")
        val db = SqliteTaskInboxStore(context)
        store = db
        val inbox = TaskInbox(db) { now }
        val offer = validatedOffer(now)
        inbox.receive(offer)
        inbox.accept(offer)
        inbox.markStarted("task-001")

        val recovered = inbox.recoverInterruptedTasks()

        assertEquals(InboxTaskStatus.INTERRUPTED, recovered.single().status)
        val event = inbox.pendingEvents().last().event
        assertEquals("task.failed", event.type)
        assertEquals(
            "INTERRUPTED",
            JsonParser.parseString(event.payloadJson).asJsonObject.get("status").asString
        )
    }

    private fun validatedOffer(now: Instant): ValidatedTaskOffer {
        val payload = JsonParser.parseString(
            """{"taskId":"task-001","deviceId":"device-001","expiresAt":"2026-12-16T13:00:00Z","maxRuntimeMs":60000,"script":{"schemaVersion":1,"scriptId":"sqlite-test","version":1,"steps":[{"id":"finish","action":"finish","resultCode":"ok"}]}}"""
        ).asJsonObject
        val canonical = payload.toString()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return ValidatedTaskOffer(
            taskId = "task-001",
            deviceId = "device-001",
            expiresAt = now.plusSeconds(3600),
            maxRuntimeMs = 60_000L,
            script = TaskScriptJsonCodec.decode(payload.getAsJsonObject("script").toString()),
            canonicalPayload = canonical,
            payloadSha256 = digest
        )
    }

    companion object {
        private const val DATABASE_NAME = "lixh_task_inbox.db"
    }
}
