package com.anantgallery.anantgallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import kotlin.math.abs

data class DuplicateGroup(
    val fileHash: String,
    val photos: List<LocalPhotoEntity>
)

data class LargeVideoItem(
    val id: Long,
    val uri: Uri,
    val title: String,
    val sizeBytes: Long,
    val durationMs: Long
)

object SmartStorageAnalyzer {

    /**
     * Finds duplicate photos in gallery by grouping identical SHA-256 hashes or file size + dimensions.
     */
    suspend fun findDuplicates(photos: List<LocalPhotoEntity>): List<DuplicateGroup> = withContext(Dispatchers.Default) {
        val groups = photos
            .filter { !it.isDeleted && !it.isHidden }
            .groupBy { photo ->
                if (photo.fileHash.isNotEmpty()) {
                    photo.fileHash
                } else {
                    "${photo.fileSize}_${photo.createdAt}"
                }
            }
            .filter { it.value.size > 1 }
            .map { DuplicateGroup(it.key, it.value) }

        groups
    }

    /**
     * Finds blurry or low-sharpness photos by sampling bitmap pixel variance.
     */
    suspend fun findBlurryPhotos(
        context: Context,
        photos: List<LocalPhotoEntity>
    ): List<LocalPhotoEntity> = withContext(Dispatchers.IO) {
        val blurryList = mutableListOf<LocalPhotoEntity>()

        for (photo in photos) {
            if (photo.isDeleted || photo.isHidden) continue
            try {
                val uri = Uri.parse(photo.imageUrl)
                val isBlur = isImageBlurry(context, uri)
                if (isBlur) {
                    blurryList.add(photo)
                }
            } catch (_: Exception) {
                // Ignore unreadable images
            }
        }

        blurryList
    }

    private fun isImageBlurry(context: Context, uri: Uri): Boolean {
        var inputStream: InputStream? = null
        try {
            inputStream = context.contentResolver.openInputStream(uri) ?: return false

            val options = BitmapFactory.Options().apply {
                inSampleSize = 8 // Downsample for fast blur check
            }
            val bitmap = BitmapFactory.decodeStream(inputStream, null, options) ?: return false

            val variance = calculateLaplacianVariance(bitmap)
            bitmap.recycle()

            // Low variance (< 120.0) indicates blurry or uniform low-detail photo
            return variance in 0.1..120.0
        } catch (_: Exception) {
            return false
        } finally {
            inputStream?.close()
        }
    }

    private fun calculateLaplacianVariance(bitmap: Bitmap): Double {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 3 || height < 3) return 0.0

        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        var totalLaplacian = 0.0
        var pixelCount = 0

        // Convert to grayscale & run 3x3 Laplacian edge kernel
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val center = getGrayscale(pixels[y * width + x])
                val top = getGrayscale(pixels[(y - 1) * width + x])
                val bottom = getGrayscale(pixels[(y + 1) * width + x])
                val left = getGrayscale(pixels[y * width + (x - 1)])
                val right = getGrayscale(pixels[y * width + (x + 1)])

                val laplacian = abs(4 * center - top - bottom - left - right)
                totalLaplacian += laplacian
                pixelCount++
            }
        }

        if (pixelCount == 0) return 0.0
        val mean = totalLaplacian / pixelCount

        var varianceSum = 0.0
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val center = getGrayscale(pixels[y * width + x])
                val top = getGrayscale(pixels[(y - 1) * width + x])
                val bottom = getGrayscale(pixels[(y + 1) * width + x])
                val left = getGrayscale(pixels[y * width + (x - 1)])
                val right = getGrayscale(pixels[y * width + (x + 1)])

                val laplacian = abs(4 * center - top - bottom - left - right)
                val diff = laplacian - mean
                varianceSum += diff * diff
            }
        }

        return varianceSum / pixelCount
    }

    private fun getGrayscale(color: Int): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (0.299 * r + 0.587 * g + 0.114 * b).toInt()
    }

    /**
     * Queries MediaStore for videos larger than 50MB.
     */
    suspend fun findLargeVideos(context: Context): List<LargeVideoItem> = withContext(Dispatchers.IO) {
        if (!ImageUtils.hasStoragePermission(context)) return@withContext emptyList()
        val largeVideos = mutableListOf<LargeVideoItem>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.TITLE,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION
        )

        // Videos > 50MB (52,428,800 bytes)
        val selection = "${MediaStore.Video.Media.SIZE} >= ?"
        val selectionArgs = arrayOf((50 * 1024 * 1024).toString())
        val sortOrder = "${MediaStore.Video.Media.SIZE} DESC"

        try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol) ?: "Video"
                    val size = cursor.getLong(sizeCol)
                    val duration = cursor.getLong(durationCol)
                    val contentUri = Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id.toString())

                    largeVideos.add(
                        LargeVideoItem(
                            id = id,
                            uri = contentUri,
                            title = title,
                            sizeBytes = size,
                            durationMs = duration
                        )
                    )
                }
            }
        } catch (_: SecurityException) {
            // Permission issue handled safely
        } catch (_: Exception) {
            // MediaStore issue handled safely
        }

        largeVideos
    }
}
