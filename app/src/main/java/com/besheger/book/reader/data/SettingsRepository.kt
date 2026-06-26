package com.besheger.book.reader.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

object TtsPreferences {
    val SPEECH_RATE = floatPreferencesKey("speech_rate")
    val VOICE_LANGUAGE = stringPreferencesKey("voice_language")
    val VOICE_NAME = stringPreferencesKey("voice_name")
    val FONT_SIZE = floatPreferencesKey("font_size")
    val SPEECH_PITCH = floatPreferencesKey("speech_pitch")
    val BLOCK_NOTIFICATIONS = androidx.datastore.preferences.core.booleanPreferencesKey("block_notifications")
    // Backend sync
    val BACKEND_TOKEN = stringPreferencesKey("backend_jwt_token")
    val LAST_SYNC_TIMESTAMP = androidx.datastore.preferences.core.longPreferencesKey("last_sync_timestamp")
}

class SettingsRepository(private val context: Context) {
    val blockNotificationsFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[TtsPreferences.BLOCK_NOTIFICATIONS] ?: false
    }

    val speechRateFlow: Flow<Float> = context.dataStore.data.map { preferences ->
        preferences[TtsPreferences.SPEECH_RATE] ?: 1.0f
    }

    val speechPitchFlow: Flow<Float> = context.dataStore.data.map { preferences ->
        preferences[TtsPreferences.SPEECH_PITCH] ?: 1.0f
    }
    
    val voiceLanguageFlow: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[TtsPreferences.VOICE_LANGUAGE]
    }
    
    val voiceNameFlow: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[TtsPreferences.VOICE_NAME]
    }

    val fontSizeFlow: Flow<Float> = context.dataStore.data.map { preferences ->
        preferences[TtsPreferences.FONT_SIZE] ?: 18f
    }

    suspend fun updateFontSize(size: Float) {
        context.dataStore.edit { preferences ->
            preferences[TtsPreferences.FONT_SIZE] = size
        }
    }

    suspend fun updateSpeechRate(rate: Float) {
        context.dataStore.edit { preferences ->
            preferences[TtsPreferences.SPEECH_RATE] = rate
        }
    }

    suspend fun updateSpeechPitch(pitch: Float) {
        context.dataStore.edit { preferences ->
            preferences[TtsPreferences.SPEECH_PITCH] = pitch
        }
    }
    
    suspend fun updateVoiceLanguage(language: String) {
        context.dataStore.edit { preferences ->
            preferences[TtsPreferences.VOICE_LANGUAGE] = language
        }
    }
    
    suspend fun updateVoiceName(name: String) {
        context.dataStore.edit { preferences ->
            preferences[TtsPreferences.VOICE_NAME] = name
        }
    }

    suspend fun updateBlockNotifications(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[TtsPreferences.BLOCK_NOTIFICATIONS] = enabled
        }
    }

    // ── Backend sync token ────────────────────────────────────────────────────

    suspend fun saveBackendToken(token: String) {
        context.dataStore.edit { it[TtsPreferences.BACKEND_TOKEN] = token }
    }

    suspend fun getBackendToken(): String? {
        return context.dataStore.data.first()[TtsPreferences.BACKEND_TOKEN]
    }

    suspend fun clearBackendToken() {
        context.dataStore.edit {
            it.remove(TtsPreferences.BACKEND_TOKEN)
            it.remove(TtsPreferences.LAST_SYNC_TIMESTAMP)
        }
    }

    suspend fun saveLastSyncTimestamp(ts: Long) {
        context.dataStore.edit { it[TtsPreferences.LAST_SYNC_TIMESTAMP] = ts }
    }

    suspend fun getLastSyncTimestamp(): Long {
        return context.dataStore.data.first()[TtsPreferences.LAST_SYNC_TIMESTAMP] ?: 0L
    }
}
