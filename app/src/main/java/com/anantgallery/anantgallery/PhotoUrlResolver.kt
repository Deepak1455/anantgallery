package com.anantgallery.anantgallery

import android.content.Context

object PhotoUrlResolver {

    private const val BASE_URL = "https://anant-gallery.vercel.app"

    /**
     * Constructs the full valid cloud URL for a photo:
     * Ensures clean resolution for all remote cloud paths, file IDs, and API endpoints.
     */
    fun getCloudUrl(photo: LocalPhotoEntity): String {
        val raw = photo.imageUrl.trim()
        if (raw.startsWith("http://") || raw.startsWith("https://")) {
            return raw
        }
        if (raw.startsWith("/api/")) {
            return "$BASE_URL$raw"
        }
        if (photo.fileId.isNotBlank()) {
            val cleanId = photo.fileId.trimStart('/')
            return when {
                cleanId.startsWith("http") -> cleanId
                cleanId.startsWith("file_") || cleanId.startsWith("tg_") || cleanId.contains("=") -> "$BASE_URL/api/file?file_id=$cleanId"
                else -> "$BASE_URL/api/file/$cleanId"
            }
        }
        if (photo.id.isNotBlank() && !photo.id.startsWith("local_")) {
            val cleanId = photo.id.trimStart('/')
            return when {
                cleanId.startsWith("http") -> cleanId
                cleanId.startsWith("file_") || cleanId.startsWith("tg_") || cleanId.contains("=") -> "$BASE_URL/api/file?file_id=$cleanId"
                else -> "$BASE_URL/api/file/$cleanId"
            }
        }
        return ""
    }

    /**
     * Pure Cloud On-Demand URL Resolution:
     * Returns sanitized cloud URL directly to prevent dead local file checks and network stalling.
     */
    fun resolveUrl(context: Context? = null, photo: LocalPhotoEntity): String {
        val raw = photo.imageUrl.trim()
        if (raw.startsWith("content://") || raw.startsWith("file://") || raw.startsWith("/storage/") || raw.startsWith("/data/")) {
            val cloud = getCloudUrl(photo)
            return if (cloud.isNotEmpty()) cloud else raw
        }
        return getCloudUrl(photo)
    }
}
