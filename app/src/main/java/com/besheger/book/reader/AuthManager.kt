package com.besheger.book.reader

import android.content.Context
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.exceptions.CredentialException
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.Credential
import androidx.credentials.playservices.getGoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "AuthManager"

// Web Client ID for Firebase Auth (from google-services.json / Firebase console)
private const val DEFAULT_WEB_CLIENT_ID =
    "535904028707-rcb2bp96tst88uhelq1ofoi81m5t4fm4.apps.googleusercontent.com"

data class AuthUser(
    val uid: String,
    val displayName: String?,
    val email: String?,
    val photoUrl: String?
)

object AuthManager {

    private val firebaseAuth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }

    private val _currentUser = MutableStateFlow<AuthUser?>(null)
    val currentUser: StateFlow<AuthUser?> = _currentUser.asStateFlow()

    /** Auth state listener registered once in [initialize]. */
    private var authStateListener: FirebaseAuth.AuthStateListener? = null

    /**
     * Call once from Application.onCreate (or MainActivity.onCreate before setContent).
     * Registers a Firebase auth-state listener so [currentUser] always reflects the live
     * Firebase session — survives process restarts without any extra calls.
     */
    fun initialize(context: Context) {
        // Sync current state immediately
        syncFromFirebase(firebaseAuth.currentUser)

        // Keep state in sync whenever Firebase auth changes
        if (authStateListener == null) {
            authStateListener = FirebaseAuth.AuthStateListener { auth ->
                syncFromFirebase(auth.currentUser)
            }
            firebaseAuth.addAuthStateListener(authStateListener!!)
        }
    }

    private fun syncFromFirebase(firebaseUser: FirebaseUser?) {
        _currentUser.value = firebaseUser?.toAuthUser()
    }

    private fun FirebaseUser.toAuthUser() = AuthUser(
        uid = uid,
        displayName = displayName,
        email = email,
        photoUrl = photoUrl?.toString()
    )

    // ── Google Sign-In ──────────────────────────────────────────────────────

    /**
     * Initiates sign‑in using Credential Manager and returns the Google ID token.
     * Calls `onResult` with the ID token on success, or `onError` with a message on failure.
     */
    fun signInWithCredentialManager(context: Context, onResult: (String) -> Unit, onError: (String) -> Unit) {
        // Build the request for a Google ID token credential
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(
                androidx.credentials.playservices.getGoogleIdTokenCredential(
                    requestIdToken = DEFAULT_WEB_CLIENT_ID,
                    // Optional: specify supported accounts or filters here
                )
            )
            .build()
        val credentialManager = CredentialManager.create(context)
        credentialManager.getCredential(
            request,
            context.mainExecutor,
            object : CredentialManager.Callback {
                override fun onResult(credentialResponse: GetCredentialResponse) {
                    val credential = credentialResponse.credential
                    if (credential.type == androidx.credentials.playservices.GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN) {
                        val googleIdToken = (credential as androidx.credentials.playservices.GoogleIdTokenCredential).idToken
                        if (googleIdToken != null) {
                            onResult(googleIdToken)
                        } else {
                            onError("No ID token returned from Credential Manager.")
                        }
                    } else {
                        onError("Unsupported credential type returned.")
                    }
                }

                override fun onError(error: CredentialException) {
                    onError(error.localizedMessage ?: "Credential sign‑in failed.")
                }
            }
        )
    }


    /**
     * Exchange the Google ID-token from [GoogleSignIn] for a Firebase credential and
     * sign in. Calls [onResult] with the authenticated [AuthUser] on success, or
     * [onError] with a human-readable message on failure.
     */
    /**
     * Exchange a Google ID token for a Firebase credential and sign in.
     * This method is unchanged; it is invoked after a successful Credential Manager sign‑in.
     */
    fun firebaseSignInWithGoogle(
        idToken: String,
        onResult: (AuthUser) -> Unit,
        onError: (String) -> Unit
    ) {
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        firebaseAuth.signInWithCredential(credential)
            .addOnSuccessListener { result ->
                val user = result.user?.toAuthUser()
                if (user != null) {
                    _currentUser.value = user
                    onResult(user)
                } else {
                    onError("Sign-in succeeded but no user was returned.")
                }
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Firebase sign-in with Google credential failed", e)
                onError(e.localizedMessage ?: "Authentication failed. Please try again.")
            }
    }


    // ── Sign-Out ────────────────────────────────────────────────────────────

    fun signOut(context: Context) {
        // Credential Manager does not require explicit revocation; simply sign out of Firebase.
        firebaseAuth.signOut()
        // AuthStateListener will update _currentUser automatically
    }

    // ── Misc helpers ────────────────────────────────────────────────────────

    /** Manually push a user object (e.g. from unit tests or legacy paths). */
    fun updateCurrentUser(user: AuthUser?) {
        _currentUser.value = user
    }

    fun isSignedIn() = firebaseAuth.currentUser != null
}
