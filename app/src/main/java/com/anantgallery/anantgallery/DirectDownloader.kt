package com.anantgallery.anantgallery

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

object DirectDownloader {

    private const val BASE_URL = "https://anant-gallery.vercel.app"

    /**
     * Turbo Single Photo Downloader using Direct OkHttp Stream to MediaStore.
     * Streams bytes directly into Pictures/AnantGallery directory with 0ms system gallery refresh!
     * Closes response body inside a finally/use block to prevent connection pool exhaustion.
     */
    suspend fun downloadSinglePhoto(
        context: Context,
        rawUrl: String,
        fileName: String = "AnantGallery_${System.currentTimeMillis()}.jpg"
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val fullUrl = if (rawUrl.startsWith("/api/")) "$BASE_URL$rawUrl" else rawUrl
            val request = Request.Builder().url(fullUrl).build()

            NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                val body = response.body
                if (!response.isSuccessful || body == null) return@use false

                body.byteStream().use { inputStream ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val contentValues = ContentValues().apply {
                            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/AnantGallery")
                            put(MediaStore.Images.Media.IS_PENDING, 1)
                        }

                        val resolver = context.contentResolver
                        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                            ?: return@use false

                        resolver.openOutputStream(uri)?.use { outputStream ->
                            inputStream.copyTo(outputStream)
                        }

                        contentValues.clear()
                        contentValues.put(MediaStore.Images.Media.IS_PENDING, 0)
                        resolver.update(uri, contentValues, null, null)
                        true
                    } else {
                        @Suppress("DEPRECATION")
                        val directory = File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                            "AnantGallery"
                        )
                        if (!directory.exists()) directory.mkdirs()

                        val file = File(directory, fileName)
                        FileOutputStream(file).use { outputStream ->
                            inputStream.copyTo(outputStream)
                        }
                        true
                    }
                }
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Turbo Batch Downloader using 4 Parallel Coroutine Streams.
     * Downloads multiple selected photos simultaneously via MediaStore Direct Streaming!
     */
    suspend fun downloadBatchPhotos(
        context: Context,
        urls: List<String>,
        onProgress: (downloadedCount: Int, total: Int) -> Unit = { _, _ -> }
    ): Int = withContext(Dispatchers.IO) {
        var successCount = 0
        val total = urls.size
        if (total == 0) return@withContext 0

        val chunks = urls.chunked(4)
        for (chunk in chunks) {
            coroutineScope {
                val deferreds = chunk.mapIndexed { index, url ->
                    async(Dispatchers.IO) {
                        val name = "AnantGallery_${System.currentTimeMillis()}_$index.jpg"
                        downloadSinglePhoto(context, url, name)
                    }
                }
                val results = deferreds.awaitAll()
                successCount += results.count { it }
                onProgress(successCount, total)
            }
        }
        successCount
    }
}
