package com.example.data.sync

import com.example.model.AnnotationType
import com.example.model.Bookmark
import com.example.model.DownloadState
import com.example.model.Folder
import com.example.model.PdfAnnotation
import com.example.model.PdfDoc
import com.example.model.ReadingPreferences
import java.util.UUID

sealed interface AnnotationMergeOutcome {
    data class KeepLocal(val annotation: PdfAnnotation) : AnnotationMergeOutcome
    data class TakeRemote(val annotation: PdfAnnotation) : AnnotationMergeOutcome
    data class MergedWithConflictCopy(
        val primary: PdfAnnotation,
        val conflictCopy: PdfAnnotation
    ) : AnnotationMergeOutcome
}

/**
 * Pure deterministic conflict resolver for multi-device synchronization.
 * Ensures offline changes queued in the local outbox are never silently clobbered,
 * soft-delete tombstones propagate safely, and concurrent divergent edits to the same
 * text/sticky note preserve both versions.
 */
object ConflictResolver {

    private fun remoteWinsTieBreak(
        localVersion: Long,
        localUpdatedMs: Long,
        localDeviceId: String,
        remoteVersion: Long,
        remoteUpdatedMs: Long,
        remoteDeviceId: String
    ): Boolean {
        if (remoteVersion != localVersion) return remoteVersion > localVersion
        if (remoteUpdatedMs != localUpdatedMs) return remoteUpdatedMs > localUpdatedMs
        return remoteDeviceId > localDeviceId
    }

    fun resolveFolder(local: Folder?, remote: Folder, hasPendingLocalEdit: Boolean): Folder {
        if (local == null) return remote
        if (hasPendingLocalEdit) {
            // Preserve local offline edit until it is pushed, unless remote deleted and is strictly newer version
            return if (remote.version > local.version && remote.updatedAtClientMs > local.updatedAtClientMs) {
                remote
            } else {
                local
            }
        }
        return if (remoteWinsTieBreak(
                local.version, local.updatedAtClientMs, local.updatedByDeviceId,
                remote.version, remote.updatedAtClientMs, remote.updatedByDeviceId
            )
        ) remote else local
    }

    fun resolveDocument(local: PdfDoc?, remote: PdfDoc, hasPendingLocalEdit: Boolean): PdfDoc {
        if (local == null) {
            return remote.copy(
                localFilePath = null,
                thumbnailPath = null,
                sourceUri = null,
                sourceLocation = null,
                downloadState = if (!remote.driveFileId.isNullOrBlank()) DownloadState.CLOUD_ONLY else DownloadState.LOCAL_ONLY
            )
        }

        // Always preserve local binary file/thumbnail state on this device!
        val mergedLocalPath = local.localFilePath
        val mergedThumbPath = local.thumbnailPath
        val localIsNewerPending = hasPendingLocalEdit &&
            (local.version > remote.version || (local.version == remote.version && local.updatedAtClientMs >= remote.updatedAtClientMs))
        val remoteIsNewer = remote.version > local.version ||
            (remote.version == local.version && remote.updatedAtClientMs >= local.updatedAtClientMs)
        val mergedDriveId = when {
            localIsNewerPending && local.driveFileId.isNullOrBlank() -> null
            remoteIsNewer && remote.driveFileId.isNullOrBlank() -> null
            else -> remote.driveFileId ?: local.driveFileId
        }
        val mergedDownloadState = when {
            !mergedLocalPath.isNullOrBlank() && !mergedDriveId.isNullOrBlank() -> DownloadState.UPLOADED
            !mergedLocalPath.isNullOrBlank() -> DownloadState.LOCAL_ONLY
            !mergedDriveId.isNullOrBlank() -> DownloadState.CLOUD_ONLY
            else -> DownloadState.LOCAL_ONLY
        }

        val winner = if (hasPendingLocalEdit) {
            if (remote.version > local.version && remote.updatedAtClientMs > local.updatedAtClientMs) remote else local
        } else {
            if (remoteWinsTieBreak(
                    local.version, local.updatedAtClientMs, local.updatedByDeviceId,
                    remote.version, remote.updatedAtClientMs, remote.updatedByDeviceId
                )
            ) remote else local
        }

        // Preserve further reading progress if local pending wins
        val resolvedPage = if (hasPendingLocalEdit && winner == local) {
            local.lastReadPage
        } else {
            winner.lastReadPage
        }

        val mergedThumbBase64 = if (winner.deleted) {
            null
        } else {
            winner.thumbnailBase64?.takeIf { it.isNotBlank() }
                ?: remote.thumbnailBase64?.takeIf { it.isNotBlank() }
                ?: local.thumbnailBase64?.takeIf { it.isNotBlank() }
        }

        return winner.copy(
            driveFileId = mergedDriveId,
            localFilePath = mergedLocalPath,
            thumbnailPath = mergedThumbPath,
            thumbnailBase64 = mergedThumbBase64,
            downloadState = mergedDownloadState,
            lastReadPage = resolvedPage,
            hasOpened = local.hasOpened || !mergedDriveId.isNullOrBlank(),
            sourceUri = local.sourceUri,
            sourceLocation = local.sourceLocation
        )
    }

    fun resolveAnnotation(
        local: PdfAnnotation?,
        remote: PdfAnnotation,
        hasPendingLocalEdit: Boolean,
        currentDeviceId: String
    ): AnnotationMergeOutcome {
        if (local == null) return AnnotationMergeOutcome.TakeRemote(remote)

        // If local has unpushed offline edits and remote also changed on another device
        if (hasPendingLocalEdit &&
            remote.updatedByDeviceId != currentDeviceId &&
            (local.type == AnnotationType.STICKY_NOTE || local.type == AnnotationType.TEXT_NOTE) &&
            !local.deleted && !remote.deleted &&
            local.textContent != remote.textContent &&
            !remote.textContent.isNullOrBlank() &&
            !local.textContent.isNullOrBlank()
        ) {
            val remoteWinsPrimary = remoteWinsTieBreak(
                local.version, local.updatedAtClientMs, local.updatedByDeviceId,
                remote.version, remote.updatedAtClientMs, remote.updatedByDeviceId
            )
            val primary = if (remoteWinsPrimary) remote else local
            val secondary = if (remoteWinsPrimary) local else remote
            val conflictCopy = secondary.copy(
                id = UUID.randomUUID().toString(),
                payload = secondary.payload.translated(0.025f, 0.025f),
                textContent = "[Conflict copy] ${secondary.textContent}",
                version = 1L,
                updatedAtClientMs = System.currentTimeMillis(),
                updatedByDeviceId = currentDeviceId
            )
            return AnnotationMergeOutcome.MergedWithConflictCopy(primary, conflictCopy)
        }

        if (hasPendingLocalEdit) {
            // Keep local offline edit so outbox pushes it safely
            return AnnotationMergeOutcome.KeepLocal(local)
        }

        return if (remoteWinsTieBreak(
                local.version, local.updatedAtClientMs, local.updatedByDeviceId,
                remote.version, remote.updatedAtClientMs, remote.updatedByDeviceId
            )
        ) {
            AnnotationMergeOutcome.TakeRemote(remote)
        } else {
            AnnotationMergeOutcome.KeepLocal(local)
        }
    }

    fun resolveBookmark(local: Bookmark?, remote: Bookmark, hasPendingLocalEdit: Boolean): Bookmark {
        if (local == null) return remote
        if (hasPendingLocalEdit) return local
        return if (remoteWinsTieBreak(
                local.version, local.updatedAtClientMs, local.updatedByDeviceId,
                remote.version, remote.updatedAtClientMs, remote.updatedByDeviceId
            )
        ) remote else local
    }

    fun resolvePreferences(
        local: ReadingPreferences?,
        remote: ReadingPreferences,
        hasPendingLocalEdit: Boolean
    ): ReadingPreferences {
        if (local == null) return remote
        if (hasPendingLocalEdit) return local
        return if (remoteWinsTieBreak(
                local.version, local.updatedAtClientMs, local.updatedByDeviceId,
                remote.version, remote.updatedAtClientMs, remote.updatedByDeviceId
            )
        ) remote else local
    }
}
