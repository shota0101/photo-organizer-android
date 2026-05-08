package com.example.photo_organizer

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore

class PhotoMediaStore(private val context: Context) {
    fun loadCrossPhotos(): List<PhotoItem> {
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_MODIFIED,
        )
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} = ?"
        val selectionArgs = arrayOf(CROSS_RELATIVE_PATH)
        val sortOrder = "${MediaStore.Images.Media.DISPLAY_NAME} COLLATE NOCASE ASC"
        val photos = mutableListOf<PhotoItem>()

        context.contentResolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            sortOrder
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val modifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                photos += PhotoItem(
                    uri = ContentUris.withAppendedId(collection, id),
                    fileName = cursor.getString(nameColumn),
                    size = cursor.getLong(sizeColumn),
                    lastModified = cursor.getLong(modifiedColumn),
                    status = PhotoStatus.UNCLASSIFIED,
                    classifiedAt = null,
                )
            }
        }

        return photos
    }

    companion object {
        private const val CROSS_RELATIVE_PATH = "Pictures/master/cross/"
    }
}
