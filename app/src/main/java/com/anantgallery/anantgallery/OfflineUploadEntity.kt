package com.anantgallery.anantgallery

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "offline_uploads")
data class OfflineUploadEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val uriString: String,
    @ColumnInfo(defaultValue = "'GRID'")
    val currentView: String = "GRID",
    @ColumnInfo(defaultValue = "0")
    val retryCount: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val addedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "''")
    val contentHash: String = "",
    @ColumnInfo(defaultValue = "0")
    val fileSize: Long = 0L,
    @ColumnInfo(defaultValue = "''")
    val fileName: String = "",
    @ColumnInfo(defaultValue = "'PENDING'")
    val status: String = "PENDING"
)
