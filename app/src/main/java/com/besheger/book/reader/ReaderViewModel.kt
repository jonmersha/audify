package com.besheger.book.reader

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeech.EngineInfo
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.besheger.book.reader.data.AppDatabase
import kotlinx.coroutines.flow.first
import com.besheger.book.reader.data.DocumentEntity
import com.besheger.book.reader.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

sealed class ReaderState {
    object Idle : ReaderState()
    object Loading : ReaderState()
    data class Loaded(
        val document: DocumentInfo,
        val uri: Uri,
        val currentParagraphIndex: Int = 0,
        val ttsState: TtsState = TtsState.Stopped
    ) : ReaderState()
    data class ViewingPdf(val uri: Uri) : ReaderState()
    data class Error(val message: String) : ReaderState()
}

enum class TtsState {
    Playing, Paused, Stopped
}

class ReaderViewModel(application: Application) : AndroidViewModel(application), TextToSpeech.OnInitListener {

    private val settingsRepository = SettingsRepository(application)
    private val documentDao = AppDatabase.getDatabase(application).documentDao()
    private val syncManager = com.besheger.book.reader.data.SyncManager(application, documentDao)

    val libraryDocuments: StateFlow<List<DocumentEntity>> = documentDao.getAllDocuments()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val deletedDocuments: StateFlow<List<DocumentEntity>> = documentDao.getDeletedDocuments()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _uiState = MutableStateFlow<ReaderState>(ReaderState.Idle)
    val uiState: StateFlow<ReaderState> = _uiState.asStateFlow()

    private val _extractionProgress = MutableStateFlow<Float?>(null)
    val extractionProgress: StateFlow<Float?> = _extractionProgress.asStateFlow()

    private var tts: TextToSpeech? = null
    var isTtsInitialized = false
        private set

    private val _availableVoices = MutableStateFlow<List<Voice>>(emptyList())
    val availableVoices: StateFlow<List<Voice>> = _availableVoices.asStateFlow()

    private val _availableEngines = MutableStateFlow<List<EngineInfo>>(emptyList())
    val availableEngines: StateFlow<List<EngineInfo>> = _availableEngines.asStateFlow()

    private val _currentEngine = MutableStateFlow<EngineInfo?>(null)
    val currentEngine: StateFlow<EngineInfo?> = _currentEngine.asStateFlow()

    private val _availableLanguages = MutableStateFlow<List<Locale>>(emptyList())
    val availableLanguages: StateFlow<List<Locale>> = _availableLanguages.asStateFlow()

    val speechRateFlow = settingsRepository.speechRateFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1.0f)

    val speechPitchFlow = settingsRepository.speechPitchFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1.0f)
    
    val currentVoiceNameFlow = settingsRepository.voiceNameFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val fontSizeFlow = settingsRepository.fontSizeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 18f)

    private var originalInterruptionFilter: Int? = null
    private var originalNotificationVolume: Int? = null
    private var originalRingVolume: Int? = null

    val blockNotificationsFlow = settingsRepository.blockNotificationsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    init {
        tts = TextToSpeech(application, this)
        
        var lastTtsState: TtsState? = null
        viewModelScope.launch {
            uiState.collect { state ->
                val currentTtsState = if (state is ReaderState.Loaded) state.ttsState else TtsState.Stopped
                if (currentTtsState != lastTtsState) {
                    onTtsStateChanged(lastTtsState, currentTtsState)
                    lastTtsState = currentTtsState
                }
            }
        }

        // Listen to block notifications setting changes dynamically
        viewModelScope.launch {
            blockNotificationsFlow.collect { enabled ->
                val state = _uiState.value
                val isPlaying = state is ReaderState.Loaded && state.ttsState == TtsState.Playing
                if (!enabled) {
                    restoreNotificationSettings()
                } else if (isPlaying) {
                    applyNotificationBlocking()
                }
            }
        }
        
        // Listen to settings changes and apply
        viewModelScope.launch {
            speechRateFlow.collect { rate ->
                if (isTtsInitialized) {
                    tts?.setSpeechRate(rate)
                }
            }
        }
        viewModelScope.launch {
            speechPitchFlow.collect { pitch ->
                if (isTtsInitialized) {
                    tts?.setPitch(pitch)
                }
            }
        }
        viewModelScope.launch {
            currentVoiceNameFlow.collect { voiceName ->
                val state = _uiState.value
                if (state is ReaderState.Loaded) {
                    applyVoiceForDocument(state.uri, state.document)
                } else {
                    applyVoice(voiceName)
                }
            }
        }
    }

    private fun getPreferredDefaultVoice(): Voice? {
        val voices = tts?.voices ?: return null
        // 1. Try US Network voice (e.g. en-us-x-iol-network)
        val usNetwork = voices.find { v ->
            val name = v.name.lowercase()
            (name.contains("en-us") || name.contains("en_us")) && name.contains("network")
        }
        if (usNetwork != null) return usNetwork

        // 2. Try UK Network voice (BB Network)
        val ukNetwork = voices.find { v ->
            val name = v.name.lowercase()
            (name.contains("en-gb") || name.contains("en_gb")) && name.contains("network")
        }
        if (ukNetwork != null) return ukNetwork

        // 3. Fallback to any English Network voice
        return voices.find { v ->
            val name = v.name.lowercase()
            (name.contains("en-") || name.contains("en_")) && name.contains("network")
        }
    }

    fun applyVoiceForDocument(uri: Uri, document: DocumentInfo) {
        if (!isTtsInitialized) return
        
        // 1. Check if the user has a manually saved preferred voice for this document
        val doc = libraryDocuments.value.find { it.uriString == uri.toString() }
        if (doc?.voiceName != null) {
            val voice = tts?.voices?.find { it.name == doc.voiceName }
            if (voice != null) {
                tts?.voice = voice
                return
            }
        }
        
        // 2. Otherwise, check if there's a detected language for this document
        val detectedLang = document.detectedLanguage
        if (!detectedLang.isNullOrBlank() && detectedLang != "und") {
            val locale = Locale(detectedLang)
            
            // If the document is English, use the preferred Network voice
            if (locale.language == "en") {
                val englishNetwork = getPreferredDefaultVoice()
                if (englishNetwork != null) {
                    tts?.voice = englishNetwork
                    return
                }
            }

            // Try to find a voice that matches this locale
            val matchingVoice = tts?.voices?.find { it.locale.language == locale.language }
            if (matchingVoice != null) {
                tts?.voice = matchingVoice
                return
            }
            // Fallback: set TTS language to the locale
            val result = tts?.setLanguage(locale)
            if (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED) {
                return
            }
        }
        
        // 3. Fallback to global preferred voice
        val globalVoiceName = currentVoiceNameFlow.value
        if (globalVoiceName != null) {
            val voice = tts?.voices?.find { it.name == globalVoiceName }
            if (voice != null) {
                tts?.voice = voice
                return
            }
        }
        
        // 4. Ultimate fallback to Preferred Default (English Network)
        val fallbackVoice = getPreferredDefaultVoice()
        if (fallbackVoice != null) {
            tts?.voice = fallbackVoice
            return
        }

        // 5. System default
        val result = tts?.setLanguage(Locale.getDefault())
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.e("ReaderViewModel", "Language not supported")
        }
    }

    private fun applyVoice(voiceName: String?) {
        if (!isTtsInitialized) return
        if (voiceName != null) {
            val voice = tts?.voices?.find { it.name == voiceName }
            if (voice != null) {
                tts?.voice = voice
                return
            }
        }

        // Default to English Network if no voice specified
        val defaultVoice = getPreferredDefaultVoice()
        if (defaultVoice != null) {
            tts?.voice = defaultVoice
            return
        }

        val result = tts?.setLanguage(Locale.getDefault())
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.e("ReaderViewModel", "Language not supported")
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isTtsInitialized = true
            setupTtsListener()
            updateAvailableVoicesAndLanguages()
            
            // If no voice is saved in settings, find the English Network voice and save it as default
            val savedVoiceName = currentVoiceNameFlow.value
            if (savedVoiceName == null) {
                val preferred = getPreferredDefaultVoice()
                if (preferred != null) {
                    viewModelScope.launch {
                        settingsRepository.updateVoiceName(preferred.name)
                        settingsRepository.updateVoiceLanguage(preferred.locale.toLanguageTag())
                    }
                }
            }

            applyVoice(currentVoiceNameFlow.value)
            tts?.setSpeechRate(speechRateFlow.value)
            tts?.setPitch(speechPitchFlow.value)
        }
    }

    private fun updateAvailableVoicesAndLanguages() {
        val voices = tts?.voices?.toList() ?: emptyList()
        _availableVoices.value = voices
        
        val locales = tts?.availableLanguages?.toList() ?: emptyList()
        _availableLanguages.value = locales

        val engines = tts?.engines ?: emptyList()
        _availableEngines.value = engines
        val defaultEngineName = tts?.defaultEngine
        _currentEngine.value = engines.find { it.name == defaultEngineName }
    }

    fun setSpeechRate(rate: Float) {
        viewModelScope.launch {
            settingsRepository.updateSpeechRate(rate)
        }
    }

    fun setSpeechPitch(pitch: Float) {
        viewModelScope.launch {
            settingsRepository.updateSpeechPitch(pitch)
        }
    }

    fun setBlockNotifications(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateBlockNotifications(enabled)
        }
    }

    private fun applyNotificationBlocking() {
        val blockEnabled = blockNotificationsFlow.value
        if (!blockEnabled) return

        val context = getApplication<Application>()
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager

        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M && notificationManager != null) {
                if (notificationManager.isNotificationPolicyAccessGranted) {
                    if (originalInterruptionFilter == null) {
                        originalInterruptionFilter = notificationManager.currentInterruptionFilter
                    }
                    notificationManager.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_NONE)
                }
            }
        } catch (t: Throwable) {
            Log.e("ReaderViewModel", "Failed to apply DND interruption filter", t)
        }

        try {
            if (audioManager != null) {
                if (originalNotificationVolume == null) {
                    originalNotificationVolume = audioManager.getStreamVolume(android.media.AudioManager.STREAM_NOTIFICATION)
                    audioManager.setStreamVolume(android.media.AudioManager.STREAM_NOTIFICATION, 0, 0)
                }
                if (originalRingVolume == null) {
                    originalRingVolume = audioManager.getStreamVolume(android.media.AudioManager.STREAM_RING)
                    audioManager.setStreamVolume(android.media.AudioManager.STREAM_RING, 0, 0)
                }
            }
        } catch (t: Throwable) {
            Log.e("ReaderViewModel", "Failed to mute notification/ring volumes", t)
        }
    }

    private fun restoreNotificationSettings() {
        val context = getApplication<Application>()
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager

        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M && notificationManager != null) {
                if (notificationManager.isNotificationPolicyAccessGranted) {
                    originalInterruptionFilter?.let { filter ->
                        notificationManager.setInterruptionFilter(filter)
                        originalInterruptionFilter = null
                    }
                }
            }
        } catch (t: Throwable) {
            Log.e("ReaderViewModel", "Failed to restore DND interruption filter", t)
        }

        try {
            if (audioManager != null) {
                originalNotificationVolume?.let { vol ->
                    audioManager.setStreamVolume(android.media.AudioManager.STREAM_NOTIFICATION, vol, 0)
                    originalNotificationVolume = null
                }
                originalRingVolume?.let { vol ->
                    audioManager.setStreamVolume(android.media.AudioManager.STREAM_RING, vol, 0)
                    originalRingVolume = null
                }
            }
        } catch (t: Throwable) {
            Log.e("ReaderViewModel", "Failed to restore notification/ring volumes", t)
        }
    }

    private fun onTtsStateChanged(oldState: TtsState?, newState: TtsState) {
        if (newState == TtsState.Playing) {
            applyNotificationBlocking()
        } else if (oldState == TtsState.Playing && (newState == TtsState.Paused || newState == TtsState.Stopped)) {
            restoreNotificationSettings()
        }
    }

    fun setVoice(voice: Voice) {
        viewModelScope.launch {
            settingsRepository.updateVoiceName(voice.name)
            settingsRepository.updateVoiceLanguage(voice.locale.toLanguageTag())
            
            val state = _uiState.value
            if (state is ReaderState.Loaded) {
                val uriString = state.uri.toString()
                documentDao.updateVoiceName(uriString, voice.name)
                syncDocument(uriString)
            }
        }
    }

    fun setEngine(engineInfo: EngineInfo) {
        if (engineInfo.name == _currentEngine.value?.name) return
        
        tts?.stop()
        tts?.shutdown()
        tts = null
        isTtsInitialized = false
        
        _currentEngine.value = engineInfo
        tts = TextToSpeech(getApplication(), this, engineInfo.name)
    }

    fun testVoice(voice: Voice) {
        val currentTts = tts ?: return
        currentTts.voice = voice
        val sampleText = "This is a sample of ${voice.locale.displayLanguage} voice."
        currentTts.speak(sampleText, TextToSpeech.QUEUE_FLUSH, null, "TestVoiceId")
        
        // Revert to the currently configured voice
        val state = _uiState.value
        if (state is ReaderState.Loaded) {
            applyVoiceForDocument(state.uri, state.document)
        } else {
            val configuredVoiceName = currentVoiceNameFlow.value
            if (configuredVoiceName != null) {
                val originalVoice = currentTts.voices?.find { it.name == configuredVoiceName }
                if (originalVoice != null) {
                    currentTts.voice = originalVoice
                }
            }
        }
    }

    fun setFontSize(size: Float) {
        viewModelScope.launch {
            settingsRepository.updateFontSize(size)
        }
    }

    fun setLanguage(locale: Locale) {
        tts?.language = locale
        updateAvailableVoicesAndLanguages()
    }

    private val _isExportingAudio = MutableStateFlow(false)
    val isExportingAudio: StateFlow<Boolean> = _isExportingAudio.asStateFlow()
    
    private val _exportProgress = MutableStateFlow<Float?>(null)
    val exportProgress: StateFlow<Float?> = _exportProgress.asStateFlow()

    private var exportJob: kotlinx.coroutines.Job? = null

    private var lastQueuedIndex = -1

    val defaultTtsListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            if (utteranceId?.startsWith("export_") == true
                || utteranceId == "TestVoiceId"
                || utteranceId?.startsWith("primer_") == true) return
            
            viewModelScope.launch {
                val state = _uiState.value
                if (state is ReaderState.Loaded) {
                    val idStr = utteranceId ?: return@launch
                    if (idStr.startsWith("speech_")) {
                        val index = idStr.removePrefix("speech_").toIntOrNull() ?: return@launch
                        _uiState.value = state.copy(currentParagraphIndex = index, ttsState = TtsState.Playing)
                        updateDocumentProgress(state.uri.toString(), index)
                    } else if (idStr.startsWith("para_")) {
                        val index = idStr.removePrefix("para_").toIntOrNull() ?: return@launch
                        _uiState.value = state.copy(currentParagraphIndex = index, ttsState = TtsState.Playing)
                        updateDocumentProgress(state.uri.toString(), index)
                        
                        // Keep the queue filled with 3 paragraphs ahead
                        val targetQueue = index + 3
                        while (lastQueuedIndex < targetQueue && lastQueuedIndex + 1 < state.document.content.size) {
                            lastQueuedIndex++
                            playParagraph(lastQueuedIndex, TextToSpeech.QUEUE_ADD)
                        }
                    }
                }
            }
        }

        override fun onDone(utteranceId: String?) {
            if (utteranceId?.startsWith("export_") == true
                || utteranceId == "TestVoiceId"
                || utteranceId?.startsWith("primer_") == true) return
            viewModelScope.launch {
                val state = _uiState.value
                if (state is ReaderState.Loaded && state.ttsState == TtsState.Playing) {
                    val idStr = utteranceId ?: return@launch
                    if (idStr.startsWith("para_")) {
                        val index = idStr.removePrefix("para_").toIntOrNull() ?: return@launch
                        
                        if (index >= state.document.content.size - 1) {
                            updateTtsState(TtsState.Stopped)
                        }
                    }
                }
            }
        }

        override fun onError(utteranceId: String?) {
            if (utteranceId?.startsWith("export_") == true
                || utteranceId == "TestVoiceId"
                || utteranceId?.startsWith("primer_") == true) return
            updateTtsState(TtsState.Stopped)
        }

        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
            // Not needed for sentence by sentence as each sentence is a full utterance
        }
    }

    private fun setupTtsListener() {
        tts?.setOnUtteranceProgressListener(defaultTtsListener)
    }

    private fun updateTtsState(ttsState: TtsState) {
        val currentState = _uiState.value
        if (currentState is ReaderState.Loaded) {
            _uiState.value = currentState.copy(ttsState = ttsState)
        }
    }

    fun openRawPdf(uri: Uri) {
        _uiState.value = ReaderState.ViewingPdf(uri)
    }

    fun addAndLoadDocument(uri: Uri, folderName: String? = null) {
        _uiState.value = ReaderState.Loading
        _extractionProgress.value = 0f
        viewModelScope.launch {
            try {
                val context = getApplication<Application>()
                
                // Take persistable permission
                try {
                    val takeFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION
                    context.contentResolver.takePersistableUriPermission(uri, takeFlags)
                } catch (e: Exception) {
                    Log.e("ReaderViewModel", "Failed to take persistable permission", e)
                }

                var name: String? = null
                var mimeType: String? = null
                
                // Retrieve existing doc if we have it in database
                val existingDoc = libraryDocuments.value.find { it.uriString == uri.toString() }
                val startIdx = existingDoc?.currentSentenceIndex ?: 0
                
                // Try to query the content resolver. Wrap in try-catch so permission errors don't crash the load
                try {
                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (nameIndex != -1) {
                                name = cursor.getString(nameIndex)
                            }
                        }
                    }
                    mimeType = context.contentResolver.getType(uri)
                } catch (e: Exception) {
                    Log.w("ReaderViewModel", "Could not query content resolver for URI: $uri (normal if restored on new device)", e)
                }

                val title = name ?: existingDoc?.customTitle ?: existingDoc?.title ?: "Unknown Document"
                val finalMimeType = mimeType ?: existingDoc?.mimeType
                val displayTitle = existingDoc?.customTitle ?: existingDoc?.title ?: title

                if (existingDoc == null) {
                    val thumbnailPath = extractThumbnail(context, uri, finalMimeType)
                    val entity = DocumentEntity(
                        uriString = uri.toString(),
                        title = title,
                        mimeType = finalMimeType,
                        currentSentenceIndex = startIdx,
                        folderName = folderName,
                        thumbnailPath = thumbnailPath
                    )
                    documentDao.insertDocument(entity)
                    syncDocument(entity.uriString)
                } else if (existingDoc.thumbnailPath == null && finalMimeType != null) {
                    val thumbnailPath = extractThumbnail(context, uri, finalMimeType)
                    if (thumbnailPath != null) {
                        documentDao.insertDocument(existingDoc.copy(thumbnailPath = thumbnailPath))
                        syncDocument(existingDoc.uriString)
                    }
                }

                // Check cache first
                val cacheFile = java.io.File(context.filesDir, "${uri.toString().hashCode()}.json")
                val documentInfo: DocumentInfo = if (cacheFile.exists()) {
                    withContext(kotlinx.coroutines.Dispatchers.IO) {
                        try {
                            val json = cacheFile.readText()
                            com.google.gson.Gson().fromJson(json, DocumentInfo::class.java)
                        } catch (e: Exception) {
                            null
                        }
                    } ?: run {
                        // Fallback: extract again if possible
                        try {
                            val extracted = DocumentExtractor.extractText(context, uri, finalMimeType, displayTitle) { progress ->
                                _extractionProgress.value = progress
                            }
                            withContext(kotlinx.coroutines.Dispatchers.IO) {
                                cacheFile.writeText(com.google.gson.Gson().toJson(extracted))
                            }
                            extracted
                        } catch (e: Exception) {
                            throw Exception("The original book file is inaccessible and no cache is available.")
                        }
                    }
                } else {
                    // Extract if cache doesn't exist
                    try {
                        val extracted = DocumentExtractor.extractText(context, uri, finalMimeType, displayTitle) { progress ->
                            _extractionProgress.value = progress
                        }
                        withContext(kotlinx.coroutines.Dispatchers.IO) {
                            try {
                                cacheFile.writeText(com.google.gson.Gson().toJson(extracted))
                            } catch (e: Exception) {}
                        }
                        extracted
                    } catch (e: Exception) {
                        throw Exception("Failed to open book: The original file is inaccessible and has no local cache. (Error: ${e.localizedMessage})")
                    }
                }

                _extractionProgress.value = null
                
                if (documentInfo.detectedLanguage != null) {
                    _uiState.value = ReaderState.Loaded(documentInfo, uri, startIdx)
                    applyVoiceForDocument(uri, documentInfo)
                    updateAvailableVoicesAndLanguages()
                } else {
                    // Use ML kit to identify language
                    val sampleText = documentInfo.content.take(10).joinToString(" ") { it.text }
                    val languageIdentifier = com.google.mlkit.nl.languageid.LanguageIdentification.getClient()
                    languageIdentifier.identifyLanguage(sampleText)
                        .addOnSuccessListener { languageCode ->
                            val detectedLanguage = if (languageCode != "und") languageCode else null
                            val updatedDocInfo = documentInfo.copy(detectedLanguage = detectedLanguage)
                            _uiState.value = ReaderState.Loaded(updatedDocInfo, uri, startIdx)
                            
                            // Save detected language to the cache file
                            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                try {
                                    val updatedCacheFile = java.io.File(context.filesDir, "${uri.toString().hashCode()}.json")
                                    updatedCacheFile.writeText(com.google.gson.Gson().toJson(updatedDocInfo))
                                } catch (e: Exception) {
                                    Log.e("ReaderViewModel", "Failed to cache updated document info with language", e)
                                }
                            }
                            
                            applyVoiceForDocument(uri, updatedDocInfo)
                            updateAvailableVoicesAndLanguages()
                        }
                        .addOnFailureListener { e ->
                            Log.e("ReaderViewModel", "Language identification failed", e)
                            _uiState.value = ReaderState.Loaded(documentInfo, uri, startIdx)
                            applyVoiceForDocument(uri, documentInfo)
                            updateAvailableVoicesAndLanguages()
                        }
                }
            } catch (e: Exception) {
                _uiState.value = ReaderState.Error(e.message ?: "Failed to load document")
            }
        }
    }
    
    private fun syncDocument(uriString: String) {
        viewModelScope.launch {
            documentDao.getDocumentByUri(uriString)?.let {
                syncManager.uploadDocument(it)
            }
        }
    }
    
    fun deleteDocument(uriString: String) {
        viewModelScope.launch {
            documentDao.moveToTrash(uriString)
            syncDocument(uriString)
        }
        val state = _uiState.value
        if (state is ReaderState.Loaded && state.uri.toString() == uriString) {
            closeDocument()
        }
    }

    fun restoreDocument(uriString: String) {
        viewModelScope.launch {
            documentDao.restoreDocument(uriString)
            syncDocument(uriString)
        }
    }

    fun permanentlyDeleteDocument(uriString: String) {
        viewModelScope.launch {
            documentDao.deleteDocument(uriString)
        }
    }

    fun emptyTrash() {
        viewModelScope.launch {
            val docs = documentDao.getDeletedDocuments().first()
            for (doc in docs) {
                documentDao.deleteDocument(doc.uriString)
            }
        }
    }

    private fun updateDocumentProgress(uriString: String, index: Int) {
        viewModelScope.launch {
            documentDao.updateProgress(uriString, index)
            syncDocument(uriString)
        }
    }

    fun updateDocumentTitle(uriString: String, title: String) {
        viewModelScope.launch {
            documentDao.updateTitle(uriString, title)
            syncDocument(uriString)
        }
    }

    fun updateDocumentFolder(uriString: String, folderName: String?) {
        viewModelScope.launch {
            documentDao.updateFolder(uriString, folderName)
            syncDocument(uriString)
        }
    }

    private fun preprocessTextForTts(text: String): String {
        var processed = text.replace("\n", " ").replace("\r", " ").replace(Regex("\\s+"), " ")
        val romanMap = mapOf(
            "\\bII\\b" to "2",
            "\\bIII\\b" to "3",
            "\\bIV\\b" to "4",
            "\\bVI\\b" to "6",
            "\\bVII\\b" to "7",
            "\\bVIII\\b" to "8",
            "\\bIX\\b" to "9",
            "\\bXI\\b" to "11",
            "\\bXII\\b" to "12",
            "\\bXIII\\b" to "13",
            "\\bXIV\\b" to "14",
            "\\bXV\\b" to "15",
            "\\bXVI\\b" to "16",
            "\\bXVII\\b" to "17",
            "\\bXVIII\\b" to "18",
            "\\bXIX\\b" to "19",
            "\\bXX\\b" to "20",
            
            "\\bii\\b" to "2",
            "\\biii\\b" to "3",
            "\\biv\\b" to "4",
            "\\bvi\\b" to "6",
            "\\bvii\\b" to "7",
            "\\bviii\\b" to "8",
            "\\bix\\b" to "9",
            "\\bxi\\b" to "11",
            "\\bxii\\b" to "12",
            "\\bxiii\\b" to "13",
            "\\bxiv\\b" to "14",
            "\\bxv\\b" to "15"
        )
        for ((roman, number) in romanMap) {
            processed = processed.replace(Regex(roman), number)
        }
        return processed
    }

    fun playParagraph(index: Int, queueMode: Int = TextToSpeech.QUEUE_FLUSH) {
        val state = _uiState.value
        if (state is ReaderState.Loaded && isTtsInitialized) {
            if (index in state.document.content.indices) {
                if (queueMode == TextToSpeech.QUEUE_FLUSH) {
                    _uiState.value = state.copy(currentParagraphIndex = index, ttsState = TtsState.Playing)
                }
                val block = state.document.content[index]
                val text = preprocessTextForTts(block.text)
                
                applyVoiceForDocument(state.uri, state.document)
                if (block.isChapterHeading) {
                    val primerUtteranceId = "primer_$index"
                    val speechUtteranceId = "speech_$index"
                    val pauseUtteranceId = "para_$index"
                    // Primer silence: opens the audio track so the first word is not clipped
                    tts?.playSilentUtterance(120, queueMode, primerUtteranceId)
                    tts?.speak(text, TextToSpeech.QUEUE_ADD, null, speechUtteranceId)
                    tts?.playSilentUtterance(150, TextToSpeech.QUEUE_ADD, pauseUtteranceId)
                } else {
                    val maxLength = TextToSpeech.getMaxSpeechInputLength() - 100
                    if (text.length <= maxLength) {
                        // Primer silence before every paragraph to prevent first-word clipping
                        tts?.playSilentUtterance(120, queueMode, "primer_$index")
                        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "para_$index")
                    } else {
                        var start = 0
                        var chunkIndex = 0
                        var currentQueueMode = queueMode
                        var isFirstChunk = true
                        while (start < text.length) {
                            var end = start + maxLength
                            if (end > text.length) {
                                end = text.length
                            } else {
                                val lastSpace = text.lastIndexOf(' ', end)
                                if (lastSpace > start) end = lastSpace
                            }
                            val chunk = text.substring(start, end)
                            val utteranceId = if (end == text.length) "para_$index" else "speech_${index}_$chunkIndex"
                            if (isFirstChunk) {
                                // Primer silence at the start of the first chunk only
                                tts?.playSilentUtterance(120, currentQueueMode, "primer_$index")
                                tts?.speak(chunk, TextToSpeech.QUEUE_ADD, null, utteranceId)
                                isFirstChunk = false
                            } else {
                                tts?.speak(chunk, TextToSpeech.QUEUE_ADD, null, utteranceId)
                            }
                            start = end
                            if (start < text.length && text[start] == ' ') start++
                            chunkIndex++
                            currentQueueMode = TextToSpeech.QUEUE_ADD
                        }
                    }
                }
                
                // Save progress if flushed
                if (queueMode == TextToSpeech.QUEUE_FLUSH) {
                    updateDocumentProgress(state.uri.toString(), index)
                }
            } else if (queueMode == TextToSpeech.QUEUE_FLUSH) {
                updateTtsState(TtsState.Stopped)
            }
        }
    }

    fun startPlaybackFrom(index: Int) {
        lastQueuedIndex = index
        playParagraph(index, TextToSpeech.QUEUE_FLUSH)
        
        val state = _uiState.value
        if (state is ReaderState.Loaded) {
            val targetQueue = index + 3
            while (lastQueuedIndex < targetQueue && lastQueuedIndex + 1 < state.document.content.size) {
                lastQueuedIndex++
                playParagraph(lastQueuedIndex, TextToSpeech.QUEUE_ADD)
            }
        }
    }

    fun togglePlayPause() {
        val state = _uiState.value
        if (state is ReaderState.Loaded) {
            when (state.ttsState) {
                TtsState.Playing -> {
                    tts?.stop()
                    _uiState.value = state.copy(ttsState = TtsState.Paused)
                }
                TtsState.Paused, TtsState.Stopped -> {
                    startPlaybackFrom(state.currentParagraphIndex)
                }
            }
        }
    }

    fun stopTts() {
        tts?.stop()
        updateTtsState(TtsState.Stopped)
    }
    
    fun updateParagraph(index: Int, newText: String) {
        val state = _uiState.value
        if (state is ReaderState.Loaded) {
            val updatedContent = state.document.content.toMutableList()
            if (index in updatedContent.indices) {
                updatedContent[index] = updatedContent[index].copy(text = newText)
                val updatedDocument = state.document.copy(content = updatedContent)
                _uiState.value = state.copy(document = updatedDocument)
                saveDocumentCache(state.uri, updatedDocument)
            }
        }
    }

    fun deleteParagraph(index: Int) {
        val state = _uiState.value
        if (state is ReaderState.Loaded) {
            val updatedContent = state.document.content.toMutableList()
            if (index in updatedContent.indices) {
                updatedContent.removeAt(index)
                val updatedDocument = state.document.copy(content = updatedContent)
                var newIndex = state.currentParagraphIndex
                if (newIndex >= updatedContent.size) {
                    newIndex = maxOf(0, updatedContent.size - 1)
                }
                _uiState.value = state.copy(document = updatedDocument, currentParagraphIndex = newIndex)
                saveDocumentCache(state.uri, updatedDocument)
            }
        }
    }

    fun mergeParagraphWithNext(index: Int) {
        val state = _uiState.value
        if (state is ReaderState.Loaded) {
            val updatedContent = state.document.content.toMutableList()
            if (index in 0 until updatedContent.size - 1) {
                val current = updatedContent[index]
                val next = updatedContent[index + 1]
                val mergedText = current.text.trim() + " " + next.text.trim()
                updatedContent[index] = current.copy(text = mergedText)
                updatedContent.removeAt(index + 1)
                val updatedDocument = state.document.copy(content = updatedContent)
                _uiState.value = state.copy(document = updatedDocument)
                saveDocumentCache(state.uri, updatedDocument)
            }
        }
    }

    private fun saveDocumentCache(uri: Uri, documentInfo: DocumentInfo) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val context = getApplication<Application>()
                val cacheFile = java.io.File(context.filesDir, "${uri.toString().hashCode()}.json")
                cacheFile.writeText(com.google.gson.Gson().toJson(documentInfo))
            } catch (e: Exception) {
                Log.e("ReaderViewModel", "Failed to save document cache", e)
            }
        }
    }

    fun backupLibrary(context: Context) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val dbFile = context.getDatabasePath("reader_database")
                val filesDir = context.filesDir
                val backupFile = java.io.File(context.cacheDir, "library_backup.zip")
                
                java.util.zip.ZipOutputStream(java.io.FileOutputStream(backupFile)).use { zos ->
                    // Backup DB
                    if (dbFile.exists()) {
                        zos.putNextEntry(java.util.zip.ZipEntry("db/${dbFile.name}"))
                        dbFile.inputStream().copyTo(zos)
                        zos.closeEntry()
                    }
                    val walFile = java.io.File(dbFile.parent, "${dbFile.name}-wal")
                    if (walFile.exists()) {
                        zos.putNextEntry(java.util.zip.ZipEntry("db/${walFile.name}"))
                        walFile.inputStream().copyTo(zos)
                        zos.closeEntry()
                    }
                    val shmFile = java.io.File(dbFile.parent, "${dbFile.name}-shm")
                    if (shmFile.exists()) {
                        zos.putNextEntry(java.util.zip.ZipEntry("db/${shmFile.name}"))
                        shmFile.inputStream().copyTo(zos)
                        zos.closeEntry()
                    }
                    
                    // Backup cache JSON files
                    val cacheFiles = filesDir.listFiles { _, name -> name.endsWith(".json") }
                    cacheFiles?.forEach { file ->
                        zos.putNextEntry(java.util.zip.ZipEntry("cache/${file.name}"))
                        file.inputStream().copyTo(zos)
                        zos.closeEntry()
                    }
                }
                
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    shareFile(context, backupFile, "application/zip")
                }
            } catch (e: Exception) {
                Log.e("ReaderViewModel", "Backup failed", e)
            }
        }
    }

    fun backupLibraryToUri(context: Context, destUri: Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val dbFile = context.getDatabasePath("reader_database")
                val filesDir = context.filesDir
                
                context.contentResolver.openOutputStream(destUri)?.use { outputStream ->
                    java.util.zip.ZipOutputStream(outputStream).use { zos ->
                        // Backup DB
                        if (dbFile.exists()) {
                            zos.putNextEntry(java.util.zip.ZipEntry("db/${dbFile.name}"))
                            dbFile.inputStream().copyTo(zos)
                            zos.closeEntry()
                        }
                        val walFile = java.io.File(dbFile.parent, "${dbFile.name}-wal")
                        if (walFile.exists()) {
                            zos.putNextEntry(java.util.zip.ZipEntry("db/${walFile.name}"))
                            walFile.inputStream().copyTo(zos)
                            zos.closeEntry()
                        }
                        val shmFile = java.io.File(dbFile.parent, "${dbFile.name}-shm")
                        if (shmFile.exists()) {
                            zos.putNextEntry(java.util.zip.ZipEntry("db/${shmFile.name}"))
                            shmFile.inputStream().copyTo(zos)
                            zos.closeEntry()
                        }
                        
                        // Backup cache JSON files
                        val cacheFiles = filesDir.listFiles { _, name -> name.endsWith(".json") }
                        cacheFiles?.forEach { file ->
                            zos.putNextEntry(java.util.zip.ZipEntry("cache/${file.name}"))
                            file.inputStream().copyTo(zos)
                            zos.closeEntry()
                        }
                    }
                }
                
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "Backup saved to local storage successfully!", android.widget.Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Log.e("ReaderViewModel", "Backup to local storage failed", e)
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "Backup failed: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun restoreLibrary(context: Context, zipUri: Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // Close DB before restore to avoid corruption and crashes
                com.besheger.book.reader.data.AppDatabase.closeDatabase()
                
                val dbFile = context.getDatabasePath("reader_database")
                val filesDir = context.filesDir
                
                // Delete active database and WAL/SHM files to prevent mismatched recovery states
                val walFile = java.io.File(dbFile.parent, "${dbFile.name}-wal")
                val shmFile = java.io.File(dbFile.parent, "${dbFile.name}-shm")
                if (dbFile.exists()) dbFile.delete()
                if (walFile.exists()) walFile.delete()
                if (shmFile.exists()) shmFile.delete()
                
                // Ensure db parent directory exists
                dbFile.parentFile?.mkdirs()
                
                context.contentResolver.openInputStream(zipUri)?.use { input ->
                    java.util.zip.ZipInputStream(input).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            if (entry.name.startsWith("db/")) {
                                val name = entry.name.substringAfter("db/")
                                val target = java.io.File(dbFile.parent, name)
                                java.io.FileOutputStream(target).use { out -> zis.copyTo(out) }
                            } else if (entry.name.startsWith("cache/")) {
                                val name = entry.name.substringAfter("cache/")
                                val target = java.io.File(filesDir, name)
                                java.io.FileOutputStream(target).use { out -> zis.copyTo(out) }
                            }
                            entry = zis.nextEntry
                        }
                    }
                }
                
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "Restore completed. Restarting app...", android.widget.Toast.LENGTH_SHORT).show()
                }
                kotlinx.coroutines.delay(1500)
                try {
                    val packageManager = context.packageManager
                    val launchIntent = packageManager.getLaunchIntentForPackage(context.packageName)
                    if (launchIntent != null) {
                        launchIntent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        context.startActivity(launchIntent)
                    }
                } catch (e: Exception) {
                    Log.e("ReaderViewModel", "Relaunch failed", e)
                }
                kotlin.system.exitProcess(0)
            } catch (e: Exception) {
                Log.e("ReaderViewModel", "Restore failed", e)
            }
        }
    }
    
    fun closeDocument() {
        tts?.stop()
        _uiState.value = ReaderState.Idle
    }

    fun updateCurrentIndex(index: Int) {
         val state = _uiState.value
         if (state is ReaderState.Loaded) {
             _uiState.value = state.copy(currentParagraphIndex = index)
             updateDocumentProgress(state.uri.toString(), index)
         }
    }

    fun exportDocument(context: Context, format: String) {
        val state = _uiState.value
        if (state !is ReaderState.Loaded) return
        
        viewModelScope.launch {
            try {
                val file = when (format) {
                    "pdf" -> Exporter.exportPdf(context, state.document.title, state.document.content)
                    "doc" -> Exporter.exportWord(context, state.document.title, state.document.content)
                    "epub" -> Exporter.exportEpub(context, state.document.title, state.document.content)
                    else -> return@launch
                }
                
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.provider",
                    file
                )
                
                val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = when (format) {
                        "pdf" -> "application/pdf"
                        "doc" -> "application/msword"
                        "epub" -> "application/epub+zip"
                        else -> "*/*"
                    }
                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    putExtra(android.content.Intent.EXTRA_TITLE, file.name)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                
                context.startActivity(android.content.Intent.createChooser(intent, "Share Document"))
            } catch (e: Exception) {
                Log.e("ReaderViewModel", "Error exporting document", e)
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "Export failed", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun exportAudio(context: Context) {
        val state = _uiState.value
        if (state !is ReaderState.Loaded || tts == null) return
        
        if (_isExportingAudio.value) return
        _isExportingAudio.value = true
        _exportProgress.value = 0f
        
        exportJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val audioDir = java.io.File(context.cacheDir, "audio_export")
                audioDir.mkdirs()
                audioDir.listFiles()?.forEach { it.delete() }
                
                val blocks = state.document.content
                val totalBlocks = blocks.size
                
                for (i in 0 until totalBlocks) {
                    if (!isActive) break
                    val text = preprocessTextForTts(blocks[i].text)
                    if (text.isBlank()) continue
                    
                    val file = java.io.File(audioDir, "part_${String.format("%04d", i)}.wav")
                    
                    kotlinx.coroutines.suspendCancellableCoroutine<Boolean> { cont ->
                        val utteranceId = "export_$i"
                        val listener = object : UtteranceProgressListener() {
                            override fun onStart(id: String?) {}
                            override fun onDone(id: String?) {
                                if (id == utteranceId) {
                                    tts?.setOnUtteranceProgressListener(defaultTtsListener)
                                    cont.resume(true) {}
                                }
                            }
                            @Deprecated("Deprecated in Java")
                            override fun onError(id: String?) {
                                if (id == utteranceId) {
                                    tts?.setOnUtteranceProgressListener(defaultTtsListener)
                                    cont.resume(false) {}
                                }
                            }
                        }
                        tts?.setOnUtteranceProgressListener(listener)
                        val result = tts?.synthesizeToFile(text, null, file, utteranceId)
                        if (result != TextToSpeech.SUCCESS) {
                            tts?.setOnUtteranceProgressListener(defaultTtsListener)
                            cont.resume(false) {}
                        }
                    }
                    _exportProgress.value = (i + 1).toFloat() / totalBlocks
                }
                
                if (isActive) {
                    val safeTitle = state.document.title.replace(Regex("[^a-zA-Z0-9.-]"), "_")
                    val finalWavFile = java.io.File(context.cacheDir, "${safeTitle}.wav")
                    
                    val files = audioDir.listFiles()?.sortedBy { it.name } ?: emptyList()
                    if (files.isNotEmpty()) {
                        mergeWavFiles(files, finalWavFile)
                        
                        withContext(kotlinx.coroutines.Dispatchers.Main) {
                            shareFile(context, finalWavFile, "audio/wav")
                        }
                    }
                }
                
            } catch (e: Exception) {
                Log.e("ReaderViewModel", "Audio export failed", e)
            } finally {
                _isExportingAudio.value = false
                _exportProgress.value = null
                tts?.setOnUtteranceProgressListener(defaultTtsListener)
            }
        }
    }
    
    private fun mergeWavFiles(files: List<java.io.File>, outputFile: java.io.File) {
        var totalDataSize = 0L
        var formatChunk: ByteArray? = null
        
        for (file in files) {
            file.inputStream().use { input ->
                val riffHeader = ByteArray(12)
                if (input.read(riffHeader) != 12) return@use
                if (String(riffHeader, 0, 4) != "RIFF" || String(riffHeader, 8, 4) != "WAVE") return@use
                
                while (true) {
                    val chunkIdBytes = ByteArray(4)
                    val chunkSizeBytes = ByteArray(4)
                    if (input.read(chunkIdBytes) != 4) break
                    if (input.read(chunkSizeBytes) != 4) break
                    
                    val chunkId = String(chunkIdBytes)
                    val chunkSize = java.nio.ByteBuffer.wrap(chunkSizeBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
                    
                    if (chunkId == "fmt ") {
                        if (formatChunk == null) {
                            formatChunk = ByteArray(chunkSize)
                            input.read(formatChunk)
                        } else {
                            input.skip(chunkSize.toLong())
                        }
                    } else if (chunkId == "data") {
                        totalDataSize += chunkSize
                        break 
                    } else {
                        input.skip(chunkSize.toLong())
                    }
                }
            }
        }
        
        if (formatChunk == null) return
        
        outputFile.outputStream().use { output ->
            output.write("RIFF".toByteArray())
            val finalFileSize = 4 + 8 + formatChunk!!.size + 8 + totalDataSize
            output.write(java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(finalFileSize.toInt()).array())
            output.write("WAVE".toByteArray())
            
            output.write("fmt ".toByteArray())
            output.write(java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(formatChunk!!.size).array())
            output.write(formatChunk!!)
            
            output.write("data".toByteArray())
            output.write(java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(totalDataSize.toInt()).array())
            
            for (file in files) {
                file.inputStream().use { input ->
                    input.skip(12)
                    while (true) {
                        val chunkIdBytes = ByteArray(4)
                        val chunkSizeBytes = ByteArray(4)
                        if (input.read(chunkIdBytes) != 4) break
                        if (input.read(chunkSizeBytes) != 4) break
                        
                        val chunkId = String(chunkIdBytes)
                        val chunkSize = java.nio.ByteBuffer.wrap(chunkSizeBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
                        
                        if (chunkId == "data") {
                            val buffer = ByteArray(8192)
                            var bytesRead: Int
                            var totalRead = 0
                            while (totalRead < chunkSize) {
                                val toRead = Math.min(buffer.size, chunkSize - totalRead)
                                bytesRead = input.read(buffer, 0, toRead)
                                if (bytesRead == -1) break
                                output.write(buffer, 0, bytesRead)
                                totalRead += bytesRead
                            }
                            break
                        } else {
                            input.skip(chunkSize.toLong())
                        }
                    }
                }
            }
        }
    }

    fun cancelExport() {
        exportJob?.cancel()
        _isExportingAudio.value = false
        _exportProgress.value = null
        tts?.setOnUtteranceProgressListener(defaultTtsListener)
    }

    private fun shareFile(context: Context, file: java.io.File, mimeType: String) {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.provider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share Audio"))
    }

    private suspend fun extractThumbnail(context: Context, uri: Uri, mimeType: String?): String? {
        if (mimeType != "application/pdf") return null
        return withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    val renderer = PdfRenderer(pfd)
                    if (renderer.pageCount > 0) {
                        val page = renderer.openPage(0)
                        val width = context.resources.displayMetrics.densityDpi / 160 * 200 // ~200dp
                        val height = (width * page.height) / page.width
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        
                        // Fill white background before rendering
                        val canvas = android.graphics.Canvas(bitmap)
                        canvas.drawColor(android.graphics.Color.WHITE)
                        
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        page.close()
                        renderer.close()

                        val thumbnailFile = File(context.filesDir, "thumb_${uri.toString().hashCode()}.png")
                        FileOutputStream(thumbnailFile).use { out ->
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                        bitmap.recycle()
                        return@withContext thumbnailFile.absolutePath
                    }
                    renderer.close()
                }
            } catch (e: Exception) {
                Log.e("ReaderViewModel", "Failed to extract thumbnail", e)
            }
            null
        }
    }

    override fun onCleared() {
        tts?.stop()
        tts?.shutdown()
        restoreNotificationSettings()
        super.onCleared()
    }
}
