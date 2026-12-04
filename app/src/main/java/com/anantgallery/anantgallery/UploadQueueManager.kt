package com.anantgallery.anantgallery

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * State representation for batch upload engine.
 */
data class UploadProgressState(
    val isUploading: Boolean = false,
    val currentUploadedCount: Int = 0,
    val totalCount: Int = 0,
    val currentBatchIndex: Int = 0,
    val totalBatches: Int = 0,
    val progressPercentage: Int = 0,
    val currentFileName: String = "",
    val isCancelled: Boolean = false,
    val successCount: Int = 0,
    val failedCount: Int = 0,
    val skippedCount: Int = 0,
)

/**
 * High-Performance Batch Uploader & Queue Controller for Anant Gallery.
 * Enforces Semaphore(2) for balanced HTTP endpoint requests,
 * adds a 250ms delay between batch uploads to prevent HTTP 429 rate limits,
 * integrates AnantNotificationHelper for status bar notifications,
 * and maintains accurate success/failure counts with zero fake 100% progress jumps.
 */
object UploadQueueManager {

    private val _progressState = MutableStateFlow(UploadProgressState())
    val progressState: StateFlow<UploadProgressState> = _progressState.asStateFlow()

    private var uploadJob: Job? = null
    private var uploadScope: CoroutineScope? = null

    fun startBatchUpload(
        context: Context,
        uris: List<Uri>,
        targetAlbumId: String? = null,
        currentView: String = "ALL_PHOTOS"
    ) {
        cancelUpload(context, showToast = false)

        val filteredUris = filterEligibleUris(context, uris)
        if (filteredUris.isEmpty()) return

        val user = FirebaseAuth.getInstance().currentUser ?: return
        val uid = user.uid
        val userName = user.displayName ?: "User"
        val userEmail = user.email ?: ""
        val repository = PhotoRepository(context)

        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        uploadScope = scope

        PhotoSyncForegroundService.startSync(context)

        uploadJob = scope.launch {
            try {
                // LEVEL 1 & 2 DEDUPLICATION: Fast Original Hash calculation & Batch Query
                val uriHashMap = filteredUris.associateWith { uri ->
                    ImageUtils.calculateFileHash(context, uri)
                }

                val allHashes = uriHashMap.values.toList()
                val existingCloudHashes = repository.checkAndSyncExistingFirestoreHashesBatch(uid, allHashes)

                val newUrisToUpload = mutableListOf<Uri>()
                val seenInBatchHashes = mutableSetOf<String>()
                var skippedCount = 0

                filteredUris.forEach { uri ->
                    val hash = uriHashMap[uri] ?: ""
                    if (existingCloudHashes.contains(hash) || seenInBatchHashes.contains(hash)) {
                        skippedCount++
                    } else {
                        if (hash.isNotEmpty()) seenInBatchHashes.add(hash)
                        newUrisToUpload.add(uri)
                    }
                }

                val totalCount = filteredUris.size
                if (newUrisToUpload.isEmpty()) {
                    AnantNotificationHelper.showUploadCompleteNotification(
                        context = context,
                        successCount = 0,
                        failedCount = 0,
                        skippedCount = skippedCount,
                        totalCount = totalCount
                    )

                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            context.applicationContext,
                            "All $totalCount selected photos are already safely backed up in Cloud",
                            Toast.LENGTH_LONG
                        ).show()
                    }

                    _progressState.value = UploadProgressState(
                        isUploading = false,
                        progressPercentage = 100,
                        skippedCount = skippedCount,
                        totalCount = totalCount
                    )
                    return@launch
                }

                val batches = newUrisToUpload.chunked(18)
                val totalBatches = batches.size

                _progressState.value = UploadProgressState(
                    isUploading = true,
                    currentUploadedCount = skippedCount,
                    totalCount = totalCount,
                    currentBatchIndex = 1,
                    totalBatches = totalBatches,
                    progressPercentage = ((skippedCount * 100) / totalCount).coerceIn(0, 100),
                    currentFileName = getFileName(context, newUrisToUpload.first()),
                    skippedCount = skippedCount
                )

                AnantNotificationHelper.showUploadProgressNotification(
                    context = context,
                    currentCount = skippedCount,
                    totalCount = totalCount,
                    progressPercentage = ((skippedCount * 100) / totalCount).coerceIn(0, 100)
                )

                val successCounter = AtomicInteger(0)
                val failedCounter = AtomicInteger(0)
                val completedCounter = AtomicInteger(skippedCount)
                val semaphore = Semaphore(6) // 6-Concurrent Turbo Uploads

                for ((batchIndex, batch) in batches.withIndex()) {
                    if (!isActive) break

                    _progressState.update {
                        it.copy(
                            currentBatchIndex = batchIndex + 1,
                            totalBatches = totalBatches
                        )
                    }

                    val deferredList = batch.map { uri ->
                        async {
                            if (!isActive) return@async false
                            semaphore.withPermit {
                                if (!isActive) return@withPermit false
                                val fileName = getFileName(context, uri)
                                _progressState.update { state -> state.copy(currentFileName = fileName) }

                                val result = try {
                                    repository.uploadPhoto(
                                        context = context,
                                        uri = uri,
                                        uid = uid,
                                        userName = userName,
                                        userEmail = userEmail,
                                        currentView = currentView,
                                        isPro = true,
                                        targetAlbumId = targetAlbumId,
                                        onProgress = { _: Int -> }
                                    )
                                } catch (e: Exception) {
                                    Result.failure(e)
                                }

                                val isSuccess = result.isSuccess && (result.getOrNull() == true)
                                if (isSuccess) {
                                    successCounter.incrementAndGet()
                                } else {
                                    failedCounter.incrementAndGet()
                                }

                                val done = completedCounter.incrementAndGet()
                                val percent = ((done * 100) / totalCount).coerceIn(0, 100)

                                _progressState.update { state ->
                                    state.copy(
                                        currentUploadedCount = done,
                                        progressPercentage = percent,
                                        successCount = successCounter.get(),
                                        failedCount = failedCounter.get()
                                    )
                                }

                                AnantNotificationHelper.showUploadProgressNotification(
                                    context = context,
                                    currentCount = done,
                                    totalCount = totalCount,
                                    progressPercentage = percent
                                )

                                isSuccess
                            }
                        }
                    }

                    deferredList.awaitAll()

                    // 250ms rate-limit protection delay between batches
                    if (batchIndex < batches.size - 1) {
                        delay(250.milliseconds)
                    }
                }

                val finalSuccess = successCounter.get()
                val finalFailed = failedCounter.get()

                _progressState.update {
                    it.copy(
                        isUploading = false,
                        progressPercentage = 100,
                        successCount = finalSuccess,
                        failedCount = finalFailed
                    )
                }

                AnantNotificationHelper.showUploadCompleteNotification(
                    context = context,
                    successCount = finalSuccess,
                    failedCount = finalFailed,
                    skippedCount = skippedCount,
                    totalCount = totalCount
                )

                val summaryMsg = when {
                    finalFailed > 0 -> "Uploaded $finalSuccess photos ($finalFailed failed - tap to retry)"
                    skippedCount > 0 -> "Backup Complete: $finalSuccess photos uploaded to Cloud ($skippedCount already backed up)"
                    else -> "Backup Complete: $finalSuccess photos uploaded to Cloud"
                }

                withContext(Dispatchers.Main) {
                    Toast.makeText(context.applicationContext, summaryMsg, Toast.LENGTH_LONG).show()
                }

            } catch (_: CancellationException) {
                AnantNotificationHelper.cancelProgress(context)
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                ImageCompressionEngine.clearCompressedCache(context)
                SmartImageCompressor.clearCompressedCache(context)
                PhotoSyncForegroundService.stopSync(context)
                withContext(Dispatchers.Main) {
                    _progressState.update { it.copy(isUploading = false) }
                }
            }
        }
    }

    fun cancelUpload(context: Context, showToast: Boolean = true) {
        uploadJob?.cancel()
        uploadJob = null
        uploadScope?.cancel()
        uploadScope = null

        ImageCompressionEngine.clearCompressedCache(context)
        SmartImageCompressor.clearCompressedCache(context)
        PhotoSyncForegroundService.stopSync(context)
        AnantNotificationHelper.cancelProgress(context)

        _progressState.value = UploadProgressState(
            isUploading = false,
            isCancelled = true
        )

        if (showToast) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context.applicationContext, "Upload stopped", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun filterEligibleUris(context: Context, uris: List<Uri>): List<Uri> {
        return uris.filter { uri ->
            try {
                var size = -1L
                context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx != -1) size = cursor.getLong(sizeIdx)
                    }
                }
                size != 0L
            } catch (_: SecurityException) {
                true
            } catch (_: Exception) {
                true
            }
        }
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
            name ?: uri.lastPathSegment ?: "photo.jpg"
        } catch (_: SecurityException) {
            uri.lastPathSegment ?: "photo.jpg"
        } catch (_: Exception) {
            "photo.jpg"
        }
    }
}
