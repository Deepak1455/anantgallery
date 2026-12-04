package com.anantgallery.anantgallery

import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.anantgallery.anantgallery.databinding.ActivityStorageCleanerBinding
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.launch

class StorageCleanerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStorageCleanerBinding
    private lateinit var repository: PhotoRepository

    private var duplicateGroups: List<DuplicateGroup> = emptyList()
    private var blurryPhotos: List<LocalPhotoEntity> = emptyList()
    private var largeVideos: List<LargeVideoItem> = emptyList()

    private var totalDuplicatesBytes = 0L
    private var totalBlurryBytes = 0L
    private var totalVideosBytes = 0L

    private val deleteVideosLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                Toast.makeText(this, "Large videos deleted successfully!", Toast.LENGTH_SHORT).show()
                startStorageScan()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityStorageCleanerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupWindowInsets()
        PrivacyShieldHelper.attachPrivacyShield(this)

        repository = PhotoRepository(this)

        setupListeners()
        startStorageScan()
    }

    private fun setupWindowInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootCleanerLayout) { _, insets ->
            val statusBarInsets = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navBarInsets = insets.getInsets(WindowInsetsCompat.Type.navigationBars())

            binding.topBarCleaner.setPadding(
                binding.topBarCleaner.paddingLeft,
                statusBarInsets.top + 8,
                binding.topBarCleaner.paddingRight,
                binding.topBarCleaner.paddingBottom
            )

            binding.rootCleanerLayout.setPadding(
                binding.rootCleanerLayout.paddingLeft,
                binding.rootCleanerLayout.paddingTop,
                binding.rootCleanerLayout.paddingRight,
                navBarInsets.bottom
            )

            insets
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        PrivacyShieldHelper.onUserLeaveHint(this)
    }

    override fun onResume() {
        super.onResume()
        PrivacyShieldHelper.onResume(this)
    }

    override fun onPause() {
        super.onPause()
        PrivacyShieldHelper.onPause(this)
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnRefresh.setOnClickListener { startStorageScan() }

        binding.btnCleanDuplicates.setOnClickListener { cleanDuplicates() }

        binding.btnCleanBlurry.setOnClickListener { cleanBlurryPhotos() }

        binding.btnCleanVideos.setOnClickListener { cleanLargeVideos() }

        binding.btnCleanAll.setOnClickListener { cleanAllJunk() }
    }

    private fun startStorageScan() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        binding.progressScan.visibility = View.VISIBLE
        binding.txtTotalSavings.text = "Scanning Storage..."

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.getPhotosFlow(uid).collect { photos ->
                    // 1. Scan Duplicates
                    duplicateGroups = SmartStorageAnalyzer.findDuplicates(photos)
                    totalDuplicatesBytes = duplicateGroups.sumOf { group ->
                        val extraCount = (group.photos.size - 1).coerceAtLeast(0)
                        val sampleSize = group.photos.firstOrNull()?.fileSize ?: 0L
                        sampleSize * extraCount
                    }

                    // 2. Scan Blurry Photos
                    blurryPhotos = SmartStorageAnalyzer.findBlurryPhotos(this@StorageCleanerActivity, photos)
                    totalBlurryBytes = blurryPhotos.sumOf { it.fileSize }

                    // 3. Scan Large Videos
                    largeVideos = SmartStorageAnalyzer.findLargeVideos(this@StorageCleanerActivity)
                    totalVideosBytes = largeVideos.sumOf { it.sizeBytes }

                    // Update UI
                    updateScanResultsUI()
                }
            }
        }
    }

    private fun updateScanResultsUI() {
        binding.progressScan.visibility = View.GONE

        // Duplicates
        val dupSetsCount = duplicateGroups.size
        val dupExtraPhotosCount = duplicateGroups.sumOf { it.photos.size - 1 }
        binding.txtDuplicatesSize.text = formatFileSize(totalDuplicatesBytes)
        binding.txtDuplicatesSub.text = "$dupSetsCount duplicate sets ($dupExtraPhotosCount extra photos)"

        // Blurry
        binding.txtBlurrySize.text = formatFileSize(totalBlurryBytes)
        binding.txtBlurrySub.text = "${blurryPhotos.size} blurry & low quality photos"

        // Large Videos
        binding.txtVideosSize.text = formatFileSize(totalVideosBytes)
        binding.txtVideosSub.text = "${largeVideos.size} large videos found (>50MB)"

        // Total
        val grandTotal = totalDuplicatesBytes + totalBlurryBytes + totalVideosBytes
        binding.txtTotalSavings.text = "${formatFileSize(grandTotal)} Freeable"
    }

    private fun cleanDuplicates() {
        if (duplicateGroups.isEmpty()) {
            Toast.makeText(this, "No duplicate photos to clean", Toast.LENGTH_SHORT).show()
            return
        }

        val extraPhotoIds = duplicateGroups.flatMap { group ->
            group.photos.drop(1).map { it.id }
        }

        if (extraPhotoIds.isEmpty()) return

        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "Clean Duplicates?",
            message = "Move ${extraPhotoIds.size} duplicate photos to Trash? (1 best original copy will be kept)",
            iconRes = R.drawable.ic_trash,
            isDangerous = true,
            confirmButtonText = "Clean Duplicates",
            cancelButtonText = "Cancel",
        ) {
            repository.batchMoveToTrash(extraPhotoIds) { success ->
                if (success) {
                    Toast.makeText(this, "Duplicate photos moved to Trash", Toast.LENGTH_SHORT).show()
                    startStorageScan()
                }
            }
        }
    }

    private fun cleanBlurryPhotos() {
        if (blurryPhotos.isEmpty()) {
            Toast.makeText(this, "No blurry photos detected", Toast.LENGTH_SHORT).show()
            return
        }

        val blurryIds = blurryPhotos.map { it.id }

        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "Clean Blurry Photos?",
            message = "Move ${blurryIds.size} blurry photos to Trash?",
            iconRes = R.drawable.ic_trash,
            isDangerous = true,
            confirmButtonText = "Clean Blurry",
            cancelButtonText = "Cancel"
        ) {
            repository.batchMoveToTrash(blurryIds) { success ->
                if (success) {
                    Toast.makeText(this, "Blurry photos moved to Trash", Toast.LENGTH_SHORT).show()
                    startStorageScan()
                }
            }
        }
    }

    private fun cleanLargeVideos() {
        if (largeVideos.isEmpty()) {
            Toast.makeText(this, "No large videos (>50MB) found", Toast.LENGTH_SHORT).show()
            return
        }

        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "Clean Large Videos?",
            message = "Delete ${largeVideos.size} large videos from local phone storage?",
            iconRes = R.drawable.ic_trash,
            isDangerous = true,
            confirmButtonText = "Delete Videos",
            cancelButtonText = "Cancel"
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    val pendingIntent = MediaStore.createDeleteRequest(contentResolver, largeVideos.map { it.uri })
                    deleteVideosLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
                } catch (_: SecurityException) {
                } catch (_: Exception) {}
            } else {
                var deleted = 0
                for (video in largeVideos) {
                    try {
                        val rows = contentResolver.delete(video.uri, null, null)
                        if (rows > 0) deleted++
                    } catch (_: SecurityException) {
                    } catch (_: Exception) {}
                }
                Toast.makeText(this, "$deleted large videos deleted", Toast.LENGTH_SHORT).show()
                startStorageScan()
            }
        }
    }

    private fun cleanAllJunk() {
        val extraPhotoIds = duplicateGroups.flatMap { group ->
            group.photos.drop(1).map { it.id }
        }
        val blurryIds = blurryPhotos.map { it.id }
        val allPhotoIdsToTrash = (extraPhotoIds + blurryIds).distinct()

        if (allPhotoIdsToTrash.isEmpty() && largeVideos.isEmpty()) {
            Toast.makeText(this, "Your storage is already clean & optimized!", Toast.LENGTH_SHORT).show()
            return
        }

        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "1-Click Free Up All Junk?",
            message = "Clean ${allPhotoIdsToTrash.size} extra photos and ${largeVideos.size} large videos to free up storage?",
            iconRes = R.drawable.ic_trash,
            isDangerous = true,
            confirmButtonText = "Free Up Memory Now",
            cancelButtonText = "Cancel"
        ) {
            if (allPhotoIdsToTrash.isNotEmpty()) {
                repository.batchMoveToTrash(allPhotoIdsToTrash)
            }

            if (largeVideos.isNotEmpty()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    try {
                        val pendingIntent = MediaStore.createDeleteRequest(contentResolver, largeVideos.map { it.uri })
                        deleteVideosLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
                    } catch (_: SecurityException) {
                    } catch (_: Exception) {}
                } else {
                    for (video in largeVideos) {
                        try {
                            contentResolver.delete(video.uri, null, null)
                        } catch (_: SecurityException) {
                        } catch (_: Exception) {}
                    }
                }
            }

            Toast.makeText(this, "Storage Successfully Cleaned & Memory Freed!", Toast.LENGTH_LONG).show()
            startStorageScan()
        }
    }

    private fun formatFileSize(bytes: Long): String {
        if (bytes <= 0) return "0 MB"
        val mb = bytes.toDouble() / (1024 * 1024)
        return if (mb >= 1024) {
            "%.2f GB".format(mb / 1024)
        } else {
            "%.1f MB".format(mb)
        }
    }
}
