package com.example

import android.app.Application
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ScholarInkApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appInitScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(applicationContext)
        // Warm up PDFBox, Room, and Firebase off the main thread so first frame never stalls SurfaceSyncGroup.
        appInitScope.launch {
            runCatching { PDFBoxResourceLoader.init(applicationContext) }
            runCatching { Firebase.auth.currentUser }
            runCatching { container.database }
        }
    }
}
