package com.besheger.book

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.scale
import androidx.compose.ui.unit.dp
import com.besheger.book.reader.ReaderState
import com.besheger.book.reader.ReaderViewModel
import com.besheger.book.reader.AuthManager
import com.besheger.book.reader.ui.LibraryScreen
import com.besheger.book.reader.ui.ReaderScreen
import com.besheger.book.ui.theme.MyApplicationTheme
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning

class MainActivity : ComponentActivity() {

  private val readerViewModel: ReaderViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    
    // Initialize AuthManager
    AuthManager.initialize(applicationContext)
    
    // Configure AdMob Test Device and Initialize
    val testDeviceIds = listOf("3C17707399A746DAF6C0AC8D2F46EFF7")
    val configuration = RequestConfiguration.Builder()
        .setTestDeviceIds(testDeviceIds)
        .build()
    MobileAds.setRequestConfiguration(configuration)
    MobileAds.initialize(this) {}
    
    // Initialize PDFBox
    PDFBoxResourceLoader.init(applicationContext)

    handleIntent(intent)

    enableEdgeToEdge()
    setContent {
      MyApplicationTheme {
        val uiState by readerViewModel.uiState.collectAsState()
        val libraryDocuments by readerViewModel.libraryDocuments.collectAsState()
        val deletedDocuments by readerViewModel.deletedDocuments.collectAsState()
        val speechRate by readerViewModel.speechRateFlow.collectAsState()
        val speechPitch by readerViewModel.speechPitchFlow.collectAsState()
        val availableVoices by readerViewModel.availableVoices.collectAsState()
        val currentVoiceName by readerViewModel.currentVoiceNameFlow.collectAsState()
        val fontSize by readerViewModel.fontSizeFlow.collectAsState()
        val blockNotifications by readerViewModel.blockNotificationsFlow.collectAsState()
        val availableEngines by readerViewModel.availableEngines.collectAsState()
        val currentEngine by readerViewModel.currentEngine.collectAsState()
        val extractionProgress by readerViewModel.extractionProgress.collectAsState()
        val isExportingAudio by readerViewModel.isExportingAudio.collectAsState()
        val exportProgress by readerViewModel.exportProgress.collectAsState()
        val context = androidx.compose.ui.platform.LocalContext.current

        Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
          Box(modifier = Modifier.padding(innerPadding).fillMaxSize()) {
            when (val state = uiState) {
              is ReaderState.Idle -> {
                LibraryScreen(
                  documents = libraryDocuments,
                  deletedDocuments = deletedDocuments,
                  onDocumentPicked = { uri, folderName ->
                    readerViewModel.addAndLoadDocument(uri, folderName)
                  },
                  onDocumentSelected = { uri ->
                    readerViewModel.addAndLoadDocument(uri)
                  },
                  onRawPdfSelected = { uri ->
                    readerViewModel.openRawPdf(uri)
                  },
                  onDocumentDeleted = { uriStr ->
                    readerViewModel.deleteDocument(uriStr)
                  },
                  onDocumentRenamed = { uriStr, title ->
                    readerViewModel.updateDocumentTitle(uriStr, title)
                  },
                  onDocumentMoved = { uriStr, folderName ->
                    readerViewModel.updateDocumentFolder(uriStr, folderName)
                  },
                  onRestoreDocument = { uriStr ->
                    readerViewModel.restoreDocument(uriStr)
                  },
                  onPermanentDelete = { uriStr ->
                    readerViewModel.permanentlyDeleteDocument(uriStr)
                  },
                  onEmptyTrash = {
                    readerViewModel.emptyTrash()
                  },
                  onBackupLibraryToUri = { uri ->
                    readerViewModel.backupLibraryToUri(context, uri)
                  },
                  onRestoreLibrary = { uri ->
                    readerViewModel.restoreLibrary(context, uri)
                  }
                )
              }
              is ReaderState.Loading -> {
                androidx.activity.compose.BackHandler {
                  readerViewModel.closeDocument()
                }
                val infiniteTransition = rememberInfiniteTransition(label = "pulse")
                val scale by infiniteTransition.animateFloat(
                    initialValue = 0.95f,
                    targetValue = 1.05f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(1000, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "pulse_scale"
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .scale(scale)
                ) {
                    if (extractionProgress != null) {
                        val animatedProgress by animateFloatAsState(
                            targetValue = extractionProgress ?: 0f,
                            animationSpec = tween(500, easing = LinearOutSlowInEasing),
                            label = "progress"
                        )
                        Box(contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier.size(100.dp),
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                strokeWidth = 8.dp
                            )
                            Text(
                                text = "${(animatedProgress * 100).toInt()}%",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier.size(100.dp),
                            strokeWidth = 8.dp
                        )
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                    Text(
                        text = "Extracting Document...",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Please wait while we process the contents",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
              }
               is ReaderState.Loaded -> {
                androidx.activity.compose.BackHandler {
                  readerViewModel.closeDocument()
                }
                ReaderScreen(
                  documentInfo = state.document,
                  currentParagraphIndex = state.currentParagraphIndex,
                  ttsState = state.ttsState,
                  speechRate = speechRate,
                  speechPitch = speechPitch,
                  availableVoices = availableVoices,
                  currentVoiceName = currentVoiceName,
                  availableEngines = availableEngines,
                  currentEngine = currentEngine,
                  fontSize = fontSize,
                  blockNotifications = blockNotifications,
                  isExportingAudio = isExportingAudio,
                  exportProgress = exportProgress,
                  onClose = { readerViewModel.closeDocument() },
                  onTogglePlayPause = { readerViewModel.togglePlayPause() },
                  onStopTts = { readerViewModel.stopTts() },
                  onParagraphSelected = { index -> readerViewModel.startPlaybackFrom(index) },
                  onSpeechRateChange = { rate -> readerViewModel.setSpeechRate(rate) },
                  onSpeechPitchChange = { pitch -> readerViewModel.setSpeechPitch(pitch) },
                  onVoiceChange = { voice -> readerViewModel.setVoice(voice) },
                  onEngineChange = { engine -> readerViewModel.setEngine(engine) },
                  onTestVoice = { voice -> readerViewModel.testVoice(voice) },
                  onFontSizeChange = { size -> readerViewModel.setFontSize(size) },
                  onBlockNotificationsChange = { enabled -> readerViewModel.setBlockNotifications(enabled) },
                  onExportAudio = { readerViewModel.exportAudio(context) },
                  onExportDocument = { format -> readerViewModel.exportDocument(context, format) },
                  onCancelExport = { readerViewModel.cancelExport() },
                  onViewRawDocument = { readerViewModel.openRawPdf(state.uri) },
                  onEditParagraph = { index, newText -> readerViewModel.updateParagraph(index, newText) },
                  onDeleteParagraph = { index -> readerViewModel.deleteParagraph(index) },
                  onMergeParagraphWithNext = { index -> readerViewModel.mergeParagraphWithNext(index) }
                )
              }
              is ReaderState.ViewingPdf -> {
                androidx.activity.compose.BackHandler {
                  readerViewModel.closeDocument()
                }
                com.besheger.book.reader.ui.PdfViewerScreen(
                  uri = state.uri,
                  onClose = { readerViewModel.closeDocument() }
                )
              }
              is ReaderState.Error -> {
                androidx.activity.compose.BackHandler {
                  readerViewModel.closeDocument()
                }
                Box(
                  modifier = Modifier.fillMaxSize(),
                  contentAlignment = Alignment.Center
                ) {
                  Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.padding(32.dp)
                  ) {
                    androidx.compose.material3.Icon(
                      imageVector = Icons.Default.Warning,
                      contentDescription = "Error",
                      tint = MaterialTheme.colorScheme.error,
                      modifier = Modifier.size(64.dp)
                    )
                    Text(
                      text = "An Error Occurred",
                      style = MaterialTheme.typography.titleLarge,
                      color = MaterialTheme.colorScheme.error
                    )
                    Text(
                      text = state.message,
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    androidx.compose.material3.Button(
                      onClick = { readerViewModel.closeDocument() }
                    ) {
                      Text("Back to Library")
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  override fun onNewIntent(intent: android.content.Intent) {
    super.onNewIntent(intent)
    handleIntent(intent)
  }

  private fun handleIntent(intent: android.content.Intent?) {
    if (intent?.action == android.content.Intent.ACTION_VIEW) {
      val uri = intent.data
      if (uri != null) {
        readerViewModel.addAndLoadDocument(uri)
      }
    }
  }
}
