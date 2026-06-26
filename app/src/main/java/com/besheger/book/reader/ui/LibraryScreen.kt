package com.besheger.book.reader.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import coil.compose.AsyncImage
import java.io.File
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import com.besheger.book.reader.AuthManager
import com.besheger.book.reader.data.DocumentEntity
// import com.google.android.gms.auth.api.signin.GoogleSignIn // Deprecated, removed
import kotlinx.coroutines.launch

@Composable
fun getColorForString(name: String): androidx.compose.ui.graphics.Color {
    val isSystemInDarkTheme = androidx.compose.foundation.isSystemInDarkTheme()
    val colors = if (isSystemInDarkTheme) {
        listOf(
            androidx.compose.ui.graphics.Color(0xFF1B5E20), // Dark Green
            androidx.compose.ui.graphics.Color(0xFF0D47A1), // Dark Blue
            androidx.compose.ui.graphics.Color(0xFFE65100), // Dark Orange
            androidx.compose.ui.graphics.Color(0xFF880E4F), // Dark Pink
            androidx.compose.ui.graphics.Color(0xFF4A148C), // Dark Purple
            androidx.compose.ui.graphics.Color(0xFFF57F17), // Dark Yellow
            androidx.compose.ui.graphics.Color(0xFF006064), // Dark Cyan
            androidx.compose.ui.graphics.Color(0xFFBF360C)  // Dark Deep Orange
        )
    } else {
        listOf(
            androidx.compose.ui.graphics.Color(0xFFC8E6C9), // Light Green
            androidx.compose.ui.graphics.Color(0xFFBBDEFB), // Light Blue
            androidx.compose.ui.graphics.Color(0xFFFFE0B2), // Light Orange
            androidx.compose.ui.graphics.Color(0xFFF8BBD0), // Light Pink
            androidx.compose.ui.graphics.Color(0xFFE1BEE7), // Light Purple
            androidx.compose.ui.graphics.Color(0xFFFFF9C4), // Light Yellow
            androidx.compose.ui.graphics.Color(0xFFB2EBF2), // Light Cyan
            androidx.compose.ui.graphics.Color(0xFFFFCCBC)  // Light Deep Orange
        )
    }
    val index = kotlin.math.abs(name.hashCode()) % colors.size
    return colors[index]
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    documents: List<DocumentEntity>,
    deletedDocuments: List<DocumentEntity>,
    onDocumentPicked: (Uri, String?) -> Unit,
    onDocumentSelected: (Uri) -> Unit,
    onRawPdfSelected: (Uri) -> Unit,
    onDocumentDeleted: (String) -> Unit,
    onDocumentRenamed: (String, String) -> Unit,
    onDocumentMoved: (String, String?) -> Unit,
    onRestoreDocument: (String) -> Unit,
    onPermanentDelete: (String) -> Unit,
    onEmptyTrash: () -> Unit,
    onBackupLibraryToUri: (Uri) -> Unit = {},
    onRestoreLibrary: (Uri) -> Unit = {}
) {
    var selectedFolder by remember { mutableStateOf<String?>(null) }
    var showTrash by remember { mutableStateOf(false) }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            onDocumentPicked(it, selectedFolder)
        }
    }

    var documentToEdit by remember { mutableStateOf<DocumentEntity?>(null) }
    var documentToDelete by remember { mutableStateOf<DocumentEntity?>(null) }
    var editTitle by remember { mutableStateOf("") }
    var editFolder by remember { mutableStateOf("") }
    var isSigningIn by remember { mutableStateOf(false) }

    val context = androidx.compose.ui.platform.LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val currentUser by AuthManager.currentUser.collectAsState()

// Google Sign-In launcher removed; using Credential Manager instead

    BackHandler(enabled = selectedFolder != null) {
        selectedFolder = null
    }

    if (documentToDelete != null) {
        AlertDialog(
            onDismissRequest = { documentToDelete = null },
            title = { Text("Delete Document") },
            text = { Text("Are you sure you want to delete '${documentToDelete?.customTitle ?: documentToDelete?.title}' from your library?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        documentToDelete?.let { onDocumentDeleted(it.uriString) }
                        documentToDelete = null
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { documentToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (documentToEdit != null) {
        AlertDialog(
            onDismissRequest = { documentToEdit = null },
            title = { Text("Edit Document") },
            text = {
                Column {
                    OutlinedTextField(
                        value = editTitle,
                        onValueChange = { editTitle = it },
                        label = { Text("Title") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    var folderDropdownExpanded by remember { mutableStateOf(false) }
                    val existingFolders = remember(documents) { documents.mapNotNull { it.folderName }.distinct().sorted() }
                    val filteredFolders = remember(existingFolders, editFolder) {
                        existingFolders.filter { it.contains(editFolder, ignoreCase = true) }
                    }

                    ExposedDropdownMenuBox(
                        expanded = folderDropdownExpanded,
                        onExpandedChange = { folderDropdownExpanded = it },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = editFolder,
                            onValueChange = { 
                                editFolder = it
                                folderDropdownExpanded = true
                            },
                            label = { Text("Folder (leave empty for Unorganized)") },
                            modifier = Modifier.menuAnchor().fillMaxWidth(),
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = folderDropdownExpanded) },
                            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                            singleLine = true
                        )
                        if (filteredFolders.isNotEmpty() || (editFolder.isNotBlank() && !existingFolders.any { it.equals(editFolder.trim(), ignoreCase = true) })) {
                            ExposedDropdownMenu(
                                expanded = folderDropdownExpanded,
                                onDismissRequest = { folderDropdownExpanded = false }
                            ) {
                                filteredFolders.forEach { folder ->
                                    DropdownMenuItem(
                                        text = { Text(folder) },
                                        onClick = {
                                            editFolder = folder
                                            folderDropdownExpanded = false
                                        }
                                    )
                                }
                                if (editFolder.isNotBlank() && !existingFolders.any { it.equals(editFolder.trim(), ignoreCase = true) }) {
                                    DropdownMenuItem(
                                        text = { Text("Create new folder: \"${editFolder.trim()}\"") },
                                        onClick = {
                                            folderDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val doc = documentToEdit!!
                    val newTitle = editTitle.trim().takeIf { it.isNotBlank() } ?: doc.customTitle ?: doc.title
                    val newFolder = editFolder.trim().takeIf { it.isNotBlank() }
                    
                    onDocumentRenamed(doc.uriString, newTitle)
                    onDocumentMoved(doc.uriString, newFolder)
                    
                    documentToEdit = null
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { documentToEdit = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    val backupCreatorLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        uri?.let {
            onBackupLibraryToUri(it)
        }
    }

    val restorePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            onRestoreLibrary(it)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0.dp),
                title = { Text(if (showTrash) "Recycle Bin" else (selectedFolder ?: "Library"), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    if (showTrash) {
                        IconButton(onClick = { showTrash = false }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", modifier = Modifier.size(28.dp))
                        }
                    } else if (selectedFolder != null) {
                        IconButton(onClick = { selectedFolder = null }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", modifier = Modifier.size(28.dp))
                        }
                    }
                },
                actions = {
                    if (showTrash) {
                        IconButton(onClick = onEmptyTrash) {
                            Icon(Icons.Default.DeleteForever, contentDescription = "Empty Trash", modifier = Modifier.size(28.dp))
                        }
                    } else {
                        var libraryMenuExpanded by remember { mutableStateOf(false) }
                        IconButton(onClick = { showTrash = true }) {
                            Icon(Icons.Default.Delete, contentDescription = "Recycle Bin", modifier = Modifier.size(28.dp))
                        }
                        Box {
                            IconButton(onClick = { libraryMenuExpanded = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "More Options", modifier = Modifier.size(28.dp))
                            }
                            DropdownMenu(
                                expanded = libraryMenuExpanded,
                                onDismissRequest = { libraryMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Backup Library") },
                                    onClick = {
                                        backupCreatorLauncher.launch("audify_library_backup.zip")
                                        libraryMenuExpanded = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Restore Library") },
                                    onClick = {
                                        restorePickerLauncher.launch(arrayOf("application/zip"))
                                        libraryMenuExpanded = false
                                    }
                                )
                            }
                        }
                        var accountMenuExpanded by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { accountMenuExpanded = true }) {
                                if (currentUser != null && currentUser?.photoUrl != null) {
                                    AsyncImage(
                                        model = currentUser?.photoUrl,
                                        contentDescription = "Profile",
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(androidx.compose.foundation.shape.CircleShape)
                                    )
                                } else {
                                    Icon(Icons.Default.AccountCircle, contentDescription = "Account", modifier = Modifier.size(28.dp), tint = if (currentUser != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            DropdownMenu(
                                expanded = accountMenuExpanded,
                                onDismissRequest = { accountMenuExpanded = false }
                            ) {
                                if (currentUser == null) {
                                    DropdownMenuItem(
                                        text = {
                                            if (isSigningIn) {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                                    Text("Signing in...")
                                                }
                                            } else {
                                                Text("Sign In with Google")
                                            }
                                        },
                                        onClick = {
                                            accountMenuExpanded = false
                                            if (!isSigningIn) {
                                                isSigningIn = true
                                                AuthManager.signInWithCredentialManager(
                                                    context,
                                                    onResult = { idToken ->
                                                        AuthManager.firebaseSignInWithGoogle(
                                                            idToken,
                                                            onResult = { /* User signed in, UI updates via AuthManager currentUser */
                                                                isSigningIn = false
                                                            },
                                                            onError = { errMsg ->
                                                                isSigningIn = false
                                                                Toast.makeText(context, errMsg, Toast.LENGTH_LONG).show()
                                                            }
                                                        )
                                                    },
                                                    onError = { errMsg ->
                                                        isSigningIn = false
                                                        Toast.makeText(context, errMsg, Toast.LENGTH_LONG).show()
                                                    }
                                                )
                                            }
                                        },
                                        enabled = !isSigningIn
                                    )
                                } else {
                                    DropdownMenuItem(
                                        text = { Text("Signed in as ${currentUser?.displayName ?: "User"}") },
                                        onClick = { },
                                        enabled = false
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Sign Out") },
                                        onClick = {
                                            accountMenuExpanded = false
                                            AuthManager.signOut(context)
                                        }
                                    )
                                }
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        },
        floatingActionButton = {
            if (!showTrash) {
                FloatingActionButton(
                    onClick = {
                        documentPickerLauncher.launch(
                            arrayOf(
                                "application/pdf",
                                "application/epub+zip",
                                "text/plain",
                                "application/msword",
                                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                            )
                        )
                    }
                ) {
                    Icon(Icons.Default.FileOpen, contentDescription = "Open Document")
                }
            }
        },
        bottomBar = {
            AdBanner()
        }
    ) { padding ->
        val currentDocuments = if (showTrash) deletedDocuments else documents
        if (currentDocuments.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (showTrash) Icons.Default.Delete else Icons.Default.Book,
                    contentDescription = null,
                    modifier = Modifier.size(120.dp),
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                )
                Spacer(modifier = Modifier.height(24.dp))
                Text(
                    text = if (showTrash) "Trash is Empty" else "No Document Opened",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (showTrash) "Items you delete will appear here." else "Tap the button below to open a PDF, EPUB, Word, or Text file and start reading distraction-free.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
            }
        } else if (showTrash) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(currentDocuments) { doc ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                            Spacer(modifier = Modifier.width(16.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = doc.customTitle ?: doc.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(text = "Deleted", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { onRestoreDocument(doc.uriString) }) {
                                Icon(Icons.Default.Restore, contentDescription = "Restore")
                            }
                            IconButton(onClick = { onPermanentDelete(doc.uriString) }) {
                                Icon(Icons.Default.DeleteForever, contentDescription = "Delete Permanently", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        } else {
            val groupedDocuments = currentDocuments.groupBy { it.folderName ?: "Unorganized" }.toSortedMap()

            if (selectedFolder == null) {
                // Show grid of folders
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 140.dp),
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    items(groupedDocuments.keys.toList()) { folderName ->
                        val folderDocs = groupedDocuments[folderName] ?: emptyList()
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clickable { selectedFolder = folderName },
                            colors = CardDefaults.cardColors(containerColor = getColorForString(folderName))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(48.dp)
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = folderName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "${folderDocs.size} files",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            } else {
                // Show documents in the selected folder
                val folderDocs = groupedDocuments[selectedFolder] ?: emptyList()
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 120.dp),
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    items(folderDocs) { doc ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.7f)
                                .clickable { onDocumentSelected(Uri.parse(doc.uriString)) },
                            colors = CardDefaults.cardColors(containerColor = getColorForString(doc.title))
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                if (doc.thumbnailPath != null && File(doc.thumbnailPath).exists()) {
                                    AsyncImage(
                                        model = File(doc.thumbnailPath),
                                        contentDescription = "Cover",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = androidx.compose.ui.layout.ContentScale.Crop
                                    )
                                } else {
                                    Column(
                                        modifier = Modifier.fillMaxSize().padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Book,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(48.dp)
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = doc.customTitle ?: doc.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            textAlign = TextAlign.Center,
                                            maxLines = 3,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                
                                // Actions Row overlaid on bottom
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f))
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    IconButton(
                                        onClick = {
                                            if (doc.mimeType == "application/pdf" || doc.title.endsWith(".pdf", ignoreCase = true)) {
                                                onRawPdfSelected(Uri.parse(doc.uriString))
                                            } else {
                                                try {
                                                    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                                        setDataAndType(Uri.parse(doc.uriString), doc.mimeType)
                                                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                    }
                                                    context.startActivity(intent)
                                                } catch (e: Exception) {
                                                    android.widget.Toast.makeText(context, "No app to open this file", android.widget.Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        }
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open Original File", tint = MaterialTheme.colorScheme.secondary)
                                    }
                                    IconButton(
                                        onClick = {
                                            editTitle = doc.customTitle ?: doc.title
                                            editFolder = doc.folderName ?: ""
                                            documentToEdit = doc
                                        }
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit")
                                    }
                                    IconButton(
                                        onClick = { documentToDelete = doc }
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Non-blocking progress snackbar-style indicator shown only during the
    // Firebase token exchange (after account chooser has already returned).
    // We deliberately do NOT use a modal AlertDialog here — it can capture
    // touch events and prevent the Google account chooser from being interactable.
    if (isSigningIn) {
        androidx.compose.ui.window.Popup(
            alignment = Alignment.BottomCenter
        ) {
            androidx.compose.foundation.layout.Row(
                modifier = Modifier
                    .padding(bottom = 80.dp, start = 16.dp, end = 16.dp)
                    .background(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.medium
                    )
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.5.dp,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(
                    text = "Signing in with Google…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }

}
