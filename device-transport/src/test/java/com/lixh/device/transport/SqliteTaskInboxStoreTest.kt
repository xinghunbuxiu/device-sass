package com.lixh.device.transport

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
        context.deleteDatabase("lixh_task_inbox.db")
    }

    @After
    fun tearDown() {
        store?.close()
        context.deleteDatabase("lixh_task_inbox.db")
    }

    @Test
    fun persistsStateAcrossStoreRecreationAndRecoversStartedTask() {
        val now = Instant.parse("2026-12-16T12:00:00Z")
        val firstStore = SqliteTaskInboxStore(context)
        store = firstStore
        val inbox = TaskInbox(firstStore) { now }
        inbox.receive(recordOffer())
        inbox.accept("task-001")
        inbox.markStarted("task-001")
        firstStore.close()

        val reopened = SqliteTaskInboxStore(context)
        store = reopened
        assertEquals(InboxTaskStatus.STARTED, reopened.get("task-001")?.status)

        val recovered = TaskInbox(reopened) { now.plusSeconds(5) }.recoverInterruptedTasks()
        assertEquals(1, recovered.size)
        assertEquals(InboxTaskStatus.INTERRUPTED, recovered.single().status)
        assertEquals(InboxTaskStatus.INTERRUPTED, reopened.get("task-001")?.status)
    }

    @Test
    fun duplicateInsertReturnsExistingRecordWithoutReplacingState() {
        val now = Instant.parse("2026-12-16T12:00:00Z")
        val db = SqliteTaskInboxStore(context)
        store = db
        val record = recordOffer(now)
        val first = db.insertIfAbsent(record)
        assertEquals(true, first.second)
        db.transition("task-001", InboxTaskStatus.RECEIVED, InboxTaskStatus.ACCEPTED, now)
        val duplicate = db.insertIfAbsent(record)
        assertEquals(false, duplicate.second)
        assertEquals(InboxTaskStatus.ACCEPTED, duplicate.first.status)
        assertNotNull(db.get("task-001"))
    }

    private fun recordOffer(now: Instant = Instant.parse("2026-12-16T12:00:00Z")) =
        TaskInboxRecord(
            taskId = "task-001",
            payloadSha256 = "a".repeat(64),
            payloadJson = """{"taskId":"task-001"}""",
            status = InboxTaskStatus.RECEIVED,
            receivedAt = now,
            updatedAt = now
        )
}
