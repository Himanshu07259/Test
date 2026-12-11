package com.example

import android.app.Application
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ScholarInkApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appInitScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(applicationContext)
        // Warm up Firebase and Room off the main thread immediately; defer heavy PDFBox asset init until after the first frame settles.
        appInitScope.launch {
            runCatching { Firebase.auth.currentUser }
            runCatching { container.database }
            delay(1500L)
            runCatching { PDFBoxResourceLoader.init(applicationContext) }
        }
    }
}
