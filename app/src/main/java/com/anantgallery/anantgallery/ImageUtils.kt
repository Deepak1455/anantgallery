package com.anantgallery.anantgallery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest

enum class CompressionMode {
    ORIGINAL,
    STORAGE_SAVER
}

object ImageUtils {

    const val PREF_COMPRESSION_MODE = "pref_compression_mode"

    fun hasStoragePermission(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            }
        } catch (_: Exception) {
            false
        }
    }

    fun getSelectedCompressionMode(context: Context): CompressionMode {
        val prefs = context.getSharedPreferences("anant_gallery_prefs", Context.MODE_PRIVATE)
        val modeStr = prefs.getString(PREF_COMPRESSION_MODE, CompressionMode.ORIGINAL.name)
        return try {
            CompressionMode.valueOf(modeStr ?: CompressionMode.ORIGINAL.name)
        } catch (_: Exception) {
            CompressionMode.ORIGINAL
        }
    }

    fun setSelectedCompressionMode(context: Context, mode: CompressionMode) {
        val prefs = context.getSharedPreferences("anant_gallery_prefs", Context.MODE_PRIVATE)
        prefs.edit { putString(PREF_COMPRESSION_MODE, mode.name) }
    }

    fun calculateFileHash(context: Context, uri: Uri): String {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            var fileSize = 0L
            var fileName = ""

            val projection = arrayOf(OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME)
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst()) {
                    if (sizeIndex != -1) fileSize = cursor.getLong(sizeIndex)
                    if (nameIndex != -1) fileName = cursor.getString(nameIndex) ?: ""
                }
            }

            // Include file metadata in hash
            val metadataStr = "$fileName:$fileSize"
            digest.update(metadataStr.toByteArray(Charsets.UTF_8))

            val chunkSize = 65536 // 64 KB

            // Read first 64KB with a fresh InputStream
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArray(chunkSize)
                val bytesRead = stream.read(buffer, 0, chunkSize)
                if (bytesRead > 0) {
                    digest.update(buffer, 0, bytesRead)
                }
            }

            // Read last 64KB with a fresh InputStream if fileSize > 128KB
            if (fileSize > (chunkSize * 2)) {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val skipBytes = fileSize - chunkSize
                    var totalSkipped = 0L
                    while (totalSkipped < skipBytes) {
                        val skipped = stream.skip(skipBytes - totalSkipped)
                        if (skipped <= 0) {
                            val dummy = ByteArray(8192)
                            val read = stream.read(dummy)
                            if (read <= 0) break
                            totalSkipped += read
                        } else {
                            totalSkipped += skipped
                        }
                    }
                    val buffer = ByteArray(chunkSize)
                    val bytesRead = stream.read(buffer, 0, chunkSize)
                    if (bytesRead > 0) {
                        digest.update(buffer, 0, bytesRead)
                    }
                }
            }

            val hashBytes = digest.digest()
            hashBytes.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            "fallback_hash_${uri.lastPathSegment?.hashCode() ?: uri.hashCode()}"
        }
    }

    fun compressBitmap(
        context: Context,
        uri: Uri,
        isPro: Boolean = true,
        mode: CompressionMode = getSelectedCompressionMode(context)
    ): ByteArray {
        val maxDimension = when {
            mode == CompressionMode.STORAGE_SAVER -> 1920
            isPro -> 3840
            else -> 2048
        }

        val quality = when {
            mode == CompressionMode.STORAGE_SAVER -> 80
            isPro -> 95
            else -> 85
        }

        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }

        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            }
        } catch (_: Exception) {}

        val originalWidth = options.outWidth
        val originalHeight = options.outHeight

        var sampleSize = 1
        if (originalWidth > maxDimension || originalHeight > maxDimension) {
            val widthRatio = Math.round(originalWidth.toFloat() / maxDimension.toFloat())
            val heightRatio = Math.round(originalHeight.toFloat() / maxDimension.toFloat())
            sampleSize = Math.max(widthRatio, heightRatio)
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
        }

        val decodedBitmap: Bitmap = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            }
        } catch (e: Exception) {
            null
        } ?: throw IllegalArgumentException("Could not decode bitmap from Uri: $uri")

        // Handle EXIF Orientation
        val rotatedBitmap = rotateBitmapIfRequired(context, uri, decodedBitmap)

        val outputStream = ByteArrayOutputStream()
        try {
            rotatedBitmap.compress(Bitmap.CompressFormat.JPEG, quality, outputStream)
            return outputStream.toByteArray()
        } finally {
            if (rotatedBitmap != decodedBitmap) {
                decodedBitmap.recycle()
            }
            rotatedBitmap.recycle()
            outputStream.close()
        }
    }

    fun compressBitmapWithCustomQuality(
        context: Context,
        uri: Uri,
        maxDimension: Int = 2560,
        quality: Int = 92
    ): ByteArray {
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }

        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            }
        } catch (_: Exception) {}

        val originalWidth = options.outWidth
        val originalHeight = options.outHeight

        var sampleSize = 1
        if (originalWidth > maxDimension || originalHeight > maxDimension) {
            val widthRatio = Math.round(originalWidth.toFloat() / maxDimension.toFloat())
            val heightRatio = Math.round(originalHeight.toFloat() / maxDimension.toFloat())
            sampleSize = Math.max(widthRatio, heightRatio)
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
        }

        val decodedBitmap: Bitmap = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            }
        } catch (e: Exception) {
            null
        } ?: throw IllegalArgumentException("Could not decode bitmap from Uri: $uri")

        val rotatedBitmap = rotateBitmapIfRequired(context, uri, decodedBitmap)

        val outputStream = ByteArrayOutputStream()
        try {
            rotatedBitmap.compress(Bitmap.CompressFormat.JPEG, quality, outputStream)
            return outputStream.toByteArray()
        } finally {
            if (rotatedBitmap != decodedBitmap) {
                decodedBitmap.recycle()
            }
            rotatedBitmap.recycle()
            outputStream.close()
        }
    }

    private fun rotateBitmapIfRequired(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        var inputStream: InputStream? = null
        return try {
            inputStream = context.contentResolver.openInputStream(uri)
            val exif = inputStream?.let { ExifInterface(it) }
            val orientation = exif?.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            ) ?: ExifInterface.ORIENTATION_NORMAL

            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                else -> return bitmap
            }

            Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
            )
        } catch (e: Exception) {
            bitmap
        } finally {
            inputStream?.close()
        }
    }
}
