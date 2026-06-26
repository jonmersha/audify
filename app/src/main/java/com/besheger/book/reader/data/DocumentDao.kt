package com.besheger.book.reader.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents WHERE isDeleted = 0 ORDER BY addedAt DESC")
    fun getAllDocuments(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE isDeleted = 1 ORDER BY addedAt DESC")
    fun getDeletedDocuments(): Flow<List<DocumentEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDocument(document: DocumentEntity)

    @androidx.room.Update
    suspend fun updateDocument(document: DocumentEntity)

    @Query("SELECT * FROM documents WHERE uriString = :uriString")
    suspend fun getDocumentByUri(uriString: String): DocumentEntity?

    @Query("SELECT * FROM documents")
    suspend fun getAllDocumentsOnce(): List<DocumentEntity>

    @Query("UPDATE documents SET currentSentenceIndex = :index WHERE uriString = :uriString")
    suspend fun updateProgress(uriString: String, index: Int)

    @Query("UPDATE documents SET customTitle = :title WHERE uriString = :uriString")
    suspend fun updateTitle(uriString: String, title: String)

    @Query("UPDATE documents SET folderName = :folderName WHERE uriString = :uriString")
    suspend fun updateFolder(uriString: String, folderName: String?)

    @Query("UPDATE documents SET voiceName = :voiceName WHERE uriString = :uriString")
    suspend fun updateVoiceName(uriString: String, voiceName: String?)

    @Query("UPDATE documents SET isDeleted = 1 WHERE uriString = :uriString")
    suspend fun moveToTrash(uriString: String)

    @Query("UPDATE documents SET isDeleted = 0 WHERE uriString = :uriString")
    suspend fun restoreDocument(uriString: String)

    @Query("DELETE FROM documents WHERE uriString = :uriString")
    suspend fun deleteDocument(uriString: String)
}
