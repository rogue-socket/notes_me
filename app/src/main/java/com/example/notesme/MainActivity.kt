package com.example.notesme

import android.content.Context
import android.content.Intent
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Note
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.isSystemInDarkTheme
import com.example.notesme.ui.theme.NotesMeTheme
import com.example.notesme.data.FolderEntity
import com.example.notesme.data.NotesDatabase
import com.example.notesme.data.toDocument
import com.example.notesme.data.toEntity
import com.example.notesme.data.toNote
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppRoot()
        }
    }
}

data class Note(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val content: String,
    val category: String = "General",
    val folder: String = "Inbox",
    val isArchived: Boolean = false,
    val isStarred: Boolean = false,
    val isPinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class Document(
    val id: String = UUID.randomUUID().toString(),
    val displayName: String,
    val uri: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val content: String,
    val fromUser: Boolean = true,
    val timestamp: Long = System.currentTimeMillis()
)

data class IngestStatus(
    val id: String,
    val type: String,
    val status: String,
    val detail: String?,
    val updatedAt: Double
)

private enum class SidebarSection { NOTES, ARCHIVED, DOCUMENTS }

private const val CHAT_BASE_URL = "http://10.0.2.2:8000"

private enum class AppScreen { MAIN, SETTINGS }

@Composable
private fun AppRoot() {
    val systemDark = isSystemInDarkTheme()
    var isDarkTheme by rememberSaveable { mutableStateOf(systemDark) }

    NotesMeTheme(darkTheme = isDarkTheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            NotesApp(
                isDarkTheme = isDarkTheme,
                onThemeChange = { isDarkTheme = it }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesApp(isDarkTheme: Boolean, onThemeChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val db = remember { NotesDatabase.getInstance(context) }
    val scope = rememberCoroutineScope()

    val noteEntities by db.noteDao().observeNotes().collectAsState(initial = emptyList())
    val documentEntities by db.documentDao().observeDocuments().collectAsState(initial = emptyList())
    val folderEntities by db.folderDao().observeFolders().collectAsState(initial = emptyList())

    val notes = noteEntities.map { it.toNote() }
    val documents = documentEntities.map { it.toDocument() }
    val chatMessages = remember { mutableStateListOf<ChatMessage>() }
    val snackbarHostState = remember { SnackbarHostState() }
    val conversationId = remember { UUID.randomUUID().toString() }
    var ingestStatuses by remember { mutableStateOf<List<IngestStatus>>(emptyList()) }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    var activeSection by remember { mutableStateOf(SidebarSection.NOTES) }

    var newNoteTitle by remember { mutableStateOf("") }
    var newNoteContent by remember { mutableStateOf("") }
    var newNoteCategory by remember { mutableStateOf("General") }
    var newNoteFolder by remember { mutableStateOf("Inbox") }

    var selectedCategory by remember { mutableStateOf("All") }
    var selectedFolder by remember { mutableStateOf("All") }
    var showArchived by remember { mutableStateOf(false) }
    var isGridView by remember { mutableStateOf(false) }
    var pendingDeleteNote by remember { mutableStateOf<Note?>(null) }
    var selectionMode by remember { mutableStateOf(false) }
    val selectedNoteIds = remember { mutableStateListOf<String>() }
    var pendingBulkDelete by remember { mutableStateOf(false) }
    var bulkMoveOpen by remember { mutableStateOf(false) }
    var bulkMoveFolder by remember { mutableStateOf("") }
    var showAddNote by remember { mutableStateOf(false) }
    var showFabMenu by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    var currentScreen by remember { mutableStateOf(AppScreen.MAIN) }
    var embedNextUpload by remember { mutableStateOf(false) }

    var editingNoteId by remember { mutableStateOf<String?>(null) }
    var editTitle by remember { mutableStateOf("") }
    var editContent by remember { mutableStateOf("") }
    var editCategory by remember { mutableStateOf("") }
    var editFolder by remember { mutableStateOf("") }
    var folderManagerOpen by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var renameFolderOld by remember { mutableStateOf<String?>(null) }
    var renameFolderValue by remember { mutableStateOf("") }
    var deleteFolderTarget by remember { mutableStateOf<String?>(null) }
    var bulkUndoNotes by remember { mutableStateOf<List<Note>>(emptyList()) }

    var chatDraft by remember { mutableStateOf("") }

    val categories = remember(notes) {
        listOf("All") + notes.map { it.category }.filter { it.isNotBlank() }.distinct()
    }

    val folders = remember(notes, folderEntities) {
        val fromNotes = notes.map { it.folder }.filter { it.isNotBlank() }
        val fromStore = folderEntities.map { it.name }.filter { it.isNotBlank() }
        listOf("All", "Inbox") + (fromStore + fromNotes).distinct()
    }

    val filteredNotes = remember(notes, selectedCategory, selectedFolder, showArchived) {
        notes.filter { note ->
            val categoryMatch = selectedCategory == "All" || note.category == selectedCategory
            val folderMatch = selectedFolder == "All" || note.folder == selectedFolder
            val archiveMatch = if (showArchived) note.isArchived else !note.isArchived
            categoryMatch && folderMatch && archiveMatch
        }.sortedWith(
            compareByDescending<Note> { it.isPinned }
                .thenByDescending { it.isStarred }
                .thenByDescending { it.createdAt }
        )
    }

    LaunchedEffect(Unit) {
        while (true) {
            val hasPending = ingestStatuses.any { it.status == "queued" || it.status == "processing" }
            if (drawerState.currentValue == DrawerValue.Open || hasPending) {
                runCatching { fetchIngestStatus(CHAT_BASE_URL) }
                    .onSuccess { ingestStatuses = it }
            }
            delay(2000)
        }
    }

    val documentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = { uris ->
            uris.forEach { uri ->
                val displayName = context.readDisplayName(uri)
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (e: SecurityException) {
                    // Ignore if permission cannot be persisted
                }
                val document = Document(displayName = displayName, uri = uri.toString())
                scope.launch { db.documentDao().upsert(document.toEntity()) }
                if (embedNextUpload) {
                scope.launch {
                        runCatching { ingestDocumentForChat(context, CHAT_BASE_URL, uri, displayName) }
                    }
                }
            }
            embedNextUpload = false
        }
    )

    fun resetAddForm() {
        newNoteTitle = ""
        newNoteContent = ""
        newNoteCategory = "General"
        newNoteFolder = "Inbox"
    }

    fun addNote(embed: Boolean) {
        val title = newNoteTitle.trim()
        val content = newNoteContent.trim()
        val category = newNoteCategory.ifBlank { "General" }
        val folder = newNoteFolder.ifBlank { "Inbox" }
        if (title.isBlank() && content.isBlank()) return
        val now = System.currentTimeMillis()
        val note = Note(
            title = title.ifBlank { "Untitled" },
            content = content,
            category = category,
            folder = folder,
            createdAt = now,
            updatedAt = now
        )
        scope.launch { db.noteDao().upsert(note.toEntity()) }
        if (embed) {
            scope.launch {
                runCatching { ingestNoteForChat(CHAT_BASE_URL, title.ifBlank { "Untitled" }, content) }
            }
        }
        resetAddForm()
        selectedCategory = "All"
        selectedFolder = "All"
    }

    fun startEditing(note: Note) {
        editingNoteId = note.id
        editTitle = note.title
        editContent = note.content
        editCategory = note.category
        editFolder = note.folder
    }

    fun saveEditing() {
        val id = editingNoteId ?: return
        val original = notes.firstOrNull { it.id == id } ?: return
        val title = editTitle.trim().ifBlank { original.title }
        val content = editContent.trim().ifBlank { original.content }
        val category = editCategory.ifBlank { "General" }
        val folder = editFolder.ifBlank { "Inbox" }
        val now = System.currentTimeMillis()
        val updated = original.copy(
            title = title,
            content = content,
            category = category,
            folder = folder,
            updatedAt = now
        )
        scope.launch { db.noteDao().update(updated.toEntity()) }
        editingNoteId = null
    }

    fun cancelEditing() {
        editingNoteId = null
    }

    fun requestDelete(note: Note) {
        pendingDeleteNote = note
    }

    fun deleteNote(note: Note) {
        scope.launch {
            db.noteDao().delete(note.toEntity())
            val result = snackbarHostState.showSnackbar(
                message = "Note deleted",
                actionLabel = "Undo",
                withDismissAction = true
            )
            if (result == SnackbarResult.ActionPerformed) {
                db.noteDao().upsert(note.toEntity())
            }
        }
    }

    fun openDocument(document: Document) {
        val uri = Uri.parse(document.uri)
        val mimeType = context.contentResolver.getType(uri)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            if (mimeType != null) {
                setDataAndType(uri, mimeType)
            } else {
                data = uri
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            scope.launch { snackbarHostState.showSnackbar("No app can open this document") }
        }
    }


    fun renameFolder(oldName: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return
        scope.launch {
            notes.filter { it.folder == oldName }.forEach { note ->
                db.noteDao().update(note.copy(folder = trimmed).toEntity())
            }
            db.folderDao().delete(FolderEntity(oldName))
            db.folderDao().upsert(FolderEntity(trimmed))
        }
    }

    fun deleteFolder(folder: String) {
        scope.launch {
            notes.filter { it.folder == folder }.forEach { note ->
                db.noteDao().update(note.copy(folder = "Inbox").toEntity())
            }
            db.folderDao().delete(FolderEntity(folder))
        }
    }

    fun toggleSelection(note: Note) {
        if (selectedNoteIds.contains(note.id)) {
            selectedNoteIds.remove(note.id)
        } else {
            selectedNoteIds.add(note.id)
        }
        if (selectedNoteIds.isEmpty()) selectionMode = false
    }

    fun clearSelection() {
        selectedNoteIds.clear()
        selectionMode = false
    }

    fun bulkArchive(archive: Boolean) {
        scope.launch {
            notes.filter { selectedNoteIds.contains(it.id) }.forEach { note ->
                db.noteDao().update(note.copy(isArchived = archive).toEntity())
            }
        }
        clearSelection()
    }

    fun bulkMove(folder: String) {
        val target = folder.trim().ifBlank { "Inbox" }
        scope.launch {
            notes.filter { selectedNoteIds.contains(it.id) }.forEach { note ->
                db.noteDao().update(note.copy(folder = target).toEntity())
            }
            db.folderDao().upsert(FolderEntity(target))
        }
        clearSelection()
    }

    fun bulkDelete() {
        val toDelete = notes.filter { selectedNoteIds.contains(it.id) }
        bulkUndoNotes = toDelete
        scope.launch {
            toDelete.forEach { note ->
                db.noteDao().delete(note.toEntity())
            }
            val result = snackbarHostState.showSnackbar(
                message = "Notes deleted",
                actionLabel = "Undo",
                withDismissAction = true
            )
            if (result == SnackbarResult.ActionPerformed) {
                bulkUndoNotes.forEach { note ->
                    db.noteDao().upsert(note.toEntity())
                }
            }
            bulkUndoNotes = emptyList()
        }
        clearSelection()
    }

    if (pendingDeleteNote != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteNote = null },
            title = { Text("Delete note?") },
            text = { Text("This note will be removed. You can undo right after deletion.") },
            confirmButton = {
                TextButton(onClick = {
                    val note = pendingDeleteNote
                    pendingDeleteNote = null
                    if (note != null) deleteNote(note)
                }) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteNote = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (folderManagerOpen) {
        AlertDialog(
            onDismissRequest = { folderManagerOpen = false },
            title = { Text("Manage folders") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        label = { Text("New folder") },
                        singleLine = true
                    )
                    Button(
                        onClick = {
                            val folder = newFolderName.trim()
                            if (folder.isNotBlank()) {
                                newFolderName = ""
                                scope.launch { db.folderDao().upsert(FolderEntity(folder)) }
                            }
                        }
                    ) {
                        Text("Create")
                    }

                    folders.filter { it != "All" && it != "Inbox" }.forEach { folder ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(folder, modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                renameFolderOld = folder
                                renameFolderValue = folder
                            }) {
                                Icon(imageVector = Icons.Default.Edit, contentDescription = "Rename folder")
                            }
                            IconButton(onClick = { deleteFolderTarget = folder }) {
                                Icon(imageVector = Icons.Default.Delete, contentDescription = "Delete folder")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { folderManagerOpen = false }) {
                    Text("Close")
                }
            }
        )
    }

    if (renameFolderOld != null) {
        AlertDialog(
            onDismissRequest = { renameFolderOld = null },
            title = { Text("Rename folder") },
            text = {
                OutlinedTextField(
                    value = renameFolderValue,
                    onValueChange = { renameFolderValue = it },
                    label = { Text("Folder name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val old = renameFolderOld
                    renameFolderOld = null
                    if (old != null) renameFolder(old, renameFolderValue)
                }) {
                    Text("Rename")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameFolderOld = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (deleteFolderTarget != null) {
        AlertDialog(
            onDismissRequest = { deleteFolderTarget = null },
            title = { Text("Delete folder?") },
            text = { Text("Notes in this folder will move to Inbox.") },
            confirmButton = {
                TextButton(onClick = {
                    val folder = deleteFolderTarget
                    deleteFolderTarget = null
                    if (folder != null) deleteFolder(folder)
                }) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteFolderTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (pendingBulkDelete) {
        AlertDialog(
            onDismissRequest = { pendingBulkDelete = false },
            title = { Text("Delete selected notes?") },
            text = { Text("These notes will be removed. You can undo right after deletion.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingBulkDelete = false
                    bulkDelete()
                }) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingBulkDelete = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (bulkMoveOpen) {
        AlertDialog(
            onDismissRequest = { bulkMoveOpen = false },
            title = { Text("Move to folder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = bulkMoveFolder,
                        onValueChange = { bulkMoveFolder = it },
                        label = { Text("Folder name") },
                        singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        folders.filter { it != "All" }.take(6).forEach { folder ->
                            AssistChip(
                                onClick = { bulkMoveFolder = folder },
                                label = { Text(folder) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    bulkMoveOpen = false
                    bulkMove(bulkMoveFolder)
                    bulkMoveFolder = ""
                }) {
                    Text("Move")
                }
            },
            dismissButton = {
                TextButton(onClick = { bulkMoveOpen = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Text("Sections", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(16.dp))
                NavigationDrawerItem(
                    label = { Text("Notes") },
                    selected = activeSection == SidebarSection.NOTES,
                    onClick = {
                        activeSection = SidebarSection.NOTES
                        showArchived = false
                        drawerScope.launch { drawerState.close() }
                    }
                )
                NavigationDrawerItem(
                    label = { Text("Archived") },
                    selected = activeSection == SidebarSection.ARCHIVED,
                    onClick = {
                        activeSection = SidebarSection.ARCHIVED
                        showArchived = true
                        drawerScope.launch { drawerState.close() }
                    }
                )
                NavigationDrawerItem(
                    label = { Text("Documents") },
                    selected = activeSection == SidebarSection.DOCUMENTS,
                    onClick = {
                        activeSection = SidebarSection.DOCUMENTS
                        showArchived = false
                        drawerScope.launch { drawerState.close() }
                    }
                )

                Text("Ingestion", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(16.dp))
                val recent = ingestStatuses.take(5)
                if (recent.isEmpty()) {
                    Text(
                        "No recent jobs",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                } else {
                    recent.forEach { status ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${status.type} - ${status.status}", style = MaterialTheme.typography.bodySmall)
                                if (!status.detail.isNullOrBlank()) {
                                    Text(
                                        status.detail ?: "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Text(
                                (status.updatedAt * 1000).toLong().toRelativeTime(),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                if (selectionMode) {
                    TopAppBar(
                        title = { Text("${selectedNoteIds.size} selected") },
                        navigationIcon = {
                            IconButton(onClick = { clearSelection() }) {
                                Icon(imageVector = Icons.Default.Close, contentDescription = "Exit selection")
                            }
                        },
                        actions = {
                            IconButton(onClick = { bulkArchive(true) }) {
                                Icon(imageVector = Icons.Default.Archive, contentDescription = "Archive")
                            }
                            IconButton(onClick = { bulkArchive(false) }) {
                                Icon(imageVector = Icons.Default.Unarchive, contentDescription = "Unarchive")
                            }
                            IconButton(onClick = { bulkMoveOpen = true }) {
                                Icon(imageVector = Icons.Default.Folder, contentDescription = "Move folder")
                            }
                            IconButton(onClick = { pendingBulkDelete = true }) {
                                Icon(imageVector = Icons.Default.Delete, contentDescription = "Delete")
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                } else if (currentScreen == AppScreen.SETTINGS) {
                    TopAppBar(
                        title = { Text("Settings") },
                        navigationIcon = {
                            IconButton(onClick = { currentScreen = AppScreen.MAIN }) {
                                Icon(imageVector = Icons.Default.ArrowBack, contentDescription = "Back")
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                } else {
                    TopAppBar(
                        title = {
                            Text(
                                when (activeSection) {
                                    SidebarSection.NOTES -> "Notes"
                                    SidebarSection.ARCHIVED -> "Archived"
                                    SidebarSection.DOCUMENTS -> "Documents"
                                }
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = { drawerScope.launch { drawerState.open() } }) {
                                Icon(imageVector = Icons.Default.Menu, contentDescription = "Open menu")
                            }
                        },
                        actions = {
                            IconButton(onClick = { currentScreen = AppScreen.SETTINGS }) {
                                Icon(imageVector = Icons.Default.Settings, contentDescription = "Settings")
                            }
                            if (activeSection != SidebarSection.DOCUMENTS) {
                                IconButton(onClick = { showFilters = true }) {
                                    Icon(imageVector = Icons.Default.FilterList, contentDescription = "Filters")
                                }
                                IconButton(onClick = { folderManagerOpen = true }) {
                                    Icon(imageVector = Icons.Default.Folder, contentDescription = "Manage folders")
                                }
                                IconButton(onClick = { isGridView = !isGridView }) {
                                    Icon(
                                        imageVector = if (isGridView) Icons.Default.List else Icons.Default.GridView,
                                        contentDescription = "Toggle view"
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            },
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            floatingActionButton = {
                if (currentScreen == AppScreen.MAIN) {
                    FloatingActionButton(onClick = { showFabMenu = true }) {
                        Icon(imageVector = Icons.Default.Add, contentDescription = "Add")
                    }
                }
            },
            bottomBar = {
                if (currentScreen == AppScreen.MAIN) {
                    ChatBar(
                        currentText = chatDraft,
                        onValueChange = { chatDraft = it },
                        onSend = {
                            if (chatDraft.isNotBlank()) {
                                val userMessage = chatDraft
                                chatMessages.add(0, ChatMessage(content = userMessage, fromUser = true))
                                chatDraft = ""
                                scope.launch {
                                    try {
                                        val reply = sendChatMessage(CHAT_BASE_URL, conversationId, userMessage)
                                        chatMessages.add(0, ChatMessage(content = reply, fromUser = false))
                                    } catch (e: Exception) {
                                        chatMessages.add(
                                            0,
                                            ChatMessage(
                                                content = "Backend error. Check CHAT_BASE_URL.",
                                                fromUser = false
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    )
                }
            }
        ) { innerPadding ->
        if (currentScreen == AppScreen.SETTINGS) {
            SettingsScreen(
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize()
                    .padding(16.dp),
                isDarkTheme = isDarkTheme,
                onThemeChange = onThemeChange
            )
        } else if (activeSection == SidebarSection.DOCUMENTS) {
            LazyColumn(
                modifier = Modifier
                    .padding(innerPadding)
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        DocumentUploadSection(
                            documents = documents,
                            onUploadRequested = { documentLauncher.launch(arrayOf("*/*")) },
                            onOpenDocument = { openDocument(it) }
                        )
                    }
                }
            } else if (isGridView) {
                LazyVerticalGrid(
                    modifier = Modifier
                        .padding(innerPadding)
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    columns = GridCells.Fixed(2),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
        items(filteredNotes, key = { it.id }) { note ->
                    NoteCard(
                        note = note,
                        selectionMode = selectionMode,
                        isEditing = note.id == editingNoteId,
                            editTitle = editTitle,
                            editContent = editContent,
                            editCategory = editCategory,
                            editFolder = editFolder,
                            onStartEdit = { startEditing(note) },
                            onSelectStart = {
                                selectionMode = true
                                if (!selectedNoteIds.contains(note.id)) selectedNoteIds.add(note.id)
                            },
                            onToggleSelection = { toggleSelection(note) },
                            onTitleChange = { editTitle = it },
                            onContentChange = { editContent = it },
                            onCategoryChange = { editCategory = it },
                            onFolderChange = { editFolder = it },
                        onStarToggle = {
                            scope.launch {
                                db.noteDao().update(
                                    note.copy(
                                        isStarred = !note.isStarred,
                                        updatedAt = System.currentTimeMillis()
                                    ).toEntity()
                                )
                            }
                        },
                        onPinToggle = {
                            scope.launch {
                                db.noteDao().update(
                                    note.copy(
                                        isPinned = !note.isPinned,
                                        updatedAt = System.currentTimeMillis()
                                    ).toEntity()
                                )
                            }
                        },
                        onArchiveToggle = {
                            scope.launch {
                                db.noteDao().update(
                                    note.copy(
                                        isArchived = !note.isArchived,
                                        updatedAt = System.currentTimeMillis()
                                    ).toEntity()
                                )
                            }
                        },
                            onDelete = { requestDelete(note) },
                        onSaveEdit = { saveEditing() },
                        onCancelEdit = { cancelEditing() }
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    ChatHistorySection(messages = chatMessages)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .padding(innerPadding)
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                items(filteredNotes, key = { it.id }) { note ->
                    NoteCard(
                        note = note,
                        selectionMode = selectionMode,
                        isEditing = note.id == editingNoteId,
                            editTitle = editTitle,
                            editContent = editContent,
                            editCategory = editCategory,
                            editFolder = editFolder,
                            onStartEdit = { startEditing(note) },
                            onSelectStart = {
                                selectionMode = true
                                if (!selectedNoteIds.contains(note.id)) selectedNoteIds.add(note.id)
                            },
                            onToggleSelection = { toggleSelection(note) },
                            onTitleChange = { editTitle = it },
                            onContentChange = { editContent = it },
                            onCategoryChange = { editCategory = it },
                            onFolderChange = { editFolder = it },
                        onStarToggle = {
                            scope.launch {
                                db.noteDao().update(
                                    note.copy(
                                        isStarred = !note.isStarred,
                                        updatedAt = System.currentTimeMillis()
                                    ).toEntity()
                                )
                            }
                        },
                        onPinToggle = {
                            scope.launch {
                                db.noteDao().update(
                                    note.copy(
                                        isPinned = !note.isPinned,
                                        updatedAt = System.currentTimeMillis()
                                    ).toEntity()
                                )
                            }
                        },
                        onArchiveToggle = {
                            scope.launch {
                                db.noteDao().update(
                                    note.copy(
                                        isArchived = !note.isArchived,
                                        updatedAt = System.currentTimeMillis()
                                    ).toEntity()
                                )
                            }
                        },
                            onDelete = { requestDelete(note) },
                        onSaveEdit = { saveEditing() },
                        onCancelEdit = { cancelEditing() }
                    )
                }

                item {
                    ChatHistorySection(messages = chatMessages)
                }
            }
        }
    }
    }

    if (showAddNote) {
        AlertDialog(
            onDismissRequest = { showAddNote = false },
            title = { Text("New note") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newNoteTitle,
                        onValueChange = { newNoteTitle = it },
                        label = { Text("Title") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = newNoteContent,
                        onValueChange = { newNoteContent = it },
                        label = { Text("Content") },
                        modifier = Modifier.heightIn(min = 96.dp)
                    )
                    OutlinedTextField(
                        value = newNoteCategory,
                        onValueChange = { newNoteCategory = it },
                        label = { Text("Category") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = newNoteFolder,
                        onValueChange = { newNoteFolder = it },
                        label = { Text("Folder") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    addNote(false)
                    showAddNote = false
                }) {
                    Text("Add")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        addNote(true)
                        showAddNote = false
                    }) {
                        Text("Add + Embed")
                    }
                    TextButton(onClick = { showAddNote = false }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }

    if (showFabMenu) {
        AlertDialog(
            onDismissRequest = { showFabMenu = false },
            title = { Text("Create") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = {
                            showFabMenu = false
                            showAddNote = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Add note")
                    }
                    Button(
                        onClick = {
                            showFabMenu = false
                            embedNextUpload = false
                            documentLauncher.launch(arrayOf("*/*"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Upload document")
                    }
                    Button(
                        onClick = {
                            showFabMenu = false
                            embedNextUpload = true
                            documentLauncher.launch(arrayOf("*/*"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Upload + Embed")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFabMenu = false }) {
                    Text("Close")
                }
            }
        )
    }

    if (showFilters) {
        FiltersSheet(
            categories = categories,
            selectedCategory = selectedCategory,
            folders = folders,
            selectedFolder = selectedFolder,
            showArchived = showArchived,
            onCategorySelected = { selectedCategory = it },
            onFolderSelected = { selectedFolder = it },
            onToggleArchived = { showArchived = !showArchived },
            onClose = { showFilters = false }
        )
    }
}

@Composable
private fun AddNoteSection(
    title: String,
    content: String,
    category: String,
    folder: String,
    onTitleChange: (String) -> Unit,
    onContentChange: (String) -> Unit,
    onCategoryChange: (String) -> Unit,
    onFolderChange: (String) -> Unit,
    onSubmit: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(16.dp)
            )
            .padding(16.dp)
    ) {
        Text("Add a note", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = title,
            onValueChange = onTitleChange,
            label = { Text("Title") },
            singleLine = true,
            keyboardOptions = KeyboardOptions.Default.copy(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = content,
            onValueChange = onContentChange,
            label = { Text("Content") },
            placeholder = { Text("What's on your mind?") },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 96.dp),
            maxLines = 6
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = category,
            onValueChange = onCategoryChange,
            label = { Text("Category") },
            singleLine = true,
            keyboardOptions = KeyboardOptions.Default.copy(imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = folder,
            onValueChange = onFolderChange,
            label = { Text("Folder") },
            singleLine = true,
            keyboardOptions = KeyboardOptions.Default.copy(imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = onSubmit,
            modifier = Modifier.align(Alignment.End)
        ) {
            Text("Save")
        }
    }
}

@Composable
private fun DocumentUploadSection(
    documents: List<Document>,
    onUploadRequested: () -> Unit,
    onOpenDocument: (Document) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(16.dp)
            )
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(imageVector = Icons.Default.AttachFile, contentDescription = "Upload document")
            Spacer(modifier = Modifier.width(8.dp))
            Text("Documents", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.weight(1f))
            TextButton(onClick = onUploadRequested) {
                Text("Upload")
            }
        }
        if (documents.isEmpty()) {
            Text("No documents uploaded yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Spacer(modifier = Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                documents.take(4).forEach { document ->
                    DocumentPreviewRow(document = document, onOpen = { onOpenDocument(document) })
                }
                if (documents.size > 4) {
                    Text("+${documents.size - 4} more", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun DocumentPreviewRow(document: Document, onOpen: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp)
            )
            .clickable { onOpen() }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val extension = document.displayName.substringAfterLast('.', "DOC").take(4).uppercase()
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Text(extension, style = MaterialTheme.typography.labelMedium)
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(document.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Tap to open", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(imageVector = Icons.Default.Note, contentDescription = "Document preview")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryFilterRow(
    categories: List<String>,
    selectedCategory: String,
    onCategorySelected: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        categories.forEach { category ->
            val isSelected = category == selectedCategory
            FilterChip(
                selected = isSelected,
                onClick = { onCategorySelected(category) },
                label = { Text(category) }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderFilterRow(
    folders: List<String>,
    selectedFolder: String,
    showArchived: Boolean,
    onFolderSelected: (String) -> Unit,
    onToggleArchived: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        folders.forEach { folder ->
            val isSelected = folder == selectedFolder
            FilterChip(
                selected = isSelected,
                onClick = { onFolderSelected(folder) },
                label = { Text(folder) },
                leadingIcon = {
                    Icon(imageVector = Icons.Default.Folder, contentDescription = null)
                }
            )
        }
        FilterChip(
            selected = showArchived,
            onClick = onToggleArchived,
            label = { Text(if (showArchived) "Archived" else "Active") },
            leadingIcon = {
                Icon(
                    imageVector = if (showArchived) Icons.Default.Archive else Icons.Default.Unarchive,
                    contentDescription = null
                )
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FiltersSheet(
    categories: List<String>,
    selectedCategory: String,
    folders: List<String>,
    selectedFolder: String,
    showArchived: Boolean,
    onCategorySelected: (String) -> Unit,
    onFolderSelected: (String) -> Unit,
    onToggleArchived: () -> Unit,
    onClose: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Filters") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CategoryFilterRow(
                    categories = categories,
                    selectedCategory = selectedCategory,
                    onCategorySelected = onCategorySelected
                )
                FolderFilterRow(
                    folders = folders,
                    selectedFolder = selectedFolder,
                    showArchived = showArchived,
                    onFolderSelected = onFolderSelected,
                    onToggleArchived = onToggleArchived
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun SettingsScreen(
    modifier: Modifier,
    isDarkTheme: Boolean,
    onThemeChange: (Boolean) -> Unit
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Theme", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = !isDarkTheme, onClick = { onThemeChange(false) })
            Spacer(modifier = Modifier.width(8.dp))
            Text("Light")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = isDarkTheme, onClick = { onThemeChange(true) })
            Spacer(modifier = Modifier.width(8.dp))
            Text("Dark")
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun NoteCard(
    note: Note,
    selectionMode: Boolean,
    isEditing: Boolean,
    editTitle: String,
    editContent: String,
    editCategory: String,
    editFolder: String,
    onStartEdit: () -> Unit,
    onSelectStart: () -> Unit,
    onToggleSelection: () -> Unit,
    onTitleChange: (String) -> Unit,
    onContentChange: (String) -> Unit,
    onCategoryChange: (String) -> Unit,
    onFolderChange: (String) -> Unit,
    onStarToggle: () -> Unit,
    onPinToggle: () -> Unit,
    onArchiveToggle: () -> Unit,
    onDelete: () -> Unit,
    onSaveEdit: () -> Unit,
    onCancelEdit: () -> Unit
) {
    var actionsExpanded by remember(note.id) { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 2.dp,
        shadowElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { if (selectionMode) onToggleSelection() else actionsExpanded = !actionsExpanded },
                onLongClick = { onSelectStart() }
            )
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(note.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(note.updatedAt.toRelativeTime(), style = MaterialTheme.typography.labelSmall)
                IconButton(onClick = { actionsExpanded = !actionsExpanded }) {
                    Icon(imageVector = Icons.Default.MoreVert, contentDescription = "More actions")
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    note.content.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    "${note.folder} · ${note.category}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (actionsExpanded) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onStartEdit, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "Edit",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onStarToggle, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = "Star",
                            tint = if (note.isStarred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onPinToggle, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = "Pin",
                            tint = if (note.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onArchiveToggle, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Default.Archive,
                            contentDescription = "Archive",
                            tint = if (note.isArchived) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                        Icon(imageVector = Icons.Default.Delete, contentDescription = "Delete")
                    }
                }
            }

            if (isEditing) {
                OutlinedTextField(
                    value = editTitle,
                    onValueChange = onTitleChange,
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = editContent,
                    onValueChange = onContentChange,
                    label = { Text("Content") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = editCategory,
                    onValueChange = onCategoryChange,
                    label = { Text("Category") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = editFolder,
                    onValueChange = onFolderChange,
                    label = { Text("Folder") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onCancelEdit) {
                        Text("Cancel")
                    }
                    Button(onClick = onSaveEdit) {
                        Text("Save")
                    }
                }
            } else {
                Text(note.content, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun ChatHistorySection(messages: List<ChatMessage>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(16.dp)
            )
            .padding(16.dp)
    ) {
        Text("Prompt history", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(8.dp))
        if (messages.isEmpty()) {
            Text("No prompts yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            messages.take(4).forEach { message ->
                ChatBubble(message = message)
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage) {
    val bubbleColor = if (message.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start) {
        Surface(
            tonalElevation = 2.dp,
            shape = RoundedCornerShape(16.dp),
            color = bubbleColor,
            modifier = Modifier.widthIn(max = 260.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(message.content, style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    message.timestamp.toFormattedDate(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ChatBar(currentText: String, onValueChange: (String) -> Unit, onSend: () -> Unit) {
    Surface(shadowElevation = 4.dp, tonalElevation = 2.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                modifier = Modifier.weight(1f),
                value = currentText,
                onValueChange = onValueChange,
                placeholder = { Text("Write a prompt") },
                keyboardOptions = KeyboardOptions.Default.copy(imeAction = ImeAction.Send),
                singleLine = true
            )
            Spacer(modifier = Modifier.width(8.dp))
            IconButton(onClick = onSend) {
                Icon(imageVector = Icons.Default.Send, contentDescription = "Send prompt")
            }
        }
    }
}

private suspend fun sendChatMessage(baseUrl: String, conversationId: String, message: String): String {
    return withContext(Dispatchers.IO) {
        val url = URL("$baseUrl/chat")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            doOutput = true
        }
        val payload = JSONObject()
            .put("conversation_id", conversationId)
            .put("message", message)
            .toString()
        connection.outputStream.use { stream ->
            stream.write(payload.toByteArray())
        }
        val responseText = connection.inputStream.bufferedReader().readText()
        val json = JSONObject(responseText)
        json.getString("reply")
    }
}

private suspend fun ingestNoteForChat(baseUrl: String, title: String, body: String) {
    withContext(Dispatchers.IO) {
        val url = URL("$baseUrl/notes")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            doOutput = true
        }
        val payload = JSONObject()
            .put("title", title)
            .put("body", body)
            .put("doc_type", "note")
            .put("collection", "notes")
            .toString()
        connection.outputStream.use { stream ->
            stream.write(payload.toByteArray())
        }
        connection.inputStream.close()
    }
}

private suspend fun ingestDocumentForChat(
    context: Context,
    baseUrl: String,
    uri: Uri,
    displayName: String
) {
    withContext(Dispatchers.IO) {
        val boundary = "----notesme-${UUID.randomUUID()}"
        val url = URL("$baseUrl/documents")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            doOutput = true
        }

        val output = connection.outputStream
        fun writeLine(line: String) {
            output.write("$line\r\n".toByteArray())
        }

        writeLine("--$boundary")
        writeLine("Content-Disposition: form-data; name=\"doc_type\"")
        writeLine("")
        writeLine("document")

        writeLine("--$boundary")
        writeLine("Content-Disposition: form-data; name=\"collection\"")
        writeLine("")
        writeLine("documents")

        writeLine("--$boundary")
        writeLine("Content-Disposition: form-data; name=\"metadata\"")
        writeLine("")
        writeLine(displayName)

        writeLine("--$boundary")
        writeLine("Content-Disposition: form-data; name=\"file\"; filename=\"$displayName\"")
        writeLine("Content-Type: application/octet-stream")
        writeLine("")

        context.contentResolver.openInputStream(uri)?.use { input ->
            input.copyTo(output)
        }
        writeLine("")
        writeLine("--$boundary--")
        output.flush()
        output.close()

        connection.inputStream.close()
    }
}

private suspend fun fetchIngestStatus(baseUrl: String): List<IngestStatus> {
    return withContext(Dispatchers.IO) {
        val url = URL("$baseUrl/ingest/status")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
        }
        val responseText = connection.inputStream.bufferedReader().readText()
        val array = JSONArray(responseText)
        val result = mutableListOf<IngestStatus>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            result.add(
                IngestStatus(
                    id = item.getString("id"),
                    type = item.getString("type"),
                    status = item.getString("status"),
                    detail = item.optString("detail", null),
                    updatedAt = item.getDouble("updated_at")
                )
            )
        }
        result
    }
}

private fun Context.readDisplayName(uri: Uri): String {
    val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
    contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (cursor.moveToFirst() && nameIndex != -1) {
            return cursor.getString(nameIndex) ?: uri.lastPathSegment.orEmpty()
        }
    }
    return uri.lastPathSegment.orEmpty().ifBlank { "Document" }
}

private fun Long.toFormattedDate(): String {
    val formatter = SimpleDateFormat("MMM d, yyyy h:mm a", Locale.getDefault())
    return formatter.format(Date(this))
}

private fun Long.toRelativeTime(prefix: String = ""): String {
    val now = System.currentTimeMillis()
    val diff = (now - this).coerceAtLeast(0L)
    val seconds = diff / 1000
    val minutes = seconds / 60
    val hours = minutes / 60
    val days = hours / 24
    val text = when {
        seconds < 60 -> "just now"
        minutes < 60 -> "${minutes}m ago"
        hours < 24 -> "${hours}h ago"
        days < 7 -> "${days}d ago"
        else -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(this))
    }
    return if (prefix.isBlank()) text else "$prefix $text"
}
