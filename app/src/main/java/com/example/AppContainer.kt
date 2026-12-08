package com.example

import android.content.Context
import com.example.auth.DriveAuthorizationHelper
import com.example.data.local.DeviceIdentityStore
import com.example.data.local.ScholarDatabase
import com.example.data.remote.FirestoreRemoteDataSource
import com.example.data.remote.GoogleDriveAppFolderProvider
import com.example.data.sync.ConnectivityObserver
import com.example.data.sync.SyncCoordinator
import com.example.pdf.PdfDocumentManager

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: ScholarDatabase by lazy { ScholarDatabase.getInstance(appContext) }
    val deviceIdentity: DeviceIdentityStore by lazy { DeviceIdentityStore(appContext) }
    val connectivityObserver: ConnectivityObserver by lazy { ConnectivityObserver(appContext) }
    val pdfManager: PdfDocumentManager by lazy { PdfDocumentManager(appContext) }
    val driveAuthHelper: DriveAuthorizationHelper by lazy { DriveAuthorizationHelper(appContext) }

    val remoteDataSource: FirestoreRemoteDataSource by lazy {
        FirestoreRemoteDataSource(appContext)
    }

    val cloudFileStorage: GoogleDriveAppFolderProvider by lazy {
        GoogleDriveAppFolderProvider(
            accessTokenProvider = { driveAuthHelper.getAccessTokenSilently() },
            onAuthInvalidated = { driveAuthHelper.clearToken() }
        )
    }

    val syncCoordinator: SyncCoordinator by lazy {
        SyncCoordinator(
            appContext = appContext,
            database = database,
            remote = remoteDataSource,
            fileStorage = cloudFileStorage,
            deviceIdentity = deviceIdentity,
            connectivityObserver = connectivityObserver,
            pdfStorageDir = pdfManager.pdfDir,
            thumbnailGenerator = { file, docId ->
                pdfManager.generateThumbnail(file, docId)
            }
        )
    }
}
