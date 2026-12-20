package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DeviceIdentityStore
import com.example.data.local.ScholarDatabase
import com.example.data.local.SyncEntityType
import com.example.data.remote.CloudFileStorageProvider
import com.example.data.remote.CloudSyncRemoteDataSource
import com.example.data.remote.DriveAuthRequiredException
import com.example.data.remote.GoogleDriveAppFolderProvider
import com.example.data.sync.AnnotationMergeOutcome
import com.example.data.sync.ConflictResolver
import com.example.data.sync.ConnectivityObserver
import com.example.data.sync.ImportPdfOutcome
import com.example.data.sync.SyncCoordinator
import com.example.model.AnnotationPayload
import com.example.model.AnnotationTool
import com.example.model.AnnotationType
import com.example.model.Bookmark
import com.example.model.ConnectedDevice
import com.example.model.DownloadState
import com.example.model.DriveStorageQuota
import com.example.model.Folder
import com.example.model.NormPoint
import com.example.model.NormRect
import com.example.model.PdfAnnotation
import com.example.model.PdfDoc
import com.example.model.ReaderColorMode
import com.example.model.ReadingPreferences
import com.example.model.ScrollMode
import com.example.model.AnnotationPayloadCodec
import com.example.ui.components.LocalWhiteboardStore
import com.example.ui.components.WhiteboardBgPreset
import com.example.ui.components.WhiteboardSnapshot
import com.example.ui.components.WhiteboardStroke
import com.example.ui.components.clampWhiteboardPositionPx
import com.example.ui.theme.ScholarAppTheme
import com.example.ui.theme.ThemeAppearanceMode
import com.example.ui.theme.colorScheme
import com.example.ui.theme.resolveDarkTheme
import com.example.model.SyncPhase
import com.example.pdf.PdfDocumentManager
import com.example.pdf.SourceDeleteResult
import com.example.pdf.rotateNormalizedPoint
import com.example.pdf.unrotateNormalizedPoint
import com.example.viewmodel.FitPreset
import com.example.viewmodel.LibraryViewModel
import com.example.viewmodel.ReaderViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.util.UUID

/**
 * Verifies all 10 multi-device synchronization, offline resilience, normalized annotation
 * geometry, SHA-256 deduplication, conflict preservation, and deletion tombstone scenarios.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MultiDeviceSyncTest {

    private lateinit var context: Context
    private lateinit var dbA: ScholarDatabase
    private lateinit var dbB: ScholarDatabase
    private lateinit var cloudRemote: InMemoryCloudRemote
    private lateinit var cloudDrive: InMemoryDriveStorage
    private lateinit var tempDirA: File
    private lateinit var tempDirB: File

    private val createdCoordinators = mutableListOf<SyncCoordinator>()

    private val userId = "user_multi_device_test"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = cm.activeNetwork
        if (activeNetwork != null) {
            val caps = ShadowNetworkCapabilities.newInstance()
            val shadowCaps = Shadows.shadowOf(caps)
            shadowCaps.addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            shadowCaps.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowCaps.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            Shadows.shadowOf(cm).setNetworkCapabilities(activeNetwork, caps)
        }
        dbA = Room.inMemoryDatabaseBuilder(context, ScholarDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dbB = Room.inMemoryDatabaseBuilder(context, ScholarDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        cloudRemote = InMemoryCloudRemote()
        cloudDrive = InMemoryDriveStorage()
        tempDirA = File(context.cacheDir, "sync_test_a_${UUID.randomUUID()}").apply { mkdirs() }
        tempDirB = File(context.cacheDir, "sync_test_b_${UUID.randomUUID()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        createdCoordinators.forEach { it.shutdown() }
        createdCoordinators.clear()
        dbA.close()
        dbB.close()
        tempDirA.deleteRecursively()
        tempDirB.deleteRecursively()
    }

    private fun createCoordinator(
        db: ScholarDatabase,
        dir: File,
        remote: CloudSyncRemoteDataSource = cloudRemote,
        drive: CloudFileStorageProvider = cloudDrive,
        sourceDeleteHandler: (String?) -> SourceDeleteResult = { SourceDeleteResult.NO_SOURCE_URI }
    ): SyncCoordinator {
        return SyncCoordinator(
            appContext = context,
            database = db,
            remote = remote,
            fileStorage = drive,
            deviceIdentity = DeviceIdentityStore(context),
            connectivityObserver = ConnectivityObserver(context),
            pdfStorageDir = dir,
            thumbnailGenerator = { _, _ -> null },
            sourceDeleteHandler = sourceDeleteHandler
        ).also { createdCoordinators += it }
    }

    private fun writeSamplePdfFile(dir: File, name: String, content: String): File {
        return File(dir, name).apply {
            writeText("%PDF-1.4\n$content\n%%EOF")
        }
    }

    @Test
    fun `scenario 1 - PDF imported on Device A stays local until uploaded, then syncs to Device B and opens`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)

        val pdfA = writeSamplePdfFile(tempDirA, "calculus.pdf", "Calculus Textbook v1")
        val outcome = syncA.registerImportedPdf(
            userId = userId,
            title = "Calculus Textbook",
            contentHash = "sha256_calc_00112233445566778899",
            fileSizeBytes = pdfA.length(),
            pageCount = 120,
            localFile = pdfA,
            thumbnailPath = null,
            folderId = null
        )
        assertTrue(outcome is ImportPdfOutcome.Imported)
        val docA = (outcome as ImportPdfOutcome.Imported).document
        syncA.syncNow(userId)

        // Importing alone must NOT auto-upload the PDF binary to Google Drive
        assertEquals(null, syncA.observeDocument(docA.id).first()!!.driveFileId)
        assertEquals(DownloadState.LOCAL_ONLY, syncA.observeDocument(docA.id).first()!!.downloadState)

        // User explicitly chooses "Upload to Google Drive"
        assertTrue(syncA.uploadDocumentToDrive(docA.id).isSuccess)

        // Device B syncs from cloud and opens it
        syncB.syncNow(userId)
        val docsOnB = syncB.observeDocuments(userId).first()
        assertEquals(1, docsOnB.size)
        val docB = docsOnB.first()
        assertEquals("Calculus Textbook", docB.title)
        assertNotNull(docB.driveFileId)

        val downloadedB = syncB.ensurePdfDownloaded(docB).getOrThrow()
        assertTrue(downloadedB.exists())
        assertEquals(pdfA.readText(), downloadedB.readText())
    }

    @Test
    fun `scenario 2 - Text highlight created on Device A syncs to Device B at identical normalized coordinates`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)

        val pdfA = writeSamplePdfFile(tempDirA, "paper.pdf", "Research Paper")
        val doc = (syncA.registerImportedPdf(
            userId, "Research Paper", "sha256_paper_0011223344556677", pdfA.length(), 20, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document

        val rect = NormRect(0.125f, 0.340f, 0.785f, 0.365f)
        val highlight = PdfAnnotation(
            id = "ann_hl_1",
            documentId = doc.id,
            userId = userId,
            pageIndex = 4,
            type = AnnotationType.TEXT_HIGHLIGHT,
            colorArgb = 0xFFFDE047L,
            strokeWidthNorm = 0.0035f,
            opacity = 0.42f,
            payload = AnnotationPayload(rects = listOf(rect)),
            anchorText = "Cloud sync preserves coordinates",
            updatedByDeviceId = "tablet_a"
        )
        syncA.saveAnnotation(highlight)
        syncA.syncNow(userId)

        syncB.syncNow(userId)
        syncB.pullDocumentDetails(userId, doc.id)
        val annsOnB = syncB.observeAnnotations(userId, doc.id).first()
        assertEquals(1, annsOnB.size)
        assertEquals(rect, annsOnB.first().payload.rects.first())
        assertEquals(AnnotationType.TEXT_HIGHLIGHT, annsOnB.first().type)
        assertEquals("Cloud sync preserves coordinates", annsOnB.first().anchorText)
    }

    @Test
    fun `scenario 3 - Handwritten ink and rotation transform preserve normalized positions across aspect ratios`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
        val pdfA = writeSamplePdfFile(tempDirA, "notes.pdf", "Handwritten Notes")
        val doc = (syncA.registerImportedPdf(
            userId, "Notes", "sha256_notes_0011223344556677", pdfA.length(), 10, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document

        val strokePoints = listOf(
            NormPoint(0.20f, 0.40f, 0.4f),
            NormPoint(0.55f, 0.42f, 0.8f),
            NormPoint(0.75f, 0.48f, 0.6f)
        )
        val penAnn = PdfAnnotation(
            id = "ann_pen_1",
            documentId = doc.id,
            userId = userId,
            pageIndex = 1,
            type = AnnotationType.FREEHAND_PEN,
            colorArgb = 0xFF1E293BL,
            strokeWidthNorm = 0.0042f,
            opacity = 1.0f,
            payload = AnnotationPayload(points = strokePoints),
            updatedByDeviceId = "tablet_a"
        )
        syncA.saveAnnotation(penAnn)
        syncA.syncNow(userId)
        syncB.syncNow(userId)
        syncB.pullDocumentDetails(userId, doc.id)

        val syncedStroke = syncB.observeAnnotations(userId, doc.id).first().single().payload.points
        assertEquals(strokePoints.size, syncedStroke.size)

        // Verify normalized round-trip across 0, 90, 180, 270 degree rotations and different viewport sizes
        listOf(0, 90, 180, 270).forEach { deg ->
            val rotated = rotateNormalizedPoint(syncedStroke[1], deg)
            val restored = unrotateNormalizedPoint(rotated, deg)
            assertEquals(strokePoints[1].x, restored.x, 1e-4f)
            assertEquals(strokePoints[1].y, restored.y, 1e-4f)
        }
    }

    @Test
    fun `scenario 4 and 9 - Edit, soft delete tombstone, and cross-device propagation`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
        val pdfA = writeSamplePdfFile(tempDirA, "bio.pdf", "Biology")
        val doc = (syncA.registerImportedPdf(
            userId, "Biology", "sha256_bio_001122334455667788", pdfA.length(), 30, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document

        val note = PdfAnnotation(
            id = "ann_note_1",
            documentId = doc.id,
            userId = userId,
            pageIndex = 2,
            type = AnnotationType.STICKY_NOTE,
            colorArgb = 0xFFFDE047L,
            strokeWidthNorm = 0.003f,
            opacity = 1.0f,
            payload = AnnotationPayload(bounds = NormRect(0.1f, 0.2f, 0.15f, 0.25f)),
            textContent = "Original note",
            updatedByDeviceId = "tablet_a"
        )
        syncA.saveAnnotation(note)
        syncA.syncNow(userId)

        syncB.syncNow(userId)
        syncB.pullDocumentDetails(userId, doc.id)
        val onB = syncB.observeAnnotations(userId, doc.id).first().single()

        // Edit on Device B -> sync -> verify on Device A
        val editedB = onB.copy(textContent = "Updated from Phone B", updatedByDeviceId = "phone_b")
        syncB.saveAnnotation(editedB)
        syncB.syncNow(userId)

        syncA.pullDocumentDetails(userId, doc.id)
        assertEquals("Updated from Phone B", syncA.observeAnnotations(userId, doc.id).first().single().textContent)

        // Delete on Device A -> tombstone syncs to Device B so annotation disappears
        val latestA = syncA.observeAnnotations(userId, doc.id).first().single()
        syncA.deleteAnnotation(latestA)
        syncA.syncNow(userId)

        syncB.pullDocumentDetails(userId, doc.id)
        assertTrue(syncB.observeAnnotations(userId, doc.id).first().isEmpty())
    }

    @Test
    fun `scenario 5 and 6 - Reading progress page 75 and opt-in scroll mode switch sync between devices`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
        syncA.setSyncViewingSettings(userId, true)
        syncB.setSyncViewingSettings(userId, true)
        val pdfA = writeSamplePdfFile(tempDirA, "book.pdf", "Big Textbook")
        val doc = (syncA.registerImportedPdf(
            userId, "Textbook", "sha256_book_0011223344556677", pdfA.length(), 200, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document

        syncA.updateReadingProgress(
            docId = doc.id,
            lastReadPage = 74, // 0-indexed page 75
            lastZoomScale = 1.4f,
            scrollMode = ScrollMode.HORIZONTAL_PAGER,
            rotationDegrees = 0
        )
        syncA.syncNow(userId)

        syncB.syncNow(userId)
        val syncedDocB = syncB.observeDocument(doc.id).first()!!
        assertEquals(74, syncedDocB.lastReadPage)
        assertEquals(1.4f, syncedDocB.lastZoomScale, 0.01f)
        assertEquals(ScrollMode.HORIZONTAL_PAGER, syncedDocB.scrollMode)
    }

    @Test
    fun `scenario 7 - Offline annotations persist in Room outbox and flush when connection restores`() = runBlocking {
        cloudRemote.failWrites = true
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)

        val pdfA = writeSamplePdfFile(tempDirA, "offline.pdf", "Offline Study PDF")
        val doc = (syncA.registerImportedPdf(
            userId, "Offline PDF", "sha256_off_00112233445566778", pdfA.length(), 15, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document

        val offlineNote = PdfAnnotation(
            id = "ann_offline_1",
            documentId = doc.id,
            userId = userId,
            pageIndex = 0,
            type = AnnotationType.TEXT_NOTE,
            colorArgb = 0xFF38BDF8L,
            strokeWidthNorm = 0.003f,
            opacity = 1.0f,
            payload = AnnotationPayload(bounds = NormRect(0.2f, 0.3f, 0.5f, 0.4f)),
            textContent = "Written on airplane offline",
            updatedByDeviceId = "tablet_a"
        )
        syncA.saveAnnotation(offlineNote)
        // Attempt sync while offline -> fails cleanly and keeps outbox intact
        syncA.syncNow(userId)
        assertTrue(cloudRemote.annotationsFor(doc.id).isEmpty())
        assertEquals(1, dbA.syncOutboxDao().observePendingCount(userId).first().let { if (it > 0) 1 else 0 })

        // Reconnect and sync -> Device B receives both document and offline annotation
        cloudRemote.failWrites = false
        syncA.syncNow(userId)
        assertEquals(0, dbA.syncOutboxDao().observePendingCount(userId).first())

        syncB.syncNow(userId)
        syncB.pullDocumentDetails(userId, doc.id)
        val annsB = syncB.observeAnnotations(userId, doc.id).first()
        assertEquals(1, annsB.size)
        assertEquals("Written on airplane offline", annsB.first().textContent)
    }

    @Test
    fun `scenario 8 - Concurrent edits on two devices preserve both non-conflicting notes and create conflict copy on note collision`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
        val pdfA = writeSamplePdfFile(tempDirA, "shared.pdf", "Shared Paper")
        val doc = (syncA.registerImportedPdf(
            userId, "Shared", "sha256_shared_001122334455667", pdfA.length(), 50, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document
        syncA.syncNow(userId)
        syncB.syncNow(userId)

        // Device A annotates page 2 while Device B annotates page 9
        val annPage2 = PdfAnnotation(
            id = "ann_a_p2", documentId = doc.id, userId = userId, pageIndex = 2,
            type = AnnotationType.SHAPE_RECT, colorArgb = 0xFFFB7185L, strokeWidthNorm = 0.004f,
            opacity = 1f, payload = AnnotationPayload(bounds = NormRect(0.1f, 0.1f, 0.4f, 0.4f)),
            updatedByDeviceId = "tablet_a"
        )
        val annPage9 = PdfAnnotation(
            id = "ann_b_p9", documentId = doc.id, userId = userId, pageIndex = 9,
            type = AnnotationType.SHAPE_ARROW, colorArgb = 0xFF4ADE80L, strokeWidthNorm = 0.004f,
            opacity = 1f, payload = AnnotationPayload(start = NormPoint(0.2f, 0.2f), end = NormPoint(0.6f, 0.7f)),
            updatedByDeviceId = "phone_b"
        )
        syncA.saveAnnotation(annPage2)
        syncB.saveAnnotation(annPage9)
        syncA.syncNow(userId)
        syncB.syncNow(userId)
        syncA.pullDocumentDetails(userId, doc.id)
        syncB.pullDocumentDetails(userId, doc.id)

        assertEquals(2, syncA.observeAnnotations(userId, doc.id).first().size)
        assertEquals(2, syncB.observeAnnotations(userId, doc.id).first().size)

        // Conflicting edit on the exact same sticky note preserves both versions without silent loss
        val localPending = PdfAnnotation(
            id = "note_same", documentId = doc.id, userId = userId, pageIndex = 3,
            type = AnnotationType.STICKY_NOTE, colorArgb = 0xFFFDE047L, strokeWidthNorm = 0.003f,
            opacity = 1f, payload = AnnotationPayload(bounds = NormRect(0.2f, 0.2f, 0.25f, 0.25f)),
            textContent = "Tablet A thought", version = 2, updatedAtClientMs = 2000L, updatedByDeviceId = "tablet_a"
        )
        val remoteIncoming = localPending.copy(
            textContent = "Phone B thought", version = 3, updatedAtClientMs = 3000L, updatedByDeviceId = "phone_b"
        )
        val mergeOutcome = ConflictResolver.resolveAnnotation(
            local = localPending,
            remote = remoteIncoming,
            hasPendingLocalEdit = true,
            currentDeviceId = "tablet_a"
        )
        assertTrue(mergeOutcome is AnnotationMergeOutcome.MergedWithConflictCopy)
        val merged = mergeOutcome as AnnotationMergeOutcome.MergedWithConflictCopy
        assertEquals("Phone B thought", merged.primary.textContent)
        assertTrue(merged.conflictCopy.textContent!!.contains("Tablet A thought"))
    }

    @Test
    fun `scenario 10 - Duplicate PDF import by SHA-256 hash links existing synced document instead of duplicating`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val hash = "sha256_dedup_998877665544332211"
        val file1 = writeSamplePdfFile(tempDirA, "lecture1.pdf", "Identical bytes")
        val first = syncA.registerImportedPdf(userId, "Lecture 1", hash, file1.length(), 10, file1, null, null)
        assertTrue(first is ImportPdfOutcome.Imported)

        val file2 = writeSamplePdfFile(tempDirA, "lecture1_copy.pdf", "Identical bytes")
        val second = syncA.registerImportedPdf(userId, "Lecture 1 Copy", hash, file2.length(), 10, file2, null, null)
        assertTrue(second is ImportPdfOutcome.Deduplicated)
        assertFalse(file2.exists()) // duplicate temp binary cleaned up
        assertEquals(1, syncA.observeDocuments(userId).first().size)
    }

    @Test
    fun `scenario 11 - Firestore metadata and annotations sync without Drive then PDF uploads when user chooses`() = runBlocking {
        cloudDrive.authorized = false
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)

        val pdfA = writeSamplePdfFile(tempDirA, "study.pdf", "Study PDF")
        val doc = (syncA.registerImportedPdf(
            userId, "Study Guide", "sha256_study_guide_00112233", pdfA.length(), 12, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document

        val note = PdfAnnotation(
            id = "ann_no_drive_1",
            documentId = doc.id,
            userId = userId,
            pageIndex = 0,
            type = AnnotationType.STICKY_NOTE,
            colorArgb = 0xFFFDE047L,
            strokeWidthNorm = 0.003f,
            opacity = 1f,
            payload = AnnotationPayload(bounds = NormRect(0.1f, 0.1f, 0.15f, 0.15f)),
            textContent = "Note synced without Drive",
            updatedByDeviceId = "tablet_a"
        )
        syncA.saveAnnotation(note)

        val syncRes = syncA.syncNow(userId)
        assertTrue(syncRes.isSuccess)
        assertTrue(dbA.syncOutboxDao().getPendingForUser(userId).isEmpty())

        // Device B sees metadata & annotation even before user uploads PDF to Drive
        syncB.syncNow(userId)
        syncB.pullDocumentDetails(userId, doc.id)
        assertEquals(1, syncB.observeDocuments(userId).first().size)
        assertEquals("Note synced without Drive", syncB.observeAnnotations(userId, doc.id).first().single().textContent)

        // Now authorize Drive and explicitly upload -> PDF becomes available on Device B
        cloudDrive.authorized = true
        assertTrue(syncA.uploadDocumentToDrive(doc.id).isSuccess)

        syncB.syncNow(userId)
        val docB = syncB.observeDocument(doc.id).first()!!
        assertNotNull(docB.driveFileId)
        assertTrue(syncB.ensurePdfDownloaded(docB).isSuccess)
    }

    @Test
    fun `scenario 12 - Manual Drive upload preserves concurrent reading progress version bumps`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
        syncA.setSyncViewingSettings(userId, true)
        syncB.setSyncViewingSettings(userId, true)
        val pdfA = writeSamplePdfFile(tempDirA, "concurrent.pdf", "Concurrent Edit PDF")
        val doc = (syncA.registerImportedPdf(
            userId, "Concurrent", "sha256_concurrent_11223344", pdfA.length(), 90, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document

        cloudDrive.onBeforeUpload = {
            // Simulate user jumping to page 42 while PDF binary upload is in flight
            syncA.updateReadingProgress(
                docId = doc.id,
                lastReadPage = 41,
                lastZoomScale = 1.6f,
                scrollMode = ScrollMode.HORIZONTAL_PAGER,
                rotationDegrees = 90
            )
        }

        assertTrue(syncA.uploadDocumentToDrive(doc.id).isSuccess)
        syncA.syncNow(userId)
        syncB.syncNow(userId)
        val docB = syncB.observeDocument(doc.id).first()!!
        assertNotNull(docB.driveFileId)
        assertEquals(41, docB.lastReadPage)
        assertEquals(90, docB.rotationDegrees)
        assertTrue(docB.version >= 3L)
    }

    @Test
    fun `scenario 13 - SyncPhase reports SYNC_FAILED on fetch failure with empty outbox and recovers`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        syncA.startSession(userId)
        try {
            // Wait for initial clean sync
            syncA.syncStatus.first { it.phase == SyncPhase.SYNCED && it.lastSyncMs > 0L }

            cloudRemote.failReads = true
            val failRes = syncA.syncNow(userId)
            assertTrue(failRes.isFailure)
            assertTrue(dbA.syncOutboxDao().getPendingForUser(userId).isEmpty())

            val failedStatus = syncA.syncStatus.first { it.phase == SyncPhase.SYNC_FAILED }
            assertNotNull(failedStatus.lastError)

            cloudRemote.failReads = false
            assertTrue(syncA.syncNow(userId).isSuccess)
            val recoveredStatus = syncA.syncStatus.first { it.phase == SyncPhase.SYNCED }
            assertEquals(null, recoveredStatus.lastError)
        } finally {
            syncA.stopSession()
        }
    }

    @Test
    fun `scenario 14 - Imported local PDFs never auto-upload to Drive during background syncNow`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
        val pdfA = writeSamplePdfFile(tempDirA, "local_only.pdf", "Biology Class Notes")

        val doc = (syncA.registerImportedPdf(
            userId, "Biology", "sha256_local_only_001122334455", pdfA.length(), 274, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document

        assertFalse(dbA.syncOutboxDao().hasPending(userId, SyncEntityType.DOCUMENT_BINARY, doc.id))
        assertTrue(syncA.syncNow(userId).isSuccess)

        val docAfterSync = syncA.observeDocument(doc.id).first()!!
        assertEquals(null, docAfterSync.driveFileId)
        assertEquals(DownloadState.LOCAL_ONLY, docAfterSync.downloadState)

        // Device B sees metadata, but cannot open because Drive does not have the file yet
        syncB.syncNow(userId)
        val docB = syncB.observeDocument(doc.id).first()!!
        val openRes = syncB.ensurePdfDownloaded(docB)
        assertTrue(openRes.isFailure)
        assertTrue(openRes.exceptionOrNull()!!.message!!.contains("has not been uploaded to Google Drive yet"))
    }

    @Test
    fun `scenario 15 - Drive multipart upload body sets content types without duplicate header exception`() {
        val provider = GoogleDriveAppFolderProvider(accessTokenProvider = { "test_token" })
        val pdfFile = writeSamplePdfFile(tempDirA, "multipart_test.pdf", "Multipart content")
        val body = provider.buildMultipartUploadBody(
            localFile = pdfFile,
            remoteName = "doc1_multipart.pdf",
            contentHash = "sha256_abc123",
            isPatch = false
        )
        assertEquals("multipart/related", "${body.type.type}/${body.type.subtype}")
        assertEquals(2, body.parts.size)
        assertEquals("application", body.part(0).body.contentType()?.type)
        assertEquals("json", body.part(0).body.contentType()?.subtype)
        assertEquals("application", body.part(1).body.contentType()?.type)
        assertEquals("pdf", body.part(1).body.contentType()?.subtype)
    }

    @Test
    fun `scenario 16 - Manual uploadDocumentToDrive uploads local-only PDF and handles unauthorized Drive`() = runBlocking {
        cloudDrive.authorized = false
        val syncA = createCoordinator(dbA, tempDirA)
        val pdfA = writeSamplePdfFile(tempDirA, "manual_upload.pdf", "Manual Drive Upload")
        val doc = (syncA.registerImportedPdf(
            userId, "Manual Upload", "sha256_manual_upload_1234", pdfA.length(), 15, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document

        val unauthResult = syncA.uploadDocumentToDrive(doc.id)
        assertTrue(unauthResult.isFailure)
        assertTrue(unauthResult.exceptionOrNull() is DriveAuthRequiredException)

        cloudDrive.authorized = true
        val okResult = syncA.uploadDocumentToDrive(doc.id)
        assertTrue(okResult.isSuccess)
        val updated = syncA.observeDocument(doc.id).first()!!
        assertNotNull(updated.driveFileId)
        assertEquals(DownloadState.UPLOADED, updated.downloadState)
        assertFalse(dbA.syncOutboxDao().hasPending(userId, SyncEntityType.DOCUMENT_BINARY, doc.id))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `scenario 17 - Deleting tapped highlight or shape restores READ_PAN so scrolling is never frozen`() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            val syncA = createCoordinator(dbA, tempDirA)
            val pdfA = writeSamplePdfFile(tempDirA, "scroll_check.pdf", "Scroll Check")
            val doc = (syncA.registerImportedPdf(
                userId, "Scroll Check", "sha256_scroll_check_1234", pdfA.length(), 5, pdfA, null, null
            ) as ImportPdfOutcome.Imported).document

            val highlight = PdfAnnotation(
                id = "ann_hl_scroll",
                documentId = doc.id,
                userId = userId,
                pageIndex = 0,
                type = AnnotationType.TEXT_HIGHLIGHT,
                colorArgb = 0xFFFDE047L,
                strokeWidthNorm = 0.0035f,
                opacity = 0.42f,
                payload = AnnotationPayload(rects = listOf(NormRect(0.1f, 0.2f, 0.5f, 0.25f))),
                updatedByDeviceId = "device_a"
            )
            val shape = PdfAnnotation(
                id = "ann_rect_scroll",
                documentId = doc.id,
                userId = userId,
                pageIndex = 0,
                type = AnnotationType.SHAPE_RECT,
                colorArgb = 0xFF1E293BL,
                strokeWidthNorm = 0.004f,
                opacity = 1.0f,
                payload = AnnotationPayload(bounds = NormRect(0.2f, 0.3f, 0.6f, 0.5f)),
                updatedByDeviceId = "device_a"
            )
            syncA.saveAnnotation(highlight)
            syncA.saveAnnotation(shape)

            val vmStore = androidx.lifecycle.ViewModelStore()
            val vm = ReaderViewModel(
                userId = userId,
                docId = doc.id,
                syncCoordinator = syncA,
                pdfManager = PdfDocumentManager(context)
            )
            vmStore.put("reader", vm)
            try {
                vm.uiState.first { it.annotations.size == 2 }

                // Tapping highlight stays in READ_PAN and deleting it keeps READ_PAN
                vm.selectAnnotationFromReader(highlight)
                assertEquals(AnnotationTool.READ_PAN, vm.uiState.first().activeTool)
                assertEquals(highlight.id, vm.uiState.first().selectedAnnotationId)
                vm.deleteSelectedAnnotation()
                val afterHlDelete = vm.uiState.first { it.selectedAnnotationId == null }
                assertEquals(AnnotationTool.READ_PAN, afterHlDelete.activeTool)

                // Tapping shape from READ_PAN enters SELECT_MOVE temporarily, and deleting restores READ_PAN
                vm.selectAnnotationFromReader(shape)
                assertEquals(AnnotationTool.SELECT_MOVE, vm.uiState.first { it.activeTool == AnnotationTool.SELECT_MOVE }.activeTool)
                vm.deleteSelectedAnnotation()
                val afterShapeDelete = vm.uiState.first { it.selectedAnnotationId == null && it.activeTool == AnnotationTool.READ_PAN }
                assertEquals(AnnotationTool.READ_PAN, afterShapeDelete.activeTool)
            } finally {
                vmStore.clear()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `scenario 18 - Opening unlinked cloud doc tries importing from Drive before showing unavailable error`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
        val pdfA = writeSamplePdfFile(tempDirA, "lookup.pdf", "Drive Lookup Content")
        val hash = "sha256_drive_lookup_001122"
        val doc = (syncA.registerImportedPdf(
            userId, "Lookup Book", hash, pdfA.length(), 20, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document
        syncA.syncNow(userId)
        syncB.syncNow(userId)

        // Upload directly to Drive without Device B knowing driveFileId yet
        cloudDrive.uploadPdf(pdfA, "${doc.id}_Lookup Book.pdf", hash, null)

        val docBBefore = syncB.observeDocument(doc.id).first()!!
        assertEquals(null, docBBefore.driveFileId)

        // Trying to open on Device B discovers the file on Drive by hash/name and downloads it!
        val downloaded = syncB.ensurePdfDownloaded(docBBefore).getOrThrow()
        assertTrue(downloaded.exists())
        assertEquals(pdfA.readText(), downloaded.readText())
        assertNotNull(syncB.observeDocument(doc.id).first()!!.driveFileId)
    }

    @Test
    fun `scenario 19 - Google Drive storage quota populates SyncStatusUi when authorized`() = runBlocking {
        cloudDrive.quota = DriveStorageQuota(
            usedBytes = 2_500_000_000L,
            limitBytes = 15_000_000_000L,
            usedInDriveBytes = 1_200_000_000L
        )
        val syncA = createCoordinator(dbA, tempDirA)
        syncA.startSession(userId)
        try {
            val status = syncA.syncStatus.first { it.driveAuthorized && it.driveStorageQuota != null }
            val quota = requireNotNull(status.driveStorageQuota)
            assertEquals(2_500_000_000L, quota.usedBytes)
            assertEquals(15_000_000_000L, quota.limitBytes)
        } finally {
            syncA.stopSession()
        }
    }

    @Test
    fun `scenario 20 - Per-PDF pause syncing blocks only the paused PDF while others sync normally`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
        val pdf1 = writeSamplePdfFile(tempDirA, "paused.pdf", "Paused Doc")
        val pdf2 = writeSamplePdfFile(tempDirA, "active.pdf", "Active Doc")

        val docPaused = (syncA.registerImportedPdf(
            userId, "Paused Doc", "sha256_paused_1", pdf1.length(), 10, pdf1, null, null
        ) as ImportPdfOutcome.Imported).document
        val docActive = (syncA.registerImportedPdf(
            userId, "Active Doc", "sha256_active_2", pdf2.length(), 10, pdf2, null, null
        ) as ImportPdfOutcome.Imported).document
        syncA.syncNow(userId)
        syncB.syncNow(userId)

        // Pause syncing only on docPaused on Device A
        assertTrue(syncA.toggleDocumentSyncPaused(docPaused.id).getOrThrow())

        // Add annotations to BOTH docs on Device A
        val pausedAnn = PdfAnnotation(
            id = "ann_paused_1", documentId = docPaused.id, userId = userId, pageIndex = 0,
            type = AnnotationType.STICKY_NOTE, colorArgb = 0xFFFDE047L, strokeWidthNorm = 0.003f,
            opacity = 1f, payload = AnnotationPayload(bounds = NormRect(0.1f, 0.1f, 0.2f, 0.2f)),
            textContent = "Should stay local while paused", updatedByDeviceId = "tablet_a"
        )
        val activeAnn = PdfAnnotation(
            id = "ann_active_1", documentId = docActive.id, userId = userId, pageIndex = 0,
            type = AnnotationType.STICKY_NOTE, colorArgb = 0xFF4ADE80L, strokeWidthNorm = 0.003f,
            opacity = 1f, payload = AnnotationPayload(bounds = NormRect(0.2f, 0.2f, 0.3f, 0.3f)),
            textContent = "Should sync immediately", updatedByDeviceId = "tablet_a"
        )
        syncA.saveAnnotation(pausedAnn)
        syncA.saveAnnotation(activeAnn)
        syncA.syncNow(userId)

        // Device B pulls: sees activeAnn, does NOT see pausedAnn!
        syncB.syncNow(userId)
        syncB.pullDocumentDetails(userId, docPaused.id)
        syncB.pullDocumentDetails(userId, docActive.id)
        assertTrue(syncB.observeAnnotations(userId, docPaused.id).first().isEmpty())
        assertEquals(1, syncB.observeAnnotations(userId, docActive.id).first().size)

        // Uploading to Drive while paused is also blocked cleanly
        assertTrue(syncA.uploadDocumentToDrive(docPaused.id).isFailure)

        // Resuming on Device A unpauses Device B and syncs queued annotations
        assertFalse(syncA.toggleDocumentSyncPaused(docPaused.id).getOrThrow())
        syncA.syncNow(userId)
        syncB.syncNow(userId)
        syncB.pullDocumentDetails(userId, docPaused.id)
        assertFalse(syncB.observeDocument(docPaused.id).first()!!.syncPaused)
        assertEquals("Should stay local while paused", syncB.observeAnnotations(userId, docPaused.id).first().single().textContent)
    }

    @Test
    fun `scenario 21 - exportFlattenedPdf handles invalid source safely and draws highlights and pen marks cleanly`() = runBlocking {
        val pdfManager = PdfDocumentManager(context)
        val missingRes = pdfManager.exportFlattenedPdf(File(tempDirA, "missing.pdf"), "Missing", emptyMap())
        assertTrue(missingRes.isFailure)

        val highlight = PdfAnnotation(
            id = "exp_hl", documentId = "d1", userId = userId, pageIndex = 0,
            type = AnnotationType.TEXT_HIGHLIGHT, colorArgb = 0xFFFDE047L, strokeWidthNorm = 0.0035f,
            opacity = 0.42f, payload = AnnotationPayload(rects = listOf(NormRect(0.1f, 0.2f, 0.8f, 0.25f)))
        )
        val pen = PdfAnnotation(
            id = "exp_pen", documentId = "d1", userId = userId, pageIndex = 0,
            type = AnnotationType.FREEHAND_PEN, colorArgb = 0xFF1E293BL, strokeWidthNorm = 0.008f,
            opacity = 1f, payload = AnnotationPayload(points = listOf(NormPoint(0.2f, 0.4f), NormPoint(0.6f, 0.5f)))
        )
        val note = PdfAnnotation(
            id = "exp_note", documentId = "d1", userId = userId, pageIndex = 0,
            type = AnnotationType.TEXT_NOTE, colorArgb = 0xFF60A5FAL, strokeWidthNorm = 0.003f,
            opacity = 1f, payload = AnnotationPayload(bounds = NormRect(0.2f, 0.6f, 0.6f, 0.72f)),
            textContent = "Exam tip\nSecond line"
        )

        val bmp = android.graphics.Bitmap.createBitmap(200, 300, android.graphics.Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.WHITE)
        val canvas = android.graphics.Canvas(bmp)
        pdfManager.drawAnnotationsOnAndroidCanvas(canvas, 200f, 300f, listOf(highlight, pen, note))

        var nonWhitePixels = 0
        for (y in 0 until bmp.height step 2) {
            for (x in 0 until bmp.width step 2) {
                if (bmp.getPixel(x, y) != android.graphics.Color.WHITE) {
                    nonWhitePixels++
                }
            }
        }
        assertTrue("Expected flattened annotations to draw onto exported page canvas", nonWhitePixels > 50)
        bmp.recycle()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `scenario 22 - ReaderViewModel moving lock allows zoom, per-PDF color mode stays local, and bar toggles are independent`() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            val syncA = createCoordinator(dbA, tempDirA)
            val pdfA = writeSamplePdfFile(tempDirA, "move_lock.pdf", "Move Lock")
            val pdfB = writeSamplePdfFile(tempDirA, "second_doc.pdf", "Second Doc")
            val doc = (syncA.registerImportedPdf(
                userId, "Move Lock", "sha256_move_lock_123", pdfA.length(), 10, pdfA, null, null
            ) as ImportPdfOutcome.Imported).document
            val doc2 = (syncA.registerImportedPdf(
                userId, "Second Doc", "sha256_second_doc_456", pdfB.length(), 10, pdfB, null, null
            ) as ImportPdfOutcome.Imported).document

            val vmStore = androidx.lifecycle.ViewModelStore()
            val pdfManager = PdfDocumentManager(context)
            val vm = ReaderViewModel(userId, doc.id, syncA, pdfManager)
            vmStore.put("reader_move_lock", vm)
            try {
                vm.uiState.first { it.document != null && !it.isLoadingPdf }
                vm.updateZoomScale(2.0f)
                assertEquals(2.0f, vm.uiState.first { it.zoomScale > 1.9f }.zoomScale, 0.01f)

                vm.toggleMoveLock()
                val locked = vm.uiState.first { it.isMoveLocked }
                assertTrue(locked.isMoveLocked)

                // Zooming in and out MUST remain allowed while moving lock is active
                vm.updateZoomScale(3.5f)
                assertEquals(3.5f, vm.uiState.first { it.zoomScale > 3.4f }.zoomScale, 0.01f)
                vm.setFitPreset(FitPreset.FIT_WIDTH)
                assertEquals(1.0f, vm.uiState.first { it.zoomScale < 1.1f }.zoomScale, 0.01f)

                // Annotations and unlocking continue working normally
                vm.addFreehandStroke(0, listOf(NormPoint(0.1f, 0.1f), NormPoint(0.3f, 0.3f)), isHighlighter = false)
                assertEquals(1, vm.uiState.first { it.annotations.isNotEmpty() }.annotations.size)

                vm.toggleMoveLock()
                assertFalse(vm.uiState.first { !it.isMoveLocked }.isMoveLocked)

                // Color modes are stored per-PDF locally and do not leak to other PDFs
                vm.setColorMode(ReaderColorMode.NIGHT_CONTRAST)
                assertEquals(ReaderColorMode.NIGHT_CONTRAST, vm.uiState.first { it.colorMode == ReaderColorMode.NIGHT_CONTRAST }.colorMode)
                assertEquals(ReaderColorMode.DAY, pdfManager.getReaderColorMode(doc2.id))
                pdfManager.setReaderColorMode(doc2.id, ReaderColorMode.WARM)
                assertEquals(ReaderColorMode.NIGHT_CONTRAST, pdfManager.getReaderColorMode(doc.id))
                assertEquals(ReaderColorMode.WARM, pdfManager.getReaderColorMode(doc2.id))

                // Page Number Bar and Tools Bar toggle independently; hiding tools bar resets active tool to READ_PAN
                vm.setActiveTool(AnnotationTool.FREEHAND_PEN)
                assertEquals(AnnotationTool.FREEHAND_PEN, vm.uiState.first().activeTool)
                vm.toggleToolsBar()
                val toolsHidden = vm.uiState.first { !it.isToolsBarEnabled }
                assertTrue(toolsHidden.isPageBarEnabled)
                assertEquals(AnnotationTool.READ_PAN, toolsHidden.activeTool)

                vm.togglePageBar()
                val bothHidden = vm.uiState.first { !it.isPageBarEnabled }
                assertFalse(bothHidden.isToolsBarEnabled)
                vm.toggleToolsBar()
                vm.togglePageBar()
                val restored = vm.uiState.first { it.isToolsBarEnabled && it.isPageBarEnabled }
                assertTrue(restored.isToolsBarEnabled && restored.isPageBarEnabled)
            } finally {
                vmStore.clear()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `scenario 23 - TextPage findNearestCharIndex ignores whitespace and respects line band`() {
        val glyphs = listOf(
            com.example.pdf.PdfGlyphBox(0, 'A', NormRect(0.10f, 0.10f, 0.15f, 0.13f)),
            com.example.pdf.PdfGlyphBox(1, ' ', NormRect(0.10f, 0.10f, 0.15f, 0.13f)),
            com.example.pdf.PdfGlyphBox(2, 'B', NormRect(0.20f, 0.10f, 0.25f, 0.13f)),
            com.example.pdf.PdfGlyphBox(3, '\n', NormRect(0.20f, 0.10f, 0.25f, 0.13f)),
            com.example.pdf.PdfGlyphBox(4, 'C', NormRect(0.10f, 0.20f, 0.15f, 0.23f))
        )
        val pageText = com.example.pdf.PdfPageTextData(0, "A B\nC", glyphs, emptyList())
        assertEquals(2, pageText.findNearestCharIndex(0.22f, 0.115f))
        assertEquals(4, pageText.findNearestCharIndex(0.12f, 0.215f))
    }

    @Test
    fun `scenario 24 - Cross-device pause and resume propagates between devices`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
        val pdfA = writeSamplePdfFile(tempDirA, "shared_pause.pdf", "Shared Pause")
        val doc = (syncA.registerImportedPdf(
            userId, "Shared Pause", "sha256_shared_pause_1", pdfA.length(), 15, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document
        syncA.uploadDocumentToDrive(doc.id)
        syncA.syncNow(userId)
        syncB.syncNow(userId)

        // Device A pauses syncing -> Device B receives syncPaused = true
        assertTrue(syncA.toggleDocumentSyncPaused(doc.id).getOrThrow())
        syncB.syncNow(userId)
        assertTrue(syncB.observeDocument(doc.id).first()!!.syncPaused)

        // While paused on Device B too, Device B cannot upload/sync annotations
        assertTrue(syncB.uploadDocumentToDrive(doc.id).isFailure)
        val queuedOnB = PdfAnnotation(
            id = "ann_b_queued", documentId = doc.id, userId = userId, pageIndex = 1,
            type = AnnotationType.STICKY_NOTE, colorArgb = 0xFFFDE047L, strokeWidthNorm = 0.003f,
            opacity = 1f, payload = AnnotationPayload(bounds = NormRect(0.2f, 0.2f, 0.3f, 0.3f)),
            textContent = "Created while paused on B", updatedByDeviceId = "tablet_b"
        )
        syncB.saveAnnotation(queuedOnB)
        syncB.syncNow(userId)
        syncA.pullDocumentDetails(userId, doc.id)
        assertTrue(syncA.observeAnnotations(userId, doc.id).first().isEmpty())

        // Device B resumes syncing -> Device A sees syncPaused = false and receives queued annotation
        assertFalse(syncB.toggleDocumentSyncPaused(doc.id).getOrThrow())
        syncB.syncNow(userId)
        syncA.syncNow(userId)
        syncA.pullDocumentDetails(userId, doc.id)
        assertFalse(syncA.observeDocument(doc.id).first()!!.syncPaused)
        assertEquals("Created while paused on B", syncA.observeAnnotations(userId, doc.id).first().single().textContent)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `scenario 25 - Library tabs separate local unuploaded, other devices, unsynced, and favorites while keeping All intact`() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            val syncA = createCoordinator(dbA, tempDirA)
            val syncB = createCoordinator(dbB, tempDirB)
            val vmStoreA = androidx.lifecycle.ViewModelStore()
            val vmStoreB = androidx.lifecycle.ViewModelStore()
            val vmA = com.example.viewmodel.LibraryViewModel(userId, syncA, PdfDocumentManager(context))
            val vmB = com.example.viewmodel.LibraryViewModel(userId, syncB, PdfDocumentManager(context))
            vmStoreA.put("lib_a", vmA)
            vmStoreB.put("lib_b", vmB)
            try {
                // Device A imports a local PDF (NOT uploaded to Drive yet)
                val pdfA = writeSamplePdfFile(tempDirA, "local_only.pdf", "Local Notes")
                val doc = (syncA.registerImportedPdf(
                    userId, "Local Notes", "sha256_local_only_tab", pdfA.length(), 12, pdfA, null, null
                ) as ImportPdfOutcome.Imported).document
                syncA.syncNow(userId)
                syncB.syncNow(userId)

                // Device A: appears in ALL and LOCAL_UNUPLOADED; absent from OTHER_DEVICES
                vmA.setFilterOption(com.example.viewmodel.LibraryFilterOption.ALL)
                assertEquals(listOf(doc.id), vmA.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.ALL && it.documents.any { d -> d.id == doc.id } }.documents.map { it.id })
                vmA.setFilterOption(com.example.viewmodel.LibraryFilterOption.LOCAL_UNUPLOADED)
                assertEquals(listOf(doc.id), vmA.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.LOCAL_UNUPLOADED }.documents.map { it.id })
                vmA.setFilterOption(com.example.viewmodel.LibraryFilterOption.OTHER_DEVICES)
                assertTrue(vmA.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.OTHER_DEVICES }.documents.isEmpty())

                // Device B: absent from ALL and LOCAL_UNUPLOADED, visible under OTHER_DEVICES
                vmB.setFilterOption(com.example.viewmodel.LibraryFilterOption.ALL)
                assertTrue(vmB.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.ALL }.documents.none { it.id == doc.id })
                vmB.setFilterOption(com.example.viewmodel.LibraryFilterOption.LOCAL_UNUPLOADED)
                assertTrue(vmB.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.LOCAL_UNUPLOADED }.documents.isEmpty())
                vmB.setFilterOption(com.example.viewmodel.LibraryFilterOption.OTHER_DEVICES)
                assertEquals(listOf(doc.id), vmB.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.OTHER_DEVICES && it.documents.any { d -> d.id == doc.id } }.documents.map { it.id })

                // Device A pauses syncing & marks favorite -> appears in UNSYNCED and FAVORITES while staying in ALL
                syncA.toggleDocumentSyncPaused(doc.id)
                vmA.toggleFavorite(doc)
                vmA.setFilterOption(com.example.viewmodel.LibraryFilterOption.UNSYNCED)
                assertEquals(listOf(doc.id), vmA.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.UNSYNCED && it.unsyncedDocIds.contains(doc.id) }.documents.map { it.id })
                vmA.setFilterOption(com.example.viewmodel.LibraryFilterOption.FAVORITES)
                assertEquals(listOf(doc.id), vmA.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.FAVORITES && it.documents.any { d -> d.favorite } }.documents.map { it.id })
                vmA.setFilterOption(com.example.viewmodel.LibraryFilterOption.ALL)
                assertEquals(listOf(doc.id), vmA.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.ALL && it.documents.any { d -> d.favorite } }.documents.map { it.id })

                // Device A resumes and uploads PDF to Drive -> returns to Device B's ALL + FAVORITES tabs and leaves OTHER_DEVICES
                syncA.toggleDocumentSyncPaused(doc.id)
                syncA.uploadDocumentToDrive(doc.id)
                syncA.syncNow(userId)
                syncB.syncNow(userId)

                vmB.setFilterOption(com.example.viewmodel.LibraryFilterOption.ALL)
                assertEquals(listOf(doc.id), vmB.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.ALL && it.documents.any { d -> d.id == doc.id } }.documents.map { it.id })
                vmB.setFilterOption(com.example.viewmodel.LibraryFilterOption.OTHER_DEVICES)
                assertTrue(vmB.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.OTHER_DEVICES && it.documents.isEmpty() }.documents.isEmpty())
                vmB.setFilterOption(com.example.viewmodel.LibraryFilterOption.FAVORITES)
                assertEquals(listOf(doc.id), vmB.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.FAVORITES && it.documents.any { d -> d.id == doc.id } }.documents.map { it.id })
            } finally {
                vmStoreA.clear()
                vmStoreB.clear()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `scenario 26 - ReadingPreferences stay local by default and sync only when syncViewingSettings is enabled`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)

        // Default: syncViewingSettings = false -> preferences do not sync to Device B
        assertFalse(syncA.isSyncViewingSettingsEnabled(userId))
        assertFalse(syncB.isSyncViewingSettingsEnabled(userId))

        val localPrefsA = ReadingPreferences(
            userId = userId,
            defaultScrollMode = ScrollMode.VERTICAL_CONTINUOUS,
            pageSpacingDp = 12,
            wifiOnlySync = false,
            autoDownloadCloudPdfs = true,
            darkStudyTheme = true,
            openMultipleWindows = true,
            extendedScreenOn = true,
            version = 2,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = "tablet_a"
        )
        syncA.updatePreferences(localPrefsA)
        syncA.syncNow(userId)
        syncB.syncNow(userId)

        val isolatedB = syncB.observePreferences(userId).first()
        assertFalse(isolatedB.darkStudyTheme)
        assertFalse(isolatedB.openMultipleWindows)
        assertFalse(isolatedB.extendedScreenOn)

        // Enable viewing settings sync on both devices -> preferences now sync
        syncA.setSyncViewingSettings(userId, true)
        syncB.setSyncViewingSettings(userId, true)
        syncA.updatePreferences(localPrefsA.copy(version = 3, updatedAtClientMs = System.currentTimeMillis() + 10L))
        syncA.syncNow(userId)
        syncB.syncNow(userId)

        val syncedB = syncB.observePreferences(userId).first()
        assertTrue(syncedB.darkStudyTheme)
        assertTrue(syncedB.openMultipleWindows)
        assertTrue(syncedB.extendedScreenOn)
    }

    @Test
    fun `scenario 27 - Remote Drive PDFs do not auto-download on app start and only download when clicked`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)

        val pdfA = writeSamplePdfFile(tempDirA, "ondemand.pdf", "On Demand PDF")
        val doc = (syncA.registerImportedPdf(
            userId, "On Demand PDF", "sha256_ondemand_1234", pdfA.length(), 15, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document
        assertTrue(syncA.uploadDocumentToDrive(doc.id).isSuccess)
        syncA.syncNow(userId)

        syncB.startSession(userId)
        try {
            val docOnB = syncB.observeDocuments(userId).first { it.any { d -> d.id == doc.id } }.first { it.id == doc.id }
            assertEquals(DownloadState.CLOUD_ONLY, docOnB.downloadState)
            assertEquals(null, docOnB.localFilePath)

            // User clicks the file -> now downloads from Google Drive
            val downloaded = syncB.ensurePdfDownloaded(docOnB).getOrThrow()
            assertTrue(downloaded.exists())
            assertEquals(pdfA.readText(), downloaded.readText())
            assertEquals(DownloadState.UPLOADED, syncB.observeDocument(doc.id).first()!!.downloadState)
        } finally {
            syncB.stopSession()
        }
    }

    @Test
    fun `scenario 28 - Delete locally keeps Drive & other devices intact while Delete everywhere removes both`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)

        val pdf1 = writeSamplePdfFile(tempDirA, "shared_book.pdf", "Shared Book")
        val sharedDoc = (syncA.registerImportedPdf(
            userId, "Shared Book", "sha256_shared_del_1", pdf1.length(), 20, pdf1, null, null
        ) as ImportPdfOutcome.Imported).document
        assertTrue(syncA.uploadDocumentToDrive(sharedDoc.id).isSuccess)
        syncA.syncNow(userId)
        syncB.syncNow(userId)
        val sharedOnB = syncB.observeDocument(sharedDoc.id).first()!!
        syncB.ensurePdfDownloaded(sharedOnB).getOrThrow()

        // Option 1: Delete locally on Device A -> removes local copy on Device A, keeps Drive & Device B intact
        syncA.deleteDocumentLocally(syncA.observeDocument(sharedDoc.id).first()!!)
        assertFalse(pdf1.exists())
        val sharedOnAAfterLocal = syncA.observeDocument(sharedDoc.id).first()!!
        assertEquals(DownloadState.CLOUD_ONLY, sharedOnAAfterLocal.downloadState)
        assertEquals(null, sharedOnAAfterLocal.localFilePath)

        // Device B still has the document and file; Device A can even re-download it from Drive when clicked
        assertEquals(1, syncB.observeDocuments(userId).first().size)
        assertTrue(syncA.ensurePdfDownloaded(sharedOnAAfterLocal).isSuccess)

        // Local-only un-uploaded PDF deleted locally disappears from this device only
        val pdf2 = writeSamplePdfFile(tempDirA, "local_scratch.pdf", "Local Scratch")
        val localDoc = (syncA.registerImportedPdf(
            userId, "Local Scratch", "sha256_local_del_2", pdf2.length(), 5, pdf2, null, null
        ) as ImportPdfOutcome.Imported).document
        syncA.deleteDocumentLocally(localDoc)
        assertFalse(pdf2.exists())
        assertTrue(syncA.observeDocuments(userId).first().none { it.id == localDoc.id })

        // Option 2: Delete everywhere on Device A -> deletes Drive file and removes sharedDoc from Device B
        syncA.deleteDocument(syncA.observeDocument(sharedDoc.id).first()!!)
        syncA.syncNow(userId)
        syncB.syncNow(userId)
        assertTrue(syncA.observeDocuments(userId).first().none { it.id == sharedDoc.id })
        assertTrue(syncB.observeDocuments(userId).first().none { it.id == sharedDoc.id })
        assertTrue(cloudDrive.downloadPdf(sharedOnB.driveFileId!!, File(tempDirB, "verify_deleted.pdf")).isFailure)
    }

    @Test
    fun `scenario 29 - Non-downloaded PDFs sync and retain cover thumbnailBase64 across devices`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)

        val pdfA = writeSamplePdfFile(tempDirA, "cover_thumb.pdf", "Cover Thumb PDF")
        val sampleThumbB64 = "dGh1bWJuYWlsX2pwZWdfYnl0ZXM="
        val doc = (syncA.registerImportedPdf(
            userId = userId,
            title = "Cover Thumb PDF",
            contentHash = "sha256_cover_thumb_29",
            fileSizeBytes = pdfA.length(),
            pageCount = 12,
            localFile = pdfA,
            thumbnailPath = null,
            folderId = null,
            thumbnailBase64 = sampleThumbB64
        ) as ImportPdfOutcome.Imported).document

        assertTrue(syncA.uploadDocumentToDrive(doc.id).isSuccess)
        syncA.syncNow(userId)
        syncB.syncNow(userId)

        val docOnB = syncB.observeDocument(doc.id).first()!!
        assertEquals(DownloadState.CLOUD_ONLY, docOnB.downloadState)
        assertEquals(null, docOnB.localFilePath)
        assertEquals(sampleThumbB64, docOnB.thumbnailBase64)

        // Deleting locally on Device A retains Drive entry and thumbnailBase64
        syncA.deleteDocumentLocally(syncA.observeDocument(doc.id).first()!!)
        val docOnAAfterLocalDelete = syncA.observeDocument(doc.id).first()!!
        assertEquals(DownloadState.CLOUD_ONLY, docOnAAfterLocalDelete.downloadState)
        assertEquals(sampleThumbB64, docOnAAfterLocalDelete.thumbnailBase64)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `scenario 30 - Remote unuploaded files on Other Devices cannot be deleted from non-owning device`() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            val syncA = createCoordinator(dbA, tempDirA)
            val syncB = createCoordinator(dbB, tempDirB)
            val vmStoreA = androidx.lifecycle.ViewModelStore()
            val vmStoreB = androidx.lifecycle.ViewModelStore()
            val vmA = com.example.viewmodel.LibraryViewModel(userId, syncA, PdfDocumentManager(context))
            val vmB = com.example.viewmodel.LibraryViewModel(userId, syncB, PdfDocumentManager(context))
            vmStoreA.put("lib_a_30", vmA)
            vmStoreB.put("lib_b_30", vmB)
            try {
                val pdfA = writeSamplePdfFile(tempDirA, "device_a_only.pdf", "Device A Only")
                val doc = (syncA.registerImportedPdf(
                    userId, "Device A Only", "sha256_device_a_only_30", pdfA.length(), 8, pdfA, null, null
                ) as ImportPdfOutcome.Imported).document
                syncA.syncNow(userId)
                syncB.syncNow(userId)

                val docOnB = syncB.observeDocument(doc.id).first()!!
                assertTrue(docOnB.localFilePath.isNullOrBlank() && docOnB.driveFileId.isNullOrBlank())

                // Attempting to delete from Device B should be ignored
                vmB.deleteDocument(docOnB)
                vmB.deleteDocumentLocally(docOnB)
                syncB.syncNow(userId)
                syncA.syncNow(userId)

                assertTrue(syncB.observeDocuments(userId).first().any { it.id == doc.id })
                assertTrue(syncA.observeDocuments(userId).first().any { it.id == doc.id })
                assertTrue(pdfA.exists())

                // Owning Device A can still delete its own local file
                vmA.deleteDocument(syncA.observeDocument(doc.id).first()!!)
                syncA.observeDocuments(userId).first { docs -> docs.none { it.id == doc.id } }
                syncA.syncNow(userId)
                syncB.syncNow(userId)
                assertTrue(syncA.observeDocuments(userId).first().none { it.id == doc.id })
                assertTrue(syncB.observeDocuments(userId).first().none { it.id == doc.id })
            } finally {
                vmStoreA.clear()
                vmStoreB.clear()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `scenario 31 - Unopened local PDF stays out of All tab and cloud until opened, appears in Local Files`() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            val syncA = createCoordinator(dbA, tempDirA)
            val syncB = createCoordinator(dbB, tempDirB)
            val vmStoreA = androidx.lifecycle.ViewModelStore()
            val vmA = com.example.viewmodel.LibraryViewModel(userId, syncA, PdfDocumentManager(context))
            vmStoreA.put("lib_a_31", vmA)
            try {
                val pdfA = writeSamplePdfFile(tempDirA, "unopened_local.pdf", "Unopened Local")
                val doc = (syncA.registerImportedPdf(
                    userId = userId,
                    title = "Unopened Local",
                    contentHash = "sha256_unopened_local_31",
                    fileSizeBytes = pdfA.length(),
                    pageCount = 6,
                    localFile = pdfA,
                    thumbnailPath = null,
                    folderId = null,
                    markOpened = false
                ) as ImportPdfOutcome.Imported).document

                syncA.syncNow(userId)
                syncB.syncNow(userId)

                // Hidden from ALL tab and not uploaded to Firestore/Device B while unopened
                vmA.setFilterOption(com.example.viewmodel.LibraryFilterOption.ALL)
                assertTrue(vmA.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.ALL }.documents.none { it.id == doc.id })
                assertTrue(syncB.observeDocuments(userId).first().none { it.id == doc.id })

                // Imported Room records are excluded from LOCAL_FILES (reserved for unopened scanned device PDFs)
                vmA.setFilterOption(com.example.viewmodel.LibraryFilterOption.LOCAL_FILES)
                assertTrue(vmA.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.LOCAL_FILES }.documents.none { it.id == doc.id })

                // Opening the document promotes hasOpened = true, brings it to ALL, and syncs metadata
                syncA.markDocumentOpened(doc.id)
                syncA.syncNow(userId)
                syncB.syncNow(userId)

                vmA.setFilterOption(com.example.viewmodel.LibraryFilterOption.ALL)
                assertTrue(vmA.uiState.first { it.filterOption == com.example.viewmodel.LibraryFilterOption.ALL && it.documents.any { d -> d.id == doc.id } }.documents.any { it.id == doc.id })
                assertTrue(syncB.observeDocuments(userId).first().any { it.id == doc.id })
            } finally {
                vmStoreA.clear()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `scenario 32 - Viewing settings are isolated per PDF and device by default while highlights and page progress sync`() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            val syncA = createCoordinator(dbA, tempDirA)
            val syncB = createCoordinator(dbB, tempDirB)
            val pdfManager = PdfDocumentManager(context)

            val pdf1 = writeSamplePdfFile(tempDirA, "doc1.pdf", "Doc One")
            val pdf2 = writeSamplePdfFile(tempDirA, "doc2.pdf", "Doc Two")
            val doc1 = (syncA.registerImportedPdf(
                userId, "Doc One", "sha256_iso_doc1_32", pdf1.length(), 15, pdf1, null, null
            ) as ImportPdfOutcome.Imported).document
            val doc2 = (syncA.registerImportedPdf(
                userId, "Doc Two", "sha256_iso_doc2_32", pdf2.length(), 15, pdf2, null, null
            ) as ImportPdfOutcome.Imported).document

            syncA.uploadDocumentToDrive(doc1.id)
            syncA.syncNow(userId)
            syncB.syncNow(userId)

            val vmStore = androidx.lifecycle.ViewModelStore()
            val vm1 = ReaderViewModel(userId, doc1.id, syncA, pdfManager)
            val vm2 = ReaderViewModel(userId, doc2.id, syncA, pdfManager)
            vmStore.put("vm1_32", vm1)
            vmStore.put("vm2_32", vm2)
            try {
                vm1.uiState.first { it.document != null }
                vm2.uiState.first { it.document != null }

                // Changing page bar, tools bar, scroll mode, zoom, rotation, and color mode on doc1 stays isolated from doc2
                vm1.togglePageBar()
                vm1.toggleToolsBar()
                vm1.setColorMode(ReaderColorMode.WARM)
                vm1.toggleScrollMode()
                vm1.updateZoomScale(2.5f)
                vm1.rotatePages()
                syncA.updatePageProgressOnly(doc1.id, 6)

                val state1 = vm1.uiState.first { !it.isPageBarEnabled && !it.isToolsBarEnabled && it.rotationDegrees == 90 }
                assertEquals(ReaderColorMode.WARM, state1.colorMode)
                assertEquals(ScrollMode.HORIZONTAL_PAGER, state1.scrollMode)
                assertEquals(2.5f, state1.zoomScale, 0.01f)
                assertEquals(90, state1.rotationDegrees)

                // doc2 retains its independent defaults
                val state2 = vm2.uiState.first()
                assertTrue(state2.isPageBarEnabled)
                assertTrue(state2.isToolsBarEnabled)
                assertEquals(ReaderColorMode.DAY, state2.colorMode)
                assertEquals(ScrollMode.VERTICAL_CONTINUOUS, state2.scrollMode)
                assertEquals(1.0f, state2.zoomScale, 0.01f)
                assertEquals(0, state2.rotationDegrees)

                // Highlights still sync to Device B and page progress updates, while viewing settings do not leak to Device B
                vm1.addFreehandStroke(2, listOf(NormPoint(0.1f, 0.2f), NormPoint(0.5f, 0.2f)), isHighlighter = true)
                syncA.observeAnnotations(userId, doc1.id).first { it.size == 1 }
                syncA.syncNow(userId)
                syncB.syncNow(userId)
                syncB.pullDocumentDetails(userId, doc1.id)

                val remoteDoc1OnB = syncB.observeDocument(doc1.id).first()!!
                assertEquals(6, remoteDoc1OnB.lastReadPage)
                assertEquals(ScrollMode.VERTICAL_CONTINUOUS, remoteDoc1OnB.scrollMode)
                assertEquals(1.0f, remoteDoc1OnB.lastZoomScale, 0.01f)
                assertEquals(0, remoteDoc1OnB.rotationDegrees)
                assertEquals(1, syncB.observeAnnotations(userId, doc1.id).first().size)
            } finally {
                vmStore.clear()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `scenario 33 - Sticky note images sync, translated preserves shape size, filter tab order swapped, remove vs delete honors source file, and sync phase settles`() = runBlocking {
        val deletedSourceUris = mutableListOf<String?>()
        val syncA = createCoordinator(
            dbA,
            tempDirA,
            sourceDeleteHandler = { uri ->
                deletedSourceUris += uri
                SourceDeleteResult.DELETED
            }
        )
        val syncB = createCoordinator(dbB, tempDirB)

        // 1. Sticky note image payload codec round-trip
        val originalPayload = AnnotationPayload(
            bounds = NormRect(0.25f, 0.4f, 0.30f, 0.45f),
            images = listOf("aGVsbG8=", "d29ybGQ=")
        )
        val decodedPayload = AnnotationPayloadCodec.decode(AnnotationPayloadCodec.encode(originalPayload))
        assertEquals(listOf("aGVsbG8=", "d29ybGQ="), decodedPayload.images)
        assertEquals(0.25f, decodedPayload.bounds!!.left, 0.001f)

        // 2. Uniform translation clamping preserves bounding box width & height at page edges
        val arrow = AnnotationPayload(
            start = NormPoint(0.70f, 0.80f),
            end = NormPoint(0.90f, 0.90f)
        )
        val shifted = arrow.translated(dx = 0.50f, dy = 0.50f)
        assertEquals(0.20f, shifted.end!!.x - shifted.start!!.x, 0.001f)
        assertEquals(0.10f, shifted.end.y - shifted.start.y, 0.001f)

        // 3. LOCAL_UNUPLOADED ("Local Only") and LOCAL_FILES ("Local Files") positions are swapped
        val tabs = com.example.viewmodel.LibraryFilterOption.entries
        assertEquals(1, tabs.indexOf(com.example.viewmodel.LibraryFilterOption.LOCAL_UNUPLOADED))
        assertEquals(3, tabs.indexOf(com.example.viewmodel.LibraryFilterOption.LOCAL_FILES))

        // 4. Sync sticky note with images across devices
        val pdf1 = writeSamplePdfFile(tempDirA, "notes_img.pdf", "Notes Img")
        val doc1 = (syncA.registerImportedPdf(
            userId = userId,
            title = "Notes Img",
            contentHash = "sha256_notes_img_33",
            fileSizeBytes = pdf1.length(),
            pageCount = 4,
            localFile = pdf1,
            thumbnailPath = null,
            folderId = null,
            sourceUri = "content://com.example.docs/1",
            sourceLocation = "Downloads/notes_img.pdf"
        ) as ImportPdfOutcome.Imported).document

        syncA.saveAnnotation(
            PdfAnnotation(
                id = "note_img_33",
                documentId = doc1.id,
                userId = userId,
                pageIndex = 0,
                type = AnnotationType.STICKY_NOTE,
                colorArgb = 0xFFFFD54FL,
                strokeWidthNorm = 0.004f,
                opacity = 1.0f,
                payload = originalPayload,
                textContent = "Diagram reference"
            )
        )
        syncA.syncNow(userId)
        val remoteNotes33 = cloudRemote.annotationsFor(doc1.id)
        assertEquals(1, remoteNotes33.size)
        assertTrue(remoteNotes33.first().payload.images.all { it.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX) })
        assertTrue(AnnotationPayloadCodec.encode(remoteNotes33.first().payload).length < 512)

        PdfDocumentManager.stickyImagesDir(context).listFiles()?.forEach { it.delete() }
        syncB.syncNow(userId)
        syncB.pullDocumentDetails(userId, doc1.id)
        val syncedNotes = syncB.observeAnnotations(userId, doc1.id).first()
        assertEquals(1, syncedNotes.size)
        assertTrue(syncedNotes.first().payload.images.all { it.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX) })
        assertEquals(
            listOf("aGVsbG8=", "d29ybGQ="),
            syncedNotes.first().payload.images.mapNotNull { PdfDocumentManager.readStickyImageBase64(context, it) }
        )
        assertEquals("Diagram reference", syncedNotes.first().textContent)

        // 5. Remove from app preserves original source file; delete from device calls sourceDeleteHandler
        syncA.removeDocumentFromAppLocally(syncA.observeDocument(doc1.id).first()!!)
        assertTrue(deletedSourceUris.isEmpty())

        val pdf2 = writeSamplePdfFile(tempDirA, "delete_me.pdf", "Delete Me")
        val doc2 = (syncA.registerImportedPdf(
            userId = userId,
            title = "Delete Me",
            contentHash = "sha256_delete_me_33",
            fileSizeBytes = pdf2.length(),
            pageCount = 2,
            localFile = pdf2,
            thumbnailPath = null,
            folderId = null,
            sourceUri = "content://com.example.docs/2",
            sourceLocation = "Downloads/delete_me.pdf"
        ) as ImportPdfOutcome.Imported).document
        val deleteResult = syncA.deleteDocumentFromDevice(doc2)
        assertEquals(SourceDeleteResult.DELETED, deleteResult)
        assertEquals(listOf("content://com.example.docs/2"), deletedSourceUris)
        assertFalse(pdf2.exists())

        // 6. DriveAuthRequiredException during upload must never leave sync phase stuck on SYNCING
        val pdf3 = writeSamplePdfFile(tempDirA, "auth_fail.pdf", "Auth Fail")
        val failingDrive = object : CloudFileStorageProvider by cloudDrive {
            override suspend fun uploadPdf(
                localFile: File,
                remoteName: String,
                contentHash: String,
                existingRemoteFileId: String?
            ): Result<String> = Result.failure(DriveAuthRequiredException("Token expired"))
        }
        val syncAuthFail = createCoordinator(dbA, tempDirA, drive = failingDrive)
        val doc3 = (syncAuthFail.registerImportedPdf(
            userId = userId,
            title = "Auth Fail",
            contentHash = "sha256_auth_fail_33",
            fileSizeBytes = pdf3.length(),
            pageCount = 2,
            localFile = pdf3,
            thumbnailPath = null,
            folderId = null
        ) as ImportPdfOutcome.Imported).document
        cloudDrive.authorized = true
        val res = syncAuthFail.uploadDocumentToDrive(doc3.id)
        assertTrue(res.isFailure)
        assertFalse(syncAuthFail.syncStatus.value.phase == SyncPhase.SYNCING)
    }

    @Test
    fun `scenario 34 - Sticky note image encoding works, 6 large images chunk-sync cleanly, local remove hides everywhere keeping source, and cloud remove preserves Drive`() = runBlocking {
        val deletedSources = mutableListOf<String?>()
        val syncA = createCoordinator(
            dbA,
            tempDirA,
            sourceDeleteHandler = { uri ->
                deletedSources += uri
                SourceDeleteResult.DELETED
            }
        )
        val syncB = createCoordinator(dbB, tempDirB)

        // 1. encodeStickyNoteImage handles a real bitmap file URI (no false-null inJustDecodeBounds failure)
        val imgFile = File(tempDirA, "sample_note_photo.png")
        val bmp = android.graphics.Bitmap.createBitmap(120, 90, android.graphics.Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.CYAN)
        imgFile.outputStream().use { out ->
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        val pdfManager = PdfDocumentManager(context)
        val encodedRes = pdfManager.encodeStickyNoteImage(android.net.Uri.fromFile(imgFile))
        assertTrue("Expected encodeStickyNoteImage success, got: ${encodedRes.exceptionOrNull()}", encodedRes.isSuccess)
        assertTrue(encodedRes.getOrThrow().isNotBlank())

        // 2. Unlimited sticky note images (6 x 70 KB = 420 KB > 300 KB Firestore limit) chunk-sync to Device B
        val pdfNotes = writeSamplePdfFile(tempDirA, "many_images.pdf", "Many Images")
        val notesDoc = (syncA.registerImportedPdf(
            userId, "Many Images", "sha256_many_images_34", pdfNotes.length(), 3, pdfNotes, null, null
        ) as ImportPdfOutcome.Imported).document
        val sixImages = (0 until 6).map { i ->
            val raw = ByteArray(50_000) { b -> ((b + i * 31) and 0xFF).toByte() }
            android.util.Base64.encodeToString(raw, android.util.Base64.NO_WRAP)
        }
        syncA.saveAnnotation(
            PdfAnnotation(
                id = "sticky_unlimited_34",
                documentId = notesDoc.id,
                userId = userId,
                pageIndex = 0,
                type = AnnotationType.STICKY_NOTE,
                colorArgb = 0xFFFFD54FL,
                strokeWidthNorm = 0.004f,
                opacity = 1.0f,
                payload = AnnotationPayload(bounds = NormRect(0.2f, 0.2f, 0.245f, 0.245f), images = sixImages),
                textContent = "Six diagrams"
            )
        )
        val stickyCountBefore34 = cloudDrive.uploadedStickyImageCount()
        syncA.syncNow(userId)
        // Verify images are uploaded ONLY to Drive and Firestore holds only compact driveimg: refs in a single doc
        assertEquals(stickyCountBefore34 + 6, cloudDrive.uploadedStickyImageCount())
        val remoteAnns = cloudRemote.annotationsFor(notesDoc.id)
        assertEquals(1, remoteAnns.size)
        assertEquals(6, remoteAnns.first().payload.images.size)
        assertTrue(remoteAnns.first().payload.images.all { it.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX) })
        val encodedLen = AnnotationPayloadCodec.encode(remoteAnns.first().payload).length
        assertTrue("Firestore annotation payloadJson unexpectedly large: $encodedLen", encodedLen < 2_048)

        // Wipe local sticky image cache to verify Device B actually downloads all 6 images from Google Drive
        PdfDocumentManager.stickyImagesDir(context).listFiles()?.forEach { it.delete() }
        syncB.syncNow(userId)
        syncB.pullDocumentDetails(userId, notesDoc.id)
        val notesOnB = syncB.observeAnnotations(userId, notesDoc.id).first()
        assertEquals(1, notesOnB.size)
        val restoredImages = notesOnB.first().payload.images.mapNotNull {
            PdfDocumentManager.readStickyImageBase64(context, it)
        }
        assertEquals(sixImages, restoredImages)

        // 3. Local offline file: remove hides from BOTH Device A and Device B without deleting original device file
        val localPdf1 = writeSamplePdfFile(tempDirA, "local_remove.pdf", "Local Remove")
        val localDoc1 = (syncA.registerImportedPdf(
            userId, "Local Remove", "sha256_local_remove_34", localPdf1.length(), 4, localPdf1, null, null,
            sourceUri = "content://docs/local_remove"
        ) as ImportPdfOutcome.Imported).document
        syncA.syncNow(userId)
        syncB.syncNow(userId)
        assertTrue(syncB.observeDocuments(userId).first().any { it.id == localDoc1.id })

        syncA.removeDocumentFromAppLocally(localDoc1)
        syncA.syncNow(userId)
        syncB.syncNow(userId)
        assertFalse(localPdf1.exists())
        assertTrue(deletedSources.isEmpty())
        assertTrue(syncA.observeDocuments(userId).first().none { it.id == localDoc1.id })
        assertTrue(syncB.observeDocuments(userId).first().none { it.id == localDoc1.id })

        // 4. Local offline file: delete hides from BOTH Device A and Device B AND deletes original device file
        val localPdf2 = writeSamplePdfFile(tempDirA, "local_delete.pdf", "Local Delete")
        val localDoc2 = (syncA.registerImportedPdf(
            userId, "Local Delete", "sha256_local_delete_34", localPdf2.length(), 4, localPdf2, null, null,
            sourceUri = "content://docs/local_delete"
        ) as ImportPdfOutcome.Imported).document
        syncA.syncNow(userId)
        syncB.syncNow(userId)
        assertEquals(SourceDeleteResult.DELETED, syncA.deleteDocumentFromDevice(localDoc2))
        syncA.syncNow(userId)
        syncB.syncNow(userId)
        assertEquals(listOf("content://docs/local_delete"), deletedSources)
        assertTrue(syncA.observeDocuments(userId).first().none { it.id == localDoc2.id })
        assertTrue(syncB.observeDocuments(userId).first().none { it.id == localDoc2.id })

        // 5. Cloud-synced file: remove from this device hides on Device A & deletes local copy, keeps Device B & Drive
        val cloudPdf1 = writeSamplePdfFile(tempDirA, "cloud_local_rm.pdf", "Cloud Local Rm")
        val cloudDoc1 = (syncA.registerImportedPdf(
            userId, "Cloud Local Rm", "sha256_cloud_local_rm_34", cloudPdf1.length(), 6, cloudPdf1, null, null
        ) as ImportPdfOutcome.Imported).document
        assertTrue(syncA.uploadDocumentToDrive(cloudDoc1.id).isSuccess)
        syncA.syncNow(userId)
        syncB.syncNow(userId)
        val cloudDoc1OnB = syncB.observeDocument(cloudDoc1.id).first()!!
        val offlineCopyB1 = syncB.ensurePdfDownloaded(cloudDoc1OnB).getOrThrow()

        syncA.removeDocumentFromAppLocally(syncA.observeDocument(cloudDoc1.id).first()!!)
        syncA.syncNow(userId)
        assertFalse(cloudPdf1.exists())
        assertTrue(syncA.observeDocuments(userId).first().none { it.id == cloudDoc1.id })
        assertTrue(syncB.observeDocuments(userId).first().any { it.id == cloudDoc1.id })
        assertTrue(offlineCopyB1.exists())
        assertTrue(cloudDrive.downloadPdf(cloudDoc1OnB.driveFileId!!, File(tempDirB, "check_drive_1.pdf")).isSuccess)

        // 6. Cloud-synced file: remove from ALL devices hides & deletes offline copies on A & B, but KEEPS Google Drive file
        syncB.removeDocumentFromAppEverywhere(syncB.observeDocument(cloudDoc1.id).first()!!)
        syncB.syncNow(userId)
        syncA.syncNow(userId)
        assertFalse(offlineCopyB1.exists())
        assertTrue(syncA.observeDocuments(userId).first().none { it.id == cloudDoc1.id })
        assertTrue(syncB.observeDocuments(userId).first().none { it.id == cloudDoc1.id })
        assertTrue(
            "Expected Google Drive copy to remain intact after Remove From All Devices",
            cloudDrive.downloadPdf(cloudDoc1OnB.driveFileId!!, File(tempDirB, "check_drive_2.pdf")).isSuccess
        )
    }

    @Test
    fun `scenario 35 - cloud only surfaces removed drive docs until permanently deleted and local whiteboard persists per pdf`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
        val pdfFile = File(tempDirA, "cloud_only_35.pdf").apply {
            writeBytes(ByteArray(2048) { (it % 251).toByte() })
        }
        val imported = (syncA.registerImportedPdf(
            userId, "Cloud Only 35", "sha256_cloud_only_35", pdfFile.length(), 4, pdfFile, null, null
        ) as ImportPdfOutcome.Imported).document
        assertTrue(syncA.uploadDocumentToDrive(imported.id).isSuccess)
        syncA.syncNow(userId)
        syncB.syncNow(userId)

        val uploaded = syncA.observeDocument(imported.id).first()!!
        val driveId = uploaded.driveFileId!!

        // Removed locally on Device A -> hidden from All, still present in Cloud Only
        syncA.removeDocumentFromAppLocally(uploaded)
        assertTrue(syncA.observeDocuments(userId).first().none { it.id == imported.id })
        assertTrue(syncA.observeAllCloudBackedDocuments(userId).first().any { it.id == imported.id })

        // Removed from all devices (keep Drive) -> hidden from All on A & B, still visible in Cloud Only on both
        syncB.removeDocumentFromAppEverywhere(syncB.observeDocument(imported.id).first()!!)
        syncB.syncNow(userId)
        syncA.syncNow(userId)
        assertTrue(syncA.observeDocuments(userId).first().none { it.id == imported.id })
        assertTrue(syncB.observeDocuments(userId).first().none { it.id == imported.id })
        assertTrue(syncA.observeAllCloudBackedDocuments(userId).first().any { it.id == imported.id })
        assertTrue(syncB.observeAllCloudBackedDocuments(userId).first().any { it.id == imported.id })

        // Restore back to library on A -> reappears across devices
        syncA.restoreCloudDocument(imported.id)
        syncA.syncNow(userId)
        syncB.syncNow(userId)
        assertTrue(syncA.observeDocuments(userId).first().any { it.id == imported.id })
        assertTrue(syncB.observeDocuments(userId).first().any { it.id == imported.id })

        // Permanent deletion clears driveFileId, deletes blob from Drive, and removes from Cloud Only everywhere
        syncA.deleteDocument(syncA.observeDocument(imported.id).first()!!)
        syncA.syncNow(userId)
        syncB.syncNow(userId)
        assertTrue(syncA.observeAllCloudBackedDocuments(userId).first().none { it.id == imported.id })
        assertTrue(syncB.observeAllCloudBackedDocuments(userId).first().none { it.id == imported.id })
        assertFalse(cloudDrive.downloadPdf(driveId, File(tempDirB, "should_be_gone_35.pdf")).isSuccess)

        // Local rough whiteboard persists strictly per PDF ID with background, lock, zoom/pan, and strokes
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val stroke = WhiteboardStroke(
            id = "s1",
            colorArgb = 0xFF2563EBL,
            widthWorld = 4.5f,
            points = listOf(10f to 20f, 35f to 50f)
        )
        val savedA = WhiteboardSnapshot(
            bgPreset = WhiteboardBgPreset.WARM,
            isLocked = true,
            hasCustomFrame = true,
            xDp = 120f,
            yDp = 180f,
            widthDp = 280f,
            heightDp = 300f,
            panX = -42f,
            panY = 64f,
            zoom = 1.75f,
            penColorArgb = 0xFF2563EBL,
            penWidthWorld = 4.5f,
            strokes = listOf(stroke)
        )
        LocalWhiteboardStore.save(appContext, "wb_doc_alpha", savedA)
        val loadedA = LocalWhiteboardStore.load(appContext, "wb_doc_alpha")
        val loadedB = LocalWhiteboardStore.load(appContext, "wb_doc_beta")
        assertEquals(WhiteboardBgPreset.WARM, loadedA.bgPreset)
        assertTrue(loadedA.isLocked)
        assertEquals(1.75f, loadedA.zoom, 0.001f)
        assertEquals(-42f, loadedA.panX, 0.001f)
        assertEquals(1, loadedA.strokes.size)
        assertEquals(2, loadedA.strokes.first().points.size)
        assertEquals(WhiteboardBgPreset.DAY, loadedB.bgPreset)
        assertTrue(loadedB.strokes.isEmpty())

        // Off-screen clamping allows dragging partially outside while keeping recoverable grab margin visible
        val clampedLeft = clampWhiteboardPositionPx(
            rawX = -500f, rawY = 200f,
            boardW = 300f, boardH = 300f,
            containerW = 1000f, containerH = 1800f,
            minVisibleX = 64f, minVisibleY = 48f
        )
        assertEquals(-236f, clampedLeft.x, 0.01f)
        assertTrue(clampedLeft.x + 300f >= 64f)

        val clampedRightTop = clampWhiteboardPositionPx(
            rawX = 1400f, rawY = -120f,
            boardW = 300f, boardH = 300f,
            containerW = 1000f, containerH = 1800f,
            minVisibleX = 64f, minVisibleY = 48f
        )
        assertEquals(936f, clampedRightTop.x, 0.01f)
        assertEquals(0f, clampedRightTop.y, 0.01f)
    }

    @Test
    fun `scenario 36 - sticky note images preserve exact original bytes and large single image syncs losslessly across parts`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
        val pdfManager = PdfDocumentManager(context)

        // 1. encodeStickyNoteImage preserves exact PNG bytes with zero resize or re-compression
        val origFile = File(tempDirA, "lossless_diagram_36.png")
        val bmp = android.graphics.Bitmap.createBitmap(240, 160, android.graphics.Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.MAGENTA)
        origFile.outputStream().use { out ->
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        val expectedOrigBytes = origFile.readBytes()
        val storedRef = pdfManager.encodeStickyNoteImage(android.net.Uri.fromFile(origFile)).getOrThrow()
        assertTrue(storedRef.startsWith(PdfDocumentManager.STICKY_IMAGE_REF_PREFIX))
        val storedBase64 = PdfDocumentManager.readStickyImageBase64(context, storedRef)!!
        org.junit.Assert.assertArrayEquals(expectedOrigBytes, android.util.Base64.decode(storedBase64, android.util.Base64.NO_WRAP))

        // 2. When Google Drive is disconnected, sticky note image is kept locally and NOT pushed to Firestore
        val pdfFile = writeSamplePdfFile(tempDirA, "lossless_sync_36.pdf", "Lossless 36")
        val doc = (syncA.registerImportedPdf(
            userId, "Lossless 36", "sha256_lossless_36", pdfFile.length(), 2, pdfFile, null, null
        ) as ImportPdfOutcome.Imported).document
        val largeRaw = ByteArray(600_000) { i -> ((i * 73 + 19) and 0xFF).toByte() }
        val smallRaw = ByteArray(12_000) { i -> ((i * 17 + 5) and 0xFF).toByte() }
        val largeB64 = android.util.Base64.encodeToString(largeRaw, android.util.Base64.NO_WRAP)
        val smallB64 = android.util.Base64.encodeToString(smallRaw, android.util.Base64.NO_WRAP)

        cloudDrive.authorized = false
        syncA.saveAnnotation(
            PdfAnnotation(
                id = "sticky_lossless_36",
                documentId = doc.id,
                userId = userId,
                pageIndex = 0,
                type = AnnotationType.STICKY_NOTE,
                colorArgb = 0xFFFFD54FL,
                strokeWidthNorm = 0.004f,
                opacity = 1.0f,
                payload = AnnotationPayload(bounds = NormRect(0.1f, 0.1f, 0.15f, 0.15f), images = listOf(largeB64, smallB64)),
                textContent = "Full resolution diagram"
            )
        )
        syncA.syncNow(userId)
        assertTrue("Expected zero image annotations in Firestore while Drive unauthorized", cloudRemote.annotationsFor(doc.id).isEmpty())

        // Reconnect Google Drive -> images upload to Drive only and Firestore receives compact driveimg: refs
        cloudDrive.authorized = true
        syncA.syncNow(userId)

        val remoteAnns = cloudRemote.annotationsFor(doc.id)
        assertEquals(1, remoteAnns.size)
        assertEquals(2, remoteAnns.first().payload.images.size)
        assertTrue(remoteAnns.first().payload.images.all { it.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX) })
        val remoteLen = AnnotationPayloadCodec.encode(remoteAnns.first().payload).length
        assertTrue("Firestore annotation must only hold Drive references, not image bytes (len=$remoteLen)", remoteLen < 1_024)

        // Clear local cache to verify Device B downloads exact lossless bytes from Drive
        PdfDocumentManager.stickyImagesDir(context).listFiles()?.forEach { it.delete() }
        syncB.syncNow(userId)
        syncB.pullDocumentDetails(userId, doc.id)
        val syncedNotes = syncB.observeAnnotations(userId, doc.id).first()
        assertEquals(1, syncedNotes.size)
        val restored = syncedNotes.first().payload.images.mapNotNull {
            PdfDocumentManager.readStickyImageBase64(context, it)
        }
        assertEquals(2, restored.size)
        assertEquals(largeB64, restored[0])
        assertEquals(smallB64, restored[1])
    }

    @Test
    fun `scenario 37 - deleteDocumentFromDriveOnly deletes Drive blob while keeping local copies on devices`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)

        val pdfFile = writeSamplePdfFile(tempDirA, "drive_only_del_37.pdf", "Drive Only 37")
        val imported = (syncA.registerImportedPdf(
            userId, "Drive Only 37", "sha256_drive_only_del_37", pdfFile.length(), 3, pdfFile, null, null
        ) as ImportPdfOutcome.Imported).document
        assertTrue(syncA.uploadDocumentToDrive(imported.id).isSuccess)
        syncA.syncNow(userId)
        syncB.syncNow(userId)

        val onB = syncB.observeDocument(imported.id).first()!!
        val driveId = onB.driveFileId!!
        val offlineCopyB = syncB.ensurePdfDownloaded(onB).getOrThrow()
        assertTrue(pdfFile.exists())
        assertTrue(offlineCopyB.exists())

        syncA.deleteDocumentFromDriveOnly(syncA.observeDocument(imported.id).first()!!)
        syncA.syncNow(userId)
        syncB.syncNow(userId)

        // Drive copy is deleted and no longer listed in Cloud Only
        assertFalse(cloudDrive.downloadPdf(driveId, File(tempDirA, "check_deleted_37.pdf")).isSuccess)
        assertTrue(syncA.observeAllCloudBackedDocuments(userId).first().none { it.id == imported.id })
        assertTrue(syncB.observeAllCloudBackedDocuments(userId).first().none { it.id == imported.id })

        // Local copies and library entries remain intact as LOCAL_ONLY on both A and B
        val afterA = syncA.observeDocument(imported.id).first()!!
        val afterB = syncB.observeDocument(imported.id).first()!!
        assertFalse(afterA.deleted)
        assertFalse(afterB.deleted)
        org.junit.Assert.assertNull(afterA.driveFileId)
        org.junit.Assert.assertNull(afterB.driveFileId)
        assertEquals(DownloadState.LOCAL_ONLY, afterA.downloadState)
        assertEquals(DownloadState.LOCAL_ONLY, afterB.downloadState)
        assertTrue(pdfFile.exists())
        assertTrue(offlineCopyB.exists())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `scenario 38 - resizable text and sticky annotations, per-doc sync status, folder stats, multi-import, and linked local files retention`() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            // 1. AnnotationPayloadCodec fontSizeNorm round-trip
            val rawTextPayload = AnnotationPayload(
                bounds = NormRect(0.15f, 0.2f, 0.45f, 0.28f),
                fontSizeNorm = 0.048f
            )
            val decodedTextPayload = AnnotationPayloadCodec.decode(AnnotationPayloadCodec.encode(rawTextPayload))
            assertEquals(0.048f, decodedTextPayload.fontSizeNorm!!, 0.0005f)

            val syncA = createCoordinator(dbA, tempDirA)
            val pdf1 = writeSamplePdfFile(tempDirA, "doc_one_38.pdf", "Doc One 38")
            val pdf2 = writeSamplePdfFile(tempDirA, "doc_two_38.pdf", "Doc Two 38")

            val rootFolder = syncA.createFolder(userId, "Physics", parentFolderId = null)
            val childFolder = syncA.createFolder(userId, "Mechanics", parentFolderId = rootFolder.id)

            val doc1 = (syncA.registerImportedPdf(
                userId = userId,
                title = "Doc One 38",
                contentHash = "sha256_38_1",
                fileSizeBytes = pdf1.length(),
                pageCount = 5,
                localFile = pdf1,
                thumbnailPath = null,
                folderId = rootFolder.id,
                sourceUri = "content://linked/doc_one_38.pdf"
            ) as ImportPdfOutcome.Imported).document

            val doc2 = (syncA.registerImportedPdf(
                userId = userId,
                title = "Doc Two 38",
                contentHash = "sha256_38_2",
                fileSizeBytes = pdf2.length(),
                pageCount = 3,
                localFile = pdf2,
                thumbnailPath = null,
                folderId = childFolder.id,
                sourceUri = "content://unlinked/doc_two_38.pdf"
            ) as ImportPdfOutcome.Imported).document

            // Upload doc1 to Drive so doc1 is cloud-synced while doc2 stays local-only
            assertTrue(syncA.uploadDocumentToDrive(doc1.id).isSuccess)
            syncA.syncNow(userId)

            var scannedItems = listOf(
                com.example.pdf.DeviceLocalPdf(
                    uriString = "content://linked/doc_one_38.pdf",
                    title = "Doc One 38",
                    fileSizeBytes = pdf1.length(),
                    thumbnailPath = null,
                    modifiedMs = 2000L,
                    sourceLabel = "LinkedFolder",
                    fromLinkedFolder = true
                ),
                com.example.pdf.DeviceLocalPdf(
                    uriString = "content://unlinked/doc_two_38.pdf",
                    title = "Doc Two 38",
                    fileSizeBytes = pdf2.length(),
                    thumbnailPath = null,
                    modifiedMs = 1000L,
                    sourceLabel = "Downloads",
                    fromLinkedFolder = false
                )
            )
            val customPdfMgr = object : PdfDocumentManager(context) {
                override suspend fun scanDeviceLocalPdfs(maxResults: Int): List<com.example.pdf.DeviceLocalPdf> =
                    scannedItems

                override suspend fun importFromUri(uri: android.net.Uri): Result<com.example.pdf.ImportedPdfMetadata> {
                    val srcFile = File(uri.path ?: "")
                    val bytes = srcFile.readBytes()
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(bytes).joinToString("") { "%02x".format(it) }
                    val outFile = File(tempDirA, "imp_${srcFile.name}")
                    outFile.writeBytes(bytes)
                    return Result.success(
                        com.example.pdf.ImportedPdfMetadata(
                            title = srcFile.nameWithoutExtension,
                            contentHash = digest,
                            fileSizeBytes = bytes.size.toLong(),
                            pageCount = 4,
                            localFile = outFile,
                            thumbnailPath = null,
                            thumbnailBase64 = null,
                            sourceUri = uri.toString(),
                            sourceLocation = srcFile.absolutePath
                        )
                    )
                }
            }

            // 2. Folder stats & LOCAL_FILES retention
            val vmStore = androidx.lifecycle.ViewModelStore()
            val libVm = com.example.viewmodel.LibraryViewModel(userId, syncA, customPdfMgr)
            vmStore.put("lib_38", libVm)
            val readerVm1 = ReaderViewModel(userId, doc1.id, syncA, customPdfMgr)
            val readerVm2 = ReaderViewModel(userId, doc2.id, syncA, customPdfMgr)
            vmStore.put("r1_38", readerVm1)
            vmStore.put("r2_38", readerVm2)
            try {
                kotlinx.coroutines.withTimeout(10_000L) {
                    val rootStatsState = libVm.uiState.first { it.folderStats.containsKey(rootFolder.id) }
                    val rootStats = rootStatsState.folderStats[rootFolder.id]!!
                    assertEquals(1, rootStats.directFileCount)
                    assertEquals(2, rootStats.totalFileCount)
                    assertEquals(1, rootStats.directSubfolderCount)
                    assertEquals(1, rootStats.totalSubfolderCount)
                    assertEquals(pdf1.length() + pdf2.length(), rootStats.totalSizeBytes)
                    assertEquals(1, rootStats.cloudSyncedCount)
                    assertEquals(2, rootStats.offlineReadyCount)

                    // Linked folder PDF remains visible in LOCAL_FILES even after import, while unlinked PDF is hidden
                    libVm.setFilterOption(com.example.viewmodel.LibraryFilterOption.LOCAL_FILES)
                    val localState = libVm.uiState.first {
                        it.filterOption == com.example.viewmodel.LibraryFilterOption.LOCAL_FILES &&
                            it.deviceLocalPdfs.isNotEmpty()
                    }
                    assertTrue(localState.deviceLocalPdfs.any { it.uriString == "content://linked/doc_one_38.pdf" })
                    assertFalse(localState.deviceLocalPdfs.any { it.uriString == "content://unlinked/doc_two_38.pdf" })

                    // Once deleted/removed from the phone folder, it leaves LOCAL_FILES
                    scannedItems = emptyList()
                    libVm.refreshDeviceLocalPdfs()
                    val clearedLocalState = libVm.uiState.first {
                        it.filterOption == com.example.viewmodel.LibraryFilterOption.LOCAL_FILES &&
                            !it.isScanningLocalFiles &&
                            it.deviceLocalPdfs.isEmpty()
                    }
                    assertTrue(clearedLocalState.deviceLocalPdfs.isEmpty())

                    // Multi-PDF import imports multiple files in a single call
                    val pdf3 = writeSamplePdfFile(tempDirA, "multi_a.pdf", "Multi A")
                    val pdf4 = writeSamplePdfFile(tempDirA, "multi_b.pdf", "Multi B")
                    val countBeforeMulti = syncA.observeDocuments(userId).first().size
                    libVm.importPdfs(listOf(android.net.Uri.fromFile(pdf3), android.net.Uri.fromFile(pdf4)))
                    val docsAfterMulti = syncA.observeDocuments(userId).first { it.size == countBeforeMulti + 2 }
                    assertTrue(docsAfterMulti.any { it.title == "multi_a" })
                    assertTrue(docsAfterMulti.any { it.title == "multi_b" })

                    // 3. Per-PDF sync status in ReaderViewModel is isolated from other documents
                    readerVm1.uiState.first { it.document != null }
                    readerVm2.uiState.first { it.document != null }
                    val r2InitialStatus = readerVm2.uiState.first { it.syncStatus.isLocalOnly }
                    assertEquals("Local only", r2InitialStatus.syncStatus.statusLabelOverride)

                    // Pause syncing ONLY doc1 -> doc1 shows Paused while doc2 stays unaffected
                    syncA.toggleDocumentSyncPaused(doc1.id)
                    val r1PausedStatus = readerVm1.uiState.first { it.syncStatus.isPaused }
                    assertEquals("Paused", r1PausedStatus.syncStatus.statusLabelOverride)
                    assertFalse(readerVm2.uiState.value.syncStatus.isPaused)

                    // Pending outbox change on doc2 makes doc2 show Pending without making doc1 Pending
                    readerVm2.addFreehandStroke(0, listOf(NormPoint(0.2f, 0.2f), NormPoint(0.5f, 0.2f)), isHighlighter = false)
                    val r2Pending = readerVm2.uiState.first { it.syncStatus.pendingCount >= 1 }
                    assertTrue(r2Pending.syncStatus.pendingCount >= 1)
                    assertEquals(0, readerVm1.uiState.value.syncStatus.pendingCount)

                    // 4. Resizing TEXT_NOTE scales fontSizeNorm, and resizing STICKY_NOTE updates bounds
                    readerVm1.addNoteAnnotation(
                        pageIndex = 0,
                        isStickyPin = false,
                        normX = 0.4f,
                        normY = 0.4f,
                        text = "Resizable text",
                        fontSizeNorm = 0.030f
                    )
                    val addedTextAnn = readerVm1.uiState.first { st ->
                        st.annotations.any { it.type == AnnotationType.TEXT_NOTE }
                    }.annotations.first { it.type == AnnotationType.TEXT_NOTE }
                    assertEquals(0.030f, addedTextAnn.payload.fontSizeNorm ?: 0f, 0.001f)

                    val initialBox = addedTextAnn.payload.boundingBox()
                    val enlargedBox = NormRect(
                        left = initialBox.left,
                        top = initialBox.top,
                        right = (initialBox.left + initialBox.width * 1.5f).coerceAtMost(0.98f),
                        bottom = (initialBox.top + initialBox.height * 1.5f).coerceAtMost(0.98f)
                    )
                    readerVm1.resizeAnnotation(addedTextAnn, enlargedBox)
                    val resizedTextAnn = readerVm1.uiState.first { st ->
                        val a = st.annotations.firstOrNull { it.id == addedTextAnn.id }
                        a != null && (a.payload.fontSizeNorm ?: 0f) > 0.040f
                    }.annotations.first { it.id == addedTextAnn.id }
                    assertTrue((resizedTextAnn.payload.fontSizeNorm ?: 0f) > 0.040f)

                    readerVm1.stepAnnotationSize(resizedTextAnn, increase = true)
                    val steppedTextAnn = readerVm1.uiState.first { st ->
                        val a = st.annotations.firstOrNull { it.id == addedTextAnn.id }
                        a != null && (a.payload.fontSizeNorm ?: 0f) > (resizedTextAnn.payload.fontSizeNorm ?: 0f)
                    }.annotations.first { it.id == addedTextAnn.id }
                    assertTrue((steppedTextAnn.payload.fontSizeNorm ?: 0f) > (resizedTextAnn.payload.fontSizeNorm ?: 0f))

                    // Sticky note resize via stepAnnotationSize
                    readerVm1.addNoteAnnotation(
                        pageIndex = 0,
                        isStickyPin = true,
                        normX = 0.6f,
                        normY = 0.6f,
                        text = "Resizable sticky"
                    )
                    val addedSticky = readerVm1.uiState.first { st ->
                        st.annotations.any { it.type == AnnotationType.STICKY_NOTE }
                    }.annotations.first { it.type == AnnotationType.STICKY_NOTE }
                    val stickyOrigW = addedSticky.payload.boundingBox().width
                    readerVm1.stepAnnotationSize(addedSticky, increase = true)
                    val enlargedSticky = readerVm1.uiState.first { st ->
                        val a = st.annotations.firstOrNull { it.id == addedSticky.id }
                        a != null && a.payload.boundingBox().width > stickyOrigW + 0.005f
                    }.annotations.first { it.id == addedSticky.id }
                    assertTrue(enlargedSticky.payload.boundingBox().width > stickyOrigW)
                }
            } finally {
                vmStore.clear()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `scenario 39 - all 12 UI themes have distinct light and dark palettes, Retro Amber is default, and settings persist theme and appearance`() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            // 1. All 12 themes present with Retro Amber & Slate as default fallback
            assertEquals(12, ScholarAppTheme.entries.size)
            assertEquals(ScholarAppTheme.RETRO_AMBER_SLATE, ScholarAppTheme.fromRaw(null))
            assertEquals(ScholarAppTheme.RETRO_AMBER_SLATE, ScholarAppTheme.fromRaw("NON_EXISTENT"))
            assertEquals(ThemeAppearanceMode.AUTO, ThemeAppearanceMode.fromRaw(null))

            // 2. Distinct Light and Dark schemes across all 12 themes
            val lightBgPrimaries = ScholarAppTheme.entries.map { t ->
                val s = t.colorScheme(false)
                s.background to s.primary
            }.toSet()
            val darkBgPrimaries = ScholarAppTheme.entries.map { t ->
                val s = t.colorScheme(true)
                s.background to s.primary
            }.toSet()
            assertEquals(12, lightBgPrimaries.size)
            assertEquals(12, darkBgPrimaries.size)
            ScholarAppTheme.entries.forEach { t ->
                val light = t.colorScheme(false)
                val dark = t.colorScheme(true)
                assertFalse("Light & dark background should differ for ${t.name}", light.background == dark.background)
            }

            // 3. Appearance resolution
            assertFalse(resolveDarkTheme(ThemeAppearanceMode.LIGHT, legacyDarkStudyTheme = true, systemDark = true))
            assertTrue(resolveDarkTheme(ThemeAppearanceMode.DARK, legacyDarkStudyTheme = false, systemDark = false))
            assertFalse(resolveDarkTheme(ThemeAppearanceMode.AUTO, legacyDarkStudyTheme = false, systemDark = false))
            assertTrue(resolveDarkTheme(ThemeAppearanceMode.AUTO, legacyDarkStudyTheme = false, systemDark = true))
            assertTrue(resolveDarkTheme(ThemeAppearanceMode.AUTO, legacyDarkStudyTheme = true, systemDark = false))

            // 4. LibraryViewModel -> PdfDocumentManager persistence across instances
            val syncA = createCoordinator(dbA, tempDirA)
            val pdfMgr1 = PdfDocumentManager(context)
            val vmStore = androidx.lifecycle.ViewModelStore()
            val libVm = LibraryViewModel(userId, syncA, pdfMgr1)
            vmStore.put("lib_39", libVm)
            try {
                kotlinx.coroutines.withTimeout(10_000L) {
                    val initial = libVm.uiState.first { it.preferences.userId == userId }
                    assertEquals(ScholarAppTheme.RETRO_AMBER_SLATE, initial.appTheme)
                    assertEquals(ThemeAppearanceMode.AUTO, initial.themeAppearance)

                    libVm.setAppTheme(ScholarAppTheme.MIDNIGHT_ELECTRIC_CYBERPUNK)
                    libVm.setThemeAppearance(ThemeAppearanceMode.DARK)

                    val updated = libVm.uiState.first {
                        it.appTheme == ScholarAppTheme.MIDNIGHT_ELECTRIC_CYBERPUNK &&
                            it.themeAppearance == ThemeAppearanceMode.DARK &&
                            it.preferences.darkStudyTheme
                    }
                    assertEquals(ScholarAppTheme.MIDNIGHT_ELECTRIC_CYBERPUNK, updated.appTheme)
                    assertEquals(ThemeAppearanceMode.DARK, updated.themeAppearance)
                    assertTrue(updated.preferences.darkStudyTheme)

                    // Switch to Light mode on Matcha & Moss
                    libVm.setAppTheme(ScholarAppTheme.MATCHA_MOSS)
                    libVm.setThemeAppearance(ThemeAppearanceMode.LIGHT)
                    val lightUpdated = libVm.uiState.first {
                        it.appTheme == ScholarAppTheme.MATCHA_MOSS &&
                            it.themeAppearance == ThemeAppearanceMode.LIGHT &&
                            !it.preferences.darkStudyTheme
                    }
                    assertEquals(ScholarAppTheme.MATCHA_MOSS, lightUpdated.appTheme)
                    assertEquals(ThemeAppearanceMode.LIGHT, lightUpdated.themeAppearance)

                    // New PdfDocumentManager instance reads persisted choice
                    val pdfMgr2 = PdfDocumentManager(context)
                    assertEquals(ScholarAppTheme.MATCHA_MOSS, pdfMgr2.appTheme.value)
                    assertEquals(ThemeAppearanceMode.LIGHT, pdfMgr2.themeAppearance.value)
                }
            } finally {
                vmStore.clear()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `scenario 37 - deleting or removing a PDF clears thumbnailBase64 from Firestore and conflict merge`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)

        val pdfLocal = writeSamplePdfFile(tempDirA, "local_thumb.pdf", "Local PDF with thumbnail")
        val localDoc = (syncA.registerImportedPdf(
            userId = userId,
            title = "Local Thumb",
            contentHash = "sha256_localthumb_001122334455",
            fileSizeBytes = pdfLocal.length(),
            pageCount = 5,
            localFile = pdfLocal,
            thumbnailPath = null,
            folderId = null,
            thumbnailBase64 = "thumb_local_base64_data",
            markOpened = true
        ) as ImportPdfOutcome.Imported).document

        syncA.syncNow(userId)
        assertEquals(
            "thumb_local_base64_data",
            cloudRemote.fetchAllDocuments(userId).getOrThrow().first { it.id == localDoc.id }.thumbnailBase64
        )

        // Device B pulls it first so it also holds the thumbnail locally
        syncB.syncNow(userId)
        assertEquals(
            "thumb_local_base64_data",
            dbB.documentDao().getById(localDoc.id)?.thumbnailBase64
        )

        // Removing the local-only PDF tombstones it everywhere and clears thumbnailBase64
        syncA.removeDocumentFromAppLocally(localDoc)
        syncA.syncNow(userId)

        val remoteAfterRemove = cloudRemote.fetchAllDocuments(userId).getOrThrow().first { it.id == localDoc.id }
        assertTrue(remoteAfterRemove.deleted)
        assertEquals(null, remoteAfterRemove.thumbnailBase64)
        assertEquals(null, dbA.documentDao().getById(localDoc.id)?.thumbnailBase64)

        // Device B syncs the tombstone and must NOT resurrect the old thumbnail
        syncB.syncNow(userId)
        val onB = dbB.documentDao().getById(localDoc.id)
        assertNotNull(onB)
        assertTrue(onB!!.deleted)
        assertEquals(null, onB.thumbnailBase64)
    }
}

private class InMemoryCloudRemote : CloudSyncRemoteDataSource {
    var failWrites: Boolean = false
    var failReads: Boolean = false

    private val folders = MutableStateFlow<Map<String, Folder>>(emptyMap())
    private val docs = MutableStateFlow<Map<String, PdfDoc>>(emptyMap())
    private val annotations = MutableStateFlow<Map<String, PdfAnnotation>>(emptyMap())
    private val bookmarks = MutableStateFlow<Map<String, Bookmark>>(emptyMap())
    private val prefs = MutableStateFlow<ReadingPreferences?>(null)
    private val devices = MutableStateFlow<Map<String, ConnectedDevice>>(emptyMap())

    fun annotationsFor(docId: String): List<PdfAnnotation> =
        annotations.value.values.filter { it.documentId == docId }

    override fun observeFolders(userId: String): Flow<List<Folder>> = folders.map { it.values.toList() }
    override fun observeDocuments(userId: String): Flow<List<PdfDoc>> = docs.map { it.values.toList() }
    override fun observeAnnotations(userId: String, docId: String): Flow<List<PdfAnnotation>> =
        annotations.map { map -> map.values.filter { it.documentId == docId } }
    override fun observeBookmarks(userId: String, docId: String): Flow<List<Bookmark>> =
        bookmarks.map { map -> map.values.filter { it.documentId == docId } }
    override fun observePreferences(userId: String): Flow<ReadingPreferences?> = prefs
    override fun observeDevices(userId: String): Flow<List<ConnectedDevice>> = devices.map { it.values.toList() }

    override suspend fun fetchAllFolders(userId: String): Result<List<Folder>> =
        if (failReads) Result.failure(IllegalStateException("Read failed"))
        else Result.success(folders.value.values.toList())

    override suspend fun fetchAllDocuments(userId: String): Result<List<PdfDoc>> =
        if (failReads) Result.failure(IllegalStateException("Read failed"))
        else Result.success(docs.value.values.toList())

    override suspend fun fetchAnnotationsForDocument(userId: String, docId: String): Result<List<PdfAnnotation>> =
        Result.success(annotations.value.values.filter { it.documentId == docId })

    override suspend fun fetchBookmarksForDocument(userId: String, docId: String): Result<List<Bookmark>> =
        Result.success(bookmarks.value.values.filter { it.documentId == docId })

    override suspend fun upsertFolder(folder: Folder): Result<Unit> {
        if (failWrites) return Result.failure(IllegalStateException("Offline"))
        folders.value = folders.value + (folder.id to folder)
        return Result.success(Unit)
    }

    override suspend fun upsertDocument(doc: PdfDoc, clearDriveFileId: Boolean): Result<Unit> {
        if (failWrites) return Result.failure(IllegalStateException("Offline"))
        val existing = docs.value[doc.id]
        val resolvedDriveId = doc.driveFileId ?: if (doc.deleted || clearDriveFileId) null else existing?.driveFileId
        val resolvedThumb = if (doc.deleted) null else doc.thumbnailBase64
        val cloudOnly = doc.copy(
            driveFileId = resolvedDriveId,
            localFilePath = null,
            thumbnailPath = null,
            thumbnailBase64 = resolvedThumb
        )
        docs.value = docs.value + (doc.id to cloudOnly)
        return Result.success(Unit)
    }

    override suspend fun upsertAnnotation(annotation: PdfAnnotation): Result<Unit> {
        if (failWrites) return Result.failure(IllegalStateException("Offline"))
        annotations.value = annotations.value + (annotation.id to annotation)
        return Result.success(Unit)
    }

    override suspend fun upsertBookmark(bookmark: Bookmark): Result<Unit> {
        if (failWrites) return Result.failure(IllegalStateException("Offline"))
        bookmarks.value = bookmarks.value + (bookmark.id to bookmark)
        return Result.success(Unit)
    }

    override suspend fun upsertPreferences(prefs: ReadingPreferences): Result<Unit> {
        if (failWrites) return Result.failure(IllegalStateException("Offline"))
        this.prefs.value = prefs
        return Result.success(Unit)
    }

    override suspend fun registerDevice(device: ConnectedDevice): Result<Unit> {
        if (failWrites) return Result.failure(IllegalStateException("Offline"))
        devices.value = devices.value + (device.id to device)
        return Result.success(Unit)
    }

    override suspend fun removeDevice(userId: String, deviceId: String): Result<Unit> {
        if (failWrites) return Result.failure(IllegalStateException("Offline"))
        devices.value = devices.value - deviceId
        return Result.success(Unit)
    }
}

private class InMemoryDriveStorage : CloudFileStorageProvider {
    override val providerName: String = "Test Drive"
    var authorized: Boolean = true
    var quota: DriveStorageQuota = DriveStorageQuota(usedBytes = 1_000_000L, limitBytes = 15_000_000_000L)
    var onBeforeUpload: (suspend () -> Unit)? = null
    private val blobsById = mutableMapOf<String, ByteArray>()
    private val idByHash = mutableMapOf<String, String>()
    private val idByName = mutableMapOf<String, String>()
    private val stickyBlobsById = mutableMapOf<String, ByteArray>()
    private val stickyIdByHash = mutableMapOf<String, String>()

    fun uploadedStickyImageCount(): Int = stickyBlobsById.size

    override suspend fun isAuthorized(): Boolean = authorized

    override suspend fun uploadPdf(
        localFile: File,
        remoteName: String,
        contentHash: String,
        existingRemoteFileId: String?
    ): Result<String> {
        onBeforeUpload?.invoke()
        val id = existingRemoteFileId ?: idByHash[contentHash] ?: "drive_${idByHash.size + 1}"
        blobsById[id] = localFile.readBytes()
        idByHash[contentHash] = id
        idByName[remoteName] = id
        return Result.success(id)
    }

    override suspend fun downloadPdf(remoteFileId: String, destinationFile: File): Result<Unit> {
        val bytes = blobsById[remoteFileId] ?: return Result.failure(IllegalStateException("Missing remote PDF"))
        destinationFile.parentFile?.mkdirs()
        destinationFile.writeBytes(bytes)
        return Result.success(Unit)
    }

    override suspend fun uploadStickyImage(
        localFile: File,
        remoteName: String,
        contentHash: String,
        existingRemoteFileId: String?
    ): Result<String> {
        if (!authorized) return Result.failure(DriveAuthRequiredException("Not authorized"))
        val existing = existingRemoteFileId ?: stickyIdByHash[contentHash]
        if (existing != null && stickyBlobsById.containsKey(existing)) {
            return Result.success(existing)
        }
        val id = existing ?: "drv_img_${stickyIdByHash.size + 1}"
        stickyBlobsById[id] = localFile.readBytes()
        stickyIdByHash[contentHash] = id
        return Result.success(id)
    }

    override suspend fun downloadStickyImage(remoteFileId: String, destinationFile: File): Result<Unit> {
        if (!authorized) return Result.failure(DriveAuthRequiredException("Not authorized"))
        val bytes = stickyBlobsById[remoteFileId]
            ?: return Result.failure(IllegalStateException("Missing remote sticky image: $remoteFileId"))
        destinationFile.parentFile?.mkdirs()
        destinationFile.writeBytes(bytes)
        return Result.success(Unit)
    }

    override suspend fun findPdfByHash(contentHash: String): Result<String?> =
        Result.success(idByHash[contentHash])

    override suspend fun findPdfByName(remoteName: String): Result<String?> =
        Result.success(idByName[remoteName])

    override suspend fun getStorageQuota(): Result<DriveStorageQuota> =
        if (authorized) Result.success(quota) else Result.failure(DriveAuthRequiredException("Not authorized"))

    override suspend fun deletePdf(remoteFileId: String): Result<Unit> {
        blobsById.remove(remoteFileId)
        stickyBlobsById.remove(remoteFileId)
        return Result.success(Unit)
    }
}
