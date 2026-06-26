package com.besheger.book.reader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.besheger.book.reader.DocumentInfo
import androidx.compose.foundation.lazy.items
import com.besheger.book.reader.TtsState
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.MenuBook
import android.speech.tts.TextToSpeech.EngineInfo
import android.speech.tts.Voice
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.gestures.detectTransformGestures
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ReaderScreen(
    documentInfo: DocumentInfo,
    currentParagraphIndex: Int,
    ttsState: TtsState,
    speechRate: Float,
    speechPitch: Float = 1.0f,
    availableVoices: List<Voice>,
    currentVoiceName: String?,
    availableEngines: List<EngineInfo> = emptyList(),
    currentEngine: EngineInfo? = null,
    fontSize: Float,
    blockNotifications: Boolean = false,
    isExportingAudio: Boolean = false,
    exportProgress: Float? = null,
    onClose: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onStopTts: () -> Unit,
    onParagraphSelected: (Int) -> Unit,
    onSpeechRateChange: (Float) -> Unit,
    onSpeechPitchChange: (Float) -> Unit = {},
    onVoiceChange: (Voice) -> Unit,
    onEngineChange: (EngineInfo) -> Unit = {},
    onTestVoice: (Voice) -> Unit = {},
    onFontSizeChange: (Float) -> Unit,
    onBlockNotificationsChange: (Boolean) -> Unit = {},
    onExportAudio: () -> Unit = {},
    onExportDocument: (String) -> Unit = {},
    onCancelExport: () -> Unit = {},
    onViewRawDocument: (() -> Unit)? = null,
    onEditParagraph: (Int, String) -> Unit = { _, _ -> },
    onDeleteParagraph: (Int) -> Unit = {},
    onMergeParagraphWithNext: (Int) -> Unit = {}
) {
    var showControls by remember { mutableStateOf(true) }
    var isPlayerExpanded by remember { mutableStateOf(true) }
    var showSettings by remember { mutableStateOf(false) }
    var editIndex by remember { mutableStateOf<Int?>(null) }
    var selfReadMode by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    if (editIndex != null) {
        val index = editIndex!!
        val block = documentInfo.content[index]
        var editedText by remember { mutableStateOf(block.text) }
        
        AlertDialog(
            onDismissRequest = { editIndex = null },
            title = { Text("Edit Paragraph") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    OutlinedTextField(
                        value = editedText,
                        onValueChange = { editedText = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 300.dp)
                    )
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        TextButton(
                            onClick = { 
                                onDeleteParagraph(index)
                                editIndex = null 
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Delete")
                        }
                        if (index < documentInfo.content.size - 1) {
                            TextButton(onClick = { 
                                onMergeParagraphWithNext(index)
                                editIndex = null 
                            }) {
                                Text("Merge Next")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { 
                    onEditParagraph(index, editedText)
                    editIndex = null 
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { editIndex = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    LaunchedEffect(currentParagraphIndex) {
        if ((ttsState == TtsState.Playing || selfReadMode) && currentParagraphIndex >= 0) {
            listState.animateScrollToItem(currentParagraphIndex)
        }
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("Settings") },
            text = {
                Column {
                    Text("Font Size: ${fontSize.toInt()}sp")
                    Slider(
                        value = fontSize,
                        onValueChange = onFontSizeChange,
                        valueRange = 12f..36f,
                        steps = 23
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Speech Rate: ${String.format(Locale.US, "%.1f", speechRate)}x")
                    Slider(
                        value = speechRate,
                        onValueChange = onSpeechRateChange,
                        valueRange = 0.5f..2.5f,
                        steps = 19
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Speech Pitch: ${String.format(Locale.US, "%.1f", speechPitch)}x")
                    Slider(
                        value = speechPitch,
                        onValueChange = onSpeechPitchChange,
                        valueRange = 0.5f..2.0f,
                        steps = 15
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Voice Settings")
                    
                    documentInfo.detectedLanguage?.let { langCode ->
                        val detectedName = Locale(langCode).displayLanguage
                        Text(
                            text = "Detected Language: $detectedName",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    var engineDropdownExpanded by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(
                        expanded = engineDropdownExpanded,
                        onExpandedChange = { engineDropdownExpanded = it },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = currentEngine?.label ?: currentEngine?.name ?: "Default",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Source / Engine") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = engineDropdownExpanded) },
                            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                            modifier = Modifier.menuAnchor().fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = engineDropdownExpanded,
                            onDismissRequest = { engineDropdownExpanded = false }
                        ) {
                            availableEngines.forEach { engine ->
                                DropdownMenuItem(
                                    text = { Text(engine.label) },
                                    onClick = {
                                        onEngineChange(engine)
                                        engineDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    val availableLanguages = remember(availableVoices) {
                        availableVoices.map { it.locale }
                            .filter { !it.language.isNullOrBlank() }
                            .distinctBy { it.language }
                            .sortedBy { it.displayLanguage }
                    }

                    val currentVoice = availableVoices.find { it.name == currentVoiceName }
                    var selectedLanguageCode by remember(currentVoice, documentInfo.detectedLanguage) {
                        mutableStateOf(currentVoice?.locale?.language ?: documentInfo.detectedLanguage ?: "All")
                    }

                    var languageDropdownExpanded by remember { mutableStateOf(false) }
                    val displayLanguageLabel = if (selectedLanguageCode == "All") "All Languages" else Locale(selectedLanguageCode).displayLanguage

                    var selectedGender by remember { mutableStateOf("All") }
                    val genderOptions = listOf("All", "Female", "Male")
                    var genderDropdownExpanded by remember { mutableStateOf(false) }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ExposedDropdownMenuBox(
                            expanded = languageDropdownExpanded,
                            onExpandedChange = { languageDropdownExpanded = it },
                            modifier = Modifier.weight(1f)
                        ) {
                            OutlinedTextField(
                                value = displayLanguageLabel,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Language", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = languageDropdownExpanded) },
                                colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                                modifier = Modifier.menuAnchor().fillMaxWidth()
                            )
                            ExposedDropdownMenu(
                                expanded = languageDropdownExpanded,
                                onDismissRequest = { languageDropdownExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("All Languages") },
                                    onClick = {
                                        selectedLanguageCode = "All"
                                        languageDropdownExpanded = false
                                    }
                                )
                                availableLanguages.forEach { locale ->
                                    DropdownMenuItem(
                                        text = { Text(locale.displayLanguage) },
                                        onClick = {
                                            selectedLanguageCode = locale.language
                                            languageDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }

                        ExposedDropdownMenuBox(
                            expanded = genderDropdownExpanded,
                            onExpandedChange = { genderDropdownExpanded = it },
                            modifier = Modifier.weight(1f)
                        ) {
                            OutlinedTextField(
                                value = selectedGender,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Gender", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = genderDropdownExpanded) },
                                colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                                modifier = Modifier.menuAnchor().fillMaxWidth()
                            )
                            ExposedDropdownMenu(
                                expanded = genderDropdownExpanded,
                                onDismissRequest = { genderDropdownExpanded = false }
                            ) {
                                genderOptions.forEach { gender ->
                                    DropdownMenuItem(
                                        text = { Text(gender) },
                                        onClick = {
                                            selectedGender = gender
                                            genderDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    
                    var voiceDropdownExpanded by remember { mutableStateOf(false) }
                    val filteredVoices = remember(availableVoices, selectedGender, selectedLanguageCode) {
                        var filtered = availableVoices
                        if (selectedLanguageCode != "All") {
                            filtered = filtered.filter { it.locale.language == selectedLanguageCode }
                        }
                        if (selectedGender != "All") {
                            filtered = filtered.filter { voice ->
                                val searchStr = (voice.name + " " + (voice.features?.joinToString(" ") ?: "")).lowercase(Locale.getDefault())
                                
                                val isFemale = searchStr.contains("female") || 
                                               searchStr.contains("-f") || 
                                               searchStr.contains("f-") || 
                                               searchStr.matches(".*-[a-z]f[-a-z0-9]*".toRegex())
                                               
                                val isMale = (searchStr.contains("male") && !searchStr.contains("female")) || 
                                             searchStr.contains("-m") || 
                                             searchStr.contains("m-") || 
                                             searchStr.matches(".*-[a-z]m[-a-z0-9]*".toRegex())
                                             
                                if (selectedGender == "Female") isFemale else isMale
                            }
                        }
                        // If the TTS engine doesn't expose gender and filter results in empty list,
                        // fallback to all voices for that language so the user can still select one.
                        if (filtered.isEmpty()) {
                            availableVoices.filter { selectedLanguageCode == "All" || it.locale.language == selectedLanguageCode }
                        } else {
                            filtered
                        }
                    }
                    val voiceLabel = currentVoice?.let { "${it.locale.displayLanguage} - ${it.name.takeLast(10)}" } ?: "Select Voice"

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ExposedDropdownMenuBox(
                            expanded = voiceDropdownExpanded,
                            onExpandedChange = { voiceDropdownExpanded = it },
                            modifier = Modifier.weight(1f)
                        ) {
                            OutlinedTextField(
                                value = voiceLabel,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Voice") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = voiceDropdownExpanded) },
                                colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                                modifier = Modifier.menuAnchor().fillMaxWidth()
                            )
                            ExposedDropdownMenu(
                                expanded = voiceDropdownExpanded,
                                onDismissRequest = { voiceDropdownExpanded = false }
                            ) {
                                filteredVoices.take(100).forEach { voice ->
                                    DropdownMenuItem(
                                        text = { Text("${voice.locale.displayLanguage} - ${voice.name.takeLast(10)}") },
                                        onClick = {
                                            onVoiceChange(voice)
                                            voiceDropdownExpanded = false
                                        },
                                        trailingIcon = {
                                            IconButton(
                                                onClick = {
                                                    onTestVoice(voice)
                                                },
                                                modifier = Modifier.size(36.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.PlayArrow,
                                                    contentDescription = "Test Voice",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        FilledIconButton(
                            onClick = { currentVoice?.let { onTestVoice(it) } },
                            enabled = currentVoice != null,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Test Selected Voice",
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    
                    Spacer(modifier = Modifier.height(16.dp))

                    // ── Download Language Pack ──────────────────────────────
                    val context = LocalContext.current
                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.outlinedCardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Download Language Pack",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Install additional TTS voices and languages from your device settings",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            FilledTonalButton(
                                onClick = {
                                    try {
                                        val intent = Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
                                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        context.startActivity(intent)
                                    } catch (e: Exception) {
                                        try {
                                            val fallback = Intent(Settings.ACTION_SETTINGS)
                                            fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            context.startActivity(fallback)
                                        } catch (ex: Exception) {
                                            android.util.Log.e("ReaderScreen", "Could not open TTS settings", ex)
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Download")
                            }
                        }
                    }
                    // ────────────────────────────────────────────────────────

                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider()
                    Spacer(modifier = Modifier.height(16.dp))

                    val context2 = LocalContext.current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Block Notifications",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Silence ringtones and notifications during reading playback",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = blockNotifications,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    val nm = context2.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
                                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M && nm != null && !nm.isNotificationPolicyAccessGranted) {
                                        android.widget.Toast.makeText(
                                            context2,
                                            "Please grant Do Not Disturb access to allow notification blocking",
                                            android.widget.Toast.LENGTH_LONG
                                        ).show()
                                        try {
                                            val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                                            context2.startActivity(intent)
                                        } catch (e: Exception) {
                                            android.util.Log.e("ReaderScreen", "Could not open DND settings", e)
                                        }
                                    }
                                }
                                onBlockNotificationsChange(checked)
                            },
                            modifier = Modifier.testTag("block_notifications_switch")
                        )
                    }
                    
                    Spacer(modifier = Modifier.height(16.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettings = false }) {
                    Text("Done")
                }
            }
        )
    }

    if (isExportingAudio) {
        AlertDialog(
            onDismissRequest = { /* Do nothing, force cancel button */ },
            title = { Text("Exporting Audio") },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (exportProgress != null) {
                        CircularProgressIndicator(
                            progress = { exportProgress },
                            modifier = Modifier.size(80.dp),
                            strokeWidth = 6.dp
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(text = "${(exportProgress * 100).toInt()}% completed")
                    } else {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(text = "Starting export...")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelExport) {
                    Text("Cancel")
                }
            },
            confirmButton = {}
        )
    }

    Scaffold(
        topBar = {
            AnimatedVisibility(visible = showControls) {
                TopAppBar(
                    windowInsets = androidx.compose.foundation.layout.WindowInsets(0.dp),
                    title = {
                        Text(
                            text = documentInfo.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleLarge
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close", modifier = Modifier.size(28.dp))
                        }
                    },
                    actions = {
                        var exportDropdownExpanded by remember { mutableStateOf(false) }
                        
                        Box {
                            TextButton(onClick = { exportDropdownExpanded = true }) {
                                Text("Export")
                            }
                            DropdownMenu(
                                expanded = exportDropdownExpanded,
                                onDismissRequest = { exportDropdownExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Export as Word (.doc)") },
                                    onClick = {
                                        onExportDocument("doc")
                                        exportDropdownExpanded = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Export as PDF") },
                                    onClick = {
                                        onExportDocument("pdf")
                                        exportDropdownExpanded = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Export as EPUB") },
                                    onClick = {
                                        onExportDocument("epub")
                                        exportDropdownExpanded = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Export as Audio") },
                                    onClick = {
                                        onExportAudio()
                                        exportDropdownExpanded = false
                                    }
                                )
                            }
                        }
                        if (onViewRawDocument != null) {
                            IconButton(onClick = onViewRawDocument) {
                                Icon(Icons.Default.OpenInNew, contentDescription = "View Original Document", modifier = Modifier.size(28.dp))
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
                    )
                )
            }
        },
        bottomBar = {
            AnimatedVisibility(visible = showControls) {
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 8.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        val percent = if (documentInfo.content.isEmpty()) 0f else (currentParagraphIndex.toFloat() / documentInfo.content.size)
                        val percentInt = (percent * 100).toInt()
                        val remainingMins = (documentInfo.estimatedMinutes * (1f - percent)).toInt()

                        // ── Mode toggle (TTS vs Self-Read) ─────────────────
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { showSettings = true },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = "Settings",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(24.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(16.dp))

                            IconButton(
                                onClick = { onParagraphSelected(maxOf(0, currentParagraphIndex - 1)) },
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(MaterialTheme.colorScheme.surfaceVariant, androidx.compose.foundation.shape.CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SkipPrevious,
                                    contentDescription = "Previous Paragraph",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            if (selfReadMode) {
                                // Self-read mode: show a large next-paragraph button in place of play/pause
                                FilledTonalButton(
                                    onClick = {
                                        val next = minOf(documentInfo.content.size - 1, currentParagraphIndex + 1)
                                        onParagraphSelected(next)
                                    },
                                    modifier = Modifier
                                        .padding(horizontal = 16.dp)
                                        .height(56.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.MenuBook,
                                        contentDescription = "Next paragraph",
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Next", style = MaterialTheme.typography.labelLarge)
                                }
                            } else {
                                FloatingActionButton(
                                    onClick = onTogglePlayPause,
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                    modifier = Modifier
                                        .padding(horizontal = 16.dp)
                                        .size(56.dp)
                                ) {
                                    val icon = if (ttsState == TtsState.Playing) Icons.Default.Pause else Icons.Default.PlayArrow
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = if (ttsState == TtsState.Playing) "Pause" else "Play",
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = { onParagraphSelected(minOf(documentInfo.content.size - 1, currentParagraphIndex + 1)) },
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(MaterialTheme.colorScheme.surfaceVariant, androidx.compose.foundation.shape.CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SkipNext,
                                    contentDescription = "Next Paragraph",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(16.dp))

                            // Self-read / TTS toggle
                            IconButton(
                                onClick = {
                                    selfReadMode = !selfReadMode
                                    if (selfReadMode && ttsState == TtsState.Playing) {
                                        onStopTts()
                                    }
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(
                                        if (selfReadMode) MaterialTheme.colorScheme.secondaryContainer
                                        else MaterialTheme.colorScheme.surfaceVariant,
                                        androidx.compose.foundation.shape.CircleShape
                                    )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MenuBook,
                                    contentDescription = if (selfReadMode) "Switch to TTS" else "Switch to Self-Read",
                                    tint = if (selfReadMode) MaterialTheme.colorScheme.onSecondaryContainer
                                           else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Progress bar at the bottom
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .background(MaterialTheme.colorScheme.surfaceVariant, androidx.compose.foundation.shape.CircleShape)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction = percent)
                                    .fillMaxHeight()
                                    .background(MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape)
                            )
                        }

                        AnimatedVisibility(visible = isPlayerExpanded) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Spacer(modifier = Modifier.height(8.dp))

                                // Progress texts below progress bar
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "$percentInt% completed",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.outline
                                    )
                                    
                                    Text(
                                        text = "$remainingMins min remaining",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.outline
                                    )
                                }
                                
                                if (documentInfo.estimatedMinutes > 60) {
                                    val hours = documentInfo.estimatedMinutes / 60
                                    val mins = documentInfo.estimatedMinutes % 60
                                    val timeStr = if (mins > 0) "${hours}h ${mins}m" else "${hours}h"
                                    Text(
                                        text = "Total length: $timeStr",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                        modifier = Modifier
                                            .padding(top = 4.dp)
                                            .align(Alignment.CenterHorizontally)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            AnimatedVisibility(visible = !showControls) {
                FloatingActionButton(
                    onClick = { showControls = true },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ) {
                    val icon = if (ttsState == TtsState.Playing) Icons.Default.Pause else Icons.Default.PlayArrow
                    Icon(icon, contentDescription = "Show Controls")
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        if (zoom != 1f) {
                            val newSize = (fontSize * zoom).coerceIn(12f, 48f)
                            onFontSizeChange(newSize)
                        }
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    showControls = !showControls
                }
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    start = 24.dp,
                    end = 24.dp,
                    top = 24.dp,
                    bottom = 100.dp // Extra padding at bottom for controls
                ),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                itemsIndexed(documentInfo.content) { index, block ->
                    // Show Native Ad every 5 paragraphs for better testing visibility
                    if (index > 0 && index % 5 == 0) {
                        AudifyNativeAd()
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                    
                    val isHighlighted = index == currentParagraphIndex && (ttsState != TtsState.Stopped || selfReadMode)

                    if (block.isChapterHeading) {
                        Text(
                            text = block.text,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontSize = (fontSize * 1.2f).sp,
                                fontWeight = FontWeight.Bold
                            ),
                            textAlign = TextAlign.Center,
                            color = if (isHighlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onParagraphSelected(index) },
                                    onLongClick = { editIndex = index }
                                )
                                .padding(vertical = 16.dp)
                        )
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onParagraphSelected(index) },
                                    onLongClick = { editIndex = index }
                                )
                                .background(
                                    if (isHighlighted) MaterialTheme.colorScheme.primaryContainer 
                                    else Color.Transparent,
                                    shape = MaterialTheme.shapes.small
                                )
                                .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
                        ) {
                            if (isHighlighted) {
                                Box(
                                    modifier = Modifier
                                        .width(4.dp)
                                        .fillMaxHeight()
                                        .background(
                                            MaterialTheme.colorScheme.primary,
                                            shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp)
                                        )
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                if (block.pageNumber != null) {
                                    // Show page number only if it's the first block on the page
                                    val isFirstBlockOnPage = index == 0 || documentInfo.content[index - 1].pageNumber != block.pageNumber
                                    if (isFirstBlockOnPage) {
                                        Text(
                                            text = "Page ${block.pageNumber}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.outline,
                                            modifier = Modifier.padding(bottom = 4.dp).align(Alignment.Start)
                                        )
                                    }
                                }
                                Text(
                                    text = block.text,
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontSize = fontSize.sp,
                                        lineHeight = (fontSize * 1.5f).sp,
                                        fontWeight = if (isHighlighted) FontWeight.Medium else FontWeight.Normal
                                    ),
                                    color = if (isHighlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onBackground
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
