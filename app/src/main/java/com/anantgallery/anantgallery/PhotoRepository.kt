package com.anantgallery.anantgallery

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import coil.Coil
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Response

class PhotoRepository(context: Context) {

    private val db = AppDatabase.getInstance(context)
    private val firestore = FirebaseFirestore.getInstance()
    private val photoDao = db.photoDao()
    private val offlineUploadDao = db.offlineUploadDao()

    private var photosSnapshotListener: ListenerRegistration? = null

    /**
     * Attaches a real-time snapshot listener to Firestore user_photos collection for [uid].
     * Query matches user_photos where uid == currentUid.
     * Caches all snapshot docs into local Room database for offline access & instant real-time updates.
     */
    fun startRealtimePhotoSync(uid: String) {
        stopRealtimeSync()

        photosSnapshotListener = firestore.collection("user_photos")
            .whereEqualTo("uid", uid)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener

                val photos = snapshot.documents.mapNotNull { doc ->
                    val photo = doc.toObject(UserPhoto::class.java) ?: return@mapNotNull null
                    val imgUrl = doc.getString("image")
                        ?: doc.getString("imageUrl")
                        ?: doc.getString("url")
                        ?: photo.image

                    val isFav = doc.getBoolean("isFavorite")
                        ?: doc.getBoolean("favorite")
                        ?: photo.isFavorite
                    val isDel = doc.getBoolean("isDeleted")
                        ?: doc.getBoolean("deleted")
                        ?: (doc.get("deletedAt") != null)
                        ?: photo.isDeleted
                    val isTrashedVal = doc.getBoolean("isTrashed")
                        ?: doc.getBoolean("trashed")
                        ?: (doc.get("trashedAt") != null)
                        ?: photo.isTrashedRaw
                    val trashedAtVal = doc.get("trashedAt") ?: photo.trashedAtRaw
                    val isHid = doc.getBoolean("isHidden")
                        ?: doc.getBoolean("hidden")
                        ?: photo.isHidden
                    val albumId = doc.getString("albumId") ?: photo.albumId

                    photo.copy(
                        id = doc.id,
                        image = imgUrl,
                        isFavorite = isFav,
                        isDeleted = isDel || isTrashedVal,
                        isTrashedRaw = isTrashedVal || isDel,
                        trashedAtRaw = trashedAtVal,
                        isHidden = isHid,
                        albumId = albumId
                    )
                }

                CoroutineScope(Dispatchers.IO).launch {
                    if (photos.isNotEmpty()) {
                        val entities = photos.map { it.toEntity() }
                        entities.chunked(200).forEach { chunk ->
                            photoDao.insertPhotos(chunk)
                        }
                        val validIds = photos.map { it.id }
                        syncDeletedPhotosSafely(uid, validIds)
                    }
                }
            }
    }

    private suspend fun syncDeletedPhotosSafely(uid: String, validIds: List<String>) = withContext(Dispatchers.IO) {
        if (validIds.isEmpty()) return@withContext
        val existingLocalIds = photoDao.getAllPhotoIds(uid)
        val validSet = validIds.toSet()
        val idsToDelete = existingLocalIds.filter { it !in validSet }
        if (idsToDelete.isNotEmpty()) {
            idsToDelete.chunked(200).forEach { chunk ->
                photoDao.deletePhotosByIds(chunk)
            }
        }
    }

    fun stopRealtimeSync() {
        photosSnapshotListener?.remove()
        photosSnapshotListener = null
    }

    private val activeUploadingHashes = Collections.synchronizedSet(mutableSetOf<String>())

    fun getPhotosFlow(uid: String): Flow<List<LocalPhotoEntity>> {
        startRealtimePhotoSync(uid)
        return photoDao.getAllPhotos(uid)
    }

    suspend fun moveToVaultBatch(ids: List<String>, uid: String) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        try {
            photoDao.updateHiddenStatusForBatch(ids, true)
            val batch = firestore.batch()
            ids.forEach { id ->
                val ref = firestore.collection("user_photos").document(id)
                batch.update(ref, "isHidden", true)
            }
            batch.commit().await()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    suspend fun restoreFromVaultBatch(ids: List<String>, uid: String) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        try {
            photoDao.updateHiddenStatusForBatch(ids, false)
            val batch = firestore.batch()
            ids.forEach { id ->
                val ref = firestore.collection("user_photos").document(id)
                batch.update(ref, "isHidden", false)
            }
            batch.commit().await()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    suspend fun isPhotoHashExists(uid: String, fileHash: String): Boolean = withContext(Dispatchers.IO) {
        if (fileHash.isEmpty()) return@withContext false
        val localPhoto = photoDao.getPhotoByHash(uid, fileHash)
        if (localPhoto != null && !localPhoto.isDeleted) return@withContext true

        try {
            val existingDocs = firestore.collection("user_photos")
                .whereEqualTo("uid", uid)
                .whereEqualTo("fileHash", fileHash)
                .whereEqualTo("isDeleted", false)
                .limit(1)
                .get()
                .await()
            !existingDocs.isEmpty
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Smart Firestore Batch Check & Restoration:
     * Checks a list of photo SHA-256 hashes against Firestore in smart batches of 30.
     * If any hashes are found in Firestore user_photos collection:
     * - Automatically caches/inserts the found UserPhoto docs into local Room DB as LocalPhotoEntity.
     * - Returns the set of existing hashes so upload to Storage is skipped & cloud badge (☁️✓) appears!
     */
    suspend fun checkAndSyncExistingFirestoreHashesBatch(
        uid: String,
        fileHashes: List<String>
    ): Set<String> = withContext(Dispatchers.IO) {
        val cleanHashes = fileHashes.filter { it.isNotEmpty() }.distinct()
        if (cleanHashes.isEmpty()) return@withContext emptySet()

        val existingHashes = mutableSetOf<String>()
        val newHashesToCheckInFirestore = mutableListOf<String>()

        // 1. Fast Local Room Check (0s)
        cleanHashes.forEach { hash ->
            val localPhoto = photoDao.getPhotoByHash(uid, hash)
            if (localPhoto != null && !localPhoto.isDeleted) {
                existingHashes.add(hash)
            } else {
                newHashesToCheckInFirestore.add(hash)
            }
        }

        if (newHashesToCheckInFirestore.isEmpty()) {
            return@withContext existingHashes
        }

        // 2. Batch Query to Firestore in chunks of 30
        val chunks = newHashesToCheckInFirestore.chunked(30)
        for (chunk in chunks) {
            try {
                val snapshot = firestore.collection("user_photos")
                    .whereEqualTo("uid", uid)
                    .whereIn("fileHash", chunk)
                    .whereEqualTo("isDeleted", false)
                    .get()
                    .await()

                if (!snapshot.isEmpty) {
                    val foundPhotos = snapshot.documents.mapNotNull { doc ->
                        val userPhoto = doc.toObject(UserPhoto::class.java) ?: return@mapNotNull null
                        val imgUrl = doc.getString("image")
                            ?: doc.getString("imageUrl")
                            ?: doc.getString("url")
                            ?: userPhoto.image

                        userPhoto.copy(id = doc.id, image = imgUrl)
                    }

                    if (foundPhotos.isNotEmpty()) {
                        val entities = foundPhotos.map { it.toEntity() }
                        photoDao.insertPhotos(entities)
                        foundPhotos.forEach { photo ->
                            if (photo.fileHash.isNotEmpty()) {
                                existingHashes.add(photo.fileHash)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Safe catch
            }
        }

        existingHashes
    }

    suspend fun uploadPhoto(
        context: Context,
        uri: Uri,
        uid: String,
        userName: String,
        userEmail: String,
        currentView: String,
        isPro: Boolean,
        targetAlbumId: String? = null,
        onProgress: (Int) -> Unit
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        // 1. Calculate Exact Original SHA-256 File Hash & Read Metadata BEFORE Compression
        val fileHash = ImageUtils.calculateFileHash(context, uri)
        val (originalFileName, originalFileSize) = extractOriginalFileInfo(context, uri)
        val fileKey = "${fileHash}_${originalFileName}_${originalFileSize}"

        // 2. Shield 2: In-Memory Active Upload Check (prevents parallel duplicate uploads)
        if (activeUploadingHashes.contains(fileHash) || activeUploadingHashes.contains(fileKey)) {
            return@withContext Result.failure(Exception("Photo is already being uploaded."))
        }

        // 2b. System Emergency Kill-Switch Check
        try {
            val appStatusDoc = firestore.collection("system_config").document("app_status").get().await()
            val isUploadPaused = appStatusDoc.getBoolean("uploadPaused") ?: false
            if (isUploadPaused) {
                return@withContext Result.failure(Exception("Cloud uploads are temporarily paused by administrator for maintenance."))
            }
        } catch (_: Exception) {}

        // 3. Local Room DB Duplicate Check
        val localPhoto = photoDao.getPhotoByHash(uid, fileHash)
        if (localPhoto != null && !localPhoto.isDeleted) {
            return@withContext Result.failure(Exception("Duplicate photo detected. Photo already exists in your gallery."))
        }

        activeUploadingHashes.add(fileHash)
        activeUploadingHashes.add(fileKey)

        // Shield 3: Deterministic Firestore Document ID based on userId_hash to prevent duplicate entries on retry
        val photoId = "${uid}_${fileHash.take(24)}"
        var tempCompressedFile: File? = null

        try {
            // 4. Remote Firestore Duplicate Check
            val existingDocs = firestore.collection("user_photos")
                .whereEqualTo("uid", uid)
                .whereEqualTo("fileHash", fileHash)
                .whereEqualTo("isDeleted", false)
                .get()
                .await()

            if (!existingDocs.isEmpty) {
                return@withContext Result.failure(Exception("Duplicate photo detected. Photo already exists in your gallery."))
            }

            // 5. Ensure instant 240x240 WebP micro-thumbnail is saved to disk before UI update
            ThumbnailCacheManager.generateThumbnailFromUri(context, photoId, uri)

            // Smart Zero-Loss Compression Engine (10MB -> ~800KB) + Fallback handling
            tempCompressedFile = SmartImageCompressor.compressForUpload(context, uri, photoId)
            val fileSize = tempCompressedFile.length()

            // Extract dominant color for soft ambient background placeholder
            val dominantColorHex = try {
                val thumbFile = ThumbnailCacheManager.getThumbnailFile(photoId)
                if (thumbFile != null) {
                    val bmp = BitmapFactory.decodeFile(thumbFile.absolutePath)
                    if (bmp != null) ThumbnailCacheManager.extractDominantColorHex(bmp) else "#1A1A24"
                } else "#1A1A24"
            } catch (_: Exception) { "#1A1A24" }

            // 6. Check Network Connectivity
            if (!isNetworkAvailable(context)) {
                queueOfflineUpload(context, uri, currentView)
                return@withContext Result.failure(Exception("No network available. Queued for offline upload."))
            }

            // 7. Online Upload via Service with 2 Retries (3 Attempts Total) & 45-Second Timeout Guard
            var response: Response<UploadResponse>? = null
            var lastException: Exception? = null
            val plainBytes = tempCompressedFile.readBytes()

            for (attempt in 1..3) {
                try {
                    val encryptedBytes = CryptoSecurityManager.encryptBytes(plainBytes)
                    val anonymousFileName = "ag_${System.currentTimeMillis()}.bin"

                    val requestBody = encryptedBytes.toRequestBody("application/octet-stream".toMediaTypeOrNull())
                    val countingBody = CountingRequestBody(requestBody) { _, _, percentage ->
                        onProgress(percentage)
                    }
                    val part = MultipartBody.Part.createFormData(
                        "file",
                        anonymousFileName,
                        countingBody
                    )

                    response = withTimeoutOrNull(45000L) {
                        NetworkClient.telegramUploadService.uploadPhoto(part)
                    }

                    if (response != null && response.isSuccessful && response.body()?.ok == true) {
                        val body = response.body()
                        val resFileId = body?.fileId ?: ""
                        val resFileUrl = body?.fileUrl ?: ""
                        if (resFileId.isNotEmpty() || resFileUrl.isNotEmpty()) {
                            break
                        }
                    }
                } catch (e: Exception) {
                    lastException = e
                }
                if (attempt < 3) {
                    delay(1000.milliseconds) // 1-second backoff between retries
                }
            }

            if (response != null && response.isSuccessful && response.body()?.ok == true) {
                val uploadResult = response.body()!!
                val fileId = uploadResult.fileId ?: ""
                var imageUrl = uploadResult.fileUrl ?: ""
                if (imageUrl.isNotEmpty() && imageUrl.startsWith("/api/")) {
                    imageUrl = "https://anant-gallery.vercel.app$imageUrl"
                }

                if (fileId.isEmpty() && imageUrl.isEmpty()) {
                    queueOfflineUpload(context, uri, currentView)
                    return@withContext Result.failure(Exception("Empty fileId/imageUrl returned from upload server."))
                }

                val currentTime = System.currentTimeMillis()

                // Smart AI Auto-Folder Router (WhatsApp, Camera, Screenshots, Instagram, Telegram, Downloads)
                val autoAlbumName = detectAutoAlbumName(context, uri, originalFileName)
                val autoAlbumId = if (!autoAlbumName.isNullOrEmpty()) {
                    getOrCreateAutoAlbum(uid, autoAlbumName, imageUrl)
                } else null

                val finalAlbumId = targetAlbumId ?: autoAlbumId

                val userPhoto = UserPhoto(
                    id = photoId,
                    uid = uid,
                    userName = userName,
                    userEmail = userEmail,
                    image = imageUrl,
                    fileId = fileId,
                    fileHash = fileHash,
                    fileSize = fileSize,
                    originalFileName = originalFileName,
                    originalFileSize = originalFileSize,
                    dominantColorHex = dominantColorHex,
                    createdAtRaw = currentTime,
                    isFavorite = false,
                    isHidden = false,
                    isDeleted = false,
                    deletedAtRaw = null,
                    albumId = finalAlbumId
                )

                // Save to Firestore (Deterministic Document ID overwrites on retry)
                firestore.collection("user_photos").document(photoId).set(userPhoto).await()

                // Cache in Room DB
                val localPhotoEntity = LocalPhotoEntity(
                    id = photoId,
                    uid = uid,
                    imageUrl = imageUrl,
                    fileId = fileId,
                    fileHash = fileHash,
                    fileSize = fileSize,
                    createdAt = currentTime,
                    isFavorite = false,
                    isHidden = false,
                    isDeleted = false,
                    deletedAt = null,
                    albumId = finalAlbumId,
                    originalFileName = originalFileName,
                    originalFileSize = originalFileSize,
                    dominantColorHex = dominantColorHex
                )
                photoDao.insertPhoto(localPhotoEntity)

                // 1. AUTO-SAVE LOW-MB FULLSCREEN COPY INTO DISK CACHE DURING UPLOAD
                savePhotoToCoilDiskCache(context, localPhotoEntity, plainBytes)

                if (!finalAlbumId.isNullOrEmpty()) {
                    updateAlbumCoverIfNeeded(finalAlbumId)
                }

                Result.success(true)
            } else {
                queueOfflineUpload(context, uri, currentView)
                Result.failure(lastException ?: Exception("Upload failed after 3 attempts."))
            }
        } catch (e: Exception) {
            queueOfflineUpload(context, uri, currentView)
            Result.failure(e)
        } finally {
            activeUploadingHashes.remove(fileHash)
            activeUploadingHashes.remove(fileKey)
            try { tempCompressedFile?.delete() } catch (_: Exception) {}
        }
    }

    /**
     * Uploads user profile avatar photo specifically for DP.
     * Uploads the avatar file to the cloud, updates Auth profile & Firestore user doc `photoUrl`.
     * DOES NOT store a record in `user_photos` / `local_photos` so it never appears in the gallery timeline!
     */
    suspend fun uploadProfileAvatar(
        context: Context,
        uri: Uri,
        uid: String,
        onProgress: (Int) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val imageBytes = ImageUtils.compressBitmap(context, uri, isPro = true)
            val requestBody = imageBytes.toRequestBody("image/jpeg".toMediaTypeOrNull())
            val countingBody = CountingRequestBody(requestBody) { _, _, percentage ->
                onProgress(percentage)
            }
            val part = MultipartBody.Part.createFormData("file", "avatar_${uid}_${System.currentTimeMillis()}.jpg", countingBody)

            val response = NetworkClient.telegramUploadService.uploadPhoto(part)

            if (response.isSuccessful && response.body()?.ok == true) {
                var imageUrl = response.body()?.fileUrl ?: ""
                if (imageUrl.isNotEmpty() && imageUrl.startsWith("/api/")) {
                    imageUrl = "https://anant-gallery.vercel.app$imageUrl"
                }
                if (imageUrl.isNotEmpty()) {
                    val user = FirebaseAuth.getInstance().currentUser
                    if (user != null) {
                        val profileUpdates = UserProfileChangeRequest.Builder()
                            .setPhotoUri(Uri.parse(imageUrl))
                            .build()
                        user.updateProfile(profileUpdates).await()
                    }

                    firestore.collection("users").document(uid)
                        .set(mapOf("photoUrl" to imageUrl), SetOptions.merge())
                        .await()

                    Result.success(imageUrl)
                } else {
                    Result.failure(Exception("Failed to obtain avatar image URL."))
                }
            } else {
                Result.failure(Exception("Avatar upload failed: ${response.message()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun queueOfflineUpload(context: Context, uri: Uri, currentView: String) {
        val offlineEntity = OfflineUploadEntity(
            uriString = uri.toString(),
            currentView = currentView
        )
        offlineUploadDao.insert(offlineEntity)
        OfflineUploadWorker.enqueueWork(context)
    }

    fun toggleFavorite(photoId: String, isFav: Boolean, onComplete: (Boolean) -> Unit = {}) {
        CoroutineScope(Dispatchers.IO).launch {
            photoDao.updateFavorite(photoId, isFav)
        }
        val updates = mapOf<String, Any>(
            "isFavorite" to isFav,
            "favorite" to isFav
        )
        firestore.collection("user_photos").document(photoId)
            .update(updates)
            .addOnSuccessListener { onComplete(true) }
            .addOnFailureListener {
                firestore.collection("user_photos").document(photoId)
                    .set(updates, SetOptions.merge())
                    .addOnCompleteListener { task -> onComplete(task.isSuccessful) }
            }
    }

    fun batchToggleFavorite(photoIds: List<String>, isFav: Boolean = true, onComplete: (Boolean) -> Unit = {}) {
        if (photoIds.isEmpty()) {
            onComplete(true)
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            photoIds.forEach { id ->
                photoDao.updateFavorite(id, isFav)
            }
        }
        val batch = firestore.batch()
        val updates = mapOf<String, Any>(
            "isFavorite" to isFav,
            "favorite" to isFav
        )
        photoIds.forEach { id ->
            val ref = firestore.collection("user_photos").document(id)
            batch.update(ref, updates)
        }
        batch.commit().addOnCompleteListener { task ->
            onComplete(task.isSuccessful)
        }
    }

    fun moveToTrash(photoId: String, onComplete: (Boolean) -> Unit = {}) {
        val currentTime = System.currentTimeMillis()
        CoroutineScope(Dispatchers.IO).launch {
            photoDao.updateTrashStatus(photoId, true, currentTime)
        }
        val updates = mapOf<String, Any>(
            "isTrashed" to true,
            "trashedAt" to currentTime,
            "isDeleted" to true,
            "deleted" to true,
            "deletedAt" to Timestamp(currentTime / 1000, 0),
            "isHidden" to false,
            "isPrivate" to false
        )
        firestore.collection("user_photos").document(photoId)
            .update(updates)
            .addOnSuccessListener { onComplete(true) }
            .addOnFailureListener { onComplete(false) }
    }

    fun batchMoveToTrash(photoIds: List<String>, onComplete: (Boolean) -> Unit = {}) {
        if (photoIds.isEmpty()) {
            onComplete(true)
            return
        }
        val currentTime = System.currentTimeMillis()
        CoroutineScope(Dispatchers.IO).launch {
            photoIds.forEach { id ->
                photoDao.updateTrashStatus(id, true, currentTime)
            }
        }
        val batch = firestore.batch()
        val updates = mapOf<String, Any>(
            "isTrashed" to true,
            "trashedAt" to currentTime,
            "isDeleted" to true,
            "deleted" to true,
            "deletedAt" to Timestamp(currentTime / 1000, 0),
            "isHidden" to false,
            "isPrivate" to false
        )
        photoIds.forEach { id ->
            val ref = firestore.collection("user_photos").document(id)
            batch.update(ref, updates)
        }
        batch.commit().addOnCompleteListener { task ->
            onComplete(task.isSuccessful)
        }
    }

    fun batchRestoreFromTrash(photoIds: List<String>, onComplete: (Boolean) -> Unit = {}) {
        if (photoIds.isEmpty()) {
            onComplete(true)
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            photoIds.forEach { id ->
                photoDao.updateTrashStatus(id, false, 0L)
            }
        }
        val batch = firestore.batch()
        val updates = mapOf<String, Any?>(
            "isTrashed" to false,
            "trashedAt" to 0L,
            "isDeleted" to false,
            "deleted" to false,
            "deletedAt" to null,
            "isHidden" to false,
            "isPrivate" to false
        )
        photoIds.forEach { id ->
            val ref = firestore.collection("user_photos").document(id)
            batch.update(ref, updates)
        }
        batch.commit().addOnCompleteListener { task ->
            onComplete(task.isSuccessful)
        }
    }

    fun deletePermanently(photoId: String, onComplete: (Boolean) -> Unit = {}) {
        CoroutineScope(Dispatchers.IO).launch {
            photoDao.deletePhoto(photoId)
        }
        firestore.collection("user_photos").document(photoId).delete()
            .addOnSuccessListener { onComplete(true) }
            .addOnFailureListener { onComplete(false) }
    }

    fun batchDeleteForever(photoIds: List<String>, onComplete: (Boolean) -> Unit = {}) {
        if (photoIds.isEmpty()) {
            onComplete(true)
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            photoIds.forEach { id ->
                photoDao.deletePhoto(id)
            }
        }
        val batch = firestore.batch()
        photoIds.forEach { id ->
            val ref = firestore.collection("user_photos").document(id)
            batch.delete(ref)
        }
        batch.commit().addOnCompleteListener { task ->
            onComplete(task.isSuccessful)
        }
    }

    private fun extractOriginalFileInfo(context: Context, uri: Uri): Pair<String, Long> {
        return try {
            var name = "photo_${System.currentTimeMillis()}.jpg"
            var size = 0L
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx != -1) {
                        val n = cursor.getString(nameIdx)
                        if (!n.isNullOrBlank()) name = n
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx != -1) size = cursor.getLong(sizeIdx)
                }
            }
            Pair(name, size)
        } catch (_: Exception) {
            Pair("photo_${System.currentTimeMillis()}.jpg", 0L)
        }
    }

    fun detectAutoAlbumName(context: Context, uri: Uri, originalFileName: String = ""): String? {
        val nameStr = "$originalFileName ${uri.path ?: ""}".lowercase()
        return when {
            nameStr.contains("screenshot") || nameStr.contains("screen_shot") || nameStr.contains("screencap") -> "Screenshots"
            nameStr.contains("whatsapp") || nameStr.contains("-wa") || nameStr.contains("wa_images") -> "WhatsApp"
            nameStr.contains("camera") || nameStr.contains("dcim") || nameStr.contains("img_") || nameStr.contains("pxl_") || nameStr.contains("dsc_") -> "Camera"
            nameStr.contains("download") || nameStr.contains("downloads") -> "Downloads"
            nameStr.contains("instagram") || nameStr.contains("insta") -> "Instagram"
            nameStr.contains("telegram") -> "Telegram"
            else -> {
                try {
                    var path: String? = null
                    var displayName: String? = null
                    var relativePath: String? = null

                    val projectionList = mutableListOf(
                        MediaStore.MediaColumns.DATA,
                        MediaStore.MediaColumns.DISPLAY_NAME
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        projectionList.add(MediaStore.MediaColumns.RELATIVE_PATH)
                    }

                    context.contentResolver.query(
                        uri,
                        projectionList.toTypedArray(),
                        null, null, null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val dataIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                            if (dataIndex != -1) path = cursor.getString(dataIndex)
                            val nameIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                            if (nameIndex != -1) displayName = cursor.getString(nameIndex)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                val relIndex = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                                if (relIndex != -1) relativePath = cursor.getString(relIndex)
                            }
                        }
                    }

                    val fullStr = "${relativePath ?: ""} ${path ?: ""} ${displayName ?: ""} ${uri.path ?: ""}".lowercase()

                    when {
                        fullStr.contains("whatsapp") || fullStr.contains("wa_images") || fullStr.contains("wa_photos") -> "WhatsApp"
                        fullStr.contains("screenshot") || fullStr.contains("screen_shot") || fullStr.contains("screencap") -> "Screenshots"
                        fullStr.contains("camera") || fullStr.contains("dcim") || fullStr.contains("img_") || fullStr.contains("pxl_") -> "Camera"
                        fullStr.contains("instagram") || fullStr.contains("insta") -> "Instagram"
                        fullStr.contains("telegram") -> "Telegram"
                        fullStr.contains("download") || fullStr.contains("downloads") -> "Downloads"
                        else -> {
                            val folderCandidate = extractFolderNameFromPath(relativePath ?: path)
                            if (!folderCandidate.isNullOrEmpty() && isValidFolderCategoryName(folderCandidate)) {
                                folderCandidate
                            } else null
                        }
                    }
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    suspend fun autoCleanLibraryDuplicates(uid: String) = withContext(Dispatchers.IO) {
        val photos = photoDao.getAllPhotosList(uid).filter { !it.isDeleted }
        if (photos.size <= 1) return@withContext

        val duplicateGroups = photos.groupBy { photo ->
            when {
                photo.fileHash.isNotBlank() -> photo.fileHash
                photo.originalFileName.isNotBlank() && photo.originalFileSize > 0L -> "${photo.originalFileName}_${photo.originalFileSize}"
                else -> photo.imageUrl
            }
        }.filter { it.value.size > 1 }

        if (duplicateGroups.isEmpty()) return@withContext

        val duplicateIdsToDelete = mutableListOf<String>()
        val firestoreBatch = firestore.batch()

        duplicateGroups.forEach { (_, group) ->
            val sorted = group.sortedWith(
                compareByDescending<LocalPhotoEntity> { it.isFavorite }
                    .thenByDescending { !it.albumId.isNullOrEmpty() }
                    .thenBy { it.createdAt }
            )
            val primary = sorted.first()
            val duplicates = sorted.drop(1)

            val needsFavUpdate = duplicates.any { it.isFavorite } && !primary.isFavorite
            val needsAlbumUpdate = primary.albumId.isNullOrEmpty() && duplicates.any { !it.albumId.isNullOrEmpty() }
            val mergeAlbumId = primary.albumId ?: duplicates.firstOrNull { !it.albumId.isNullOrEmpty() }?.albumId

            if (needsFavUpdate || needsAlbumUpdate) {
                val updates = mutableMapOf<String, Any>()
                if (needsFavUpdate) {
                    updates["isFavorite"] = true
                    updates["favorite"] = true
                    photoDao.updateFavorite(primary.id, true)
                }
                if (needsAlbumUpdate && mergeAlbumId != null) {
                    updates["albumId"] = mergeAlbumId
                    photoDao.updateAlbumId(primary.id, mergeAlbumId)
                }
                firestore.collection("user_photos").document(primary.id).set(updates, SetOptions.merge())
            }

            duplicates.forEach { dup ->
                duplicateIdsToDelete.add(dup.id)
                firestoreBatch.delete(firestore.collection("user_photos").document(dup.id))
            }
        }

        if (duplicateIdsToDelete.isNotEmpty()) {
            duplicateIdsToDelete.chunked(200).forEach { chunk ->
                photoDao.deletePhotosByIds(chunk)
            }
            try {
                firestoreBatch.commit().await()
            } catch (_: Exception) {}
        }
    }

    private fun extractFolderNameFromPath(path: String?): String? {
        if (path.isNullOrEmpty()) return null
        val parts = path.split('/', '\\').filter { it.isNotBlank() }
        if (parts.size >= 2) {
            val parentFolder = parts[parts.size - 2]
            return parentFolder.replace("_", " ").trim().lowercase().replaceFirstChar { it.uppercase() }
        }
        return null
    }

    private fun isValidFolderCategoryName(name: String): Boolean {
        val lower = name.lowercase()
        val ignored = setOf("0", "emulated", "dcim", "pictures", "storage", "media", "android", "data", "cache", "temp", "files")
        return !ignored.contains(lower) && name.length >= 3
    }

    private suspend fun getOrCreateAutoAlbum(
        uid: String,
        albumName: String,
        coverUrl: String = ""
    ): String? = withContext(Dispatchers.IO) {
        try {
            val existingAlbums = firestore.collection("user_albums")
                .whereEqualTo("uid", uid)
                .whereEqualTo("name", albumName)
                .get()
                .await()

            if (!existingAlbums.isEmpty) {
                val doc = existingAlbums.documents.first()
                val albumId = doc.id
                if (coverUrl.isNotEmpty()) {
                    firestore.collection("user_albums").document(albumId)
                        .update("coverImage", coverUrl)
                }
                return@withContext albumId
            }

            val newAlbumId = firestore.collection("user_albums").document().id
            val newAlbum = UserAlbum(
                id = newAlbumId,
                name = albumName,
                uid = uid,
                coverImage = coverUrl,
                createdAtRaw = System.currentTimeMillis()
            )
            firestore.collection("user_albums").document(newAlbumId).set(newAlbum).await()
            return@withContext newAlbumId
        } catch (_: Exception) {
            return@withContext null
        }
    }

    fun addPhotoToAlbum(photoId: String, albumId: String?, onComplete: (Boolean) -> Unit = {}) {
        CoroutineScope(Dispatchers.IO).launch {
            photoDao.updateAlbumId(photoId, albumId)
        }
        val updates = mapOf<String, Any?>(
            "albumId" to albumId
        )
        firestore.collection("user_photos").document(photoId)
            .update(updates)
            .addOnSuccessListener {
                updateAlbumCoverIfNeeded(albumId)
                onComplete(true)
            }
            .addOnFailureListener {
                firestore.collection("user_photos").document(photoId)
                    .set(updates, SetOptions.merge())
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) updateAlbumCoverIfNeeded(albumId)
                        onComplete(task.isSuccessful)
                    }
            }
    }

    fun batchAddPhotosToAlbum(photoIds: List<String>, albumId: String?, onComplete: (Boolean) -> Unit = {}) {
        if (photoIds.isEmpty()) {
            onComplete(true)
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            photoIds.chunked(200).forEach { chunk ->
                photoDao.updateAlbumIdForBatch(chunk, albumId)
            }
        }
        val batch = firestore.batch()
        val updates = mapOf<String, Any?>(
            "albumId" to albumId
        )
        photoIds.forEach { id ->
            val ref = firestore.collection("user_photos").document(id)
            batch.set(ref, updates, SetOptions.merge())
        }
        batch.commit().addOnCompleteListener { task ->
            if (task.isSuccessful) {
                updateAlbumCoverIfNeeded(albumId)
            }
            onComplete(task.isSuccessful)
        }
    }

    fun batchRemoveFromAlbum(photoIds: List<String>, onComplete: (Boolean) -> Unit = {}) {
        batchAddPhotosToAlbum(photoIds, null, onComplete)
    }

    private fun updateAlbumCoverIfNeeded(albumId: String?) {
        if (albumId.isNullOrEmpty()) return
        firestore.collection("user_albums").document(albumId).get()
            .addOnSuccessListener { doc ->
                val album = doc.toObject(UserAlbum::class.java)
                if (album != null && album.coverImage.isEmpty()) {
                    firestore.collection("user_photos")
                        .whereEqualTo("albumId", albumId)
                        .limit(1)
                        .get()
                        .addOnSuccessListener { photosSnap ->
                            val firstPhoto = photosSnap.documents.firstOrNull()?.toObject(UserPhoto::class.java)
                            val imgUrl = firstPhoto?.image ?: ""
                            if (imgUrl.isNotEmpty()) {
                                firestore.collection("user_albums").document(albumId)
                                    .update("coverImage", imgUrl)
                            }
                        }
                }
            }
    }

    fun deleteAlbum(albumId: String, onComplete: (Boolean) -> Unit = {}) {
        CoroutineScope(Dispatchers.IO).launch {
            photoDao.clearAlbumIdForAlbum(albumId)
        }
        firestore.collection("user_photos")
            .whereEqualTo("albumId", albumId)
            .get()
            .addOnSuccessListener { snapshot ->
                val batch = firestore.batch()
                snapshot.documents.forEach { doc ->
                    batch.update(doc.reference, "albumId", null)
                }
                batch.delete(firestore.collection("user_albums").document(albumId))
                batch.commit().addOnCompleteListener { task ->
                    onComplete(task.isSuccessful)
                }
            }
            .addOnFailureListener {
                firestore.collection("user_albums").document(albumId).delete()
                    .addOnCompleteListener { task -> onComplete(task.isSuccessful) }
            }
    }

data class FreeUpResult(
    val freedBytes: Long,
    val countFreed: Int,
    val deletePendingIntent: PendingIntent? = null
)

    suspend fun freeUpDeviceSpace(context: Context, uid: String): FreeUpResult = withContext(Dispatchers.IO) {
        if (!ImageUtils.hasStoragePermission(context)) {
            return@withContext FreeUpResult(0L, 0)
        }

        val backedUpPhotos = photoDao.getAllPhotosList(uid).filter {
            it.fileId.isNotEmpty() && !it.isDeleted
        }

        if (backedUpPhotos.isEmpty()) return@withContext FreeUpResult(0L, 0)

        val backedUpHashes = backedUpPhotos.map { it.fileHash }.filter { it.isNotEmpty() }.toSet()

        val matchingUris = mutableListOf<Uri>()
        var freedBytesCandidate = 0L

        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.SIZE
        )

        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val size = cursor.getLong(sizeCol)
                    val localUri = Uri.withAppendedPath(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        id.toString()
                    )

                    val hash = ImageUtils.calculateFileHash(context, localUri)
                    if (backedUpHashes.contains(hash)) {
                        matchingUris.add(localUri)
                        freedBytesCandidate += size
                    }
                }
            }
        } catch (_: SecurityException) {
            return@withContext FreeUpResult(0L, 0)
        } catch (_: Exception) {
            return@withContext FreeUpResult(0L, 0)
        }

        if (matchingUris.isEmpty()) {
            return@withContext FreeUpResult(0L, 0)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val pendingIntent = MediaStore.createDeleteRequest(context.contentResolver, matchingUris)
                return@withContext FreeUpResult(
                    freedBytes = freedBytesCandidate,
                    countFreed = matchingUris.size,
                    deletePendingIntent = pendingIntent
                )
            } catch (_: SecurityException) {
            } catch (_: Exception) {}
        }

        var countFreed = 0
        for (localUri in matchingUris) {
            try {
                val rowsDeleted = context.contentResolver.delete(localUri, null, null)
                if (rowsDeleted > 0) {
                    countFreed++
                }
            } catch (_: SecurityException) {
                // Scoped storage permission constraint
            } catch (_: Exception) {}
        }

        FreeUpResult(freedBytesCandidate, countFreed)
    }

    suspend fun linkExistingPhotosToAlbum(
        context: Context,
        uris: List<Uri>,
        uid: String,
        targetAlbumId: String
    ) = withContext(Dispatchers.IO) {
        if (targetAlbumId.isEmpty() || uris.isEmpty()) return@withContext
        val matchingIds = mutableListOf<String>()
        for (uri in uris) {
            val fileHash = ImageUtils.calculateFileHash(context, uri)
            val localPhoto = photoDao.getPhotoByHash(uid, fileHash)
            if (localPhoto != null && !localPhoto.isDeleted) {
                matchingIds.add(localPhoto.id)
            } else {
                try {
                    val existingDocs = firestore.collection("user_photos")
                        .whereEqualTo("uid", uid)
                        .whereEqualTo("fileHash", fileHash)
                        .whereEqualTo("isDeleted", false)
                        .get()
                        .await()
                    val docId = existingDocs.documents.firstOrNull()?.id
                    if (docId != null) {
                        matchingIds.add(docId)
                    }
                } catch (_: Exception) {}
            }
        }
        if (matchingIds.isNotEmpty()) {
            batchAddPhotosToAlbum(matchingIds, targetAlbumId)
        }
    }

    suspend fun exportAllCloudPhotosToStorage(context: Context, uid: String): Int = withContext(Dispatchers.IO) {
        var count = 0
        try {
            val photos = photoDao.getAllPhotosList(uid).filter { !it.isDeleted && it.imageUrl.isNotEmpty() }
            for (photo in photos) {
                try {
                    val fullUrl = if (photo.imageUrl.startsWith("/api/")) "https://anant-gallery.vercel.app${photo.imageUrl}" else photo.imageUrl
                    val request = Request.Builder().url(fullUrl).build()
                    NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                        if (response.isSuccessful) {
                            response.body?.byteStream()?.use { inputStream ->
                                if (saveStreamToMediaStore(context, inputStream, "Anant_Export_${photo.id}.jpg")) {
                                    count++
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
        count
    }

    private fun saveStreamToMediaStore(context: Context, inputStream: InputStream, filename: String): Boolean {
        return try {
            val contentValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/AnantGallery")
                }
            }

            val uri = context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                contentValues
            ) ?: return false

            context.contentResolver.openOutputStream(uri)?.use { out ->
                inputStream.copyTo(out)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun isNetworkAvailable(context: Context): Boolean {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = connectivityManager?.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    companion object {
        @OptIn(ExperimentalCoilApi::class)
        fun savePhotoToCoilDiskCache(context: Context, photo: LocalPhotoEntity, rawBytes: ByteArray? = null) {
            try {
                val sanitizedUrl = FullscreenPhotoAdapter.getSanitizedUrl(photo, context)
                if (sanitizedUrl.isBlank()) return

                val imageLoader = Coil.imageLoader(context)
                val diskCache = imageLoader.diskCache ?: return

                // Check if already in DiskCache
                val snapshot = diskCache.openSnapshot(sanitizedUrl)
                if (snapshot != null) {
                    snapshot.close()
                    enqueueMemoryWarmup(context, imageLoader, sanitizedUrl)
                    return
                }

                // Compress HD bytes (~400KB-600KB, max edge 2048px-2560px at 82 JPEG quality)
                val bytesToWrite = if (rawBytes != null && rawBytes.isNotEmpty()) {
                    compressHdBytes(rawBytes)
                } else {
                    val thumbFile = ThumbnailCacheManager.getThumbnailFile(photo.id)
                    if (thumbFile != null && thumbFile.exists() && thumbFile.length() > 0) {
                        thumbFile.readBytes()
                    } else null
                } ?: return

                val editor = diskCache.openEditor(sanitizedUrl)
                if (editor != null) {
                    try {
                        val file = editor.data.toFile()
                        file.writeBytes(bytesToWrite)
                        editor.commit()
                    } catch (e: Exception) {
                        editor.abort()
                    }
                }

                enqueueMemoryWarmup(context, imageLoader, sanitizedUrl)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        private fun compressHdBytes(bytes: ByteArray): ByteArray {
            return try {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)

                val outW = options.outWidth
                val outH = options.outHeight
                val maxDim = maxOf(outW, outH)

                if (maxDim <= 0) return bytes

                var sampleSize = 1
                if (maxDim > 2560) {
                    sampleSize = maxOf(1, Math.round(maxDim.toFloat() / 2560f))
                }

                val decodeOptions = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }

                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
                    ?: return bytes

                val scaledBitmap = if (maxDim > 2560) {
                    val scale = 2560f / maxDim.toFloat()
                    val targetW = (outW * scale).toInt().coerceAtLeast(1)
                    val targetH = (outH * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
                } else {
                    bitmap
                }

                val baos = ByteArrayOutputStream()
                scaledBitmap.compress(Bitmap.CompressFormat.JPEG, 82, baos)

                if (scaledBitmap != bitmap) {
                    bitmap.recycle()
                }
                scaledBitmap.recycle()

                val result = baos.toByteArray()
                if (result.isNotEmpty()) result else bytes
            } catch (e: Exception) {
                bytes
            }
        }

        private fun enqueueMemoryWarmup(context: Context, imageLoader: ImageLoader, sanitizedUrl: String) {
            try {
                val gridRequest = ImageRequest.Builder(context)
                    .data(sanitizedUrl)
                    .size(400, 400)
                    .precision(Precision.INEXACT)
                    .bitmapConfig(Bitmap.Config.RGB_565)
                    .allowHardware(true)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCacheKey(sanitizedUrl)
                    .memoryCacheKey("grid_thumb_$sanitizedUrl")
                    .build()
                imageLoader.enqueue(gridRequest)

                val fullRequest = ImageRequest.Builder(context)
                    .data(sanitizedUrl)
                    .size(2560, 2560)
                    .precision(Precision.EXACT)
                    .bitmapConfig(Bitmap.Config.ARGB_8888)
                    .allowRgb565(false)
                    .allowHardware(true)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCacheKey(sanitizedUrl)
                    .memoryCacheKey("full_hd_$sanitizedUrl")
                    .build()
                imageLoader.enqueue(fullRequest)
            } catch (_: Exception) {}
        }
    }
}
