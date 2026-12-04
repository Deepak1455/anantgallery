package com.anantgallery.anantgallery

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

data class UploadProgressUiState(
    val isActive: Boolean = false,
    val isPreparing: Boolean = false,
    val totalCount: Int = 0,
    val completedCount: Int = 0,
    val failedCount: Int = 0,
    val skippedCount: Int = 0,
    val currentFileName: String = "",
    val speedText: String = "",
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = 0L,
    val progressPercent: Int = 0,
    val statusText: String = "",
    val isCompleted: Boolean = false,
    val isFailed: Boolean = false,
    val isCancelled: Boolean = false,
    val sessionId: Long = 0L
)

object UploadProgressTracker {

    private const val TAG = "UploadProgressTracker"
    private const val THROTTLE_INTERVAL_MS = 90L

    private val _uiState = MutableStateFlow(UploadProgressUiState())
    val uiState: StateFlow<UploadProgressUiState> = _uiState.asStateFlow()

    private val sessionIdGenerator = AtomicLong(0L)
    @Volatile
    private var activeSessionId = 0L

    private var lastEmittedTime = 0L

    @Synchronized
    fun startPreparing(totalPhotos: Int): Long {
        val newSessionId = sessionIdGenerator.incrementAndGet()
        activeSessionId = newSessionId
        lastEmittedTime = 0L
        _uiState.value = UploadProgressUiState(
            isActive = true,
            isPreparing = true,
            totalCount = totalPhotos,
            completedCount = 0,
            failedCount = 0,
            skippedCount = 0,
            progressPercent = 0,
            statusText = "Preparing $totalPhotos photos...",
            speedText = "Turbo Staging",
            sessionId = newSessionId
        )
        Log.d(TAG, "Frame 0: Instant active preparing state for $totalPhotos photos (Session $newSessionId)")
        return newSessionId
    }

    @Synchronized
    fun getActiveSessionId(): Long = activeSessionId

    @Synchronized
    fun isSessionActive(sessionId: Long): Boolean {
        return sessionId == activeSessionId && _uiState.value.isActive && !_uiState.value.isCancelled
    }

    @Synchronized
    fun invalidateSession() {
        activeSessionId = sessionIdGenerator.incrementAndGet()
        _uiState.value = UploadProgressUiState(
            isActive = false,
            isCancelled = true
        )
        Log.d(TAG, "Session invalidated. Cancelled all upload progress state.")
    }

    @Synchronized
    fun updateProgress(
        completed: Int,
        total: Int,
        bytesWritten: Long,
        totalBytesEstimated: Long,
        bytesPerSecond: Long,
        skippedCount: Int = 0,
        currentFile: String = ""
    ) {
        if (_uiState.value.isCancelled || !_uiState.value.isActive) return

        val now = System.currentTimeMillis()
        val percent = if (total > 0) ((completed.toFloat() / total.toFloat()) * 100).toInt().coerceIn(0, 100) else 0

        val speedFormatted = when {
            bytesPerSecond >= 1024 * 1024 -> String.format("%.1f MB/s", bytesPerSecond / (1024f * 1024f))
            bytesPerSecond >= 1024 -> String.format("%d KB/s", bytesPerSecond / 1024)
            bytesPerSecond > 0 -> "$bytesPerSecond B/s"
            else -> "High Speed Turbo"
        }

        val skippedSuffix = if (skippedCount > 0) " ($skippedCount skipped)" else ""
        val status = "$completed of $total photos ($percent%)$skippedSuffix"

        val newState = _uiState.value.copy(
            isActive = true,
            isPreparing = false,
            totalCount = total,
            completedCount = completed,
            skippedCount = skippedCount,
            progressPercent = percent,
            bytesTransferred = bytesWritten,
            totalBytes = totalBytesEstimated,
            speedText = speedFormatted,
            currentFileName = currentFile,
            statusText = status,
            isCompleted = false
        )

        if (completed == total || now - lastEmittedTime >= THROTTLE_INTERVAL_MS) {
            lastEmittedTime = now
            _uiState.value = newState
        }
    }

    @Synchronized
    fun onAllDuplicatesSkipped(totalCount: Int) {
        if (_uiState.value.isCancelled) return
        _uiState.value = UploadProgressUiState(
            isActive = true,
            isPreparing = false,
            totalCount = totalCount,
            completedCount = 0,
            skippedCount = totalCount,
            progressPercent = 100,
            statusText = "All $totalCount photos are already saved in Anant Cloud",
            speedText = "Backup Complete",
            isCompleted = true,
            sessionId = activeSessionId
        )
    }

    @Synchronized
    fun onCompleted(totalUploaded: Int, skippedCount: Int = 0) {
        if (_uiState.value.isCancelled) return
        val skippedSuffix = if (skippedCount > 0) " ($skippedCount skipped)" else ""
        _uiState.value = _uiState.value.copy(
            isActive = true,
            isPreparing = false,
            completedCount = totalUploaded,
            skippedCount = skippedCount,
            progressPercent = 100,
            statusText = "Uploaded $totalUploaded photos to Anant Cloud$skippedSuffix",
            speedText = "Backup Complete",
            isCompleted = true
        )
    }

    @Synchronized
    fun onFailed(message: String) {
        if (_uiState.value.isCancelled) return
        _uiState.value = _uiState.value.copy(
            isActive = true,
            isPreparing = false,
            statusText = message.ifBlank { "Upload failed. Tap to retry" },
            isFailed = true
        )
    }

    @Synchronized
    fun reset() {
        invalidateSession()
    }
}
