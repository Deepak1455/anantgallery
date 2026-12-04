package com.anantgallery.anantgallery

import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName

@IgnoreExtraProperties
data class UserPhoto(
    @DocumentId
    val id: String = "",
    val uid: String = "",
    val userName: String = "",
    val userEmail: String = "",
    val image: String = "",
    val fileId: String = "",
    val fileHash: String = "",
    val contentHash: String = "",
    val fileSize: Long = 0L,
    val originalFileName: String = "",
    val originalFileSize: Long = 0L,
    val dominantColorHex: String = "#1A1A24",
    @get:PropertyName("createdAt")
    @set:PropertyName("createdAt")
    var createdAtRaw: Any? = null,
    @get:PropertyName("isFavorite")
    val isFavorite: Boolean = false,
    @get:PropertyName("isHidden")
    val isHidden: Boolean = false,
    @get:PropertyName("isDeleted")
    val isDeleted: Boolean = false,
    @get:PropertyName("deleted")
    val deleted: Boolean = false,
    @get:PropertyName("deletedAt")
    @set:PropertyName("deletedAt")
    var deletedAtRaw: Any? = null,
    @get:PropertyName("isTrashed")
    val isTrashedRaw: Boolean = false,
    @get:PropertyName("trashedAt")
    @set:PropertyName("trashedAt")
    var trashedAtRaw: Any? = null,
    val albumId: String? = null,
    @get:PropertyName("isOptimized")
    val isOptimized: Boolean = false,
    @get:PropertyName("optimizedAt")
    @set:PropertyName("optimizedAt")
    var optimizedAtRaw: Any? = null,
) {
    @get:Exclude
    val imageUrl: String
        get() = image

    @get:Exclude
    val createdAt: Long
        get() = parseToLong(createdAtRaw) ?: System.currentTimeMillis()

    @get:Exclude
    val isTrashed: Boolean
        get() = isTrashedRaw || isDeleted || deleted

    @get:Exclude
    val trashedAt: Long
        get() = parseToLong(trashedAtRaw) ?: deletedAt ?: 0L

    @get:Exclude
    val deletedAt: Long?
        get() = parseToLong(deletedAtRaw)

    @get:Exclude
    val optimizedAt: Long
        get() = parseToLong(optimizedAtRaw) ?: 0L

    fun toEntity(): LocalPhotoEntity {
        val trashed = isTrashed
        val time = trashedAt
        val effectiveHash = contentHash.ifEmpty { fileHash }
        return LocalPhotoEntity(
            id = id,
            uid = uid,
            imageUrl = image,
            fileId = fileId,
            fileHash = effectiveHash,
            contentHash = effectiveHash,
            fileSize = fileSize,
            createdAt = createdAt,
            isFavorite = isFavorite,
            isHidden = isHidden,
            isDeleted = trashed,
            deletedAt = if (time > 0L) time else null,
            isTrashed = trashed,
            trashedAt = time,
            albumId = albumId,
            originalFileName = originalFileName,
            originalFileSize = originalFileSize,
            dominantColorHex = if (dominantColorHex.startsWith("#")) dominantColorHex else "#1A1A24"
        )
    }
}
