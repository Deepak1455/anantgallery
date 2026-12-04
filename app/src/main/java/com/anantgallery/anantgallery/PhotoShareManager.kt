package com.anantgallery.anantgallery

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import coil.Coil
import coil.request.ImageRequest
import coil.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object PhotoShareManager {

    private const val TAG = "PhotoShareManager"
    private const val BASE_URL = "https://anant-gallery.vercel.app"
    private const val PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=app.vercel.anant_gallery.twa"

    fun sanitizeUrl(url: String): String {
        if (url.isBlank()) return ""
        if (url.startsWith("/api/")) {
            return "$BASE_URL$url"
        }
        return url
    }

    suspend fun sharePhoto(
        context: Context,
        photo: LocalPhotoEntity,
        albumName: String? = null
    ) = withContext(Dispatchers.IO) {
        // 1. Auto-clean old cached files in shared_photos directory (> 24 hours old)
        val sharedPhotosDir = File(context.cacheDir, "shared_photos")
        if (!sharedPhotosDir.exists()) {
            sharedPhotosDir.mkdirs()
        } else {
            sharedPhotosDir.listFiles()?.forEach { file ->
                try {
                    if (file.lastModified() < System.currentTimeMillis() - 24 * 60 * 60 * 1000L) {
                        file.delete()
                    }
                } catch (_: Throwable) {}
            }
        }

        val targetFile = File(sharedPhotosDir, "anant_photo_${photo.id}_${System.currentTimeMillis()}.jpg")
        var imagePrepared = false

        // Case A: Direct Local Storage File Path or File URI
        val rawPath = photo.imageUrl
        if (rawPath.startsWith("/") || rawPath.startsWith("file://")) {
            val srcPath = if (rawPath.startsWith("file://")) rawPath.substring(7) else rawPath
            val srcFile = File(srcPath)
            if (srcFile.exists() && srcFile.length() > 0) {
                try {
                    val rawBytes = srcFile.readBytes()
                    val cleanBytes = CryptoSecurityManager.decryptIfEncrypted(rawBytes)
                    targetFile.writeBytes(cleanBytes)
                    imagePrepared = true
                } catch (e: Throwable) {
                    Log.e(TAG, "Local file copy error: ${e.message}")
                }
            }
        } else if (rawPath.startsWith("content://")) {
            try {
                context.contentResolver.openInputStream(rawPath.toUri())?.use { input ->
                    val rawBytes = input.readBytes()
                    val cleanBytes = CryptoSecurityManager.decryptIfEncrypted(rawBytes)
                    targetFile.writeBytes(cleanBytes)
                    imagePrepared = true
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Content URI read error: ${e.message}")
            }
        }

        // Case B: Cached Local Thumbnail Fallback
        if (!imagePrepared) {
            try {
                val thumbFile = ThumbnailCacheManager.getThumbnailFile(photo.id)
                if (thumbFile != null && thumbFile.exists() && thumbFile.length() > 40000) {
                    val rawBytes = thumbFile.readBytes()
                    val cleanBytes = CryptoSecurityManager.decryptIfEncrypted(rawBytes)
                    targetFile.writeBytes(cleanBytes)
                    imagePrepared = true
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Thumbnail fallback error: ${e.message}")
            }
        }

        // Case C: Coil Fetch for Remote / Cloud Photos (Size.ORIGINAL & allowHardware(false))
        if (!imagePrepared) {
            val sanitized = sanitizeUrl(photo.imageUrl)
            val cloudUrl = PhotoUrlResolver.getCloudUrl(photo)
            val resolvedUrl = sanitized.ifBlank { sanitizeUrl(cloudUrl) }

            if (resolvedUrl.isNotEmpty()) {
                val imageLoader = Coil.imageLoader(context)

                // Step C1: Check Coil Disk Cache
                val diskCache = imageLoader.diskCache
                if (diskCache != null) {
                    val keys = listOf(resolvedUrl, photo.id, cloudUrl, photo.imageUrl)
                    for (k in keys) {
                        if (k.isBlank()) continue
                        val snap = diskCache.openSnapshot(k)
                        snap?.use { s ->
                            val cFile = s.data.toFile()
                            if (cFile.exists() && cFile.length() > 0) {
                                val rawBytes = cFile.readBytes()
                                val cleanBytes = CryptoSecurityManager.decryptIfEncrypted(rawBytes)
                                targetFile.writeBytes(cleanBytes)
                                imagePrepared = true
                            }
                        }
                        if (imagePrepared) break
                    }
                }

                // Step C2: Download via Coil ImageRequest
                if (!imagePrepared) {
                    try {
                        val request = ImageRequest.Builder(context)
                            .data(resolvedUrl)
                            .size(Size.ORIGINAL)
                            .allowHardware(false)
                            .bitmapConfig(Bitmap.Config.ARGB_8888)
                            .build()

                        val result = imageLoader.execute(request)
                        val drawable = result.drawable
                        if (drawable is BitmapDrawable) {
                            val bitmap = drawable.bitmap
                            if (!bitmap.isRecycled) {
                                FileOutputStream(targetFile).use { out ->
                                    bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                                }
                                imagePrepared = true
                            }
                        }
                    } catch (e: Throwable) {
                        Log.e(TAG, "Coil ImageRequest error: ${e.message}", e)
                    }
                }
            }
        }

        if (!imagePrepared || !targetFile.exists() || targetFile.length() == 0L) {
            throw IllegalStateException("Failed to prepare photo for sharing")
        }

        // Generate FileProvider Content URI
        val contentUri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            targetFile
        )

        // Inspiring Zero-Emoji Caption
        val albumText = albumName?.takeIf { it.isNotBlank() }?.let { "Album: $it\n" } ?: ""
        val shareCaption = """
            Captured with Anant Gallery High-Fidelity 4K OLED Lightbox.
            ${albumText}Experience original quality photos and ultra-fast cloud synchronization.

            Download App on Google Play Store:
            $PLAY_STORE_URL
        """.trimIndent()

        // Launch Intent
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_TEXT, shareCaption)
            clipData = ClipData.newRawUri("Anant Gallery Photo Share", contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        withContext(Dispatchers.Main) {
            val chooser = Intent.createChooser(shareIntent, "Share Photo")
            context.startActivity(chooser)
        }
    }
}
