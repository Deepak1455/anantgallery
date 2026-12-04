package com.anantgallery.anantgallery

import android.app.NotificationManager
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class AutoBackupWorker(
    private val appContext: Context,
    private val workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val cameraPhotos = getRecentMediaPhotos(appContext)
            if (cameraPhotos.isNotEmpty()) {
                queuePhotosForBackup(cameraPhotos)
            } else {
                val triggerList = workerParams.triggeredContentUris
                if (triggerList.isNotEmpty()) {
                    queuePhotosForBackup(triggerList)
                }
            }

            // Enqueue OfflineUploadWorker and Foreground Service for cloud upload processing
            OfflineUploadWorker.enqueueWork(appContext)
            PhotoSyncForegroundService.startSync(appContext)

            Result.success()
        } catch (e: Exception) {
            Log.e("AutoBackupWorker", "Auto backup error: ${e.localizedMessage}", e)
            Result.retry()
        }
    }

    private suspend fun queuePhotosForBackup(uris: List<Uri>) {
        val db = AppDatabase.getInstance(appContext)
        val offlineDao = db.offlineUploadDao()
        val photoDao = db.photoDao()

        val currentUser = FirebaseAuth.getInstance().currentUser
        val uid = currentUser?.uid ?: "anonymous"

        val existingPending = offlineDao.getAllPendingUploads().map { it.uriString }.toSet()
        val prefs = appContext.getSharedPreferences("anant_auto_backup_prefs", Context.MODE_PRIVATE)
        val lastProcessedUri = prefs.getString("last_processed_camera_uri", null)

        var newlyQueuedCount = 0

        for (uri in uris) {
            val uriStr = uri.toString()
            if (uriStr == lastProcessedUri) continue

            // 1. Check if already in offline pending queue
            if (existingPending.contains(uriStr)) continue

            // 2. Compute file hash for deduplication
            val fileHash = try {
                ImageUtils.calculateFileHash(appContext, uri)
            } catch (_: Exception) {
                ""
            }

            // 3. Deduplication check in Room local_photos DB
            if (fileHash.isNotEmpty()) {
                val localPhoto = photoDao.getPhotoByHash(uid, fileHash)
                if (localPhoto != null && !localPhoto.isDeleted) {
                    continue // Skip existing photo
                }
            }

            // 4. Insert into OfflineUploadEntity queue
            val entity = OfflineUploadEntity(
                uriString = uriStr,
                currentView = "AUTO_BACKUP"
            )
            offlineDao.insert(entity)
            newlyQueuedCount++
        }

        if (uris.isNotEmpty()) {
            prefs.edit { putString("last_processed_camera_uri", uris.first().toString()) }
        }

        if (newlyQueuedCount > 0) {
            showAutoBackupNotification(appContext, "$newlyQueuedCount photo(s) queued for background cloud backup.")
        }
    }

    private fun getRecentMediaPhotos(context: Context): List<Uri> {
        if (!ImageUtils.hasStoragePermission(context)) return emptyList()

        val list = mutableListOf<Uri>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_ADDED
        )
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                var count = 0
                while (cursor.moveToNext() && count < 10) {
                    if (idColumn != -1) {
                        val id = cursor.getLong(idColumn)
                        val contentUri = Uri.withAppendedPath(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                            id.toString()
                        )
                        list.add(contentUri)
                        count++
                    }
                }
            }
        } catch (e: SecurityException) {
            Log.e("AutoBackupWorker", "Permission error querying media photos: ${e.localizedMessage}")
        } catch (e: Exception) {
            Log.e("AutoBackupWorker", "Error querying media photos: ${e.localizedMessage}")
        }
        return list
    }

    companion object {
        const val WORK_NAME = "auto_photo_backup_periodic_work"

        suspend fun queuePhotoDirectly(context: Context, info: UniversalMediaObserver.MediaPhotoInfo) {
            withContext(Dispatchers.IO) {
                try {
                    val db = AppDatabase.getInstance(context)
                    val offlineDao = db.offlineUploadDao()
                    val photoDao = db.photoDao()

                    val currentUser = FirebaseAuth.getInstance().currentUser
                    val uid = currentUser?.uid ?: "anonymous"

                    val uriStr = info.uri.toString()

                    // 1. Check pending queue
                    val pendingList = offlineDao.getAllPendingUploads().map { it.uriString }.toSet()
                    if (pendingList.contains(uriStr)) return@withContext

                    // 2. Compute file hash for deduplication
                    val fileHash = try {
                        ImageUtils.calculateFileHash(context, info.uri)
                    } catch (_: Exception) {
                        ""
                    }

                    // 3. Room deduplication
                    if (fileHash.isNotEmpty()) {
                        val localPhoto = photoDao.getPhotoByHash(uid, fileHash)
                        if (localPhoto != null && !localPhoto.isDeleted) return@withContext
                    }

                    // 4. Queue and trigger foreground service
                    val entity = OfflineUploadEntity(
                        uriString = uriStr,
                        currentView = info.bucketName
                    )
                    offlineDao.insert(entity)

                    OfflineUploadWorker.enqueueWork(context)
                    PhotoSyncForegroundService.startSync(context)
                } catch (e: Exception) {
                    Log.e("AutoBackupWorker", "Error in queuePhotoDirectly: ${e.localizedMessage}")
                }
            }
        }

        fun registerPeriodicWork(context: Context) {
            try {
                val wifiOnly = CameraBackupObserver.isWifiOnlyBackup(context)
                val networkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED

                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(networkType)
                    .addContentUriTrigger(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        true
                    )
                    .build()

                val workRequest = PeriodicWorkRequestBuilder<AutoBackupWorker>(
                    15, TimeUnit.MINUTES
                )
                    .setConstraints(constraints)
                    .build()

                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    workRequest
                )
            } catch (e: Exception) {
                Log.e("AutoBackupWorker", "Failed to register periodic work: ${e.localizedMessage}")
            }
        }

        private fun showAutoBackupNotification(context: Context, message: String) {
            try {
                val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val largeIconBitmap = try {
                    BitmapFactory.decodeResource(context.resources, R.drawable.app_logo)
                        ?: BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher)
                } catch (_: Exception) {
                    null
                }

                val notificationBuilder = NotificationCompat.Builder(context, AnantGalleryApp.UPLOAD_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_photos)
                    .setContentTitle("Auto Background Sync")
                    .setContentText(message)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .setAutoCancel(true)

                if (largeIconBitmap != null) {
                    notificationBuilder.setLargeIcon(largeIconBitmap)
                }

                notificationManager?.notify((System.currentTimeMillis() % 10000).toInt(), notificationBuilder.build())
            } catch (_: Exception) {
                // Safe catch
            }
        }
    }
}
