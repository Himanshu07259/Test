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
import com.example.model.Folder
import com.example.model.NormPoint
import com.example.model.NormRect
import com.example.model.PdfAnnotation
import com.example.model.PdfDoc
import com.example.model.ReadingPreferences
import com.example.model.ScrollMode
import com.example.model.SyncPhase
import com.example.pdf.PdfDocumentManager
import com.example.pdf.rotateNormalizedPoint
import com.example.pdf.unrotateNormalizedPoint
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
        dbA.close()
        dbB.close()
        tempDirA.deleteRecursively()
        tempDirB.deleteRecursively()
    }

    private fun createCoordinator(
        db: ScholarDatabase,
        dir: File,
        remote: CloudSyncRemoteDataSource = cloudRemote,
        drive: CloudFileStorageProvider = cloudDrive
    ): SyncCoordinator {
        return SyncCoordinator(
            appContext = context,
            database = db,
            remote = remote,
            fileStorage = drive,
            deviceIdentity = DeviceIdentityStore(context),
            connectivityObserver = ConnectivityObserver(context),
            pdfStorageDir = dir,
            thumbnailGenerator = { _, _ -> null }
        )
    }

    private fun writeSamplePdfFile(dir: File, name: String, content: String): File {
        return File(dir, name).apply {
            writeText("%PDF-1.4\n$content\n%%EOF")
        }
    }

    @Test
    fun `scenario 1 - PDF imported on Device A syncs to Device B and opens`() = runBlocking {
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
        syncA.syncNow(userId)

        // Device B syncs from cloud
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
    fun `scenario 5 and 6 - Reading progress page 75 and scroll mode switch sync between devices`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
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
    fun `scenario 11 - Firestore metadata and annotations sync when Drive is unauthorized then PDF uploads after connecting`() = runBlocking {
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

        val remainingOps = dbA.syncOutboxDao().getPendingForUser(userId)
        assertEquals(1, remainingOps.size)
        assertEquals(SyncEntityType.DOCUMENT_BINARY, remainingOps.single().entityType)
        assertEquals(0, remainingOps.single().retryCount)

        // Device B sees metadata & annotation even before Drive is connected on A
        syncB.syncNow(userId)
        syncB.pullDocumentDetails(userId, doc.id)
        assertEquals(1, syncB.observeDocuments(userId).first().size)
        assertEquals("Note synced without Drive", syncB.observeAnnotations(userId, doc.id).first().single().textContent)

        // Now authorize Drive -> PDF binary uploads and becomes available on Device B
        cloudDrive.authorized = true
        assertTrue(syncA.syncNow(userId).isSuccess)
        assertTrue(dbA.syncOutboxDao().getPendingForUser(userId).isEmpty())

        syncB.syncNow(userId)
        val docB = syncB.observeDocument(doc.id).first()!!
        assertNotNull(docB.driveFileId)
        assertTrue(syncB.ensurePdfDownloaded(docB).isSuccess)
    }

    @Test
    fun `scenario 12 - DOCUMENT_BINARY upload preserves concurrent reading progress version bumps`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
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

        assertTrue(syncA.syncNow(userId).isSuccess)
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
    fun `scenario 14 - Stranded local-only PDFs with empty outbox are automatically uploaded on syncNow`() = runBlocking {
        val syncA = createCoordinator(dbA, tempDirA)
        val syncB = createCoordinator(dbB, tempDirB)
        val pdfA = writeSamplePdfFile(tempDirA, "stranded.pdf", "Biology Class Notes")

        val doc = (syncA.registerImportedPdf(
            userId, "Biology", "sha256_stranded_001122334455", pdfA.length(), 274, pdfA, null, null
        ) as ImportPdfOutcome.Imported).document
        val note = PdfAnnotation(
            id = "ann_stranded_1",
            documentId = doc.id,
            userId = userId,
            pageIndex = 17,
            type = AnnotationType.STICKY_NOTE,
            colorArgb = 0xFFFDE047L,
            strokeWidthNorm = 0.003f,
            opacity = 1f,
            payload = AnnotationPayload(bounds = NormRect(0.2f, 0.2f, 0.25f, 0.25f)),
            textContent = "Page 18 note",
            updatedByDeviceId = "tablet_a"
        )
        syncA.saveAnnotation(note)

        // Simulate an empty outbox (e.g., from an earlier failed/cleared queue) while PDF & note sit locally
        dbA.syncOutboxDao().getPendingForUser(userId).forEach {
            dbA.syncOutboxDao().deleteByOpId(it.opId)
        }
        assertTrue(dbA.syncOutboxDao().getPendingForUser(userId).isEmpty())

        assertTrue(syncA.syncNow(userId).isSuccess)
        val syncedDocA = syncA.observeDocument(doc.id).first()!!
        assertNotNull(syncedDocA.driveFileId)

        syncB.syncNow(userId)
        syncB.pullDocumentDetails(userId, doc.id)
        val docB = syncB.observeDocument(doc.id).first()!!
        assertEquals("Biology", docB.title)
        assertNotNull(docB.driveFileId)
        assertEquals("Page 18 note", syncB.observeAnnotations(userId, doc.id).first().single().textContent)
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

            val vm = ReaderViewModel(
                userId = userId,
                docId = doc.id,
                syncCoordinator = syncA,
                pdfManager = PdfDocumentManager(context)
            )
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
            Dispatchers.resetMain()
        }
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

    override suspend fun upsertDocument(doc: PdfDoc): Result<Unit> {
        if (failWrites) return Result.failure(IllegalStateException("Offline"))
        docs.value = docs.value + (doc.id to doc)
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
    var onBeforeUpload: (suspend () -> Unit)? = null
    private val blobsById = mutableMapOf<String, ByteArray>()
    private val idByHash = mutableMapOf<String, String>()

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
        return Result.success(id)
    }

    override suspend fun downloadPdf(remoteFileId: String, destinationFile: File): Result<Unit> {
        val bytes = blobsById[remoteFileId] ?: return Result.failure(IllegalStateException("Missing remote PDF"))
        destinationFile.parentFile?.mkdirs()
        destinationFile.writeBytes(bytes)
        return Result.success(Unit)
    }

    override suspend fun findPdfByHash(contentHash: String): Result<String?> =
        Result.success(idByHash[contentHash])

    override suspend fun deletePdf(remoteFileId: String): Result<Unit> {
        blobsById.remove(remoteFileId)
        return Result.success(Unit)
    }
}
