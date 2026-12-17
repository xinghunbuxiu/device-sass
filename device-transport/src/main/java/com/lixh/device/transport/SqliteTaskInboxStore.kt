package com.lixh.device.transport

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant

/**
 * SQLite-backed task inbox and durable event outbox.
 * Each lifecycle mutation and its event are committed in one transaction.
 */
class SqliteTaskInboxStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION
), TaskInboxStore {

    override fun onCreate(db: SQLiteDatabase) {
        createInboxTable(db)
        createOutboxTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2 && newVersion >= 2) createOutboxTables(db)
        if (newVersion > DATABASE_VERSION) {
            throw IllegalStateException("Unsupported task inbox database version $newVersion.")
        }
    }

    override fun insertIfAbsent(
        record: TaskInboxRecord,
        event: TaskOutboxEvent
    ): Pair<TaskInboxRecord, Boolean> {
        require(event.taskId == record.taskId)
        val db = writableDatabase
        db.beginTransaction()
        try {
            queryRecord(db, record.taskId)?.let {
                db.setTransactionSuccessful()
                return it to false
            }
            db.insertOrThrow(TABLE_TASKS, null, record.toContentValues())
            insertEvent(db, event)
            db.setTransactionSuccessful()
            return record to true
        } finally {
            db.endTransaction()
        }
    }

    override fun get(taskId: String): TaskInboxRecord? = queryRecord(readableDatabase, taskId)

    override fun transition(
        taskId: String,
        expected: InboxTaskStatus,
        next: InboxTaskStatus,
        updatedAt: Instant,
        event: TaskOutboxEvent
    ): TaskInboxRecord? {
        require(event.taskId == taskId)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put(COLUMN_STATUS, next.name)
                put(COLUMN_UPDATED_AT, updatedAt.toString())
            }
            val changed = db.update(
                TABLE_TASKS, values,
                "$COLUMN_TASK_ID = ? AND $COLUMN_STATUS = ?",
                arrayOf(taskId, expected.name)
            )
            if (changed != 1) return null
            insertEvent(db, event)
            val updated = queryRecord(db, taskId)
            db.setTransactionSuccessful()
            return updated
        } finally {
            db.endTransaction()
        }
    }

    override fun recoverStarted(
        updatedAt: Instant,
        eventFactory: (TaskInboxRecord) -> TaskOutboxEvent
    ): List<TaskInboxRecord> {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val ids = mutableListOf<String>()
            db.query(
                TABLE_TASKS, arrayOf(COLUMN_TASK_ID),
                "$COLUMN_STATUS = ?", arrayOf(InboxTaskStatus.STARTED.name),
                null, null, "$COLUMN_RECEIVED_AT ASC"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    ids += cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_TASK_ID))
                }
            }
            val recovered = mutableListOf<TaskInboxRecord>()
            ids.forEach { id ->
                val values = ContentValues().apply {
                    put(COLUMN_STATUS, InboxTaskStatus.INTERRUPTED.name)
                    put(COLUMN_UPDATED_AT, updatedAt.toString())
                }
                val changed = db.update(
                    TABLE_TASKS, values,
                    "$COLUMN_TASK_ID = ? AND $COLUMN_STATUS = ?",
                    arrayOf(id, InboxTaskStatus.STARTED.name)
                )
                if (changed == 1) {
                    val record = queryRecord(db, id) ?: return@forEach
                    insertEvent(db, eventFactory(record))
                    recovered += record
                }
            }
            db.setTransactionSuccessful()
            return recovered
        } finally {
            db.endTransaction()
        }
    }

    override fun pendingEvents(limit: Int): List<TaskOutboxRecord> {
        require(limit in 1..MAX_OUTBOX_BATCH_SIZE)
        val db = readableDatabase
        val acknowledged = acknowledgedSequence(db)
        return db.query(
            TABLE_OUTBOX, null,
            "$COLUMN_SEQUENCE > ?", arrayOf(acknowledged.toString()),
            null, null, "$COLUMN_SEQUENCE ASC", limit.toString()
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.toOutboxRecord())
            }
        }
    }

    override fun acknowledgedSequence(): Long = acknowledgedSequence(readableDatabase)

    override fun acknowledgeThrough(sequence: Long): Long {
        require(sequence >= 0) { "Acknowledged sequence cannot be negative." }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val current = acknowledgedSequence(db)
            require(sequence >= current) { "Outbox acknowledgement cannot move backwards." }
            val maximum = db.rawQuery(
                "SELECT COALESCE(MAX($COLUMN_SEQUENCE), 0) FROM $TABLE_OUTBOX",
                null
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            }
            require(sequence <= maximum) { "Outbox acknowledgement exceeds the last stored event." }
            val values = ContentValues().apply { put(COLUMN_ACK_SEQUENCE, sequence) }
            db.update(
                TABLE_OUTBOX_META, values,
                "$COLUMN_META_ID = ?", arrayOf(META_SINGLETON_ID.toString())
            )
            db.setTransactionSuccessful()
            return sequence
        } finally {
            db.endTransaction()
        }
    }

    private fun insertEvent(db: SQLiteDatabase, event: TaskOutboxEvent) {
        val values = ContentValues().apply {
            put(COLUMN_EVENT_ID, event.eventId)
            put(COLUMN_EVENT_TASK_ID, event.taskId)
            put(COLUMN_EVENT_TYPE, event.type)
            put(COLUMN_EVENT_PAYLOAD, event.payloadJson)
            put(COLUMN_EVENT_CREATED_AT, event.createdAt.toString())
        }
        db.insertOrThrow(TABLE_OUTBOX, null, values)
    }

    private fun acknowledgedSequence(db: SQLiteDatabase): Long =
        db.query(
            TABLE_OUTBOX_META, arrayOf(COLUMN_ACK_SEQUENCE),
            "$COLUMN_META_ID = ?", arrayOf(META_SINGLETON_ID.toString()),
            null, null, null, "1"
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        }

    private fun queryRecord(db: SQLiteDatabase, taskId: String): TaskInboxRecord? =
        db.query(
            TABLE_TASKS, null, "$COLUMN_TASK_ID = ?", arrayOf(taskId),
            null, null, null, "1"
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.toRecord() else null
        }

    private fun TaskInboxRecord.toContentValues() = ContentValues().apply {
        put(COLUMN_TASK_ID, taskId)
        put(COLUMN_PAYLOAD_HASH, payloadSha256)
        put(COLUMN_PAYLOAD_JSON, payloadJson)
        put(COLUMN_STATUS, status.name)
        put(COLUMN_RECEIVED_AT, receivedAt.toString())
        put(COLUMN_UPDATED_AT, updatedAt.toString())
    }

    private fun android.database.Cursor.toRecord() = TaskInboxRecord(
        taskId = getString(getColumnIndexOrThrow(COLUMN_TASK_ID)),
        payloadSha256 = getString(getColumnIndexOrThrow(COLUMN_PAYLOAD_HASH)),
        payloadJson = getString(getColumnIndexOrThrow(COLUMN_PAYLOAD_JSON)),
        status = InboxTaskStatus.valueOf(getString(getColumnIndexOrThrow(COLUMN_STATUS))),
        receivedAt = Instant.parse(getString(getColumnIndexOrThrow(COLUMN_RECEIVED_AT))),
        updatedAt = Instant.parse(getString(getColumnIndexOrThrow(COLUMN_UPDATED_AT)))
    )

    private fun android.database.Cursor.toOutboxRecord() = TaskOutboxRecord(
        sequence = getLong(getColumnIndexOrThrow(COLUMN_SEQUENCE)),
        event = TaskOutboxEvent(
            eventId = getString(getColumnIndexOrThrow(COLUMN_EVENT_ID)),
            taskId = getString(getColumnIndexOrThrow(COLUMN_EVENT_TASK_ID)),
            type = getString(getColumnIndexOrThrow(COLUMN_EVENT_TYPE)),
            payloadJson = getString(getColumnIndexOrThrow(COLUMN_EVENT_PAYLOAD)),
            createdAt = Instant.parse(getString(getColumnIndexOrThrow(COLUMN_EVENT_CREATED_AT)))
        )
    )

    private fun createInboxTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_TASKS (
                task_id TEXT PRIMARY KEY NOT NULL,
                payload_sha256 TEXT NOT NULL,
                payload_json TEXT NOT NULL,
                status TEXT NOT NULL,
                received_at TEXT NOT NULL,
                updated_at TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_task_inbox_status ON $TABLE_TASKS(status)")
    }

    private fun createOutboxTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_OUTBOX (
                $COLUMN_SEQUENCE INTEGER PRIMARY KEY AUTOINCREMENT,
                $COLUMN_EVENT_ID TEXT NOT NULL UNIQUE,
                $COLUMN_EVENT_TASK_ID TEXT NOT NULL,
                $COLUMN_EVENT_TYPE TEXT NOT NULL,
                $COLUMN_EVENT_PAYLOAD TEXT NOT NULL,
                $COLUMN_EVENT_CREATED_AT TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE $TABLE_OUTBOX_META (
                $COLUMN_META_ID INTEGER PRIMARY KEY,
                $COLUMN_ACK_SEQUENCE INTEGER NOT NULL
            )
            """.trimIndent()
        )
        val initial = ContentValues().apply {
            put(COLUMN_META_ID, META_SINGLETON_ID)
            put(COLUMN_ACK_SEQUENCE, 0L)
        }
        db.insertOrThrow(TABLE_OUTBOX_META, null, initial)
    }

    companion object {
        private const val DATABASE_NAME = "lixh_task_inbox.db"
        private const val DATABASE_VERSION = 2
        private const val TABLE_TASKS = "task_inbox"
        private const val TABLE_OUTBOX = "task_event_outbox"
        private const val TABLE_OUTBOX_META = "task_event_outbox_meta"
        private const val META_SINGLETON_ID = 1
        private const val COLUMN_TASK_ID = "task_id"
        private const val COLUMN_PAYLOAD_HASH = "payload_sha256"
        private const val COLUMN_PAYLOAD_JSON = "payload_json"
        private const val COLUMN_STATUS = "status"
        private const val COLUMN_RECEIVED_AT = "received_at"
        private const val COLUMN_UPDATED_AT = "updated_at"
        private const val COLUMN_SEQUENCE = "sequence"
        private const val COLUMN_EVENT_ID = "event_id"
        private const val COLUMN_EVENT_TASK_ID = "event_task_id"
        private const val COLUMN_EVENT_TYPE = "event_type"
        private const val COLUMN_EVENT_PAYLOAD = "event_payload_json"
        private const val COLUMN_EVENT_CREATED_AT = "event_created_at"
        private const val COLUMN_META_ID = "id"
        private const val COLUMN_ACK_SEQUENCE = "acknowledged_sequence"
        private const val MAX_OUTBOX_BATCH_SIZE = 500
    }
}
