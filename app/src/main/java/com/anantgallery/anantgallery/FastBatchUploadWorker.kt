package com.anantgallery.anantgallery

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class FastBatchUploadWorker(
    private val appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        private const val TAG = "FastBatchUploadWorker"
        const val WORK_NAME = "fast_batch_photo_upload_work"
        private const val NOTIFICATION_ID = 88421
        private const val CHANNEL_ID = "anant_cloud_uploads"

        fun enqueueWork(context: Context) {
            val wifiOnly = CameraBackupObserver.isWifiOnlyBackup(context)
            val networkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .build()

            val workRequest = OneTimeWorkRequestBuilder<FastBatchUploadWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.KEEP,
                workRequest
            )
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (UploadProgressTracker.uiState.value.isCancelled) {
            return@withContext Result.success()
        }

        val db = AppDatabase.getInstance(appContext)
        val offlineDao = db.offlineUploadDao()

        // Atomic Transaction: Claim up to 20 rows and mark them 'UPLOADING'
        val claimedBatch = offlineDao.claimPendingBatch(20)

        if (claimedBatch.isEmpty()) {
            val remaining = offlineDao.getAllPendingUploads()
            if (remaining.isEmpty()) {
                val currentProgress = UploadProgressTracker.uiState.value
                UploadProgressTracker.onCompleted(
                    totalUploaded = currentProgress.completedCount,
                    skippedCount = currentProgress.skippedCount
                )
            }
            return@withContext Result.success()
        }

        // Target SDK 36 Foreground Service Compliance
        setServiceForegroundSafely()

        // Admin pause check
        try {
            val appStatusDoc = FirebaseFirestore.getInstance()
                .collection("system_config")
                .document("app_status")
                .get()
                .await()
            if (appStatusDoc.getBoolean("uploadPaused") == true) {
                // Revert claimed rows back to PENDING
                for (item in claimedBatch) {
                    offlineDao.update(item.copy(status = "PENDING"))
                }
                UploadProgressTracker.onFailed("Cloud upload paused by server")
                return@withContext Result.retry()
            }
        } catch (_: Exception) {}

        val currentUser = FirebaseAuth.getInstance().currentUser
        val uid = currentUser?.uid ?: "anonymous"
        val userName = currentUser?.displayName ?: "User"
        val userEmail = currentUser?.email ?: ""
        val repository = PhotoRepository(appContext)

        val totalBatchSize = claimedBatch.size
        val initialSkippedCount = UploadProgressTracker.uiState.value.skippedCount
        val completedCounter = AtomicInteger(0)
        val totalBytesWritten = AtomicLong(0L)
        val startTime = System.currentTimeMillis()

        val semaphore = Semaphore(4) // 4 Concurrent Photo Uploads

        val uploadJobs = claimedBatch.map { item ->
            async {
                if (UploadProgressTracker.uiState.value.isCancelled) return@async false
                semaphore.withPermit {
                    if (UploadProgressTracker.uiState.value.isCancelled) return@withPermit false
                    try {
                        val uri = Uri.parse(item.uriString)
                        val result = repository.uploadPhoto(
                            context = appContext,
                            uri = uri,
                            uid = uid,
                            userName = userName,
                            userEmail = userEmail,
                            currentView = item.currentView,
                            isPro = false,
                            onProgress = { progressPercent ->
                                val done = completedCounter.get()
                                val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000L).coerceAtLeast(1L)
                                val estimatedBytes = (done * 2_000_000L) + ((progressPercent / 100f) * 2_000_000L).toLong()
                                totalBytesWritten.set(estimatedBytes)
                                val speedBps = estimatedBytes / elapsedSec

                                UploadProgressTracker.updateProgress(
                                    completed = done,
                                    total = totalBatchSize,
                                    bytesWritten = estimatedBytes,
                                    totalBytesEstimated = totalBatchSize * 2_000_000L,
                                    bytesPerSecond = speedBps,
                                    skippedCount = initialSkippedCount,
                                    currentFile = item.fileName
                                )
                            }
                        )

                        if (result.isSuccess && result.getOrDefault(false)) {
                            val done = completedCounter.incrementAndGet()
                            offlineDao.delete(item)

                            // Cleanup local staged file
                            deleteStagedFile(item.uriString)

                            val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000L).coerceAtLeast(1L)
                            val speedBps = totalBytesWritten.get() / elapsedSec

                            UploadProgressTracker.updateProgress(
                                completed = done,
                                total = totalBatchSize,
                                bytesWritten = totalBytesWritten.get(),
                                totalBytesEstimated = totalBatchSize * 2_000_000L,
                                bytesPerSecond = speedBps,
                                skippedCount = initialSkippedCount,
                                currentFile = item.fileName
                            )
                            true
                        } else {
                            val updated = item.copy(retryCount = item.retryCount + 1, status = "PENDING")
                            if (updated.retryCount >= 3) {
                                offlineDao.delete(item)
                                deleteStagedFile(item.uriString)
                            } else {
                                offlineDao.update(updated)
                            }
                            false
                        }
                    } catch (e: Throwable) {
                        Log.e(TAG, "Upload item error: ${e.message}")
                        val updated = item.copy(retryCount = item.retryCount + 1, status = "PENDING")
                        if (updated.retryCount >= 3) {
                            offlineDao.delete(item)
                            deleteStagedFile(item.uriString)
                        } else {
                            offlineDao.update(updated)
                        }
                        false
                    }
                }
            }
        }

        val results = uploadJobs.awaitAll()
        val successCount = results.count { it }

        // Check if more pending rows remain in database
        val remainingPending = offlineDao.getPendingBatch(1)
        if (remainingPending.isNotEmpty() && !UploadProgressTracker.uiState.value.isCancelled) {
            // Enqueue next batch run
            enqueueWork(appContext)
        } else if (successCount > 0 || totalBatchSize > 0) {
            UploadProgressTracker.onCompleted(
                totalUploaded = completedCounter.get(),
                skippedCount = initialSkippedCount
            )
        }

        Result.success()
    }

    private fun deleteStagedFile(uriString: String) {
        try {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file" || uriString.startsWith("/")) {
                val file = File(uri.path ?: "")
                if (file.exists()) file.delete()
            }
        } catch (_: Exception) {}
    }

    private suspend fun setServiceForegroundSafely() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Cloud Uploads & Sync",
                    NotificationManager.IMPORTANCE_LOW
                )
                val manager = appContext.getSystemService(NotificationManager::class.java)
                manager?.createNotificationChannel(channel)
            }

            val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setContentTitle("Anant Cloud Backup")
                .setContentText("Syncing photos to cloud...")
                .setSmallIcon(R.drawable.ic_cloud_upload)
                .setOngoing(true)
                .build()

            val foregroundInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ForegroundInfo(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                ForegroundInfo(NOTIFICATION_ID, notification)
            }

            setForeground(foregroundInfo)
        } catch (e: Throwable) {
            Log.e(TAG, "setForegroundSafely error: ${e.message}")
        }
    }
}
