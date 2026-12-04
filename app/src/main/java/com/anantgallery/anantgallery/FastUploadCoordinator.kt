package com.anantgallery.anantgallery

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.work.WorkManager
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest

object FastUploadCoordinator {

    private const val TAG = "FastUploadCoordinator"
    private const val CHUNK_SIZE = 10
    private const val CONCURRENCY_LIMIT = 4

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeStagingJob: Job? = null

    private data class StagedResult(
        val file: File,
        val fileName: String,
        val fileSize: Long,
        val contentHash: String,
        val viewContext: String
    )

    /**
     * Entry point for multi-photo uploads (In-App Selection & External Share Intents)
     */
    fun processUploads(context: Context, uris: List<Uri>, viewContext: String = "GRID") {
        if (uris.isEmpty()) return

        val appContext = context.applicationContext
        val totalSelectedCount = uris.size

        // Monotonic Session ID generation
        val sessionId = UploadProgressTracker.startPreparing(totalSelectedCount)

        activeStagingJob?.cancel()
        activeStagingJob = scope.launch {
            try {
                val stagingDir = File(appContext.filesDir, "pending_uploads").apply {
                    if (!exists()) mkdirs()
                }

                val db = AppDatabase.getInstance(appContext)
                val offlineDao = db.offlineUploadDao()
                val photoDao = db.photoDao()

                // O(1) In-Memory Duplicate Filter setup
                val uid = FirebaseAuth.getInstance().currentUser?.uid ?: "anonymous"
                val existingKeysSet = HashSet<String>()

                // Load existing photo hashes & file specs from Room
                val localPhotos = photoDao.getAllPhotosList(uid)
                for (photo in localPhotos) {
                    if (photo.contentHash.isNotEmpty()) existingKeysSet.add(photo.contentHash)
                    if (photo.fileHash.isNotEmpty()) existingKeysSet.add(photo.fileHash)
                    if (photo.originalFileName.isNotEmpty()) {
                        existingKeysSet.add("${photo.originalFileName}_${photo.originalFileSize}")
                        existingKeysSet.add("${photo.originalFileName}_${photo.fileSize}")
                    }
                }

                // Load existing pending upload hashes & specs from Room
                val pendingUploads = offlineDao.getAllPendingUploads()
                for (pending in pendingUploads) {
                    if (pending.contentHash.isNotEmpty()) existingKeysSet.add(pending.contentHash)
                    if (pending.fileName.isNotEmpty()) {
                        existingKeysSet.add("${pending.fileName}_${pending.fileSize}")
                    }
                }

                val seenInBatchKeys = mutableSetOf<String>()
                val semaphore = Semaphore(CONCURRENCY_LIMIT)
                val chunks = uris.chunked(CHUNK_SIZE)

                var skippedCount = 0
                val stagedEntities = mutableListOf<OfflineUploadEntity>()

                for (chunk in chunks) {
                    if (!UploadProgressTracker.isSessionActive(sessionId)) {
                        stagedEntities.forEach { deleteFileFromUri(it.uriString) }
                        return@launch
                    }

                    val stagedResults = chunk.map { uri ->
                        async {
                            semaphore.withPermit {
                                stageAndHashUri(appContext, uri, stagingDir, viewContext)
                            }
                        }
                    }.awaitAll().filterNotNull()

                    for (staged in stagedResults) {
                        val keyFileNameSize = "${staged.fileName}_${staged.fileSize}"
                        val isDuplicate = (staged.contentHash.isNotEmpty() && existingKeysSet.contains(staged.contentHash)) ||
                                existingKeysSet.contains(keyFileNameSize) ||
                                (staged.contentHash.isNotEmpty() && seenInBatchKeys.contains(staged.contentHash)) ||
                                seenInBatchKeys.contains(keyFileNameSize)

                        if (isDuplicate) {
                            staged.file.delete()
                            skippedCount++
                        } else {
                            if (staged.contentHash.isNotEmpty()) seenInBatchKeys.add(staged.contentHash)
                            seenInBatchKeys.add(keyFileNameSize)

                            stagedEntities.add(
                                OfflineUploadEntity(
                                    uriString = staged.file.toUri().toString(),
                                    currentView = viewContext,
                                    addedAt = System.currentTimeMillis(),
                                    contentHash = staged.contentHash,
                                    fileSize = staged.fileSize,
                                    fileName = staged.fileName,
                                    status = "PENDING"
                                )
                            )
                        }
                    }
                }

                if (!UploadProgressTracker.isSessionActive(sessionId)) {
                    stagedEntities.forEach { deleteFileFromUri(it.uriString) }
                    return@launch
                }

                if (stagedEntities.isEmpty()) {
                    if (skippedCount > 0) {
                        UploadProgressTracker.onAllDuplicatesSkipped(totalSelectedCount)
                        Handler(Looper.getMainLooper()).post {
                            Toast.makeText(
                                appContext,
                                "All $totalSelectedCount photos are already saved in Anant Cloud",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    } else {
                        UploadProgressTracker.onFailed("Failed to stage photos for upload")
                    }
                    return@launch
                }

                // Batch insert unique staged entities into Room
                offlineDao.insertAll(stagedEntities)
                Log.d(TAG, "Staged & inserted ${stagedEntities.size} unique new photos ($skippedCount duplicates skipped)")

                UploadProgressTracker.updateProgress(
                    completed = 0,
                    total = stagedEntities.size,
                    bytesWritten = 0L,
                    totalBytesEstimated = stagedEntities.size * 2_000_000L,
                    bytesPerSecond = 0L,
                    skippedCount = skippedCount,
                    currentFile = "Starting turbo upload..."
                )

                // Enqueue WorkManager for unique new photos
                FastBatchUploadWorker.enqueueWork(appContext)

            } catch (e: Throwable) {
                Log.e(TAG, "Error in staging pipeline: ${e.message}", e)
                UploadProgressTracker.onFailed("Staging error: ${e.localizedMessage}")
            }
        }
    }

    /**
     * Bulletproof Cancel: Immediately invalidates session, cancels jobs/WorkManager/OkHttp,
     * and purges DB rows and staged files on Dispatchers.IO.
     */
    fun cancelUpload(context: Context) {
        val appContext = context.applicationContext
        UploadProgressTracker.invalidateSession()

        activeStagingJob?.cancel()
        activeStagingJob = null

        UploadQueueManager.cancelUpload(appContext, showToast = false)

        try {
            val wm = WorkManager.getInstance(appContext)
            wm.cancelUniqueWork(FastBatchUploadWorker.WORK_NAME)
            wm.cancelUniqueWork(OfflineUploadWorker.WORK_NAME)
            wm.cancelAllWorkByTag(FastBatchUploadWorker.WORK_NAME)
            wm.cancelAllWorkByTag(OfflineUploadWorker.WORK_NAME)
        } catch (e: Exception) {
            Log.e(TAG, "WorkManager cancel error: ${e.message}")
        }

        try {
            NetworkClient.okHttpClient.dispatcher.cancelAll()
        } catch (e: Exception) {
            Log.e(TAG, "OkHttp dispatcher cancel error: ${e.message}")
        }

        scope.launch {
            try {
                val db = AppDatabase.getInstance(appContext)
                db.offlineUploadDao().clearAll()

                val stagingDir = File(appContext.filesDir, "pending_uploads")
                if (stagingDir.exists()) {
                    stagingDir.listFiles()?.forEach { it.delete() }
                }
                Log.d(TAG, "Purged all pending_uploads files and database rows")
            } catch (e: Exception) {
                Log.e(TAG, "Purge files/DB error: ${e.message}")
            }
        }

        Handler(Looper.getMainLooper()).post {
            Toast.makeText(appContext, "Upload cancelled", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stageAndHashUri(
        context: Context,
        uri: Uri,
        stagingDir: File,
        viewContext: String
    ): StagedResult? {
        return try {
            val fileName = getFileName(context, uri)
            val tempFile = File(stagingDir, "staged_${System.currentTimeMillis()}_${(1000..9999).random()}.jpg")
            val md = MessageDigest.getInstance("SHA-256")

            context.contentResolver.openInputStream(uri)?.use { rawInput ->
                DigestInputStream(rawInput, md).use { digestInput ->
                    tempFile.outputStream().use { output ->
                        digestInput.copyTo(output, bufferSize = 32 * 1024)
                    }
                }
            }

            if (!tempFile.exists() || tempFile.length() == 0L) {
                tempFile.delete()
                return null
            }

            val hashBytes = md.digest()
            val hexHash = hashBytes.joinToString("") { "%02x".format(it) }
            val fileSize = tempFile.length()

            StagedResult(
                file = tempFile,
                fileName = fileName,
                fileSize = fileSize,
                contentHash = hexHash,
                viewContext = viewContext
            )
        } catch (e: Throwable) {
            Log.e(TAG, "Failed staging URI ($uri): ${e.message}")
            null
        }
    }

    private fun deleteFileFromUri(uriString: String) {
        try {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file" || uriString.startsWith("/")) {
                val file = File(uri.path ?: "")
                if (file.exists()) file.delete()
            }
        } catch (_: Exception) {}
    }

    private fun getFileName(context: Context, uri: Uri): String {
        return try {
            var name: String? = null
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx != -1) name = cursor.getString(idx)
                }
            }
            name ?: uri.lastPathSegment ?: "photo_${System.currentTimeMillis()}.jpg"
        } catch (_: Exception) {
            uri.lastPathSegment ?: "photo_${System.currentTimeMillis()}.jpg"
        }
    }

    /**
     * Helper to extract Uri list from Share Intent (ACTION_SEND & ACTION_SEND_MULTIPLE)
     */
    fun extractUrisFromIntent(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val uris = mutableListOf<Uri>()

        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: intent.clipData?.getItemAt(0)?.uri
                if (uri != null) uris.add(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (!list.isNullOrEmpty()) {
                    uris.addAll(list.filterNotNull())
                } else {
                    val clipData = intent.clipData
                    if (clipData != null) {
                        for (i in 0 until clipData.itemCount) {
                            clipData.getItemAt(i).uri?.let { uris.add(it) }
                        }
                    }
                }
            }
        }
        return uris.distinct()
    }
}
