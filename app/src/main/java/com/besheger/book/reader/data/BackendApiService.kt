package com.besheger.book.reader.data

import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST

// ── Change this to your server URL ───────────────────────────────────────────
// Local emulator:  http://10.0.2.2:5000   (maps to localhost on the host machine)
// Local device:    http://<your-machine-ip>:5000  (e.g. http://192.168.1.5:5000)
// Deployed server: https://your-backend.example.com
// ─────────────────────────────────────────────────────────────────────────────
const val BACKEND_BASE_URL = "http://10.0.2.2:5000/"

// ── Request / Response models ─────────────────────────────────────────────────

data class GoogleAuthRequest(val idToken: String)

data class AuthResponse(
    val token: String,
    val user: BackendUser
)

data class BackendUser(
    val id: Int,
    val email: String,
    val displayName: String?,
    val googleId: String?
)

data class SyncRequest(
    val lastSyncTimestamp: Long,
    val localChanges: List<SyncDocument>
)

data class SyncResponse(
    val serverChanges: List<SyncDocument>,
    val syncTimestamp: Long
)

/** Mirrors the backend document schema exactly. */
data class SyncDocument(
    val uriString: String,
    val title: String,
    val mimeType: String?,
    val addedAt: Long,
    val currentSentenceIndex: Int,
    val folderName: String?,
    val customTitle: String?,
    val voiceName: String?,
    val thumbnailPath: String?,
    val isDeleted: Boolean,
    val updatedAt: Long
)

// ── Retrofit interface ────────────────────────────────────────────────────────

interface BackendApiService {

    /** Exchange a Firebase ID token for a backend JWT. */
    @POST("api/auth/google")
    suspend fun googleAuth(@Body body: GoogleAuthRequest): Response<AuthResponse>

    /** Two-way delta sync: push local changes, pull server changes. */
    @POST("api/documents/sync")
    suspend fun syncDocuments(
        @Header("Authorization") bearerToken: String,
        @Body body: SyncRequest
    ): Response<SyncResponse>

    /** Health check — useful to verify connectivity before syncing. */
    @GET("/")
    suspend fun healthCheck(): Response<Map<String, Any>>
}

// ── Singleton factory ─────────────────────────────────────────────────────────

object BackendApi {
    val service: BackendApiService by lazy {
        Retrofit.Builder()
            .baseUrl(BACKEND_BASE_URL)
            .addConverterFactory(MoshiConverterFactory.create())
            .build()
            .create(BackendApiService::class.java)
    }
}
