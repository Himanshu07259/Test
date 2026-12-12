package com.example.ui.screens

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.auth.DriveAuthorizationHelper
import com.example.model.DownloadState
import com.example.model.Folder
import com.example.model.PdfDoc
import com.example.pdf.DeviceLocalPdf
import com.example.ui.components.SyncCenterSheet
import com.example.ui.components.SyncStatusPill
import com.example.ui.components.formatStorageBytes
import com.example.viewmodel.DriveAuthRequest
import com.example.viewmodel.FolderStats
import com.example.viewmodel.LibraryFilterOption
import com.example.viewmodel.LibrarySortOption
import com.example.viewmodel.LibraryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    userEmail: String?,
    currentDeviceId: String,
    driveAuthHelper: DriveAuthorizationHelper,
    onDriveAuthorized: () -> Unit,
    onOpenDocument: (String) -> Unit,
    onSignOut: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showSearchBar by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showSyncSheet by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var renamingFolder by remember { mutableStateOf<Folder?>(null) }
    var renamingDoc by remember { mutableStateOf<PdfDoc?>(null) }
    var movingDoc by remember { mutableStateOf<PdfDoc?>(null) }
    var infoFolder by remember { mutableStateOf<Folder?>(null) }
    var infoDoc by remember { mutableStateOf<PdfDoc?>(null) }
    var infoDeviceLocal by remember { mutableStateOf<DeviceLocalPdf?>(null) }
    var removingFromAppDoc by remember { mutableStateOf<PdfDoc?>(null) }
    var deletingDoc by remember { mutableStateOf<PdfDoc?>(null) }
    var deletingDeviceLocal by remember { mutableStateOf<DeviceLocalPdf?>(null) }
    var deletingFolder by remember { mutableStateOf<Folder?>(null) }
    var pendingDriveAuthRequest by remember { mutableStateOf<DriveAuthRequest?>(null) }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importPdfs(uris)
        }
    }

    val folderTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.addLinkedLocalFolder(treeUri)
        }
    }

    val driveConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val activity = context as? Activity
        val pending = pendingDriveAuthRequest
        pendingDriveAuthRequest = null
        if (result.resultCode == Activity.RESULT_OK && activity != null) {
            if (driveAuthHelper.handleConsentResult(activity, result.data)) {
                onDriveAuthorized()
                when (pending) {
                    is DriveAuthRequest.Upload -> viewModel.uploadDocumentToDrive(pending.doc)
                    is DriveAuthRequest.Open -> viewModel.openDocument(pending.doc, pending.onReadyToOpen)
                    null -> scope.launch { snackbarHostState.showSnackbar("Google Drive App Folder connected") }
                }
            } else {
                scope.launch {
                    val msg = if (pending is DriveAuthRequest.Open) {
                        "This PDF exists only on another device and has not been uploaded to Google Drive yet."
                    } else {
                        "Google Drive authorization did not return a token. Notes still sync automatically."
                    }
                    snackbarHostState.showSnackbar(msg)
                }
            }
        } else {
            scope.launch {
                val msg = if (pending is DriveAuthRequest.Open) {
                    "This PDF exists only on another device and has not been uploaded to Google Drive yet."
                } else {
                    "Google Drive access cancelled or blocked (if Error 403, add your Google account to OAuth Test Users). Notes still sync."
                }
                snackbarHostState.showSnackbar(msg)
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.driveAuthRequests.collect { request ->
            val activity = context as? Activity ?: return@collect
            pendingDriveAuthRequest = request
            driveAuthHelper.requestInteractiveAuthorization(activity) { req ->
                driveConsentLauncher.launch(req)
            }.onSuccess { token ->
                if (!token.isNullOrBlank()) {
                    onDriveAuthorized()
                    pendingDriveAuthRequest = null
                    when (request) {
                        is DriveAuthRequest.Upload -> viewModel.uploadDocumentToDrive(request.doc)
                        is DriveAuthRequest.Open -> viewModel.openDocument(request.doc, request.onReadyToOpen)
                    }
                }
            }.onFailure { err ->
                pendingDriveAuthRequest = null
                if (request is DriveAuthRequest.Open) {
                    snackbarHostState.showSnackbar("This PDF exists only on another device and has not been uploaded to Google Drive yet.")
                } else {
                    snackbarHostState.showSnackbar(
                        "Google Drive error: ${err.localizedMessage ?: "Check OAuth consent configuration"}"
                    )
                }
            }
        }
    }

    BackHandler(enabled = state.currentFolderId != null || showSearchBar) {
        if (showSearchBar) {
            showSearchBar = false
            viewModel.updateSearchQuery("")
        } else {
            viewModel.navigateUpFolder()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    if (showSearchBar) {
                        OutlinedTextField(
                            value = state.searchQuery,
                            onValueChange = viewModel::updateSearchQuery,
                            placeholder = { Text("Search PDFs & folders…") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("library_search_input"),
                            trailingIcon = {
                                IconButton(onClick = {
                                    viewModel.updateSearchQuery("")
                                    showSearchBar = false
                                }) {
                                    Icon(Icons.Filled.Close, "Close search")
                                }
                            }
                        )
                    } else {
                        Text(
                            text = "ScholarInk",
                            style = MaterialTheme.typography.headlineMedium
                        )
                    }
                },
                actions = {
                    if (!showSearchBar) {
                        SyncStatusPill(
                            syncStatus = state.syncStatus,
                            onClick = { showSyncSheet = true },
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        IconButton(
                            onClick = { showSearchBar = true },
                            modifier = Modifier.testTag("library_search_button")
                        ) {
                            Icon(Icons.Filled.Search, "Search library")
                        }
                        IconButton(
                            onClick = { showCreateFolderDialog = true },
                            modifier = Modifier.testTag("create_folder_button")
                        ) {
                            Icon(Icons.Filled.CreateNewFolder, "New folder")
                        }
                        IconButton(
                            onClick = { showSyncSheet = true },
                            modifier = Modifier.testTag("sync_settings_button")
                        ) {
                            Icon(Icons.Filled.Settings, "Sync settings")
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { pdfPickerLauncher.launch(arrayOf("application/pdf")) },
                icon = {
                    if (state.isImporting) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Filled.Add, null)
                    }
                },
                text = { Text(if (state.isImporting) "Importing…" else "Import PDF") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("import_pdf_fab")
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Folder breadcrumb trail
            if (state.breadcrumbs.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.clickable { viewModel.openFolder(null) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.Home, "Root library", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Library", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    state.breadcrumbs.forEach { folder ->
                        Icon(
                            Icons.Filled.ChevronRight,
                            null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (folder.id == state.currentFolderId) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            modifier = Modifier.clickable { viewModel.openFolder(folder.id) }
                        ) {
                            Text(
                                text = folder.name,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            // Filter chips + Sort dropdown
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LibraryFilterOption.entries.forEach { opt ->
                        FilterChip(
                            selected = state.filterOption == opt,
                            onClick = { viewModel.setFilterOption(opt) },
                            label = { Text(opt.label) }
                        )
                    }
                }
                Box {
                    TextButton(onClick = { showSortMenu = true }) {
                        Icon(Icons.AutoMirrored.Filled.Sort, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(state.sortOption.label)
                    }
                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                        LibrarySortOption.entries.forEach { opt ->
                            DropdownMenuItem(
                                text = { Text(opt.label) },
                                onClick = {
                                    viewModel.setSortOption(opt)
                                    showSortMenu = false
                                }
                            )
                        }
                    }
                }
            }

            if (state.filterOption == LibraryFilterOption.LOCAL_FILES) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { folderTreeLauncher.launch(null) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("add_local_folder_button")
                    ) {
                        Icon(Icons.Filled.CreateNewFolder, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add Phone Folder", style = MaterialTheme.typography.labelMedium)
                    }
                    IconButton(
                        onClick = viewModel::refreshDeviceLocalPdfs,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("refresh_local_files_button")
                    ) {
                        if (state.isScanningLocalFiles) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Refresh, "Rescan local PDFs", modifier = Modifier.size(18.dp))
                        }
                    }
                    state.linkedLocalFolders.forEach { (uriStr, label) ->
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Filled.Folder, null, modifier = Modifier.size(14.dp))
                                Text(label, style = MaterialTheme.typography.labelSmall)
                                Icon(
                                    Icons.Filled.Close,
                                    "Remove $label",
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { viewModel.removeLinkedLocalFolder(uriStr) }
                                )
                            }
                        }
                    }
                }
            }

            // Drive banner prompt when Google Drive App Folder is not yet authorized
            if (!state.syncStatus.driveAuthorized && state.syncStatus.isOnline && state.filterOption != LibraryFilterOption.LOCAL_FILES) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Enable Cloud PDF Storage", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Connect Google Drive App Folder to upload and access PDFs across devices.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = {
                            val activity = context as? Activity ?: return@TextButton
                            scope.launch {
                                driveAuthHelper.requestInteractiveAuthorization(activity) { req ->
                                    driveConsentLauncher.launch(req)
                                }.onSuccess { token ->
                                    if (!token.isNullOrBlank()) {
                                        onDriveAuthorized()
                                        snackbarHostState.showSnackbar("Google Drive App Folder connected")
                                    }
                                }.onFailure { err ->
                                    snackbarHostState.showSnackbar(
                                        "Google Drive error: ${err.localizedMessage ?: "Check OAuth consent configuration"}"
                                    )
                                }
                            }
                        }) {
                            Text("Connect")
                        }
                    }
                }
            }

            if (state.childFolders.isEmpty() && state.documents.isEmpty() && state.deviceLocalPdfs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val emptyHeroBitmap by produceState<android.graphics.Bitmap?>(initialValue = null, context) {
                            value = withContext(Dispatchers.IO) {
                                BitmapFactory.decodeResource(context.resources, R.drawable.img_study_desk_hero)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .width(240.dp)
                                .height(135.dp)
                                .clip(MaterialTheme.shapes.medium)
                                .background(MaterialTheme.colorScheme.surface)
                                .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
                        ) {
                            if (emptyHeroBitmap != null) {
                                Image(
                                    bitmap = emptyHeroBitmap!!.asImageBitmap(),
                                    contentDescription = "Empty study library",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        Text(
                            text = when {
                                state.searchQuery.isNotBlank() -> "No matching PDFs or folders"
                                state.filterOption == LibraryFilterOption.LOCAL_FILES -> "No local PDFs found"
                                state.filterOption == LibraryFilterOption.FAVORITES -> "No favorite PDFs yet"
                                state.filterOption == LibraryFilterOption.LOCAL_UNUPLOADED -> "No local unuploaded PDFs on this device"
                                state.filterOption == LibraryFilterOption.UNSYNCED -> "Everything is synced"
                                state.filterOption == LibraryFilterOption.OTHER_DEVICES -> "No unuploaded PDFs on other devices"
                                else -> "Your study desk is ready"
                            },
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = when {
                                state.searchQuery.isNotBlank() -> "Try a different keyword or clear your search filter."
                                state.filterOption == LibraryFilterOption.LOCAL_FILES -> "PDFs stored in your linked phone folders stay here until removed from the folder. Unlinked device PDFs appear here until imported."
                                state.filterOption == LibraryFilterOption.FAVORITES -> "Use the 3-dots menu on any PDF card to add it to Favorites."
                                state.filterOption == LibraryFilterOption.LOCAL_UNUPLOADED -> "Locally imported PDFs that have not been uploaded to Google Drive yet appear here."
                                state.filterOption == LibraryFilterOption.UNSYNCED -> "Paused PDFs or documents with pending sync changes appear here."
                                state.filterOption == LibraryFilterOption.OTHER_DEVICES -> "PDFs imported on your other devices that have not been uploaded to Google Drive yet will appear here."
                                else -> "Tap Import PDF to add textbooks, papers, or problem sets. Everything syncs across your devices."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 164.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(state.childFolders, key = { "folder_${it.id}" }) { folder ->
                        FolderCard(
                            folder = folder,
                            onClick = { viewModel.openFolder(folder.id) },
                            onInfo = { infoFolder = folder },
                            onRename = { renamingFolder = folder },
                            onDelete = { deletingFolder = folder }
                        )
                    }
                    items(state.documents, key = { "doc_${it.id}" }) { doc ->
                        val annCount = state.annotationCounts[doc.id] ?: 0
                        val thumbnailsOnly = state.filterOption == LibraryFilterOption.LOCAL_FILES &&
                            !doc.hasOpened && doc.driveFileId.isNullOrBlank()
                        val isRemovedOrHidden = doc.deleted || doc.id in state.locallyHiddenDocIds
                        DocumentCard(
                            doc = doc,
                            annotationCount = annCount,
                            isDownloading = state.openingDocId == doc.id || doc.downloadState == DownloadState.DOWNLOADING,
                            thumbnailsOnly = thumbnailsOnly,
                            isRemovedOrHidden = isRemovedOrHidden,
                            onRestore = { viewModel.restoreDocument(doc) },
                            onClick = {
                                viewModel.openDocument(doc, onReadyToOpen = onOpenDocument)
                            },
                            onUploadToDrive = { viewModel.uploadDocumentToDrive(doc) },
                            onToggleSyncPaused = { viewModel.toggleDocumentSyncPaused(doc) },
                            onToggleFavorite = { viewModel.toggleFavorite(doc) },
                            onRename = { renamingDoc = doc },
                            onMove = { movingDoc = doc },
                            onShare = {
                                val path = doc.localFilePath
                                if (path.isNullOrBlank() || !File(path).exists()) {
                                    scope.launch { snackbarHostState.showSnackbar("Download PDF first before sharing") }
                                } else {
                                    val file = File(path)
                                    val shareUri = FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        file
                                    )
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/pdf"
                                        putExtra(Intent.EXTRA_STREAM, shareUri)
                                        putExtra(Intent.EXTRA_SUBJECT, doc.title)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share ${doc.title}"))
                                }
                            },
                            onInfo = { infoDoc = doc },
                            onRemoveFromApp = { removingFromAppDoc = doc },
                            onDelete = { deletingDoc = doc }
                        )
                    }
                    items(state.deviceLocalPdfs, key = { "local_ext_${it.uriString}" }) { localItem ->
                        DeviceLocalPdfCard(
                            item = localItem,
                            onLoadThumbnail = { viewModel.loadLocalPdfThumbnail(localItem.uriString, localItem.thumbnailPath) },
                            onClick = {
                                viewModel.openDeviceLocalPdf(localItem, onReadyToOpen = onOpenDocument)
                            },
                            onUploadToDrive = {
                                viewModel.uploadDeviceLocalPdfToDrive(localItem)
                            },
                            onInfo = { infoDeviceLocal = localItem },
                            onDelete = { deletingDeviceLocal = localItem }
                        )
                    }
                }
            }
        }
    }

    if (showSyncSheet) {
        SyncCenterSheet(
            userEmail = userEmail,
            syncStatus = state.syncStatus,
            preferences = state.preferences,
            appTheme = state.appTheme,
            themeAppearance = state.themeAppearance,
            syncViewingSettings = state.syncViewingSettings,
            connectedDevices = state.connectedDevices,
            currentDeviceId = currentDeviceId,
            onDismiss = { showSyncSheet = false },
            onSyncNow = viewModel::syncNow,
            onAuthorizeDrive = {
                val activity = context as? Activity ?: return@SyncCenterSheet
                scope.launch {
                    driveAuthHelper.requestInteractiveAuthorization(activity) { req ->
                        driveConsentLauncher.launch(req)
                    }.onSuccess { token ->
                        if (!token.isNullOrBlank()) {
                            onDriveAuthorized()
                            snackbarHostState.showSnackbar("Google Drive App Folder connected")
                        }
                    }.onFailure { err ->
                        snackbarHostState.showSnackbar(
                            "Google Drive error: ${err.localizedMessage ?: "Check OAuth consent configuration"}"
                        )
                    }
                }
            },
            onUpdatePreferences = viewModel::updatePreferences,
            onSelectAppTheme = viewModel::setAppTheme,
            onSelectThemeAppearance = viewModel::setThemeAppearance,
            onToggleSyncViewingSettings = viewModel::setSyncViewingSettings,
            onClearCache = viewModel::clearLocalCache,
            onRemoveDevice = viewModel::removeConnectedDevice,
            onSignOut = {
                showSyncSheet = false
                onSignOut()
            }
        )
    }

    if (showCreateFolderDialog) {
        TextPromptDialog(
            title = "New Study Folder",
            initialValue = "",
            confirmLabel = "Create",
            onDismiss = { showCreateFolderDialog = false },
            onConfirm = { name ->
                viewModel.createFolder(name)
                showCreateFolderDialog = false
            }
        )
    }

    renamingFolder?.let { folder ->
        TextPromptDialog(
            title = "Rename Folder",
            initialValue = folder.name,
            confirmLabel = "Save",
            onDismiss = { renamingFolder = null },
            onConfirm = { name ->
                viewModel.renameFolder(folder, name)
                renamingFolder = null
            }
        )
    }

    renamingDoc?.let { doc ->
        TextPromptDialog(
            title = "Rename PDF",
            initialValue = doc.title,
            confirmLabel = "Save",
            onDismiss = { renamingDoc = null },
            onConfirm = { name ->
                viewModel.renameDocument(doc, name)
                renamingDoc = null
            }
        )
    }

    movingDoc?.let { doc ->
        MoveToFolderDialog(
            folders = state.allFolders,
            currentFolderId = doc.folderId,
            onDismiss = { movingDoc = null },
            onSelectFolder = { targetId ->
                viewModel.moveDocument(doc, targetId)
                movingDoc = null
            }
        )
    }

    infoFolder?.let { folder ->
        FolderInfoDialog(
            folder = folder,
            stats = state.folderStats[folder.id] ?: FolderStats(),
            allFolders = state.allFolders,
            onDismiss = { infoFolder = null }
        )
    }

    infoDoc?.let { doc ->
        DocumentInfoDialog(
            doc = doc,
            annotationCount = state.annotationCounts[doc.id] ?: 0,
            onDismiss = { infoDoc = null }
        )
    }

    infoDeviceLocal?.let { item ->
        val locationText = remember(item.uriString) { viewModel.resolveDeviceLocalLocation(item) }
        DeviceLocalInfoDialog(
            item = item,
            location = locationText,
            onDismiss = { infoDeviceLocal = null }
        )
    }

    removingFromAppDoc?.let { doc ->
        val hasDriveCopy = !doc.driveFileId.isNullOrBlank()
        AlertDialog(
            onDismissRequest = { removingFromAppDoc = null },
            title = { Text("Remove \"${doc.title}\" from app?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (hasDriveCopy) {
                        Text(
                            text = "This removes the PDF from the app and deletes its offline copy without deleting the file from Google Drive or your device storage.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        OutlinedButton(
                            onClick = {
                                viewModel.removeFromAppLocally(doc)
                                removingFromAppDoc = null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("remove_app_local_button")
                        ) {
                            Text("Remove From This Device")
                        }
                        Button(
                            onClick = {
                                viewModel.removeFromAppEverywhere(doc)
                                removingFromAppDoc = null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("remove_app_everywhere_button")
                        ) {
                            Text("Remove From All Devices (Keep Drive)")
                        }
                    } else {
                        Text(
                            text = "This removes \"${doc.title}\" from the app across your library. The original PDF file on your device storage will NOT be deleted.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            },
            confirmButton = {
                if (!hasDriveCopy) {
                    Button(
                        onClick = {
                            viewModel.removeFromAppLocally(doc)
                            removingFromAppDoc = null
                        },
                        modifier = Modifier.testTag("remove_app_local_button")
                    ) {
                        Text("Remove From App")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { removingFromAppDoc = null }) { Text("Cancel") }
            }
        )
    }

    deletingDoc?.let { doc ->
        val hasLocalFile = !doc.localFilePath.isNullOrBlank()
        val hasDriveCopy = !doc.driveFileId.isNullOrBlank()
        AlertDialog(
            onDismissRequest = { deletingDoc = null },
            title = { Text("Delete \"${doc.title}\"?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (hasDriveCopy) {
                        Text(
                            text = "Choose whether to permanently delete this PDF only from this device, only from Google Drive (keeping local copies), or everywhere across all devices and Google Drive.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (hasLocalFile) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.deleteDocumentLocally(doc)
                                    deletingDoc = null
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("delete_local_only_button")
                            ) {
                                Text("Delete From This Device")
                            }
                        }
                        if (!doc.deleted) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.deleteDocumentFromDriveOnly(doc)
                                    deletingDoc = null
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("delete_drive_only_button")
                            ) {
                                Text("Delete From Drive Only")
                            }
                        }
                        Button(
                            onClick = {
                                viewModel.deleteDocument(doc)
                                deletingDoc = null
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("delete_everywhere_button")
                        ) {
                            Text("Delete Everywhere (Devices & Drive)")
                        }
                    } else {
                        Text(
                            text = "This permanently deletes \"${doc.title}\" from your device storage and removes it from the app.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            },
            confirmButton = {
                if (!hasDriveCopy) {
                    Button(
                        onClick = {
                            viewModel.deleteDocumentLocally(doc)
                            deletingDoc = null
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier.testTag("delete_local_only_button")
                    ) {
                        Text("Delete From Device")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingDoc = null }) { Text("Cancel") }
            }
        )
    }

    deletingDeviceLocal?.let { item ->
        AlertDialog(
            onDismissRequest = { deletingDeviceLocal = null },
            title = { Text("Delete from device?") },
            text = {
                Text("Permanently delete \"${item.title}\" from your device storage?")
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteDeviceLocalPdf(item)
                    deletingDeviceLocal = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingDeviceLocal = null }) { Text("Cancel") }
            }
        )
    }

    deletingFolder?.let { folder ->
        AlertDialog(
            onDismissRequest = { deletingFolder = null },
            title = { Text("Delete Folder?") },
            text = { Text("Delete folder \"${folder.name}\"?") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteFolder(folder)
                    deletingFolder = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingFolder = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun FolderCard(
    folder: Folder,
    onClick: () -> Unit,
    onInfo: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
            .testTag("folder_card_${folder.id}")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Folder,
                contentDescription = "Folder",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = folder.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.testTag("folder_menu_${folder.id}")
                ) {
                    Icon(Icons.Filled.MoreVert, "Folder options")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Info") },
                        leadingIcon = { Icon(Icons.Filled.Info, null) },
                        onClick = { menuExpanded = false; onInfo() },
                        modifier = Modifier.testTag("folder_info_${folder.id}")
                    )
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Filled.Edit, null) },
                        onClick = { menuExpanded = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        leadingIcon = { Icon(Icons.Filled.DeleteOutline, null) },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
private fun DocumentCard(
    doc: PdfDoc,
    annotationCount: Int,
    isDownloading: Boolean,
    thumbnailsOnly: Boolean = false,
    isRemovedOrHidden: Boolean = false,
    onRestore: () -> Unit = {},
    onClick: () -> Unit,
    onUploadToDrive: () -> Unit,
    onToggleSyncPaused: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onShare: () -> Unit,
    onInfo: () -> Unit,
    onRemoveFromApp: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val thumbBitmap by produceState<android.graphics.Bitmap?>(
        initialValue = null,
        doc.thumbnailPath,
        doc.thumbnailBase64
    ) {
        value = withContext(Dispatchers.IO) {
            val path = doc.thumbnailPath
            if (!path.isNullOrBlank()) {
                val f = File(path)
                if (f.exists()) {
                    val fileBmp = BitmapFactory.decodeFile(path)
                    if (fileBmp != null) return@withContext fileBmp
                }
            }
            val b64 = doc.thumbnailBase64
            if (!b64.isNullOrBlank()) {
                runCatching {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }.getOrNull()
            } else {
                null
            }
        }
    }

    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
            .testTag("document_card_${doc.id}")
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.75f)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center
            ) {
                if (thumbBitmap != null) {
                    Image(
                        bitmap = thumbBitmap!!.asImageBitmap(),
                        contentDescription = "Preview of ${doc.title}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.PictureAsPdf,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                        modifier = Modifier.size(44.dp)
                    )
                }

                if (doc.favorite) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = "Favorite",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(4.dp)
                                .size(14.dp)
                        )
                    }
                }

                val canUploadToDrive = doc.driveFileId.isNullOrBlank() &&
                    !doc.localFilePath.isNullOrBlank() &&
                    doc.downloadState != DownloadState.UPLOADING

                // Cloud / Local status badge
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(50))
                        .then(
                            if (canUploadToDrive) {
                                Modifier.clickable(onClick = onUploadToDrive)
                            } else {
                                Modifier
                            }
                        )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        when {
                            isDownloading -> {
                                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp)
                                Text("Loading", style = MaterialTheme.typography.labelSmall)
                            }
                            doc.downloadState == DownloadState.UPLOADING -> {
                                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp)
                                Text("Uploading", style = MaterialTheme.typography.labelSmall)
                            }
                            doc.syncPaused -> {
                                Icon(Icons.Filled.PauseCircleOutline, "Sync paused", modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Paused", style = MaterialTheme.typography.labelSmall)
                            }
                            doc.localFilePath.isNullOrBlank() && doc.driveFileId.isNullOrBlank() -> {
                                Icon(Icons.Filled.Devices, "On another device", modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Other Device", style = MaterialTheme.typography.labelSmall)
                            }
                            doc.localFilePath.isNullOrBlank() && !doc.driveFileId.isNullOrBlank() -> {
                                Icon(Icons.Filled.CloudDownload, "Cloud only", modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
                                Text("Cloud", style = MaterialTheme.typography.labelSmall)
                            }
                            !doc.driveFileId.isNullOrBlank() -> {
                                Icon(Icons.Filled.CloudDone, "Synced", modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.secondary)
                                Text("Synced", style = MaterialTheme.typography.labelSmall)
                            }
                            else -> {
                                Icon(Icons.Filled.Upload, "Tap to upload to Google Drive", modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.tertiary)
                                Text("Local", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = doc.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    if (thumbnailsOnly) {
                        val sizeLabel = if (doc.fileSizeBytes > 0L) formatStorageBytes(doc.fileSizeBytes) else "PDF"
                        Text(
                            text = sizeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        val pageTotal = doc.pageCount.coerceAtLeast(1)
                        val cur = (doc.lastReadPage + 1).coerceIn(1, pageTotal)
                        val sizePart = if (doc.fileSizeBytes > 0L) " • ${formatStorageBytes(doc.fileSizeBytes)}" else ""
                        val notesPart = if (annotationCount > 0) " • $annotationCount notes" else ""
                        Text(
                            text = "Page $cur / $pageTotal$sizePart$notesPart",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Filled.MoreVert, "Document actions", modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        if (isRemovedOrHidden) {
                            DropdownMenuItem(
                                text = { Text("Restore to Library") },
                                leadingIcon = { Icon(Icons.Filled.CloudDownload, null) },
                                onClick = { menuExpanded = false; onRestore() },
                                modifier = Modifier.testTag("doc_restore_${doc.id}")
                            )
                            DropdownMenuItem(
                                text = { Text("Info") },
                                leadingIcon = { Icon(Icons.Filled.Info, null) },
                                onClick = { menuExpanded = false; onInfo() },
                                modifier = Modifier.testTag("doc_info_${doc.id}")
                            )
                            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                            DropdownMenuItem(
                                text = { Text("Delete From Drive") },
                                leadingIcon = { Icon(Icons.Filled.DeleteOutline, null) },
                                onClick = { menuExpanded = false; onDelete() },
                                modifier = Modifier.testTag("doc_delete_${doc.id}")
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text(if (doc.favorite) "Remove from Favorites" else "Add to Favorites") },
                                leadingIcon = {
                                    Icon(
                                        if (doc.favorite) Icons.Filled.Star else Icons.Filled.StarOutline,
                                        null,
                                        tint = if (doc.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                    )
                                },
                                onClick = { menuExpanded = false; onToggleFavorite() },
                                modifier = Modifier.testTag("doc_toggle_favorite_${doc.id}")
                            )
                            if (doc.driveFileId.isNullOrBlank() && !doc.localFilePath.isNullOrBlank()) {
                                DropdownMenuItem(
                                    text = { Text("Upload to Google Drive") },
                                    leadingIcon = { Icon(Icons.Filled.CloudUpload, null) },
                                    enabled = doc.downloadState != DownloadState.UPLOADING,
                                    onClick = { menuExpanded = false; onUploadToDrive() },
                                    modifier = Modifier.testTag("doc_upload_drive_${doc.id}")
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (doc.syncPaused) "Resume Syncing" else "Pause Syncing") },
                                leadingIcon = {
                                    Icon(
                                        if (doc.syncPaused) Icons.Filled.PlayArrow else Icons.Filled.PauseCircleOutline,
                                        null
                                    )
                                },
                                onClick = { menuExpanded = false; onToggleSyncPaused() },
                                modifier = Modifier.testTag("doc_toggle_pause_${doc.id}")
                            )
                            DropdownMenuItem(
                                text = { Text("Rename") },
                                leadingIcon = { Icon(Icons.Filled.Edit, null) },
                                onClick = { menuExpanded = false; onRename() }
                            )
                            DropdownMenuItem(
                                text = { Text("Move to Folder") },
                                leadingIcon = { Icon(Icons.Filled.DriveFileMove, null) },
                                onClick = { menuExpanded = false; onMove() }
                            )
                            DropdownMenuItem(
                                text = { Text("Share PDF") },
                                leadingIcon = { Icon(Icons.Filled.Share, null) },
                                onClick = { menuExpanded = false; onShare() }
                            )
                            DropdownMenuItem(
                                text = { Text("Info") },
                                leadingIcon = { Icon(Icons.Filled.Info, null) },
                                onClick = { menuExpanded = false; onInfo() },
                                modifier = Modifier.testTag("doc_info_${doc.id}")
                            )
                            val isOtherDeviceOnly = doc.localFilePath.isNullOrBlank() && doc.driveFileId.isNullOrBlank()
                            if (!isOtherDeviceOnly) {
                                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                                DropdownMenuItem(
                                    text = { Text("Remove PDF from app only") },
                                    leadingIcon = { Icon(Icons.Filled.RemoveCircleOutline, null) },
                                    onClick = { menuExpanded = false; onRemoveFromApp() },
                                    modifier = Modifier.testTag("doc_remove_app_${doc.id}")
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete") },
                                    leadingIcon = { Icon(Icons.Filled.DeleteOutline, null) },
                                    onClick = { menuExpanded = false; onDelete() },
                                    modifier = Modifier.testTag("doc_delete_${doc.id}")
                                )
                            }
                        }
                    }
                }
            }

            if (!thumbnailsOnly) {
                Spacer(Modifier.height(6.dp))
                val progress = ((doc.lastReadPage + 1).toFloat() / doc.pageCount.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surface
                )
            }
        }
    }
}

@Composable
private fun DeviceLocalPdfCard(
    item: DeviceLocalPdf,
    onLoadThumbnail: suspend () -> String?,
    onClick: () -> Unit,
    onUploadToDrive: () -> Unit,
    onInfo: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val thumbBitmap by produceState<android.graphics.Bitmap?>(
        initialValue = null,
        item.uriString,
        item.thumbnailPath
    ) {
        val path = onLoadThumbnail() ?: return@produceState
        value = withContext(Dispatchers.IO) {
            val f = File(path)
            if (f.exists()) BitmapFactory.decodeFile(path) else null
        }
    }

    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.75f)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center
            ) {
                if (thumbBitmap != null) {
                    Image(
                        bitmap = thumbBitmap!!.asImageBitmap(),
                        contentDescription = "Thumbnail of ${item.title}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.PictureAsPdf,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                        modifier = Modifier.size(44.dp)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    val sizeText = if (item.fileSizeBytes > 0L) " • ${formatStorageBytes(item.fileSizeBytes)}" else ""
                    Text(
                        text = "${item.sourceLabel}$sizeText",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Filled.MoreVert, "Local file actions", modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Open PDF") },
                            leadingIcon = { Icon(Icons.Filled.PictureAsPdf, null) },
                            onClick = { menuExpanded = false; onClick() }
                        )
                        DropdownMenuItem(
                            text = { Text("Upload to Google Drive") },
                            leadingIcon = { Icon(Icons.Filled.CloudUpload, null) },
                            onClick = { menuExpanded = false; onUploadToDrive() }
                        )
                        DropdownMenuItem(
                            text = { Text("Info") },
                            leadingIcon = { Icon(Icons.Filled.Info, null) },
                            onClick = { menuExpanded = false; onInfo() }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete from Device") },
                            leadingIcon = { Icon(Icons.Filled.DeleteOutline, null) },
                            onClick = { menuExpanded = false; onDelete() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TextPromptDialog(
    title: String,
    initialValue: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun MoveToFolderDialog(
    folders: List<Folder>,
    currentFolderId: String?,
    onDismiss: () -> Unit,
    onSelectFolder: (String?) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move Document") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    onClick = { onSelectFolder(null) },
                    enabled = currentFolderId != null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.Home, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Root Library", modifier = Modifier.weight(1f))
                }
                folders.forEach { folder ->
                    TextButton(
                        onClick = { onSelectFolder(folder.id) },
                        enabled = folder.id != currentFolderId,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Folder, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(folder.name, modifier = Modifier.weight(1f))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun DocumentInfoDialog(
    doc: PdfDoc,
    annotationCount: Int,
    onDismiss: () -> Unit
) {
    val thumbBitmap by produceState<android.graphics.Bitmap?>(
        initialValue = null,
        doc.thumbnailPath,
        doc.thumbnailBase64
    ) {
        value = withContext(Dispatchers.IO) {
            val path = doc.thumbnailPath
            if (!path.isNullOrBlank() && File(path).exists()) {
                BitmapFactory.decodeFile(path)?.let { return@withContext it }
            }
            val b64 = doc.thumbnailBase64
            if (!b64.isNullOrBlank()) {
                runCatching {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }.getOrNull()
            } else {
                null
            }
        }
    }
    val statusLabel = when {
        doc.syncPaused -> "Sync paused"
        doc.localFilePath.isNullOrBlank() && doc.driveFileId.isNullOrBlank() -> "Stored on another device"
        doc.localFilePath.isNullOrBlank() && !doc.driveFileId.isNullOrBlank() -> "Cloud only (Google Drive)"
        !doc.driveFileId.isNullOrBlank() -> "Synced (Device & Google Drive)"
        else -> "Local only (not uploaded to Drive)"
    }
    val deviceLocation = when {
        !doc.sourceLocation.isNullOrBlank() -> doc.sourceLocation
        !doc.localFilePath.isNullOrBlank() -> doc.localFilePath
        !doc.driveFileId.isNullOrBlank() -> "Not downloaded on this device"
        else -> "Stored on another device"
    }
    val updatedLabel = remember(doc.updatedAtClientMs) {
        if (doc.updatedAtClientMs > 0L) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(doc.updatedAtClientMs))
        } else {
            "Unknown"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("PDF Info") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .testTag("doc_info_dialog"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(120.dp)
                        .aspectRatio(0.75f)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small),
                    contentAlignment = Alignment.Center
                ) {
                    if (thumbBitmap != null) {
                        Image(
                            bitmap = thumbBitmap!!.asImageBitmap(),
                            contentDescription = "Thumbnail of ${doc.title}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.PictureAsPdf,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                            modifier = Modifier.size(40.dp)
                        )
                    }
                }
                InfoRow(label = "Name", value = doc.title)
                InfoRow(label = "File Size", value = if (doc.fileSizeBytes > 0L) formatStorageBytes(doc.fileSizeBytes) else "Unknown")
                InfoRow(label = "Pages", value = "${doc.pageCount.coerceAtLeast(1)} (on page ${(doc.lastReadPage + 1).coerceIn(1, doc.pageCount.coerceAtLeast(1))})")
                InfoRow(label = "Location", value = deviceLocation)
                if (!doc.sourceLocation.isNullOrBlank() &&
                    !doc.localFilePath.isNullOrBlank() &&
                    doc.sourceLocation != doc.localFilePath
                ) {
                    InfoRow(label = "App Copy", value = doc.localFilePath)
                }
                InfoRow(label = "Status", value = statusLabel)
                InfoRow(label = "Annotations", value = "$annotationCount")
                InfoRow(label = "Last Updated", value = updatedLabel)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun DeviceLocalInfoDialog(
    item: DeviceLocalPdf,
    location: String,
    onDismiss: () -> Unit
) {
    val thumbBitmap by produceState<android.graphics.Bitmap?>(initialValue = null, item.thumbnailPath) {
        value = withContext(Dispatchers.IO) {
            val path = item.thumbnailPath ?: return@withContext null
            if (File(path).exists()) BitmapFactory.decodeFile(path) else null
        }
    }
    val modifiedLabel = remember(item.modifiedMs) {
        if (item.modifiedMs > 0L) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.modifiedMs))
        } else {
            "Unknown"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("PDF Info") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(120.dp)
                        .aspectRatio(0.75f)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small),
                    contentAlignment = Alignment.Center
                ) {
                    if (thumbBitmap != null) {
                        Image(
                            bitmap = thumbBitmap!!.asImageBitmap(),
                            contentDescription = "Thumbnail of ${item.title}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.PictureAsPdf,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                            modifier = Modifier.size(40.dp)
                        )
                    }
                }
                InfoRow(label = "Name", value = item.title)
                InfoRow(label = "File Size", value = if (item.fileSizeBytes > 0L) formatStorageBytes(item.fileSizeBytes) else "Unknown")
                InfoRow(label = "Folder", value = item.sourceLabel)
                InfoRow(label = "Location", value = location)
                InfoRow(label = "Status", value = "Not opened in ScholarInk yet")
                InfoRow(label = "Last Modified", value = modifiedLabel)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun FolderInfoDialog(
    folder: Folder,
    stats: FolderStats,
    allFolders: List<Folder>,
    onDismiss: () -> Unit
) {
    val folderPath = remember(folder.id, folder.parentFolderId, allFolders) {
        val byId = allFolders.associateBy { it.id }
        val names = mutableListOf<String>()
        var cursor: String? = folder.parentFolderId
        val visited = mutableSetOf(folder.id)
        while (cursor != null && visited.add(cursor)) {
            val parent = byId[cursor] ?: break
            names.add(parent.name)
            cursor = parent.parentFolderId
        }
        if (names.isEmpty()) "Library" else "Library / ${names.reversed().joinToString(" / ")}"
    }
    val updatedLabel = remember(folder.updatedAtClientMs) {
        if (folder.updatedAtClientMs > 0L) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(folder.updatedAtClientMs))
        } else {
            "Unknown"
        }
    }
    val fileCountLabel = if (stats.directFileCount == stats.totalFileCount) {
        "${stats.totalFileCount}"
    } else {
        "${stats.totalFileCount} (${stats.directFileCount} direct, ${stats.totalFileCount - stats.directFileCount} in subfolders)"
    }
    val subfolderLabel = if (stats.directSubfolderCount == stats.totalSubfolderCount) {
        "${stats.totalSubfolderCount}"
    } else {
        "${stats.directSubfolderCount} direct (${stats.totalSubfolderCount} total)"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Folder Info") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .testTag("folder_info_dialog"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(72.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                        .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(40.dp)
                    )
                }
                InfoRow(label = "Full Name", value = folder.name)
                InfoRow(label = "Location", value = folderPath)
                InfoRow(label = "PDF Files", value = fileCountLabel)
                InfoRow(label = "Subfolders", value = subfolderLabel)
                InfoRow(label = "Total Size", value = formatStorageBytes(stats.totalSizeBytes))
                InfoRow(
                    label = "Storage & Sync",
                    value = "${stats.cloudSyncedCount} synced to Drive • ${stats.offlineReadyCount} stored offline"
                )
                InfoRow(label = "Annotations", value = "${stats.totalAnnotationCount}")
                InfoRow(label = "Last Updated", value = updatedLabel)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}
