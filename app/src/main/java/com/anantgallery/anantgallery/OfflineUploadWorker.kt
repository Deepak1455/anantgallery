package com.anantgallery.anantgallery

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class OfflineUploadWorker(
    private val appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val db = AppDatabase.getInstance(appContext)
        val offlineDao = db.offlineUploadDao()
        val pendingUploads = offlineDao.getAllPendingUploads()

        if (pendingUploads.isEmpty()) {
            return@withContext Result.success()
        }

        // Check if Admin has paused cloud uploads globally
        try {
            val appStatusDoc = FirebaseFirestore.getInstance()
                .collection("system_config")
                .document("app_status")
                .get()
                .await()
            val isUploadPaused = appStatusDoc.getBoolean("uploadPaused") ?: false
            if (isUploadPaused) {
                // Pause background uploads until Admin resumes
                return@withContext Result.retry()
            }
        } catch (_: Exception) {}

        val currentUser = FirebaseAuth.getInstance().currentUser
        val uid = currentUser?.uid ?: "anonymous"
        val userName = currentUser?.displayName ?: "User"
        val userEmail = currentUser?.email ?: ""
        val repository = PhotoRepository(appContext)

        var hasFailures = false

        for (item in pendingUploads) {
            if (item.retryCount >= 3) {
                // Remove item after 3 failed attempts
                offlineDao.delete(item)
                continue
            }

            try {
                val uri = Uri.parse(item.uriString)
                val uploadResult = repository.uploadPhoto(
                    context = appContext,
                    uri = uri,
                    uid = uid,
                    userName = userName,
                    userEmail = userEmail,
                    currentView = item.currentView,
                    isPro = false,
                    onProgress = {}
                )

                if (uploadResult.isSuccess && uploadResult.getOrDefault(false)) {
                    // Upload succeeded, delete from queue
                    offlineDao.delete(item)
                } else {
                    // Upload failed, increment retry count
                    val updatedItem = item.copy(retryCount = item.retryCount + 1)
                    offlineDao.update(updatedItem)
                    hasFailures = true
                }
            } catch (e: Exception) {
                val updatedItem = item.copy(retryCount = item.retryCount + 1)
                offlineDao.update(updatedItem)
                hasFailures = true
            }
        }

        if (hasFailures) {
            Result.retry()
        } else {
            Result.success()
        }
    }

    companion object {
        const val WORK_NAME = "offline_photo_upload_work"

        fun enqueueWork(context: Context) {
            val wifiOnly = CameraBackupObserver.isWifiOnlyBackup(context)
            val networkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .build()

            val workRequest = OneTimeWorkRequestBuilder<OfflineUploadWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.KEEP,
                workRequest
            )
        }
    }
}
