package com.besheger.book.reader.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey val uriString: String,
    val title: String,
    val mimeType: String?,
    val addedAt: Long = System.currentTimeMillis(),
    val currentSentenceIndex: Int = 0,
    val folderName: String? = null,
    val customTitle: String? = null,
    val voiceName: String? = null,
    val thumbnailPath: String? = null,
    val isDeleted: Boolean = false,
    /** Timestamp of the last local mutation — used for delta sync conflict resolution. */
    val updatedAt: Long = System.currentTimeMillis()
)
