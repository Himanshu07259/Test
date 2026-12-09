package com.example.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.ScholarInkApplication
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val uid = Firebase.auth.currentUser?.uid ?: return Result.success()
        val app = applicationContext as? ScholarInkApplication ?: return Result.failure()
        val syncResult = app.container.syncCoordinator.syncNow(uid)
        return when {
            syncResult.isSuccess -> Result.success()
            runAttemptCount >= 6 -> Result.failure()
            else -> Result.retry()
        }
    }
}
