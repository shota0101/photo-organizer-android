package com.example.photo_organizer

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri

class PhotoDatabaseHelper(context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE photos (
                uri TEXT PRIMARY KEY,
                file_name TEXT NOT NULL,
                size INTEGER NOT NULL,
                last_modified INTEGER NOT NULL,
                status TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE photo_actions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                photo_uri TEXT NOT NULL,
                previous_status TEXT NOT NULL,
                new_status TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                undone INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY(photo_uri) REFERENCES photos(uri)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_photos_status ON photos(status)")
        db.execSQL("CREATE INDEX idx_photo_actions_undone_id ON photo_actions(undone, id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS photo_actions")
        db.execSQL("DROP TABLE IF EXISTS photos")
        onCreate(db)
    }

    @Synchronized
    fun upsertDiscoveredPhotos(photos: List<PhotoItem>) {
        val now = System.currentTimeMillis()
        writableDatabase.useTransaction {
            photos.forEach { photo ->
                val values = ContentValues().apply {
                    put("uri", photo.uri.toString())
                    put("file_name", photo.fileName)
                    put("size", photo.size)
                    put("last_modified", photo.lastModified)
                    put("status", PhotoStatus.UNCLASSIFIED.name)
                    put("updated_at", now)
                }
                insertWithOnConflict("photos", null, values, SQLiteDatabase.CONFLICT_IGNORE)

                val metadata = ContentValues().apply {
                    put("file_name", photo.fileName)
                    put("size", photo.size)
                    put("last_modified", photo.lastModified)
                }
                update("photos", metadata, "uri = ?", arrayOf(photo.uri.toString()))
            }
        }
    }

    @Synchronized
    fun listPhotos(): List<PhotoItem> {
        val result = mutableListOf<PhotoItem>()
        readableDatabase.query(
            "photos",
            arrayOf("uri", "file_name", "size", "last_modified", "status"),
            null,
            null,
            null,
            null,
            "file_name COLLATE NOCASE ASC, uri ASC"
        ).use { cursor ->
            val uriIndex = cursor.getColumnIndexOrThrow("uri")
            val fileNameIndex = cursor.getColumnIndexOrThrow("file_name")
            val sizeIndex = cursor.getColumnIndexOrThrow("size")
            val lastModifiedIndex = cursor.getColumnIndexOrThrow("last_modified")
            val statusIndex = cursor.getColumnIndexOrThrow("status")

            while (cursor.moveToNext()) {
                result += PhotoItem(
                    uri = Uri.parse(cursor.getString(uriIndex)),
                    fileName = cursor.getString(fileNameIndex),
                    size = cursor.getLong(sizeIndex),
                    lastModified = cursor.getLong(lastModifiedIndex),
                    status = PhotoStatus.valueOf(cursor.getString(statusIndex)),
                )
            }
        }
        return result
    }

    @Synchronized
    fun deletePhotosByUris(uris: Collection<String>) {
        if (uris.isEmpty()) return

        writableDatabase.useTransaction {
            uris.forEach { uri ->
                delete("photo_actions", "photo_uri = ?", arrayOf(uri))
                delete("photos", "uri = ?", arrayOf(uri))
            }
        }
    }

    @Synchronized
    fun classify(photo: PhotoItem, newStatus: PhotoStatus) {
        if (photo.status == newStatus) return

        val now = System.currentTimeMillis()
        writableDatabase.useTransaction {
            val photoValues = ContentValues().apply {
                put("status", newStatus.name)
                put("updated_at", now)
            }
            update("photos", photoValues, "uri = ?", arrayOf(photo.uri.toString()))

            val actionValues = ContentValues().apply {
                put("photo_uri", photo.uri.toString())
                put("previous_status", photo.status.name)
                put("new_status", newStatus.name)
                put("created_at", now)
                put("undone", 0)
            }
            insertOrThrow("photo_actions", null, actionValues)
        }
    }

    @Synchronized
    fun undoLastAction(): PhotoAction? {
        var restoredAction: PhotoAction? = null
        writableDatabase.useTransaction {
            val action = queryLatestUndoableAction() ?: return@useTransaction
            val now = System.currentTimeMillis()

            val photoValues = ContentValues().apply {
                put("status", action.previousStatus.name)
                put("updated_at", now)
            }
            update("photos", photoValues, "uri = ?", arrayOf(action.photoUri))

            val actionValues = ContentValues().apply {
                put("undone", 1)
            }
            update("photo_actions", actionValues, "id = ?", arrayOf(action.id.toString()))
            restoredAction = action
        }
        return restoredAction
    }

    private fun SQLiteDatabase.queryLatestUndoableAction(): PhotoAction? {
        query(
            "photo_actions",
            arrayOf("id", "photo_uri", "previous_status", "new_status"),
            "undone = 0",
            null,
            null,
            null,
            "id DESC",
            "1"
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return PhotoAction(
                id = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                photoUri = cursor.getString(cursor.getColumnIndexOrThrow("photo_uri")),
                previousStatus = PhotoStatus.valueOf(
                    cursor.getString(cursor.getColumnIndexOrThrow("previous_status"))
                ),
                newStatus = PhotoStatus.valueOf(
                    cursor.getString(cursor.getColumnIndexOrThrow("new_status"))
                ),
            )
        }
    }

    private fun <T> SQLiteDatabase.useTransaction(block: SQLiteDatabase.() -> T): T {
        beginTransaction()
        return try {
            val result = block()
            setTransactionSuccessful()
            result
        } finally {
            endTransaction()
        }
    }

    companion object {
        const val DATABASE_NAME = "photo_organizer.db"
        private const val DATABASE_VERSION = 1
    }
}
