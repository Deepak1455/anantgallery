package com.anantgallery.anantgallery

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import coil.Coil
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

class UniversalMediaObserver(
    private val context: Context,
    handler: Handler = Handler(Looper.getMainLooper())
) : ContentObserver(handler) {

    private var debounceJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val parallelSemaphore = Semaphore(3)

    override fun onChange(selfChange: Boolean, uri: Uri?) {
        super.onChange(selfChange, uri)

        // 2-second debounce to batch burst camera shots & screenshots smoothly
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(2000.milliseconds)
            processNewCameraPhotos(context)
        }
    }

    private suspend fun processNewCameraPhotos(context: Context) {
        try {
            val recentPhotos = getRecentMediaPhotos(context, limit = 5)
            if (recentPhotos.isEmpty()) return

            val currentUser = FirebaseAuth.getInstance().currentUser ?: return
            val uid = currentUser.uid
            val userName = currentUser.displayName ?: "User"
            val userEmail = currentUser.email ?: ""
            val repository = PhotoRepository(context)
            val db = AppDatabase.getInstance(context)

            for (mediaInfo in recentPhotos) {
                scope.launch {
                    parallelSemaphore.withPermit {
                        try {
                            // 1. Calculate SHA-256 File Hash
                            val fileHash = ImageUtils.calculateFileHash(context, mediaInfo.uri)

                            // 2. Strict Deduplication Check in Room Local DB
                            val existingLocal = db.photoDao().getPhotoByHash(uid, fileHash)
                            if (existingLocal != null && !existingLocal.isDeleted) return@withPermit

                            // 3. Upload with 45-Second Timeout Guard
                            val uploadResult = withTimeoutOrNull(45_000L) {
                                repository.uploadPhoto(
                                    context = context,
                                    uri = mediaInfo.uri,
                                    uid = uid,
                                    userName = userName,
                                    userEmail = userEmail,
                                    currentView = mediaInfo.bucketName,
                                    isPro = true,
                                    targetAlbumId = null,
                                    onProgress = {}
                                )
                            }

                            if (uploadResult != null && uploadResult.isSuccess && uploadResult.getOrDefault(false)) {
                                // 4. Pre-cache local URI directly in Coil for 0ms rendering
                                val request = ImageRequest.Builder(context)
                                    .data(mediaInfo.uri)
                                    .size(320, 320)
                                    .precision(Precision.INEXACT)
                                    .allowHardware(true)
                                    .memoryCachePolicy(CachePolicy.ENABLED)
                                    .diskCachePolicy(CachePolicy.ENABLED)
                                    .build()
                                Coil.imageLoader(context).enqueue(request)
                            }
                        } catch (e: Exception) {
                            Log.e("UniversalMediaObserver", "Error uploading photo in observer: ${e.localizedMessage}")
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("UniversalMediaObserver", "Error in processNewCameraPhotos: ${e.localizedMessage}")
        }
    }

    data class MediaPhotoInfo(
        val uri: Uri,
        val filePath: String,
        val bucketName: String,
        val dateAdded: Long
    )

    companion object {
        fun register(context: Context): UniversalMediaObserver? {
            if (!ImageUtils.hasStoragePermission(context)) return null
            return try {
                val observer = UniversalMediaObserver(context.applicationContext)
                context.contentResolver.registerContentObserver(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    true,
                    observer
                )
                observer
            } catch (e: SecurityException) {
                Log.e("UniversalMediaObserver", "Permission denied to register observer: ${e.localizedMessage}")
                null
            } catch (e: Exception) {
                Log.e("UniversalMediaObserver", "Failed to register observer: ${e.localizedMessage}")
                null
            }
        }

        fun getRecentMediaPhotos(context: Context, limit: Int = 5): List<MediaPhotoInfo> {
            if (!ImageUtils.hasStoragePermission(context)) return emptyList()
            val list = mutableListOf<MediaPhotoInfo>()
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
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
                    val idIndex = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                    val dataIndex = cursor.getColumnIndex(MediaStore.Images.Media.DATA)
                    val bucketIndex = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                    val dateIndex = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)

                    var count = 0
                    while (cursor.moveToNext() && count < limit) {
                        if (idIndex != -1) {
                            val id = cursor.getLong(idIndex)
                            val path = if (dataIndex != -1) cursor.getString(dataIndex) ?: "" else ""
                            val bucket = if (bucketIndex != -1) cursor.getString(bucketIndex) ?: "Camera" else "Camera"
                            val dateAdded = if (dateIndex != -1) cursor.getLong(dateIndex) else System.currentTimeMillis() / 1000

                            val contentUri = Uri.withAppendedPath(
                                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                                id.toString()
                            )
                            list.add(MediaPhotoInfo(contentUri, path, bucket, dateAdded))
                            count++
                        }
                    }
                }
            } catch (e: SecurityException) {
                Log.e("UniversalMediaObserver", "Permission query error: ${e.localizedMessage}")
            } catch (e: Exception) {
                Log.e("UniversalMediaObserver", "Query error: ${e.localizedMessage}")
            }
            return list
        }
    }
}
