package com.anantgallery.anantgallery

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface PhotoDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPhoto(photo: LocalPhotoEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPhotos(photos: List<LocalPhotoEntity>)

    @Query("SELECT * FROM local_photos WHERE uid = :uid ORDER BY createdAt DESC")
    fun getAllPhotos(uid: String): Flow<List<LocalPhotoEntity>>

    @Query("SELECT * FROM local_photos WHERE uid = :uid ORDER BY createdAt DESC")
    suspend fun getAllPhotosList(uid: String): List<LocalPhotoEntity>

    @Query("SELECT * FROM local_photos WHERE uid = :uid AND isFavorite = 1 AND isDeleted = 0 AND isTrashed = 0 ORDER BY createdAt DESC")
    fun getFavorites(uid: String): Flow<List<LocalPhotoEntity>>

    @Query("SELECT * FROM local_photos WHERE uid = :uid AND (isDeleted = 1 OR isTrashed = 1) ORDER BY CASE WHEN trashedAt > 0 THEN trashedAt ELSE deletedAt END DESC")
    fun getTrash(uid: String): Flow<List<LocalPhotoEntity>>

    @Query("SELECT * FROM local_photos WHERE id = :id LIMIT 1")
    suspend fun getPhotoById(id: String): LocalPhotoEntity?

    @Query("SELECT * FROM local_photos WHERE uid = :uid AND fileHash = :fileHash AND isDeleted = 0 AND isTrashed = 0 LIMIT 1")
    suspend fun getPhotoByHash(uid: String, fileHash: String): LocalPhotoEntity?

    @Query("UPDATE local_photos SET isFavorite = :isFavorite WHERE id = :id")
    suspend fun updateFavorite(id: String, isFavorite: Boolean)

    @Query("UPDATE local_photos SET isHidden = :isHidden WHERE id = :id")
    suspend fun updateHiddenStatus(id: String, isHidden: Boolean)

    @Query("UPDATE local_photos SET isHidden = :isHidden WHERE id IN (:ids)")
    suspend fun updateHiddenStatusForBatch(ids: List<String>, isHidden: Boolean)

    @Query("UPDATE local_photos SET albumId = :albumId WHERE id = :id")
    suspend fun updateAlbumId(id: String, albumId: String?)

    @Query("UPDATE local_photos SET albumId = :albumId WHERE id IN (:ids)")
    suspend fun updateAlbumIdForBatch(ids: List<String>, albumId: String?)

    @Query("UPDATE local_photos SET albumId = NULL WHERE albumId = :albumId")
    suspend fun clearAlbumIdForAlbum(albumId: String)

    @Query("UPDATE local_photos SET isDeleted = :isTrashed, isTrashed = :isTrashed, deletedAt = :trashedAt, trashedAt = :trashedAt, isHidden = 0 WHERE id = :id")
    suspend fun updateTrashStatus(id: String, isTrashed: Boolean, trashedAt: Long)

    @Query("SELECT * FROM local_photos WHERE uid = :uid AND isDeleted = 0 AND (originalFileName LIKE '%' || :query || '%' OR imageUrl LIKE '%' || :query || '%') ORDER BY createdAt DESC")
    fun searchPhotos(uid: String, query: String): Flow<List<LocalPhotoEntity>>

    @Query("DELETE FROM local_photos WHERE id = :id")
    suspend fun deletePhoto(id: String)

    @Query("SELECT id FROM local_photos WHERE uid = :uid")
    suspend fun getAllPhotoIds(uid: String): List<String>

    @Query("DELETE FROM local_photos WHERE id IN (:ids)")
    suspend fun deletePhotosByIds(ids: List<String>)

    @Query("DELETE FROM local_photos WHERE uid = :uid")
    suspend fun deleteAllForUser(uid: String)

    @Transaction
    suspend fun clearAndInsert(uid: String, photos: List<LocalPhotoEntity>) {
        deleteAllForUser(uid)
        insertPhotos(photos)
    }
}
