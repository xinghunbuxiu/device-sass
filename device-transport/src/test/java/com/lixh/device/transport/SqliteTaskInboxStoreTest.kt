package com.lixh.device.transport

import android.content.Context
import com.google.gson.JsonParser
import com.lixh.device.task.TaskScriptJsonCodec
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
        val offer = validatedOffer(now)
        inbox.receive(offer)
        inbox.accept(offer)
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
        val offer = validatedOffer(now)
        val record = TaskInboxRecord(
            taskId = offer.taskId,
            payloadSha256 = offer.payloadSha256,
            payloadJson = offer.canonicalPayload,
            status = InboxTaskStatus.RECEIVED,
            receivedAt = now,
            updatedAt = now
        )
        val first = db.insertIfAbsent(record)
        assertEquals(true, first.second)
        db.transition("task-001", InboxTaskStatus.RECEIVED, InboxTaskStatus.ACCEPTED, now)
        val duplicate = db.insertIfAbsent(record)
        assertEquals(false, duplicate.second)
        assertEquals(InboxTaskStatus.ACCEPTED, duplicate.first.status)
        assertNotNull(db.get("task-001"))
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
}
