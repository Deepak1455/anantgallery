package com.anantgallery.anantgallery

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface OfflineUploadDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(upload: OfflineUploadEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(uploads: List<OfflineUploadEntity>): List<Long>

    @Update
    suspend fun update(upload: OfflineUploadEntity)

    @Delete
    suspend fun delete(upload: OfflineUploadEntity)

    @Query("DELETE FROM offline_uploads WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM offline_uploads WHERE status = 'PENDING' ORDER BY addedAt ASC LIMIT :limit")
    suspend fun getPendingBatch(limit: Int): List<OfflineUploadEntity>

    @Query("UPDATE offline_uploads SET status = 'UPLOADING' WHERE id IN (:ids)")
    suspend fun markAsUploading(ids: List<Long>)

    @Transaction
    suspend fun claimPendingBatch(limit: Int = 20): List<OfflineUploadEntity> {
        val pending = getPendingBatch(limit)
        if (pending.isNotEmpty()) {
            markAsUploading(pending.map { it.id })
        }
        return pending
    }

    @Query("SELECT * FROM offline_uploads ORDER BY addedAt ASC")
    suspend fun getAllPendingUploads(): List<OfflineUploadEntity>

    @Query("SELECT * FROM offline_uploads ORDER BY addedAt ASC")
    fun getPendingUploadsFlow(): Flow<List<OfflineUploadEntity>>

    @Query("DELETE FROM offline_uploads")
    suspend fun clearAll()
}
