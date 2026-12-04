package com.anantgallery.anantgallery

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "local_photos")
data class LocalPhotoEntity(
    @PrimaryKey
    val id: String,
    val uid: String,
    val imageUrl: String,
    val fileId: String,
    val fileHash: String,
    @ColumnInfo(defaultValue = "''")
    val contentHash: String = "",
    val fileSize: Long = 0L,
    val createdAt: Long,
    val isFavorite: Boolean = false,
    val isHidden: Boolean = false,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val isTrashed: Boolean = false,
    val trashedAt: Long = 0L,
    val albumId: String? = null,
    @ColumnInfo(defaultValue = "''")
    val originalFileName: String = "",
    @ColumnInfo(defaultValue = "0")
    val originalFileSize: Long = 0L,
    @ColumnInfo(defaultValue = "'#1A1A24'")
    val dominantColorHex: String = "#1A1A24"
)

val LocalPhotoEntity.isScreenshot: Boolean
    get() {
        val path = (imageUrl + " " + originalFileName).lowercase()
        return path.contains("screenshot") || path.contains("screen_") || path.contains("screencap")
    }

val LocalPhotoEntity.isDocumentOrBill: Boolean
    get() {
        val path = (imageUrl + " " + originalFileName).lowercase()
        return path.contains("doc") || path.contains("bill") || path.contains("invoice") ||
                path.contains("receipt") || path.contains("aadhaar") || path.contains("pan") ||
                path.contains("scan") || path.contains("pdf") || path.contains("text") || path.contains("paper")
    }
