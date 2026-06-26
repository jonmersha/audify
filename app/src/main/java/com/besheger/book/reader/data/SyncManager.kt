package com.besheger.book.reader.data

import android.content.Context

class SyncManager(private val context: Context, private val documentDao: DocumentDao) {
    fun uploadDocument(document: DocumentEntity) {
        // No-op: Remote/Backend Sync functionality completely removed to avoid application freezes
    }
}
