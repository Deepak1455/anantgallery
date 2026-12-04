package com.anantgallery.anantgallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID

/**
 * Smart Turbo Image Compressor for Anant Gallery.
 * Processes high-resolution photos on Dispatchers.Default, preserves EXIF orientation,
 * downsamples images exceeding 2560px or 1.5MB to optimized WebP/JPEG format,
 * and maintains temporary cache files safely.
 */
object ImageCompressionEngine {

    private const val MAX_DIMENSION = 3840
    private const val MAX_FILE_SIZE_BYTES = 5_242_880L // 5 MB
    private const val COMPRESSION_QUALITY = 92

    suspend fun compressToJpegBytes(context: Context, uri: Uri): ByteArray = withContext(Dispatchers.Default) {
        try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            }

            val originalWidth = options.outWidth
            val originalHeight = options.outHeight
            val maxDimension = maxOf(originalWidth, originalHeight)

            var sampleSize = 1
            if (maxDimension > MAX_DIMENSION) {
                val ratio = Math.round(maxDimension.toFloat() / MAX_DIMENSION.toFloat())
                sampleSize = maxOf(1, ratio)
            }

            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            val decodedBitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: return@withContext ByteArray(0)

            val rotatedBitmap = rotateBitmapIfRequired(context, uri, decodedBitmap)

            val baos = ByteArrayOutputStream()
            rotatedBitmap.compress(Bitmap.CompressFormat.JPEG, COMPRESSION_QUALITY, baos)

            if (rotatedBitmap != decodedBitmap) {
                decodedBitmap.recycle()
            }
            rotatedBitmap.recycle()

            baos.toByteArray()
        } catch (e: Exception) {
            e.printStackTrace()
            ByteArray(0)
        }
    }

    suspend fun compressImageIfNeeded(context: Context, uri: Uri): File = withContext(Dispatchers.Default) {
        val cacheFolder = getCacheDir(context)
        val tempFile = File(
            cacheFolder,
            "compressed_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.webp"
        )

        val fileSize = getFileSize(context, uri)

        // Decode bounds without loading full bitmap into memory
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        }

        val originalWidth = options.outWidth
        val originalHeight = options.outHeight
        val maxDimension = maxOf(originalWidth, originalHeight)

        val needsCompression = fileSize > MAX_FILE_SIZE_BYTES || maxDimension > MAX_DIMENSION

        if (!needsCompression && originalWidth > 0 && originalHeight > 0) {
            val orientation = getExifOrientation(context, uri)
            if (orientation == ExifInterface.ORIENTATION_NORMAL || orientation == ExifInterface.ORIENTATION_UNDEFINED) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                    }
                }
                return@withContext tempFile
            }
        }

        try {
            var sampleSize = 1
            if (maxDimension > MAX_DIMENSION) {
                val ratio = Math.round(maxDimension.toFloat() / MAX_DIMENSION.toFloat())
                sampleSize = maxOf(1, ratio)
            }

            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
            }

            val decodedBitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: throw IllegalArgumentException("Could not decode image from Uri: $uri")

            val rotatedBitmap = rotateBitmapIfRequired(context, uri, decodedBitmap)

            FileOutputStream(tempFile).use { output ->
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                rotatedBitmap.compress(format, COMPRESSION_QUALITY, output)
            }

            if (rotatedBitmap != decodedBitmap) {
                decodedBitmap.recycle()
            }
            rotatedBitmap.recycle()

            tempFile
        } catch (_: Exception) {
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                    }
                }
            } catch (_: Exception) {}
            tempFile
        }
    }

    fun clearCompressedCache(context: Context) {
        try {
            val cacheFolder = getCacheDir(context)
            if (cacheFolder.exists()) {
                cacheFolder.listFiles()?.forEach { it.delete() }
            }
        } catch (_: Exception) {}
    }

    private fun getCacheDir(context: Context): File {
        val folder = File(context.cacheDir, "compressed_uploads")
        if (!folder.exists()) {
            folder.mkdirs()
        }
        return folder
    }

    private fun getFileSize(context: Context, uri: Uri): Long {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex != -1) cursor.getLong(sizeIndex) else 0L
                } else 0L
            } ?: 0L
        } catch (_: SecurityException) {
            0L
        } catch (_: Exception) {
            0L
        }
    }

    private fun getExifOrientation(context: Context, uri: Uri): Int {
        var inputStream: InputStream? = null
        return try {
            inputStream = context.contentResolver.openInputStream(uri)
            val exif = inputStream?.let { ExifInterface(it) }
            exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: SecurityException) {
            ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        } finally {
            try { inputStream?.close() } catch (_: Exception) {}
        }
    }

    private fun rotateBitmapIfRequired(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = getExifOrientation(context, uri)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (_: Exception) {
            bitmap
        }
    }
}
