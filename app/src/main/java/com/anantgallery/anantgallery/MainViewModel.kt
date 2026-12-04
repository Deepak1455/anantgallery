package com.anantgallery.anantgallery

import android.app.Application
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.Coil
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

enum class GalleryTab {
    PHOTOS,
    ALBUMS,
    FAVORITES,
    VAULT,
    TRASH
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = PhotoRepository(application)
    private val firestore = FirebaseFirestore.getInstance()

    private val _rawPhotosList = MutableStateFlow<List<LocalPhotoEntity>>(emptyList())
    val rawPhotosList: StateFlow<List<LocalPhotoEntity>> = _rawPhotosList.asStateFlow()

    private val _photosList = MutableStateFlow<List<LocalPhotoEntity>>(emptyList())
    val photosList: StateFlow<List<LocalPhotoEntity>> = _photosList.asStateFlow()

    private val _galleryItemsList = MutableStateFlow<List<GalleryItem>>(emptyList())
    val galleryItemsList: StateFlow<List<GalleryItem>> = _galleryItemsList.asStateFlow()

    private val _albumsList = MutableStateFlow<List<UserAlbum>>(emptyList())
    val albumsList: StateFlow<List<UserAlbum>> = _albumsList.asStateFlow()

    private val _totalFilteredCount = MutableStateFlow(0)
    val totalFilteredCount: StateFlow<Int> = _totalFilteredCount.asStateFlow()

    private val _selectedAlbum = MutableStateFlow<UserAlbum?>(null)
    val selectedAlbum: StateFlow<UserAlbum?> = _selectedAlbum.asStateFlow()

    private val _selectedPhotoIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedPhotoIds: StateFlow<Set<String>> = _selectedPhotoIds.asStateFlow()

    private val _isSelectionMode = MutableStateFlow(false)
    val isSelectionMode: StateFlow<Boolean> = _isSelectionMode.asStateFlow()

    private val _currentTab = MutableStateFlow(GalleryTab.PHOTOS)
    val currentTab: StateFlow<GalleryTab> = _currentTab.asStateFlow()

    private val _uploadProgress = MutableStateFlow(-1)
    val uploadProgress: StateFlow<Int> = _uploadProgress.asStateFlow()

    private val _uploadStatusText = MutableStateFlow("")
    val uploadStatusText: StateFlow<String> = _uploadStatusText.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        currentPage = 1
        applyFilters()
    }

    private var photoCollectJob: Job? = null
    private var albumListener: ListenerRegistration? = null
    private var lastScannedPhotoIds: Set<String> = emptySet()

    private val PAGE_SIZE = 50
    private var currentPage = 1

    init {
        loadPhotosForCurrentUser()
        loadAlbumsForCurrentUser()
    }

    fun setTab(tab: GalleryTab) {
        currentPage = 1
        _currentTab.value = tab
        _selectedAlbum.value = null
        _photosList.value = emptyList()
        _galleryItemsList.value = emptyList()
        clearSelection()
        applyFilters()
    }

    fun selectAlbum(album: UserAlbum?) {
        currentPage = 1
        _selectedAlbum.value = album
        _photosList.value = emptyList()
        _galleryItemsList.value = emptyList()
        clearSelection()
        applyFilters()
    }

    fun loadPhotosForCurrentUser(forceRefresh: Boolean = false) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        if (!forceRefresh && photoCollectJob?.isActive == true) return
        photoCollectJob?.cancel()
        photoCollectJob = viewModelScope.launch(Dispatchers.IO) {
            repository.getPhotosFlow(uid).collect { allPhotos ->
                val validList = allPhotos
                    .filter { !it.imageUrl.isNullOrBlank() && it.imageUrl != "undefined" && it.imageUrl != "null" }
                    .sortedByDescending { it.createdAt }
                _rawPhotosList.value = validList
                applyFilters()
                autoCleanLibraryDuplicates(validList)
            }
        }
    }

    private fun autoCleanLibraryDuplicates(allPhotos: List<LocalPhotoEntity>) {
        val activePhotos = allPhotos.filter { !it.isDeleted }
        val currentPhotoIds = activePhotos.map { it.id }.toSet()

        if (currentPhotoIds == lastScannedPhotoIds || activePhotos.isEmpty()) return
        lastScannedPhotoIds = currentPhotoIds

        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return

        viewModelScope.launch(Dispatchers.IO) {
            // 1. Repository-level Firestore & Room Auto-Deduplication Engine
            repository.autoCleanLibraryDuplicates(uid)

            // 2. Fast In-Memory Trash Sweep for remaining duplicates
            val duplicateGroups = activePhotos
                .groupBy { photo ->
                    when {
                        photo.fileHash.isNotBlank() -> photo.fileHash
                        photo.originalFileName.isNotBlank() && photo.originalFileSize > 0L -> "${photo.originalFileName}_${photo.originalFileSize}"
                        photo.fileId.isNotBlank() -> photo.fileId
                        else -> photo.imageUrl
                    }
                }
                .filter { it.value.size > 1 }

            if (duplicateGroups.isNotEmpty()) {
                val duplicateExtraIds = mutableListOf<String>()
                duplicateGroups.forEach { (_, photoList) ->
                    val sorted = photoList.sortedWith(
                        compareByDescending<LocalPhotoEntity> { it.isFavorite }
                            .thenByDescending { !it.albumId.isNullOrEmpty() }
                            .thenBy { it.createdAt }
                    )
                    val extras = sorted.drop(1)
                    duplicateExtraIds.addAll(extras.map { it.id })
                }

                if (duplicateExtraIds.isNotEmpty()) {
                    repository.batchMoveToTrash(duplicateExtraIds)
                }
            }
        }
    }

    private fun loadAlbumsForCurrentUser() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        albumListener?.remove()
        albumListener = firestore.collection("user_albums")
            .whereEqualTo("uid", uid)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener
                val userAlbums = snapshot.documents.mapNotNull { doc ->
                    doc.toObject(UserAlbum::class.java)
                }.sortedByDescending { it.createdAt }

                val photos = _rawPhotosList.value
                val smartAlbums = mutableListOf<UserAlbum>()

                val hasFirestoreScreenshots = userAlbums.any { it.name.equals("Screenshots", ignoreCase = true) }
                val screenshotsCount = photos.count { !it.isDeleted && !it.isHidden && it.isScreenshot }
                if (screenshotsCount > 0 && !hasFirestoreScreenshots) {
                    val firstScreenshot = photos.firstOrNull { !it.isDeleted && !it.isHidden && it.isScreenshot }
                    smartAlbums.add(
                        UserAlbum(
                            id = "smart_screenshots",
                            uid = uid,
                            name = "Screenshots",
                            coverImage = firstScreenshot?.imageUrl ?: "",
                            createdAtRaw = System.currentTimeMillis()
                        )
                    )
                }

                val hasFirestoreDocs = userAlbums.any { it.name.equals("Documents & Bills", ignoreCase = true) }
                val docsCount = photos.count { !it.isDeleted && !it.isHidden && it.isDocumentOrBill }
                if (docsCount > 0 && !hasFirestoreDocs) {
                    val firstDoc = photos.firstOrNull { !it.isDeleted && !it.isHidden && it.isDocumentOrBill }
                    smartAlbums.add(
                        UserAlbum(
                            id = "smart_documents",
                            uid = uid,
                            name = "Documents & Bills",
                            coverImage = firstDoc?.imageUrl ?: "",
                            createdAtRaw = System.currentTimeMillis()
                        )
                    )
                }

                _albumsList.value = smartAlbums + userAlbums
            }
    }

    private fun applyFilters() {
        viewModelScope.launch(Dispatchers.Default) {
            val sorted = _rawPhotosList.value
            val selAlbum = _selectedAlbum.value
            val query = _searchQuery.value.trim().lowercase(Locale.ROOT)

            val filtered = when (_currentTab.value) {
                GalleryTab.PHOTOS -> {
                    if (selAlbum != null) {
                        when (selAlbum.id) {
                            "smart_screenshots" -> sorted.filter { !it.isDeleted && !it.isTrashed && !it.isHidden && it.isScreenshot }
                            "smart_documents" -> sorted.filter { !it.isDeleted && !it.isTrashed && !it.isHidden && it.isDocumentOrBill }
                            else -> sorted.filter { photo ->
                                !photo.isDeleted && !photo.isTrashed && !photo.isHidden && (
                                    photo.albumId == selAlbum.id || matchesAlbumCategory(photo, selAlbum.name)
                                )
                            }
                        }
                    } else {
                        sorted.filter { !it.isDeleted && !it.isTrashed && !it.isHidden }
                    }
                }
                GalleryTab.FAVORITES -> sorted.filter { it.isFavorite && !it.isDeleted && !it.isTrashed && !it.isHidden }
                GalleryTab.VAULT -> sorted.filter { it.isHidden && !it.isDeleted && !it.isTrashed }
                GalleryTab.TRASH -> sorted.filter { it.isTrashed || it.isDeleted }.sortedByDescending { if (it.trashedAt > 0L) it.trashedAt else (it.deletedAt ?: 0L) }
                GalleryTab.ALBUMS -> {
                    if (selAlbum != null) {
                        when (selAlbum.id) {
                            "smart_screenshots" -> sorted.filter { !it.isDeleted && !it.isTrashed && !it.isHidden && it.isScreenshot }
                            "smart_documents" -> sorted.filter { !it.isDeleted && !it.isTrashed && !it.isHidden && it.isDocumentOrBill }
                            else -> sorted.filter { photo ->
                                !photo.isDeleted && !photo.isTrashed && !photo.isHidden && (
                                    photo.albumId == selAlbum.id || matchesAlbumCategory(photo, selAlbum.name)
                                )
                            }
                        }
                    } else {
                        sorted.filter { !it.isDeleted && !it.isTrashed && !it.isHidden }
                    }
                }
            }.filter { photo ->
                if (query.isBlank()) true else {
                    photo.originalFileName.lowercase(Locale.ROOT).contains(query) ||
                    photo.imageUrl.lowercase(Locale.ROOT).contains(query)
                }
            }.distinctBy { if (it.fileHash.isNotEmpty()) it.fileHash else it.imageUrl }

            val totalCount = filtered.size
            val pagedList = filtered.take(currentPage * PAGE_SIZE)
            val galleryItems = buildGalleryItemsOffThread(pagedList)

            withContext(Dispatchers.Main) {
                _totalFilteredCount.value = totalCount
                _photosList.value = filtered // Full filtered photo list for fullscreen viewer & operations
                _galleryItemsList.value = galleryItems
            }
        }
    }

    private fun matchesAlbumCategory(photo: LocalPhotoEntity, albumName: String): Boolean {
        val nameLower = albumName.lowercase()
        val pathLower = photo.imageUrl.lowercase()

        return when {
            nameLower.contains("whatsapp") -> {
                pathLower.contains("whatsapp") || pathLower.contains("wa_images") || pathLower.contains("wa_photos")
            }
            nameLower.contains("camera") -> {
                pathLower.contains("camera") || pathLower.contains("dcim")
            }
            nameLower.contains("screenshot") -> {
                photo.isScreenshot || pathLower.contains("screenshot") || pathLower.contains("screen_shot")
            }
            nameLower.contains("instagram") -> {
                pathLower.contains("instagram") || pathLower.contains("insta")
            }
            nameLower.contains("telegram") -> {
                pathLower.contains("telegram")
            }
            nameLower.contains("download") -> {
                pathLower.contains("download")
            }
            nameLower.contains("document") || nameLower.contains("bill") -> {
                photo.isDocumentOrBill
            }
            else -> pathLower.contains(nameLower)
        }
    }

    private fun buildGalleryItemsOffThread(photos: List<LocalPhotoEntity>): List<GalleryItem> {
        if (photos.isEmpty()) return emptyList()

        val items = mutableListOf<GalleryItem>()
        val grouped = photos.groupBy { formatHeaderDate(it.createdAt) }

        grouped.forEach { (dateText, photoList) ->
            items.add(GalleryItem.DateHeader(id = "header_$dateText", dateText = dateText, photoCount = photoList.size))
            photoList.forEach { photo ->
                items.add(GalleryItem.PhotoItem(photo))
            }
        }
        return items
    }

    private fun formatHeaderDate(timestamp: Long): String {
        val now = Calendar.getInstance()
        val photoTime = Calendar.getInstance().apply { timeInMillis = timestamp }

        return if (now.get(Calendar.YEAR) == photoTime.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == photoTime.get(Calendar.DAY_OF_YEAR)) {
            "Today"
        } else {
            val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
            if (yesterday.get(Calendar.YEAR) == photoTime.get(Calendar.YEAR) &&
                yesterday.get(Calendar.DAY_OF_YEAR) == photoTime.get(Calendar.DAY_OF_YEAR)) {
                "Yesterday"
            } else {
                val format = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
                format.format(Date(timestamp))
            }
        }
    }

    fun loadNextPage() {
        viewModelScope.launch(Dispatchers.Default) {
            val totalCount = _rawPhotosList.value.size
            if (currentPage * PAGE_SIZE < totalCount) {
                currentPage++
                applyFilters()
            }
        }
    }

    fun toggleFavorite(photo: LocalPhotoEntity) {
        repository.toggleFavorite(photo.id, !photo.isFavorite)
    }

    fun toggleFavorite(photo: UserPhoto) {
        repository.toggleFavorite(photo.id, !photo.isFavorite)
    }

    fun createAlbum(name: String, coverUrl: String = "") {
        val currentUser = FirebaseAuth.getInstance().currentUser ?: return
        val uid = currentUser.uid
        val albumId = firestore.collection("user_albums").document().id
        val userAlbum = UserAlbum(
            id = albumId,
            uid = uid,
            name = name,
            coverImage = coverUrl,
            createdAtRaw = System.currentTimeMillis()
        )
        firestore.collection("user_albums").document(albumId).set(userAlbum)
    }

    // --- Selection Mode Actions ---

    fun enterSelectionMode(initialPhotoId: String) {
        _isSelectionMode.value = true
        _selectedPhotoIds.value = setOf(initialPhotoId)
    }

    fun setSelectedPhotoIds(set: Set<String>) {
        _selectedPhotoIds.value = set
        _isSelectionMode.value = set.isNotEmpty()
    }

    fun toggleSelect(photoId: String) {
        val currentSet = _selectedPhotoIds.value.toMutableSet()
        if (currentSet.contains(photoId)) {
            currentSet.remove(photoId)
        } else {
            currentSet.add(photoId)
        }
        _selectedPhotoIds.value = currentSet

        if (currentSet.isEmpty()) {
            _isSelectionMode.value = false
        }
    }

    fun selectAll() {
        val allIds = _photosList.value.map { it.id }.toSet()
        _selectedPhotoIds.value = allIds
        if (allIds.isNotEmpty()) {
            _isSelectionMode.value = true
        }
    }

    fun toggleSelectAll() {
        val visibleIds = _photosList.value.map { it.id }.toSet()
        if (_selectedPhotoIds.value.containsAll(visibleIds) && visibleIds.isNotEmpty()) {
            clearSelection()
        } else {
            _selectedPhotoIds.value = visibleIds
            _isSelectionMode.value = visibleIds.isNotEmpty()
        }
    }

    fun clearSelection() {
        _selectedPhotoIds.value = emptySet()
        _isSelectionMode.value = false
    }

    // --- Album Metadata Helpers ---

    fun getAlbumPhotoCounts(): Map<String, Int> {
        val photos = _rawPhotosList.value.filter { !it.isDeleted && !it.isHidden }
        val counts = mutableMapOf<String, Int>()

        val screenshotsCount = photos.count { it.isScreenshot }
        if (screenshotsCount > 0) counts["smart_screenshots"] = screenshotsCount

        val docsCount = photos.count { it.isDocumentOrBill }
        if (docsCount > 0) counts["smart_documents"] = docsCount

        val validPhotos = photos
            .distinctBy { if (it.fileHash.isNotEmpty()) it.fileHash else it.imageUrl }

        _albumsList.value.forEach { album ->
            if (album.id != "smart_screenshots" && album.id != "smart_documents") {
                val count = validPhotos.count { photo ->
                    photo.albumId == album.id || matchesAlbumCategory(photo, album.name)
                }
                counts[album.id] = count
            }
        }
        return counts
    }

    fun getAlbumCoverUrls(): Map<String, String> {
        val validPhotos = _rawPhotosList.value
            .filter { !it.isDeleted && !it.isHidden }
            .distinctBy { if (it.fileHash.isNotEmpty()) it.fileHash else it.imageUrl }
        val map = mutableMapOf<String, String>()

        val firstScreenshot = validPhotos.firstOrNull { it.isScreenshot }
        if (firstScreenshot != null) map["smart_screenshots"] = firstScreenshot.imageUrl

        val firstDoc = validPhotos.firstOrNull { it.isDocumentOrBill }
        if (firstDoc != null) map["smart_documents"] = firstDoc.imageUrl

        _albumsList.value.forEach { album ->
            if (album.id != "smart_screenshots" && album.id != "smart_documents") {
                val latestMatchingPhoto = validPhotos.firstOrNull { photo ->
                    photo.albumId == album.id || matchesAlbumCategory(photo, album.name)
                }
                if (latestMatchingPhoto != null) {
                    map[album.id] = latestMatchingPhoto.imageUrl
                } else if (album.coverImage.isNotEmpty()) {
                    map[album.id] = album.coverImage
                }
            }
        }
        return map
    }

    fun addSelectedPhotosToAlbum(albumId: String, onComplete: () -> Unit = {}) {
        val selectedIds = _selectedPhotoIds.value.toList()
        if (selectedIds.isNotEmpty()) {
            repository.batchAddPhotosToAlbum(selectedIds, albumId) {
                loadPhotosForCurrentUser()
                onComplete()
            }
        }
        clearSelection()
    }

    fun assignUrisToAlbum(context: Context, uris: List<Uri>, targetAlbumId: String) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        viewModelScope.launch {
            repository.linkExistingPhotosToAlbum(context, uris, uid, targetAlbumId)
            loadPhotosForCurrentUser()
        }
    }

    fun removeSelectedPhotosFromAlbum(onComplete: () -> Unit = {}) {
        val selectedIds = _selectedPhotoIds.value.toList()
        if (selectedIds.isNotEmpty()) {
            repository.batchRemoveFromAlbum(selectedIds) {
                loadPhotosForCurrentUser()
                onComplete()
            }
        }
        clearSelection()
    }

    fun addSinglePhotoToAlbum(photoId: String, albumId: String?, onComplete: () -> Unit = {}) {
        repository.addPhotoToAlbum(photoId, albumId) {
            loadPhotosForCurrentUser()
            onComplete()
        }
    }

    fun deleteAlbum(albumId: String) {
        repository.deleteAlbum(albumId) {
            if (_selectedAlbum.value?.id == albumId) {
                _selectedAlbum.value = null
            }
            loadPhotosForCurrentUser()
        }
    }

    // --- Batch Actions ---

    /**
     * 30-Day Auto-Deletion Background Sweep:
     * Scans all photos in Trash and permanently deletes photos whose (currentTime - trashedAt) >= 30 days.
     */
    suspend fun autoDeleteExpiredTrashPhotos(): Int = withContext(Dispatchers.IO) {
        val trashPhotos = _rawPhotosList.value.filter { it.isTrashed || it.isDeleted }
        if (trashPhotos.isEmpty()) return@withContext 0

        val now = System.currentTimeMillis()
        val thirtyDaysMillis = 30L * 24L * 60L * 60L * 1000L

        val expiredIds = trashPhotos.filter { photo ->
            val trashedTime = if (photo.trashedAt > 0L) photo.trashedAt else (photo.deletedAt ?: now)
            (now - trashedTime) >= thirtyDaysMillis
        }.map { it.id }

        if (expiredIds.isNotEmpty()) {
            repository.batchDeleteForever(expiredIds)
        }
        return@withContext expiredIds.size
    }

    fun batchMoveToTrash(ids: Set<String>) {
        val list = ids.toList()
        if (list.isNotEmpty()) {
            repository.batchMoveToTrash(list)
        }
        clearSelection()
    }

    fun batchMoveToTrash(ids: List<String>) {
        if (ids.isNotEmpty()) {
            repository.batchMoveToTrash(ids)
        }
        clearSelection()
    }

    fun batchRestoreFromTrash(ids: Set<String>) {
        val list = ids.toList()
        if (list.isNotEmpty()) {
            repository.batchRestoreFromTrash(list)
        }
        clearSelection()
    }

    fun batchDeleteForever(ids: Set<String>) {
        val list = ids.toList()
        if (list.isNotEmpty()) {
            repository.batchDeleteForever(list)
        }
        clearSelection()
    }

    fun batchToggleFavorite(ids: Set<String>) {
        val list = ids.toList()
        if (list.isNotEmpty()) {
            repository.batchToggleFavorite(list, true)
        }
        clearSelection()
    }

    fun batchMoveToVault(ids: Set<String>) {
        val list = ids.toList()
        if (list.isNotEmpty()) {
            val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
            viewModelScope.launch {
                repository.moveToVaultBatch(list, uid)
                loadPhotosForCurrentUser()
            }
        }
        clearSelection()
    }

    fun batchRestoreFromVault(ids: Set<String>) {
        val list = ids.toList()
        if (list.isNotEmpty()) {
            val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
            viewModelScope.launch {
                repository.restoreFromVaultBatch(list, uid)
                loadPhotosForCurrentUser()
            }
        }
        clearSelection()
    }

    fun dismissUploadProgress() {
        _uploadProgress.value = -1
        _uploadStatusText.value = ""
    }

    suspend fun getSelectionUploadSummary(context: Context, uris: List<Uri>): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return@withContext Pair(uris.size, 0)
        val distinctUris = uris.distinctBy { it.toString() }
        if (distinctUris.isEmpty()) return@withContext Pair(0, 0)

        // Calculate digital fingerprints on Dispatchers.IO
        val uriHashMap = distinctUris.associateWith { uri ->
            ImageUtils.calculateFileHash(context, uri)
        }

        val allHashes = uriHashMap.values.toList()
        // Batch check in Firestore (restores matches into Room DB automatically)
        val existingCloudHashes = repository.checkAndSyncExistingFirestoreHashesBatch(uid, allHashes)

        var newCount = 0
        var backedUpCount = 0
        val seenHashes = mutableSetOf<String>()

        distinctUris.forEach { uri ->
            val hash = uriHashMap[uri] ?: ""
            if (existingCloudHashes.contains(hash) || seenHashes.contains(hash)) {
                backedUpCount++
            } else {
                if (hash.isNotEmpty()) seenHashes.add(hash)
                newCount++
            }
        }

        Pair(newCount, backedUpCount)
    }

    fun uploadSelectedPhotos(context: Context, uris: List<Uri>, isPro: Boolean = false) {
        if (uris.isEmpty()) return
        FastUploadCoordinator.processUploads(
            context = context,
            uris = uris,
            viewContext = "GRID"
        )
    }

    override fun onCleared() {
        super.onCleared()
        albumListener?.remove()
        repository.stopRealtimeSync()
    }
}
