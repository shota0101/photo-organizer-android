package com.example.photo_organizer

import android.net.Uri

enum class PhotoStatus {
    UNCLASSIFIED,
    FAVORITE,
    DELETE,
    VIEWED,
}

data class PhotoItem(
    val uri: Uri,
    val fileName: String,
    val size: Long,
    val lastModified: Long,
    val status: PhotoStatus,
)

data class PhotoAction(
    val id: Long,
    val photoUri: String,
    val previousStatus: PhotoStatus,
    val newStatus: PhotoStatus,
)
