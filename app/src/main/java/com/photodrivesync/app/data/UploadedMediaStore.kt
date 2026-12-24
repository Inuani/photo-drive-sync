package com.photodrivesync.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class UploadedMediaStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_NAME (
                media_key TEXT PRIMARY KEY,
                drive_file_id TEXT NOT NULL,
                display_name TEXT NOT NULL,
                size_bytes INTEGER NOT NULL,
                date_modified INTEGER NOT NULL,
                uploaded_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Future schema migrations go here.
    }

    fun getUploadedKeys(): Set<String> {
        val result = HashSet<String>()
        readableDatabase.rawQuery("SELECT media_key FROM $TABLE_NAME", null).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.getString(0))
            }
        }
        return result
    }

    fun markUploaded(
        mediaKey: String,
        driveFileId: String,
        displayName: String,
        sizeBytes: Long,
        dateModified: Long
    ) {
        val values = ContentValues().apply {
            put("media_key", mediaKey)
            put("drive_file_id", driveFileId)
            put("display_name", displayName)
            put("size_bytes", sizeBytes)
            put("date_modified", dateModified)
            put("uploaded_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(
            TABLE_NAME,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun markBatchUploaded(keysToDriveIds: Map<String, String>) {
        if (keysToDriveIds.isEmpty()) return
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for ((mediaKey, driveId) in keysToDriveIds) {
                val values = ContentValues().apply {
                    put("media_key", mediaKey)
                    put("drive_file_id", driveId)
                    put("display_name", "")
                    put("size_bytes", 0L)
                    put("date_modified", 0L)
                    put("uploaded_at", now)
                }
                db.insertWithOnConflict(
                    TABLE_NAME,
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun countUploaded(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $TABLE_NAME", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun clearAll() {
        writableDatabase.delete(TABLE_NAME, null, null)
    }

    companion object {
        private const val DB_NAME = "uploaded_media.db"
        private const val DB_VERSION = 1
        private const val TABLE_NAME = "uploaded_media"
    }
}
