package com.besheger.book.reader.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

private const val TAG = "BackendSyncRepository"

// Sync lifecycle states surfaced to the UI
sealed class SyncStatus {
    object Idle : SyncStatus()
    object Syncing : SyncStatus()
    data class Success(val timestamp: Long) : SyncStatus()
    data class Error(val message: String) : SyncStatus()
    object Disabled : SyncStatus()   // User is not signed in
}

/**
 * Handles all communication between the local Room database and the backend
 * sync API. Thread-safe: all DB writes happen on [Dispatchers.IO].
 *
 * Typical flow:
 *  1. User signs in with Google in [AuthManager]
 *  2. [AuthManager] calls [syncAfterLogin] with the Firebase ID token
 *  3. We exchange it for a backend JWT and store it in DataStore
 *  4. Every document mutation triggers [syncDocuments]
 *  5. On a new device, [syncDocuments] with an empty local list pulls the full library
 */
class BackendSyncRepository(
    private val context: Context,
    private val documentDao: DocumentDao,
    private val settingsRepository: SettingsRepository
) {

    private val _syncStatus = MutableStateFlow<SyncStatus>(SyncStatus.Disabled)
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    // ── Authentication ────────────────────────────────────────────────────────

    /**
     * Called immediately after Google Sign-In succeeds.
     * Exchanges the Firebase [idToken] for a backend JWT, then triggers an
     * initial full sync to restore the library on this device.
     */
    suspend fun syncAfterLogin(idToken: String) = withContext(Dispatchers.IO) {
        try {
            _syncStatus.value = SyncStatus.Syncing
            val response = BackendApi.service.googleAuth(GoogleAuthRequest(idToken))
            if (response.isSuccessful) {
                val body = response.body()!!
                settingsRepository.saveBackendToken(body.token)
                Log.i(TAG, "Backend JWT obtained for user ${body.user.email}")
                // Immediately do a full sync to pull server data
                syncDocuments()
            } else {
                val errBody = response.errorBody()?.string() ?: "Unknown error"
                Log.e(TAG, "Backend Google auth failed ${response.code()}: $errBody")
                _syncStatus.value = SyncStatus.Error("Backend auth failed: ${response.code()}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "syncAfterLogin network error", e)
            // Non-fatal: user can still use the app offline
            _syncStatus.value = SyncStatus.Error("Offline — will sync when connected")
        }
    }

    /** Called on sign-out. Clears the stored backend JWT. */
    suspend fun clearToken() = withContext(Dispatchers.IO) {
        settingsRepository.clearBackendToken()
        _syncStatus.value = SyncStatus.Disabled
    }

    // ── Two-way Delta Sync ────────────────────────────────────────────────────

    /**
     * Performs a two-way delta sync with the backend.
     *
     * Algorithm:
     *  1. Collect all local documents modified since [lastSyncTimestamp]
     *  2. POST them to /api/documents/sync along with [lastSyncTimestamp]
     *  3. Receive server-side changes (documents modified on other devices)
     *  4. Merge server changes into Room (server wins on same-timestamp conflicts
     *     unless local reading progress is further ahead)
     *  5. Update [lastSyncTimestamp] in DataStore
     */
    suspend fun syncDocuments() = withContext(Dispatchers.IO) {
        val token = settingsRepository.getBackendToken()
        if (token.isNullOrBlank()) {
            _syncStatus.value = SyncStatus.Disabled
            return@withContext
        }

        try {
            _syncStatus.value = SyncStatus.Syncing
            val lastSync = settingsRepository.getLastSyncTimestamp()

            // Collect local changes since last sync
            val allLocal = documentDao.getAllDocumentsOnce()
            val localChanges = allLocal
                .filter { it.updatedAt > lastSync }
                .map { it.toSyncDocument() }

            Log.d(TAG, "Syncing ${localChanges.size} local changes (lastSync=$lastSync)")

            val response = BackendApi.service.syncDocuments(
                bearerToken = "Bearer $token",
                body = SyncRequest(lastSyncTimestamp = lastSync, localChanges = localChanges)
            )

            if (response.isSuccessful) {
                val body = response.body()!!
                Log.d(TAG, "Received ${body.serverChanges.size} server changes")
                mergeServerChanges(body.serverChanges, allLocal)
                settingsRepository.saveLastSyncTimestamp(body.syncTimestamp)
                _syncStatus.value = SyncStatus.Success(body.syncTimestamp)
            } else if (response.code() == 401) {
                // JWT expired — clear it so user is prompted to re-login
                Log.w(TAG, "Backend JWT expired, clearing token")
                settingsRepository.clearBackendToken()
                _syncStatus.value = SyncStatus.Disabled
            } else {
                val errBody = response.errorBody()?.string() ?: "Unknown"
                Log.e(TAG, "Sync failed ${response.code()}: $errBody")
                _syncStatus.value = SyncStatus.Error("Sync error ${response.code()}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "syncDocuments network error", e)
            _syncStatus.value = SyncStatus.Error("Offline — changes saved locally")
        }
    }

    // ── Merge helpers ─────────────────────────────────────────────────────────

    private suspend fun mergeServerChanges(
        serverChanges: List<SyncDocument>,
        localDocs: List<DocumentEntity>
    ) {
        val localMap = localDocs.associateBy { it.uriString }
        for (remote in serverChanges) {
            val local = localMap[remote.uriString]
            if (local == null) {
                // Document exists on server but not locally — insert it
                documentDao.insertDocument(remote.toEntity())
                Log.d(TAG, "Inserted remote doc: ${remote.title}")
            } else {
                // Both sides have it — apply server version only if:
                //  a) Server's updatedAt is newer, OR
                //  b) Server's reading progress is further ahead
                val serverIsNewer = remote.updatedAt > local.updatedAt
                val serverProgressAhead = remote.currentSentenceIndex > local.currentSentenceIndex
                if (serverIsNewer || serverProgressAhead) {
                    val merged = local.copy(
                        title           = remote.title,
                        mimeType        = remote.mimeType ?: local.mimeType,
                        currentSentenceIndex = maxOf(remote.currentSentenceIndex, local.currentSentenceIndex),
                        folderName      = remote.folderName ?: local.folderName,
                        customTitle     = remote.customTitle ?: local.customTitle,
                        voiceName       = remote.voiceName ?: local.voiceName,
                        thumbnailPath   = remote.thumbnailPath ?: local.thumbnailPath,
                        isDeleted       = remote.isDeleted,
                        updatedAt       = remote.updatedAt
                    )
                    documentDao.insertDocument(merged)
                }
            }
        }
    }

    // ── Conversion helpers ────────────────────────────────────────────────────

    private fun DocumentEntity.toSyncDocument() = SyncDocument(
        uriString            = uriString,
        title                = title,
        mimeType             = mimeType,
        addedAt              = addedAt,
        currentSentenceIndex = currentSentenceIndex,
        folderName           = folderName,
        customTitle          = customTitle,
        voiceName            = voiceName,
        thumbnailPath        = thumbnailPath,
        isDeleted            = isDeleted,
        updatedAt            = updatedAt
    )

    private fun SyncDocument.toEntity() = DocumentEntity(
        uriString            = uriString,
        title                = title,
        mimeType             = mimeType,
        addedAt              = addedAt,
        currentSentenceIndex = currentSentenceIndex,
        folderName           = folderName,
        customTitle          = customTitle,
        voiceName            = voiceName,
        thumbnailPath        = thumbnailPath,
        isDeleted            = isDeleted,
        updatedAt            = updatedAt
    )
}
