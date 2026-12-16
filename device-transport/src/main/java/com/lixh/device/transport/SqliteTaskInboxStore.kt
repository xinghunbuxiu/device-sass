package com.lixh.device.transport

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant

/**
 * SQLite-backed task inbox. State mutations commit before callers may acknowledge them remotely.
 */
class SqliteTaskInboxStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION
), TaskInboxStore {

    override fun onCreate(db: SQLiteDatabase) {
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

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw IllegalStateException("No task inbox migration is defined for database version $oldVersion.")
    }

    override fun insertIfAbsent(record: TaskInboxRecord): Pair<TaskInboxRecord, Boolean> {
        val db = writableDatabase
        db.beginTransaction()
        try {
            queryRecord(db, record.taskId)?.let {
                db.setTransactionSuccessful()
                return it to false
            }
            db.insertOrThrow(TABLE_TASKS, null, record.toContentValues())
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
        updatedAt: Instant
    ): TaskInboxRecord? {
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
            val updated = queryRecord(db, taskId)
            db.setTransactionSuccessful()
            return updated
        } finally {
            db.endTransaction()
        }
    }

    override fun recoverStarted(updatedAt: Instant): List<TaskInboxRecord> {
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
            if (ids.isNotEmpty()) {
                val values = ContentValues().apply {
                    put(COLUMN_STATUS, InboxTaskStatus.INTERRUPTED.name)
                    put(COLUMN_UPDATED_AT, updatedAt.toString())
                }
                db.update(
                    TABLE_TASKS, values,
                    "$COLUMN_STATUS = ?", arrayOf(InboxTaskStatus.STARTED.name)
                )
            }
            val recovered = ids.mapNotNull { queryRecord(db, it) }
            db.setTransactionSuccessful()
            return recovered
        } finally {
            db.endTransaction()
        }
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

    companion object {
        private const val DATABASE_NAME = "lixh_task_inbox.db"
        private const val DATABASE_VERSION = 1
        private const val TABLE_TASKS = "task_inbox"
        private const val COLUMN_TASK_ID = "task_id"
        private const val COLUMN_PAYLOAD_HASH = "payload_sha256"
        private const val COLUMN_PAYLOAD_JSON = "payload_json"
        private const val COLUMN_STATUS = "status"
        private const val COLUMN_RECEIVED_AT = "received_at"
        private const val COLUMN_UPDATED_AT = "updated_at"
    }
}
