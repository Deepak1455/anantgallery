package com.anantgallery.anantgallery

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.annotation.ColorInt
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.toColorInt
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import coil.load
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import android.view.WindowManager
import kotlin.time.Duration.Companion.milliseconds
import coil.size.Size
import com.anantgallery.anantgallery.databinding.ActivityImageViewerBinding
import com.anantgallery.anantgallery.databinding.DialogBottomSheetAlbumsBinding
import com.anantgallery.anantgallery.databinding.DialogBottomSheetPhotoInfoBinding
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import com.google.android.material.snackbar.Snackbar
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.content.res.ColorStateList
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.widget.TextView
import androidx.core.content.ContextCompat
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Typeface
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.ViewTreeObserver
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.LinearLayout
import android.util.Log
import androidx.core.net.toUri
import coil.size.Scale
import com.anantgallery.anantgallery.databinding.BottomSheetSmartLensBinding
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.async

object SmartLensEngine {
    data class ScanResult(
        val qrValue: String? = null,
        val qrType: String? = null,
        val text: String? = null,
        val detectedEntities: List<SmartEntity> = emptyList()
    )

    data class SmartEntity(
        val type: String, // "url", "phone", "email", "upi"
        val value: String,
        val label: String
    )

    private val barcodeScanner by lazy {
        try {
            val options = BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
                .build()
            BarcodeScanning.getClient(options)
        } catch (t: Throwable) {
            Log.e("SmartLens", "BarcodeScanning.getClient failed: ${t.message}")
            null
        }
    }

    private val latinRecognizer by lazy {
        try {
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        } catch (t: Throwable) {
            Log.e("SmartLens", "Latin TextRecognition.getClient failed: ${t.message}")
            null
        }
    }

    private val hindiRecognizer by lazy {
        try {
            TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
        } catch (t: Throwable) {
            Log.e("SmartLens", "Devanagari TextRecognition.getClient failed: ${t.message}")
            null
        }
    }

    suspend fun analyze(softwareBitmap: Bitmap): ScanResult = withContext(Dispatchers.IO) {
        try {
            if (softwareBitmap.isRecycled) return@withContext ScanResult()
            val inputImage = InputImage.fromBitmap(softwareBitmap, 0)

            // 1st Pass: Run Barcode Scanner, Latin OCR, and Devanagari OCR in parallel
            var (qrValue, qrType, text) = runSinglePass(inputImage)

            // 2nd Pass: Smart Low-Light / Low-Contrast Fallback Pass if first pass found nothing
            if (qrValue.isNullOrBlank() && text.isNullOrBlank()) {
                try {
                    val contrastBitmap = createContrastEnhancedBitmap(softwareBitmap)
                    if (contrastBitmap != null && !contrastBitmap.isRecycled) {
                        val contrastInputImage = InputImage.fromBitmap(contrastBitmap, 0)
                        val secondPass = runSinglePass(contrastInputImage)
                        qrValue = secondPass.first
                        qrType = secondPass.second
                        text = secondPass.third
                    }
                } catch (e: Throwable) {
                    Log.e("SmartLens", "Second pass contrast scan failed: ${e.message}")
                }
            }

            val entities = extractSmartEntities(text.orEmpty(), qrValue.orEmpty())

            ScanResult(qrValue, qrType, text, entities)
        } catch (e: Throwable) {
            Log.e("SmartLens", "Analyze failed: ${e.message}", e)
            ScanResult()
        }
    }

    private suspend fun runSinglePass(inputImage: InputImage): Triple<String?, String?, String?> = coroutineScope {
        val barcodeDeferred = async(Dispatchers.IO) {
            try {
                val scanner = barcodeScanner
                if (scanner != null) {
                    val barcodes = Tasks.await(scanner.process(inputImage))
                    val first = barcodes.firstOrNull()
                    if (first != null) {
                        val raw = first.rawValue.orEmpty()
                        val type = when (first.valueType) {
                            Barcode.TYPE_URL -> "URL Link"
                            Barcode.TYPE_WIFI -> "Wi-Fi Network QR"
                            Barcode.TYPE_SMS -> "SMS Message"
                            Barcode.TYPE_EMAIL -> "Email Address"
                            Barcode.TYPE_PHONE -> "Phone Number"
                            else -> if (raw.startsWith("upi://", ignoreCase = true)) "UPI Payment QR" else "QR / Barcode Payload"
                        }
                        Pair(raw, type)
                    } else null
                } else null
            } catch (e: Throwable) {
                Log.e("SmartLens", "Barcode scanning pass failed: ${e.message}")
                null
            }
        }

        val latinTextDeferred = async(Dispatchers.IO) {
            try {
                val recognizer = latinRecognizer
                if (recognizer != null) {
                    val visionText = Tasks.await(recognizer.process(inputImage))
                    visionText.text.trim()
                } else ""
            } catch (e: Throwable) {
                Log.e("SmartLens", "Latin OCR pass failed: ${e.message}")
                ""
            }
        }

        val hindiTextDeferred = async(Dispatchers.IO) {
            try {
                val recognizer = hindiRecognizer
                if (recognizer != null) {
                    val visionText = Tasks.await(recognizer.process(inputImage))
                    visionText.text.trim()
                } else ""
            } catch (e: Throwable) {
                Log.e("SmartLens", "Hindi Devanagari OCR pass failed: ${e.message}")
                ""
            }
        }

        val barcodeRes = barcodeDeferred.await()
        val latinText = latinTextDeferred.await()
        val hindiText = hindiTextDeferred.await()

        val mergedText = mergeAndDeduplicateText(latinText, hindiText)

        Triple(barcodeRes?.first, barcodeRes?.second, mergedText.ifBlank { null })
    }

    private fun mergeAndDeduplicateText(latin: String, hindi: String): String {
        if (latin.isBlank() && hindi.isBlank()) return ""
        if (latin.isBlank()) return hindi
        if (hindi.isBlank()) return latin

        val latinLines = latin.lines().map { it.trim() }.filter { it.isNotBlank() }
        val hindiLines = hindi.lines().map { it.trim() }.filter { it.isNotBlank() }

        val uniqueLines = LinkedHashSet<String>()
        uniqueLines.addAll(latinLines)
        hindiLines.forEach { line ->
            if (uniqueLines.none { existing -> existing.equals(line, ignoreCase = true) }) {
                uniqueLines.add(line)
            }
        }
        return uniqueLines.joinToString("\n")
    }

    private fun createContrastEnhancedBitmap(src: Bitmap): Bitmap? {
        try {
            if (src.isRecycled) return null
            val width = src.width
            val height = src.height
            if (width <= 0 || height <= 0) return null
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val paint = Paint()
            val colorMatrix = ColorMatrix().apply {
                val scale = 1.45f
                val translate = 20f
                set(floatArrayOf(
                    scale, 0f, 0f, 0f, translate,
                    0f, scale, 0f, 0f, translate,
                    0f, 0f, scale, 0f, translate,
                    0f, 0f, 0f, 1f, 0f
                ))
            }
            paint.colorFilter = ColorMatrixColorFilter(colorMatrix)
            canvas.drawBitmap(src, 0f, 0f, paint)
            return bmp
        } catch (e: Throwable) {
            Log.e("SmartLens", "createContrastEnhancedBitmap failed: ${e.message}")
            return null
        }
    }

    private fun extractSmartEntities(text: String, qrValue: String): List<SmartEntity> {
        val entities = mutableListOf<SmartEntity>()
        val combined = "$text\n$qrValue"

        // UPI payments
        Regex("""upi://pay\?\S+""", RegexOption.IGNORE_CASE).findAll(combined).forEach { match ->
            entities.add(SmartEntity("upi", match.value, "Pay via UPI"))
        }

        // Phone numbers
        Regex("""(\+?\d{1,3}[-.\s]?)?\(?\d{3}\)?[-.\s]?\d{3}[-.\s]?\d{4}""").findAll(combined).forEach { match ->
            val num = match.value.trim()
            if (num.replace(Regex("""\D"""), "").length >= 10) {
                entities.add(SmartEntity("phone", num, "Call $num"))
            }
        }

        // Web URLs
        Regex("""https?://\S+""", RegexOption.IGNORE_CASE).findAll(combined).forEach { match ->
            val url = match.value.trim().trimEnd('.', ',', ')', ']', '}')
            entities.add(SmartEntity("url", url, "Open Link"))
        }

        // Emails
        Regex("""[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}""").findAll(combined).forEach { match ->
            val email = match.value.trim()
            entities.add(SmartEntity("email", email, "Email $email"))
        }

        return entities.distinctBy { it.value }
    }
}

/**
 * Thread-safe in-memory session holder for passing large photo lists (e.g., 437+ photos)
 * into ImageViewerActivity without hitting Android's TransactionTooLargeException.
 */
object PhotoViewerBridge {
    @Volatile
    var allPhotos: List<LocalPhotoEntity> = emptyList()

    @Volatile
    var startIndex: Int = 0

    fun setPhotos(list: List<LocalPhotoEntity>, index: Int = 0) {
        allPhotos = ArrayList(list)
        startIndex = index.coerceIn(0, (list.size - 1).coerceAtLeast(0))
    }

    @Suppress("unused")
    fun setUserPhotos(list: List<UserPhoto>, index: Int = 0) {
        allPhotos = list.map { it.toEntity() }
        startIndex = index.coerceIn(0, (list.size - 1).coerceAtLeast(0))
    }

    fun clear() {
        allPhotos = emptyList()
        startIndex = 0
    }
}

class ImageViewerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityImageViewerBinding
    private lateinit var repository: PhotoRepository
    private lateinit var photoAdapter: FullscreenPhotoAdapter
    private lateinit var thumbnailStripAdapter: ThumbnailStripAdapter

    private var initialPhotoId: String = ""
    private var viewContext: String = "PHOTOS"
    private var filterAlbumId: String? = null
    private var filterAlbumName: String? = null
    private var photosList: List<LocalPhotoEntity> = emptyList()
    private var currentPosition: Int = 0
    private var currentAlbumId: String? = null
    private var currentAlbumName: String? = null
    private var isInitialPositionSet: Boolean = false

    companion object {
        private const val BASE_URL = "https://anant-gallery.vercel.app"
        private const val FAVORITE_COLOR_HEX = "#FF4081"
        @ColorInt
        private val favoriteColor = FAVORITE_COLOR_HEX.toColorInt()
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityImageViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Make Lightbox background 100% solid opaque black (#000000)
        window.navigationBarColor = Color.BLACK
        window.statusBarColor = Color.BLACK
        window.decorView.setBackgroundColor(Color.BLACK)
        window.setBackgroundDrawableResource(android.R.color.black)
        binding.rootView.setBackgroundColor(Color.BLACK)
        binding.viewPagerPhotos.setBackgroundColor(Color.BLACK)

        PrivacyShieldHelper.attachPrivacyShield(this)

        repository = PhotoRepository(this)
        initialPhotoId = intent.getStringExtra("photoId") ?: ""
        viewContext = intent.getStringExtra("viewContext") ?: "PHOTOS"
        filterAlbumId = intent.getStringExtra("albumId")
        filterAlbumName = intent.getStringExtra("albumName")

        setupWindowInsets()
        setupViewPager()
        setupListeners()
        observePhotos()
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
        cancelSmartLensScan()
        if (isSlideshowRunning) {
            stopSlideshow()
        }
        PrivacyShieldHelper.onPause(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        cancelSmartLensScan()
        try {
            ttsEngineInstance?.stop()
            ttsEngineInstance?.shutdown()
            ttsEngineInstance = null
        } catch (_: Throwable) {}
        PhotoViewerBridge.clear()
    }

    private fun setupWindowInsets() {
        val initialTopPadding = binding.topBar.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val statusBarHeight = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            val navBarHeight = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom

            binding.topBar.setPadding(
                binding.topBar.paddingLeft,
                statusBarHeight + initialTopPadding,
                binding.topBar.paddingRight,
                binding.topBar.paddingBottom,
            )

            val dockParams = binding.layoutBottomDock.layoutParams as FrameLayout.LayoutParams
            dockParams.bottomMargin = navBarHeight + (20 * resources.displayMetrics.density).toInt()
            binding.layoutBottomDock.layoutParams = dockParams

            insets
        }
    }

    private fun setupViewPager() {
        photoAdapter = FullscreenPhotoAdapter(
            onScaleChanged = { isZoomed ->
                // Zero Gesture Conflict: Lock page swiping when photo is zoomed in
                binding.viewPagerPhotos.isUserInputEnabled = !isZoomed
            },
            onPhotoTap = {
                if (isSlideshowRunning) {
                    stopSlideshow()
                } else {
                    toggleControlsVisibility()
                }
            }
        )

        binding.viewPagerPhotos.apply {
            adapter = photoAdapter
            offscreenPageLimit = 1 // Strict 1-page adjacent limit
            setPageTransformer(null)
            (getChildAt(0) as? RecyclerView)?.apply {
                setPadding(0, 0, 0, 0)
                clipToPadding = true
                clipChildren = true
            }
            registerOnPageChangeCallback(
                object : ViewPager2.OnPageChangeCallback() {
                    override fun onPageSelected(position: Int) {
                        super.onPageSelected(position)
                        cancelSmartLensScan()
                        currentPosition = position
                        updateHeaderAndControlsForCurrentPhoto()
                        thumbnailStripAdapter.setSelectedPosition(position)
                        binding.rvThumbnailStrip.smoothScrollToPosition(position)
                        preloadSurrounding20Photos(position)
                    }

                    override fun onPageScrollStateChanged(state: Int) {
                        super.onPageScrollStateChanged(state)
                        if (state == ViewPager2.SCROLL_STATE_DRAGGING && isSlideshowRunning) {
                            stopSlideshow()
                        }
                    }
                }
            )
        }

        thumbnailStripAdapter = ThumbnailStripAdapter { position ->
            if (position in photosList.indices) {
                binding.viewPagerPhotos.setCurrentItem(position, true)
            }
        }

        binding.rvThumbnailStrip.apply {
            layoutManager = LinearLayoutManager(this@ImageViewerActivity, LinearLayoutManager.HORIZONTAL, false)
            adapter = thumbnailStripAdapter
            setHasFixedSize(true)
            setItemViewCacheSize(20)
        }
    }

    private fun getSanitizedUrl(photo: LocalPhotoEntity): String {
        return FullscreenPhotoAdapter.getSanitizedUrl(photo, this)
    }

    private var preloadJob: Job? = null
    private val preloadSemaphore = Semaphore(4)

    private fun preloadSurrounding20Photos(currentPos: Int) {
        if (photosList.isEmpty() || currentPos !in photosList.indices) return

        preloadJob?.cancel()
        preloadJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                // 80ms debounce so active swipe animations stay at locked 120 FPS
                delay(80.milliseconds)

                val nextPositions = (1..15).map { currentPos + it }.filter { it in photosList.indices }
                val prevPositions = (1..5).map { currentPos - it }.filter { it in photosList.indices }

                val immediateNeighbors = listOfNotNull(
                    photosList.getOrNull(currentPos + 1),
                    photosList.getOrNull(currentPos - 1)
                )

                val distantNeighborIndices = (nextPositions.drop(1) + prevPositions.drop(1)).distinct()
                val distantNeighbors = distantNeighborIndices.mapNotNull { photosList.getOrNull(it) }

                val imageLoader = Coil.imageLoader(this@ImageViewerActivity)

                // 1. Immediate Neighbors (+1 and -1): BOTH RAM & Disk Cache enabled (0.00ms instantaneous swipe!)
                for (photo in immediateNeighbors) {
                    if (!isActive) break
                    val sanitizedUrl = getSanitizedUrl(photo)

                    if (sanitizedUrl.isNotEmpty()) {
                        val thumbFile = ThumbnailCacheManager.getThumbnailFile(photo.id)
                        val thumbDrawable = thumbFile?.let { Drawable.createFromPath(it.absolutePath) }

                        val request = ImageRequest.Builder(this@ImageViewerActivity)
                            .data(sanitizedUrl)
                            .size(2560, 2560)
                            .precision(Precision.EXACT)
                            .bitmapConfig(Bitmap.Config.ARGB_8888)
                            .allowRgb565(false)
                            .apply {
                                if (thumbDrawable != null) {
                                    placeholder(thumbDrawable)
                                } else {
                                    placeholderMemoryCacheKey(photo.id)
                                }
                            }
                            .crossfade(false)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCacheKey(sanitizedUrl)
                            .memoryCacheKey("full_hd_$sanitizedUrl")
                            .build()

                        imageLoader.enqueue(request)
                    }
                }

                // 2. Remaining 18 Photos (+2..+15 & -2..-5): Disk-Only Preload in parallel using Semaphore(4) (0 RAM used!)
                coroutineScope {
                    for (photo in distantNeighbors) {
                        if (!isActive) break
                        launch {
                            preloadSemaphore.withPermit {
                                if (!isActive) return@withPermit
                                val sanitizedUrl = getSanitizedUrl(photo)

                                if (sanitizedUrl.isNotEmpty()) {
                                    val request = ImageRequest.Builder(this@ImageViewerActivity)
                                        .data(sanitizedUrl)
                                        .size(2560, 2560)
                                        .precision(Precision.EXACT)
                                        .bitmapConfig(Bitmap.Config.ARGB_8888)
                                        .allowRgb565(false)
                                        .crossfade(false)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .memoryCachePolicy(CachePolicy.DISABLED) // DISK-ONLY: 0 RAM overhead!
                                        .diskCacheKey(sanitizedUrl)
                                        .memoryCacheKey("full_hd_$sanitizedUrl")
                                        .build()

                                    imageLoader.enqueue(request)
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Safe catch
            }
        }
    }

    private fun observePhotos() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val activePhotoIds = intent.getStringArrayListExtra("activePhotoIds")
        val passedPosition = intent.getIntExtra("initialPosition", -1)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.getPhotosFlow(uid).collect { photos ->
                    val albumNameLower = filterAlbumName?.lowercase() ?: ""
                    val photoMap = photos.associateBy { it.id }

                    val bridgePhotos = PhotoViewerBridge.allPhotos
                    val filtered = when {
                        bridgePhotos.isNotEmpty() -> {
                            bridgePhotos.map { bridgePhoto -> photoMap[bridgePhoto.id] ?: bridgePhoto }
                        }
                        !activePhotoIds.isNullOrEmpty() -> {
                            val fromActive = activePhotoIds.mapNotNull { photoMap[it] }
                            fromActive.ifEmpty { fallbackFilter(photos, albumNameLower) }
                        }
                        else -> {
                            fallbackFilter(photos, albumNameLower)
                        }
                    }.distinctBy { it.fileHash.ifEmpty { it.imageUrl } }

                    photosList = filtered
                    photoAdapter.submitList(filtered) {
                        if (isFinishing || isDestroyed) return@submitList
                        if (filtered.isNotEmpty() && !isInitialPositionSet) {
                            val targetPos = if (PhotoViewerBridge.startIndex in filtered.indices) {
                                PhotoViewerBridge.startIndex
                            } else if (passedPosition in filtered.indices) {
                                passedPosition
                            } else {
                                val startIndex = filtered.indexOfFirst { it.id == initialPhotoId }
                                if (startIndex != -1) startIndex else 0
                            }
                            currentPosition = targetPos
                            binding.viewPagerPhotos.setCurrentItem(targetPos, false)
                            thumbnailStripAdapter.submitList(filtered, targetPos)
                            binding.rvThumbnailStrip.scrollToPosition(targetPos)
                            isInitialPositionSet = true
                            updateHeaderAndControlsForCurrentPhoto()
                            preloadSurrounding20Photos(targetPos)
                        } else if (filtered.isNotEmpty()) {
                            val targetPos = currentPosition.coerceIn(0, filtered.size - 1)
                            currentPosition = targetPos
                            binding.viewPagerPhotos.setCurrentItem(targetPos, false)
                            thumbnailStripAdapter.submitList(filtered, targetPos)
                            binding.rvThumbnailStrip.scrollToPosition(targetPos)
                            updateHeaderAndControlsForCurrentPhoto()
                            preloadSurrounding20Photos(targetPos)
                        } else {
                            finish()
                        }
                    }
                }
            }
        }
    }

    private fun fallbackFilter(photos: List<LocalPhotoEntity>, albumNameLower: String): List<LocalPhotoEntity> {
        return when (viewContext) {
            "ALBUM" -> {
                when (filterAlbumId) {
                    "smart_screenshots" -> photos.filter { !it.isDeleted && !it.isHidden && it.isScreenshot }
                    "smart_documents" -> photos.filter { !it.isDeleted && !it.isHidden && it.isDocumentOrBill }
                    else -> photos.filter { photo ->
                        !photo.isDeleted && !photo.isHidden && (
                            photo.albumId == filterAlbumId ||
                            (albumNameLower.isNotEmpty() && matchesAlbumCategory(photo, albumNameLower)) ||
                            photo.id == initialPhotoId
                        )
                    }
                }
            }
            "FAVORITES" -> photos.filter { it.isFavorite && !it.isDeleted && !it.isHidden }
            "VAULT" -> photos.filter { it.isHidden && !it.isDeleted }
            "TRASH" -> photos.filter { it.isDeleted }
            else -> {
                if (!filterAlbumId.isNullOrEmpty()) {
                    when (filterAlbumId) {
                        "smart_screenshots" -> photos.filter { !it.isDeleted && !it.isHidden && it.isScreenshot }
                        "smart_documents" -> photos.filter { !it.isDeleted && !it.isHidden && it.isDocumentOrBill }
                        else -> photos.filter { photo ->
                            !photo.isDeleted && !photo.isHidden && (
                                photo.albumId == filterAlbumId ||
                                (albumNameLower.isNotEmpty() && matchesAlbumCategory(photo, albumNameLower)) ||
                                photo.id == initialPhotoId
                            )
                        }
                    }
                } else {
                    photos.filter { !it.isDeleted && !it.isHidden }
                }
            }
        }
    }

    private fun sanitizeAlbumName(name: String?): String {
        if (name.isNullOrBlank()) return ""
        return name.replace(Regex("""[\uD83C-\uDBFF\uDC00-\uDFFF\u2600-\u27BF]"""), "").trim()
    }

    private fun getCurrentPhoto(): LocalPhotoEntity? {
        return photosList.getOrNull(currentPosition)
    }

    private fun updateHeaderAndControlsForCurrentPhoto() {
        val photo = getCurrentPhoto() ?: return
        val total = photosList.size

        currentAlbumId = null
        currentAlbumName = null

        // Live Counter Sync: e.g. "1 / 38"
        val displayAlbumName = sanitizeAlbumName(filterAlbumName)
        if (displayAlbumName.isNotEmpty() && viewContext != "TRASH") {
            binding.txtPhotoInfo.text = getString(R.string.photo_info_with_album_format, currentPosition + 1, total, displayAlbumName)
        } else {
            binding.txtPhotoInfo.text = getString(R.string.photo_info_format, currentPosition + 1, total)
        }

        // --- TRASH / VAULT MODE UI HANDLING ---
        if (photo.isDeleted || (viewContext == "TRASH")) {
            binding.btnFavorite.visibility = View.GONE
            binding.btnAddToAlbum.visibility = View.GONE
            binding.btnDelete.visibility = View.GONE
            binding.btnRestore.visibility = View.VISIBLE
            binding.btnDeleteForever.visibility = View.VISIBLE
        } else if (photo.isHidden || (viewContext == "VAULT")) {
            binding.btnFavorite.visibility = View.VISIBLE
            binding.btnAddToAlbum.visibility = View.GONE
            binding.btnDelete.visibility = View.VISIBLE
            binding.btnRestore.visibility = View.VISIBLE
            binding.btnDeleteForever.visibility = View.GONE
        } else {
            binding.btnFavorite.visibility = View.VISIBLE
            binding.btnAddToAlbum.visibility = View.VISIBLE
            binding.btnDelete.visibility = View.VISIBLE
            binding.btnRestore.visibility = View.GONE
            binding.btnDeleteForever.visibility = View.GONE

            if (photo.isFavorite) {
                binding.btnFavorite.setColorFilter(favoriteColor)
            } else {
                binding.btnFavorite.setColorFilter(Color.WHITE)
            }

            fetchPhotoAlbumInfo(photo.id)
        }
    }

    private fun fetchPhotoAlbumInfo(photoId: String) {
        FirebaseFirestore.getInstance()
            .collection("user_photos")
            .document(photoId)
            .get()
            .addOnSuccessListener { doc ->
                if (isFinishing || isDestroyed) return@addOnSuccessListener
                if (getCurrentPhoto()?.id != photoId) return@addOnSuccessListener

                val albumId = doc.getString("albumId")
                if (!albumId.isNullOrEmpty()) {
                    currentAlbumId = albumId
                    FirebaseFirestore.getInstance()
                        .collection("user_albums")
                        .document(albumId)
                        .get()
                        .addOnSuccessListener { albumDoc ->
                            if (isFinishing || isDestroyed) return@addOnSuccessListener
                            if (getCurrentPhoto()?.id != photoId) return@addOnSuccessListener

                            currentAlbumName = albumDoc.getString("name")
                            val total = photosList.size
                            val displayAlbumName = sanitizeAlbumName(currentAlbumName ?: filterAlbumName)
                            if (displayAlbumName.isNotEmpty() && viewContext != "TRASH") {
                                binding.txtPhotoInfo.text = getString(R.string.photo_info_with_album_format, currentPosition + 1, total, displayAlbumName)
                            } else {
                                binding.txtPhotoInfo.text = getString(R.string.photo_info_format, currentPosition + 1, total)
                            }
                        }
                } else {
                    currentAlbumId = null
                    currentAlbumName = null
                }
            }
    }

    private fun setupListeners() {
        binding.btnSharePhoto.setOnClickListener {
            sharePhoto()
        }

        binding.btnSlideshow.setOnClickListener {
            if (isSlideshowRunning) {
                stopSlideshow()
            } else {
                startSlideshow()
            }
        }

        binding.btnSmartScan.setOnClickListener {
            runSmartLensScan()
        }

        binding.btnPhotoInfo.setOnClickListener {
            showPhotoDetailsSheet()
        }

        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnAddToAlbum.setOnClickListener {
            showAddToAlbumDialog()
        }

        binding.btnDownload.setOnClickListener {
            downloadPhoto()
        }

        binding.btnFavorite.setOnClickListener {
            val photo = getCurrentPhoto() ?: return@setOnClickListener
            AnimationUtils.animateHeartPop(binding.btnFavorite, this)
            val newFav = !photo.isFavorite
            repository.toggleFavorite(photo.id, newFav)
            binding.btnFavorite.setColorFilter(if (newFav) favoriteColor else Color.WHITE)
        }

        binding.btnDelete.setOnClickListener {
            showDeleteConfirmation()
        }

        // --- TRASH & VAULT RESTORE ACTIONS ---
        binding.btnRestore.setOnClickListener {
            val photo = getCurrentPhoto() ?: return@setOnClickListener
            if (photo.isHidden || viewContext == "VAULT") {
                restoreCurrentPhotoFromVault()
            } else {
                repository.batchRestoreFromTrash(listOf(photo.id)) { success ->
                    if (isFinishing || isDestroyed) return@batchRestoreFromTrash
                    if (success) {
                        Toast.makeText(this@ImageViewerActivity, "Restored to Gallery", Toast.LENGTH_SHORT).show()
                        removeCurrentPhotoFromViewer()
                    }
                }
            }
        }

        binding.btnDeleteForever.setOnClickListener {
            val photo = getCurrentPhoto() ?: return@setOnClickListener
            ModernDialogHelper.showConfirmDialog(
                context = this,
                title = "Delete Permanently?",
                message = "This will permanently delete this photo from cloud storage and database. This action CANNOT be undone!",
                iconRes = R.drawable.ic_trash,
                isDangerous = true,
                confirmButtonText = "Delete Permanently",
                cancelButtonText = "Cancel"
            ) {
                repository.batchDeleteForever(listOf(photo.id)) { success ->
                    if (isFinishing || isDestroyed) return@batchDeleteForever
                    if (success) {
                        Toast.makeText(this@ImageViewerActivity, "Permanently Deleted", Toast.LENGTH_SHORT).show()
                        removeCurrentPhotoFromViewer()
                    }
                }
            }
        }
    }

    private fun showAddToAlbumDialog() {
        if (isFinishing || isDestroyed) return
        val photo = getCurrentPhoto() ?: return
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val firestore = FirebaseFirestore.getInstance()

        firestore.collection("user_albums")
            .whereEqualTo("uid", uid)
            .get()
            .addOnSuccessListener { albumSnap ->
                if (isFinishing || isDestroyed) return@addOnSuccessListener
                val albums = albumSnap.documents.mapNotNull { doc ->
                    doc.toObject(UserAlbum::class.java)
                }

                firestore.collection("user_photos")
                    .whereEqualTo("uid", uid)
                    .whereEqualTo("isDeleted", false)
                    .get()
                    .addOnSuccessListener { photosSnap ->
                        if (isFinishing || isDestroyed) return@addOnSuccessListener
                        val photos = photosSnap.documents.mapNotNull { it.toObject(UserPhoto::class.java) }
                        val counts = photos.asSequence()
                            .mapNotNull { it.albumId }
                            .groupingBy { it }
                            .eachCount()

                        val covers = mutableMapOf<String, String>()
                        albums.forEach { album ->
                            if (album.coverImage.isNotEmpty()) {
                                covers[album.id] = album.coverImage
                            } else {
                                photos.firstOrNull { it.albumId == album.id }?.let { firstInAlbum ->
                                    covers[album.id] = firstInAlbum.imageUrl
                                }
                            }
                        }

                        val bottomSheetDialog = BottomSheetDialog(this)
                        val bsBinding = DialogBottomSheetAlbumsBinding.inflate(layoutInflater)
                        bottomSheetDialog.setContentView(bsBinding.root)

                        bottomSheetDialog.window?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
                            sheet.background = null
                            val behavior = BottomSheetBehavior.from(sheet)
                            behavior.state = BottomSheetBehavior.STATE_EXPANDED
                            behavior.skipCollapsed = true
                        }

                        bsBinding.txtBottomSheetTitle.text = getString(R.string.add_to_album)

                        // --- "Private Vault — TAP TO MOVE" Card ---
                        bsBinding.txtBSVaultSub.text = getString(R.string.move_photos_to_vault_sub)
                        bsBinding.cardPrivateVaultBS.setOnClickListener {
                            if (!VaultSecurityManager.hasVaultPin(this@ImageViewerActivity)) {
                                bottomSheetDialog.dismiss()
                                VaultLockDialogHelper.showSetVaultPinDialog(
                                    activity = this@ImageViewerActivity,
                                    title = "Set Private Vault Security PIN",
                                    subtitle = "Create a 4-digit PIN for your Vault lock",
                                    onSet = {
                                        performMoveToVaultFromSheet(photo, uid, null, null)
                                    }
                                )
                                return@setOnClickListener
                            }

                            performMoveToVaultFromSheet(photo, uid, bottomSheetDialog, bsBinding)
                        }

                        // --- "Remove from Album" Red Card ---
                        if (!currentAlbumId.isNullOrEmpty()) {
                            bsBinding.cardRemoveFromAlbumBS.visibility = View.VISIBLE
                            bsBinding.txtRemoveFromAlbumTitle.text = getString(R.string.remove_from_album)
                            bsBinding.txtRemoveFromAlbumSub.text = if (!currentAlbumName.isNullOrEmpty()) getString(R.string.remove_from_album_sub, currentAlbumName) else getString(R.string.detach_photo_from_current_album)
                            bsBinding.cardRemoveFromAlbumBS.setOnClickListener {
                                bottomSheetDialog.dismiss()
                                repository.addPhotoToAlbum(photo.id, null) {
                                    if (isFinishing || isDestroyed) return@addPhotoToAlbum
                                    currentAlbumId = null
                                    currentAlbumName = null
                                    updateHeaderAndControlsForCurrentPhoto()
                                    Toast.makeText(this, "Removed from album", Toast.LENGTH_SHORT).show()
                                }
                            }
                        } else {
                            bsBinding.cardRemoveFromAlbumBS.visibility = View.GONE
                        }

                        // --- Create New Album ---
                        bsBinding.cardCreateNewAlbumBS.setOnClickListener {
                            bottomSheetDialog.dismiss()
                            ModernDialogHelper.showInputDialog(
                                context = this,
                                title = "Create & Add to New Album",
                                message = "Group and organize your cloud photos into a dedicated album.",
                                hint = "Album Name (e.g. Trip, Family, 2026)",
                                iconRes = R.drawable.ic_add,
                                confirmButtonText = "Create Album"
                            ) { name ->
                                if (name.isNotEmpty()) {
                                    val newAlbumId = firestore.collection("user_albums").document().id
                                    val fullUrl = if (photo.imageUrl.startsWith("/api/")) "$BASE_URL${photo.imageUrl}" else photo.imageUrl
                                    val userAlbum = UserAlbum(
                                        id = newAlbumId,
                                        uid = uid,
                                        name = name,
                                        coverImage = fullUrl,

                                        createdAtRaw = System.currentTimeMillis()
                                    )
                                    firestore.collection("user_albums").document(newAlbumId).set(userAlbum)
                                    repository.addPhotoToAlbum(photo.id, newAlbumId) {
                                        if (isFinishing || isDestroyed) return@addPhotoToAlbum
                                        currentAlbumId = newAlbumId
                                        currentAlbumName = name
                                        updateHeaderAndControlsForCurrentPhoto()
                                        Toast.makeText(this, "Added to album '$name'", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }

                        bsBinding.btnCloseBottomSheet.setOnClickListener {
                            bottomSheetDialog.dismiss()
                        }

                        val bsAdapter = BottomSheetAlbumAdapter { selectedAlbum ->
                            bottomSheetDialog.dismiss()
                            repository.addPhotoToAlbum(photo.id, selectedAlbum.id) {
                                if (isFinishing || isDestroyed) return@addPhotoToAlbum
                                currentAlbumId = selectedAlbum.id
                                currentAlbumName = selectedAlbum.name
                                updateHeaderAndControlsForCurrentPhoto()
                                Toast.makeText(this, "Added to album '${selectedAlbum.name}'", Toast.LENGTH_SHORT).show()
                            }
                        }

                        bsBinding.rvBottomSheetAlbums.apply {
                            layoutManager = LinearLayoutManager(this@ImageViewerActivity)
                            adapter = bsAdapter
                            setHasFixedSize(true)
                        }

                        bsAdapter.submitData(albums, counts, covers, currentAlbumId)
                        bottomSheetDialog.show()
                    }
            }
    }

    private fun performMoveToVaultFromSheet(
        photo: LocalPhotoEntity,
        uid: String,
        dialog: BottomSheetDialog?,
        bsBinding: DialogBottomSheetAlbumsBinding? = null
    ) {
        bsBinding?.cardPrivateVaultBS?.isClickable = false
        bsBinding?.pbVaultMoveLoading?.visibility = View.VISIBLE

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                repository.moveToVaultBatch(listOf(photo.id), uid)
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    dialog?.dismiss()
                    Snackbar.make(binding.root, "Moved to Private Vault", Snackbar.LENGTH_SHORT).show()
                    removeCurrentPhotoFromViewer()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    bsBinding?.cardPrivateVaultBS?.isClickable = true
                    bsBinding?.pbVaultMoveLoading?.visibility = View.GONE
                    Toast.makeText(this@ImageViewerActivity, "Failed to move to Vault: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun downloadPhoto() {
        val photo = getCurrentPhoto() ?: return
        Toast.makeText(this, "Downloading photo to gallery...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val success = DirectDownloader.downloadSinglePhoto(this@ImageViewerActivity, photo.imageUrl)
            if (isFinishing || isDestroyed) return@launch
            if (success) {
                Toast.makeText(this@ImageViewerActivity, "Saved to Pictures/AnantGallery!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@ImageViewerActivity, "Download failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showDeleteConfirmation() {
        val photo = getCurrentPhoto() ?: return
        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "Move to Trash?",
            message = "Are you sure you want to move this photo to trash?",
            iconRes = R.drawable.ic_trash,
            isDangerous = true,
            confirmButtonText = "Move to Trash",
            cancelButtonText = "Cancel"
        ) {
            // Gravity drop animation into dustbin
            binding.viewPagerPhotos.animate()
                .translationY(1000f)
                .rotation(15f)
                .scaleX(0.3f)
                .scaleY(0.3f)
                .alpha(0f)
                .setDuration(360)
                .setInterpolator(AccelerateInterpolator(1.8f))
                .withEndAction {
                    if (isFinishing || isDestroyed) return@withEndAction
                    binding.viewPagerPhotos.translationY = 0f
                    binding.viewPagerPhotos.rotation = 0f
                    binding.viewPagerPhotos.scaleX = 1.0f
                    binding.viewPagerPhotos.scaleY = 1.0f
                    binding.viewPagerPhotos.alpha = 1.0f

                    repository.moveToTrash(photo.id) { success ->
                        if (isFinishing || isDestroyed) return@moveToTrash
                        if (success) {
                            Toast.makeText(this@ImageViewerActivity, "Moved to Trash", Toast.LENGTH_SHORT).show()
                            removeCurrentPhotoFromViewer()
                        } else {
                            Toast.makeText(this@ImageViewerActivity, "Failed to move to trash", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .start()
        }
    }

    private fun removeCurrentPhotoFromViewer() {
        if (photosList.size <= 1) {
            finish()
        } else {
            val currentPos = currentPosition
            val updatedList = photosList.toMutableList()
            if (currentPos in updatedList.indices) {
                updatedList.removeAt(currentPos)
                photosList = updatedList
                val nextPos = currentPos.coerceIn(0, photosList.size - 1)
                currentPosition = nextPos
                photoAdapter.submitList(photosList) {
                    if (isFinishing || isDestroyed) return@submitList
                    binding.viewPagerPhotos.setCurrentItem(nextPos, false)
                    thumbnailStripAdapter.submitList(photosList, nextPos)
                    binding.rvThumbnailStrip.scrollToPosition(nextPos)
                    updateHeaderAndControlsForCurrentPhoto()
                    preloadSurrounding20Photos(nextPos)
                }
            } else {
                finish()
            }
        }
    }

    private fun matchesAlbumCategory(photo: LocalPhotoEntity, albumNameLower: String): Boolean {
        val pathLower = photo.imageUrl.lowercase()
        return when {
            albumNameLower.contains("whatsapp") -> {
                pathLower.contains("whatsapp") || pathLower.contains("wa_images") || pathLower.contains("wa_photos")
            }
            albumNameLower.contains("camera") -> {
                pathLower.contains("camera") || pathLower.contains("dcim")
            }
            albumNameLower.contains("screenshot") -> {
                photo.isScreenshot || pathLower.contains("screenshot") || pathLower.contains("screen_shot")
            }
            albumNameLower.contains("instagram") -> {
                pathLower.contains("instagram") || pathLower.contains("insta")
            }
            albumNameLower.contains("telegram") -> {
                pathLower.contains("telegram")
            }
            albumNameLower.contains("download") -> {
                pathLower.contains("download")
            }
            albumNameLower.contains("document") || albumNameLower.contains("bill") -> {
                photo.isDocumentOrBill
            }
            else -> false
        }
    }

    private var isControlsVisible: Boolean = true

    private fun toggleControlsVisibility() {
        isControlsVisible = !isControlsVisible
        val targetAlpha = if (isControlsVisible) 1f else 0f

        if (isControlsVisible) {
            binding.topBar.visibility = View.VISIBLE
            binding.layoutBottomDock.visibility = View.VISIBLE
        }

        binding.topBar.animate()
            .alpha(targetAlpha)
            .setDuration(200)
            .withEndAction {
                if (!isControlsVisible) binding.topBar.visibility = View.GONE
            }
            .start()

        binding.layoutBottomDock.animate()
            .alpha(targetAlpha)
            .setDuration(200)
            .withEndAction {
                if (!isControlsVisible) binding.layoutBottomDock.visibility = View.GONE
            }
            .start()
    }

    private var slideshowJob: Job? = null
    private var isSlideshowRunning: Boolean = false

    private fun startSlideshow() {
        if (photosList.isEmpty()) return
        isSlideshowRunning = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding.txtSlideshow.text = getString(R.string.pause)
        binding.imgSlideshow.setImageResource(R.drawable.ic_pause)
        binding.progressSlideshow.visibility = View.VISIBLE

        if (isControlsVisible) {
            toggleControlsVisibility()
        }

        Toast.makeText(this, "Slideshow Started • Tap anywhere to stop", Toast.LENGTH_SHORT).show()

        slideshowJob?.cancel()
        slideshowJob = lifecycleScope.launch {
            val stepMs = 50L
            val totalMs = 3000L
            var elapsedMs = 0L

            while (isActive && isSlideshowRunning) {
                val progress = ((elapsedMs.toFloat() / totalMs.toFloat()) * 100).toInt().coerceIn(0, 100)
                withContext(Dispatchers.Main) {
                    binding.progressSlideshow.progress = progress
                }
                delay(stepMs.milliseconds)
                elapsedMs += stepMs

                if (elapsedMs >= totalMs) {
                    elapsedMs = 0L
                    val total = photosList.size
                    if (total > 0) {
                        withContext(Dispatchers.Main) {
                            val nextPos = (binding.viewPagerPhotos.currentItem + 1) % total
                            binding.viewPagerPhotos.setCurrentItem(nextPos, true)
                        }
                    }
                }
            }
        }
    }

    private fun stopSlideshow() {
        if (!isSlideshowRunning) return
        isSlideshowRunning = false
        slideshowJob?.cancel()
        slideshowJob = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding.txtSlideshow.text = getString(R.string.play)
        binding.imgSlideshow.setImageResource(R.drawable.ic_play)
        binding.progressSlideshow.visibility = View.GONE

        if (!isControlsVisible) {
            toggleControlsVisibility()
        }
        Toast.makeText(this, "Slideshow Stopped", Toast.LENGTH_SHORT).show()
    }



    private var isSharingPhotoInProgress = false

    private fun sharePhoto() {
        if (isSharingPhotoInProgress) return
        val photo = getCurrentPhoto() ?: return

        isSharingPhotoInProgress = true
        binding.btnSharePhoto.isEnabled = false

        lifecycleScope.launch {
            try {
                PhotoShareManager.sharePhoto(
                    context = this@ImageViewerActivity,
                    photo = photo,
                    albumName = currentAlbumName ?: filterAlbumName
                )
            } catch (e: Throwable) {
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(
                        this@ImageViewerActivity,
                        "Unable to prepare photo for sharing",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } finally {
                isSharingPhotoInProgress = false
                binding.btnSharePhoto.isEnabled = true
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun showPhotoDetailsSheet() {
        val photo = getCurrentPhoto() ?: return
        val bottomSheetDialog = BottomSheetDialog(this)
        val infoBinding = DialogBottomSheetPhotoInfoBinding.inflate(layoutInflater)
        bottomSheetDialog.setContentView(infoBinding.root)

        bottomSheetDialog.window?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
            sheet.background = null
            val behavior = BottomSheetBehavior.from(sheet)
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }

        val fileName = when {
            photo.originalFileName.isNotEmpty() -> photo.originalFileName
            photo.id.startsWith("local_") -> "IMG_${photo.id.takeLast(8)}.jpg"
            else -> "IMG_${photo.id.take(12)}.jpg"
        }
        infoBinding.tvInfoFileName.text = fileName

        val timestamp = photo.createdAt.takeIf { it > 0 } ?: System.currentTimeMillis()
        val sdf = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
        infoBinding.tvInfoDateTime.text = sdf.format(Date(timestamp))

        val albumText = currentAlbumName ?: filterAlbumName ?: "Main Gallery"
        infoBinding.tvInfoAlbumName.text = albumText

        if (photo.isDeleted) {
            val deleteTimestamp = (photo.deletedAt ?: System.currentTimeMillis()) + (30L * 24L * 60L * 60L * 1000L)
            infoBinding.tvInfoCloudStatus.text = "Deletes permanently on ${sdf.format(Date(deleteTimestamp))}"
            infoBinding.tvInfoCloudStatus.setTextColor("#EF4444".toColorInt())
        } else {
            infoBinding.tvInfoCloudStatus.text = "Backed up in Original Quality (Infinite Cloud)"
            infoBinding.tvInfoCloudStatus.setTextColor("#10B981".toColorInt())
        }

        val isVaultContext = photo.isHidden || viewContext == "VAULT"

        if (isVaultContext) {
            infoBinding.btnToggleVaultState.text = "Remove from Private Vault"
            infoBinding.btnToggleVaultState.setIconResource(R.drawable.ic_lock_open_vault)
            infoBinding.btnToggleVaultState.setIconTintResource(R.color.emerald_green)
            infoBinding.btnToggleVaultState.strokeColor = ColorStateList.valueOf("#10B981".toColorInt())
        } else {
            infoBinding.btnToggleVaultState.text = "Move to Private Vault"
            infoBinding.btnToggleVaultState.setIconResource(R.drawable.ic_vault_lock)
            infoBinding.btnToggleVaultState.setIconTintResource(R.color.emerald_green)
            infoBinding.btnToggleVaultState.strokeColor = ColorStateList.valueOf("#374151".toColorInt())
        }

        infoBinding.btnToggleVaultState.setOnClickListener {
            bottomSheetDialog.dismiss()
            if (isVaultContext) {
                restoreCurrentPhotoFromVault()
            } else {
                moveCurrentPhotoToVault()
            }
        }

        infoBinding.btnSendWithViewLimit.setOnClickListener {
            bottomSheetDialog.dismiss()
            val cloudUrl = PhotoUrlResolver.getCloudUrl(photo)
            val intent = Intent(this, SecureChatActivity::class.java).apply {
                putExtra(SecureChatActivity.EXTRA_PRESELECTED_PHOTO, cloudUrl)
            }
            startActivity(intent)
        }

        infoBinding.btnCloseInfo.setOnClickListener {
            bottomSheetDialog.dismiss()
        }

        bottomSheetDialog.show()
    }

    private fun moveCurrentPhotoToVault() {
        val photo = getCurrentPhoto() ?: return

        // Vault Setup Guard
        if (!VaultSecurityManager.hasVaultPin(this)) {
            VaultLockDialogHelper.showSetVaultPinDialog(
                activity = this@ImageViewerActivity,
                onSet = {
                    moveCurrentPhotoToVault()
                }
            )
            return
        }

        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val photoId = photo.id

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                repository.moveToVaultBatch(listOf(photoId), uid)
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    Toast.makeText(this@ImageViewerActivity, "Moved to Private Vault", Toast.LENGTH_SHORT).show()
                    removeCurrentPhotoFromViewer()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    Toast.makeText(this@ImageViewerActivity, "Failed to move to Vault: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun restoreCurrentPhotoFromVault() {
        val photo = getCurrentPhoto() ?: return
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val photoId = photo.id

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                repository.restoreFromVaultBatch(listOf(photoId), uid)
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    Toast.makeText(this@ImageViewerActivity, "Restored to Main Gallery", Toast.LENGTH_SHORT).show()
                    removeCurrentPhotoFromViewer()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    Toast.makeText(this@ImageViewerActivity, "Failed to restore: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private var smartScanJob: Job? = null
    private var activeSmartLensSheet: BottomSheetDialog? = null
    private var activeSmartLensBinding: BottomSheetSmartLensBinding? = null
    private var laserScanAnimator: ValueAnimator? = null

    private fun startLaserScanAnimation() {
        stopLaserScanAnimation()
        binding.overlaySmartLensScanner.visibility = View.VISIBLE
        val overlayHeight = binding.overlaySmartLensScanner.height.takeIf { it > 100 }?.toFloat()
            ?: resources.displayMetrics.heightPixels.toFloat()
        val maxTravel = (overlayHeight - dp(60)).coerceAtLeast(300f)

        val animator = ValueAnimator.ofFloat(0f, maxTravel, 0f).apply {
            duration = 2000L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                val y = anim.animatedValue as Float
                binding.viewLaserBeam.translationY = y
            }
        }
        animator.start()
        laserScanAnimator = animator
    }

    private fun stopLaserScanAnimation() {
        laserScanAnimator?.cancel()
        laserScanAnimator = null
        binding.overlaySmartLensScanner.visibility = View.GONE
        binding.viewLaserBeam.translationY = 0f
    }

    private fun cancelSmartLensScan() {
        smartScanJob?.cancel()
        smartScanJob = null
        stopLaserScanAnimation()
        stopTtsEngine()
        activeSmartLensSheet?.dismiss()
        activeSmartLensSheet = null
        activeSmartLensBinding = null
    }

    private var ttsEngineInstance: TextToSpeech? = null

    private fun runSmartLensScan() {
        if (isFinishing || isDestroyed) return
        val photo = getCurrentPhoto() ?: return

        // Single BottomSheetDialog Instance (NO Stacking)
        val existingDialog = activeSmartLensSheet
        val existingBinding = activeSmartLensBinding
        if (existingDialog != null && existingDialog.isShowing && existingBinding != null) {
            executeScanTask(existingBinding, photo)
            return
        }

        cancelSmartLensScan()

        val sheetBinding = BottomSheetSmartLensBinding.inflate(layoutInflater)
        activeSmartLensBinding = sheetBinding

        val dialog = BottomSheetDialog(this)
        dialog.setContentView(sheetBinding.rootSmartLensSheet)
        activeSmartLensSheet = dialog

        dialog.window?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
            sheet.background = null
            try {
                val behavior = BottomSheetBehavior.from(sheet)
                behavior.isDraggable = true
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
                behavior.skipCollapsed = true
            } catch (_: Throwable) {}
        }

        val displayMetrics = resources.displayMetrics
        val maxSheetHeight = (displayMetrics.heightPixels * 0.52f).toInt()
        sheetBinding.nestedScrollViewResults.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                try {
                    sheetBinding.nestedScrollViewResults.viewTreeObserver.removeOnGlobalLayoutListener(this)
                } catch (_: Throwable) {}
                if (sheetBinding.nestedScrollViewResults.height > maxSheetHeight) {
                    sheetBinding.nestedScrollViewResults.layoutParams?.let { params ->
                        params.height = maxSheetHeight
                        sheetBinding.nestedScrollViewResults.layoutParams = params
                    }
                }
            }
        })

        ViewCompat.setOnApplyWindowInsetsListener(sheetBinding.rootSmartLensSheet) { v, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, navBottom + dp(12))
            insets
        }

        sheetBinding.btnCloseSmartLens.setOnClickListener {
            cancelSmartLensScan()
        }

        dialog.setOnDismissListener {
            stopLaserScanAnimation()
            stopTtsEngine()
            smartScanJob?.cancel()
            smartScanJob = null
            activeSmartLensSheet = null
            activeSmartLensBinding = null
        }

        dialog.show()

        executeScanTask(sheetBinding, photo)
    }

    private fun executeScanTask(sheetBinding: BottomSheetSmartLensBinding, photo: LocalPhotoEntity) {
        startLaserScanAnimation()

        sheetBinding.layoutScanningState.visibility = View.VISIBLE
        sheetBinding.nestedScrollViewResults.visibility = View.GONE
        sheetBinding.layoutEmptyState.visibility = View.GONE
        sheetBinding.btnListenTts.visibility = View.GONE
        sheetBinding.layoutBottomActionBar.visibility = View.GONE

        smartScanJob?.cancel()
        smartScanJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                val softwareBitmap = loadHighQualitySoftwareBitmap(photo)
                if (softwareBitmap == null) {
                    withContext(Dispatchers.Main) {
                        stopLaserScanAnimation()
                        if (isFinishing || isDestroyed || activeSmartLensSheet == null) return@withContext
                        showSmartLensEmptyState(sheetBinding, "Failed to load photo for scanning")
                    }
                    return@launch
                }

                val result = SmartLensEngine.analyze(softwareBitmap)

                withContext(Dispatchers.Main) {
                    stopLaserScanAnimation()
                    if (isFinishing || isDestroyed || activeSmartLensSheet == null) return@withContext
                    renderSmartLensResults(sheetBinding, result)
                }
            } catch (e: Throwable) {
                Log.e("SmartLens", "Scan failed: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    stopLaserScanAnimation()
                    if (isFinishing || isDestroyed || activeSmartLensSheet == null) return@withContext
                    showSmartLensEmptyState(sheetBinding, "Scan error: ${e.localizedMessage}")
                }
            }
        }
    }

    private fun showSmartLensEmptyState(sheetBinding: BottomSheetSmartLensBinding, message: String) {
        if (isFinishing || isDestroyed) return
        sheetBinding.layoutScanningState.visibility = View.GONE
        sheetBinding.nestedScrollViewResults.visibility = View.GONE
        sheetBinding.layoutEmptyState.visibility = View.VISIBLE
        sheetBinding.btnListenTts.visibility = View.GONE
        sheetBinding.layoutBottomActionBar.visibility = View.GONE

        sheetBinding.tvEmptySubtitle.text = message.ifBlank { "Try zooming in or scanning a photo with clear text" }

        sheetBinding.btnRetryScan.setOnClickListener {
            val currentPhoto = getCurrentPhoto() ?: return@setOnClickListener
            executeScanTask(sheetBinding, currentPhoto)
        }
    }

    private fun renderSmartLensResults(sheetBinding: BottomSheetSmartLensBinding, result: SmartLensEngine.ScanResult) {
        if (isFinishing || isDestroyed) return
        val hasQr = !result.qrValue.isNullOrBlank()
        val hasText = !result.text.isNullOrBlank()
        val hasEntities = result.detectedEntities.isNotEmpty()

        if (!hasQr && !hasText) {
            showSmartLensEmptyState(sheetBinding, "No readable text or QR code detected")
            return
        }

        sheetBinding.layoutScanningState.visibility = View.GONE
        sheetBinding.layoutEmptyState.visibility = View.GONE
        sheetBinding.nestedScrollViewResults.visibility = View.VISIBLE

        // 1. QR / Barcode Card
        if (hasQr) {
            sheetBinding.cardQrResult.visibility = View.VISIBLE
            sheetBinding.tvQrTypeBadge.text = result.qrType ?: "QR Code Payload"
            sheetBinding.tvQrValue.text = result.qrValue

            val qrPayload = result.qrValue
            val isUrlOrUpi = qrPayload.startsWith("http://", ignoreCase = true) ||
                    qrPayload.startsWith("https://", ignoreCase = true) ||
                    qrPayload.startsWith("upi://", ignoreCase = true)

            sheetBinding.btnOpenQr.visibility = if (isUrlOrUpi) View.VISIBLE else View.GONE
            sheetBinding.btnOpenQr.setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, qrPayload.toUri()))
                } catch (_: Throwable) {
                    copyToClipboard("Scanned Code", qrPayload)
                }
            }

            sheetBinding.btnCopyQr.setOnClickListener {
                copyToClipboard("Scanned Code", qrPayload)
            }

            sheetBinding.btnShareQr.setOnClickListener {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, qrPayload)
                }
                startActivity(Intent.createChooser(shareIntent, "Share Scanned Payload"))
            }
        } else {
            sheetBinding.cardQrResult.visibility = View.GONE
        }

        // 2. Entity Quick Action Chips Card
        if (hasEntities) {
            sheetBinding.cardQuickActions.visibility = View.VISIBLE
            sheetBinding.layoutActionChips.removeAllViews()

            result.detectedEntities.forEach { entity ->
                val iconRes = when (entity.type) {
                    "phone" -> R.drawable.ic_camera
                    "url" -> R.drawable.ic_chevron_right
                    "email" -> R.drawable.ic_mail
                    "upi" -> R.drawable.ic_bolt_speed
                    else -> R.drawable.ic_smart_lens_scan
                }
                addSmartActionChip(sheetBinding.layoutActionChips, entity.label, iconRes) {
                    try {
                        val intent = when (entity.type) {
                            "phone" -> Intent(Intent.ACTION_DIAL, "tel:${entity.value}".toUri())
                            "email" -> Intent(Intent.ACTION_SENDTO, "mailto:${entity.value}".toUri())
                            else -> Intent(Intent.ACTION_VIEW, entity.value.toUri())
                        }
                        startActivity(intent)
                    } catch (_: Throwable) {
                        copyToClipboard("Extracted Data", entity.value)
                    }
                }
            }
        } else {
            sheetBinding.cardQuickActions.visibility = View.GONE
        }

        // 3. Extracted Text Card
        if (hasText) {
            sheetBinding.cardTextResult.visibility = View.VISIBLE
            sheetBinding.tvDetectedText.text = result.text

            val lines = result.text.lines().filter { it.isNotBlank() }.size
            val words = result.text.split("\\s+".toRegex()).filter { it.isNotBlank() }.size
            sheetBinding.tvTextStats.text = getString(R.string.smart_lens_text_stats, lines, words)

            sheetBinding.btnListenTts.visibility = View.VISIBLE
            setupTtsButton(sheetBinding.btnListenTts, result.text)

            sheetBinding.layoutBottomActionBar.visibility = View.VISIBLE

            // Enable Top Scroll Progress Indicator
            sheetBinding.progressScrollIndicator.visibility = View.VISIBLE
            sheetBinding.progressScrollIndicator.progress = 0
            sheetBinding.nestedScrollViewResults.setOnScrollChangeListener { _, _, scrollY, _, _ ->
                val child = sheetBinding.nestedScrollViewResults.getChildAt(0)
                if (child != null) {
                    val totalScroll = child.measuredHeight - sheetBinding.nestedScrollViewResults.measuredHeight
                    if (totalScroll > 0) {
                        val progressPercent = ((scrollY.toFloat() / totalScroll.toFloat()) * 100).toInt().coerceIn(0, 100)
                        sheetBinding.progressScrollIndicator.progress = progressPercent
                    } else {
                        sheetBinding.progressScrollIndicator.progress = 100
                    }
                }
            }

            // Apply modern press scale animations to action buttons
            applyPressAnimation(sheetBinding.btnCopyAll)
            applyPressAnimation(sheetBinding.btnShareText)

            // Smart 'Copy' Button with Haptic Feedback & Temporary Success State
            sheetBinding.btnCopyAll.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                copyToClipboard("Extracted Text", result.text)

                showCustomSnackbar(v, "Text Copied!")

                sheetBinding.btnCopyAll.text = "Copied!"
                sheetBinding.btnCopyAll.setIconResource(R.drawable.ic_check)

                lifecycleScope.launch {
                    delay(2000L)
                    if (!isFinishing && !isDestroyed && activeSmartLensBinding == sheetBinding) {
                        sheetBinding.btnCopyAll.text = "Copy"
                        sheetBinding.btnCopyAll.setIconResource(R.drawable.ic_copy)
                    }
                }
            }

            // Advanced Smart Share System
            sheetBinding.btnShareText.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                lifecycleScope.launch {
                    SmartLensShareManager.generateAndShareCard(
                        context = this@ImageViewerActivity,
                        extractedText = result.text,
                        lineCount = lines,
                        wordCount = words
                    )
                }
            }
        } else {
            sheetBinding.cardTextResult.visibility = View.GONE
            sheetBinding.btnListenTts.visibility = View.GONE
            sheetBinding.layoutBottomActionBar.visibility = View.GONE
            sheetBinding.progressScrollIndicator.visibility = View.GONE
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun applyPressAnimation(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(80).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                }
            }
            false
        }
    }

    private fun showCustomSnackbar(view: View, message: String) {
        try {
            val snackbar = Snackbar.make(view, message, Snackbar.LENGTH_SHORT)
            val snackView = snackbar.view
            snackView.background = ContextCompat.getDrawable(this, R.drawable.bg_snackbar_custom)
            val textView = snackView.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
            textView?.setTextColor("#10B981".toColorInt())
            textView?.textSize = 13.5f
            textView?.typeface = Typeface.DEFAULT_BOLD
            snackbar.show()
        } catch (_: Throwable) {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun addSmartActionChip(container: LinearLayout, label: String, iconRes: Int, onClick: () -> Unit) {
        val chip = MaterialButton(this, null, com.google.android.material.R.style.Widget_Material3_Button_OutlinedButton).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setTextColor("#F8FAFC".toColorInt())
            strokeColor = ColorStateList.valueOf("#334155".toColorInt())
            strokeWidth = dp(1)
            cornerRadius = dp(16)
            insetTop = 0
            insetBottom = 0
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setIconResource(iconRes)
            setIconTint(ColorStateList.valueOf("#10B981".toColorInt()))
            iconSize = dp(16)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { onClick() }
        }
        container.addView(chip)
    }

    private suspend fun loadHighQualitySoftwareBitmap(photo: LocalPhotoEntity): Bitmap? = withContext(Dispatchers.IO) {
        // 1. Direct local device storage or content URI decoding
        try {
            val localPath = photo.imageUrl
            if (localPath.startsWith("/") || localPath.startsWith("content://") || localPath.startsWith("file://")) {
                val uri = localPath.toUri()
                val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                val bmp = if (localPath.startsWith("/")) {
                    BitmapFactory.decodeFile(localPath, options)
                } else {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, options)
                    }
                }
                if (bmp != null && !bmp.isRecycled) {
                    return@withContext bmp.copy(Bitmap.Config.ARGB_8888, false)
                }
            }
        } catch (e: Throwable) {
            Log.e("SmartLens", "Local bitmap decode fallback failed: ${e.message}")
        }

        // 2. Coil Image Loader for cloud / remote photos
        try {
            val sanitizedUrl = FullscreenPhotoAdapter.getSanitizedUrl(photo, this@ImageViewerActivity)
            val imageLoader = Coil.imageLoader(this@ImageViewerActivity)

            val request = ImageRequest.Builder(this@ImageViewerActivity)
                .data(sanitizedUrl)
                .allowHardware(false)
                .bitmapConfig(Bitmap.Config.ARGB_8888)
                .size(2048, 2048)
                .scale(Scale.FIT)
                .precision(Precision.INEXACT)
                .build()

            val result = imageLoader.execute(request)
            val drawable = result.drawable
            if (drawable is BitmapDrawable) {
                val bmp = drawable.bitmap
                if (!bmp.isRecycled) {
                    return@withContext bmp.copy(Bitmap.Config.ARGB_8888, false)
                }
            }
        } catch (e: Throwable) {
            Log.e("SmartLens", "Coil image loader request failed: ${e.message}")
        }

        // 3. Cached thumbnail fallback
        try {
            val thumbFile = ThumbnailCacheManager.getThumbnailFile(photo.id)
            if (thumbFile != null && thumbFile.exists()) {
                val bytes = thumbFile.readBytes()
                val cleanBytes = CryptoSecurityManager.decryptIfEncrypted(bytes)
                val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                val bmp = BitmapFactory.decodeByteArray(cleanBytes, 0, cleanBytes.size, options)
                if (bmp != null && !bmp.isRecycled) {
                    return@withContext bmp.copy(Bitmap.Config.ARGB_8888, false)
                }
            }
        } catch (e: Throwable) {
            Log.e("SmartLens", "Thumbnail decode fallback failed: ${e.message}")
        }

        null
    }

    private fun setupTtsButton(btnListen: MaterialButton, textToRead: String) {
        fun speakNow() {
            try {
                val params = Bundle()
                ttsEngineInstance?.speak(textToRead.take(3500), TextToSpeech.QUEUE_FLUSH, params, "smart_lens_tts")
                btnListen.text = getString(R.string.tts_stop)
                btnListen.setIconResource(R.drawable.ic_stop)
            } catch (e: Throwable) {
                e.printStackTrace()
                btnListen.text = getString(R.string.tts_listen)
                btnListen.setIconResource(R.drawable.ic_play)
            }
        }

        btnListen.setOnClickListener {
            try {
                if (ttsEngineInstance?.isSpeaking == true) {
                    ttsEngineInstance?.stop()
                    btnListen.text = getString(R.string.tts_listen)
                    btnListen.setIconResource(R.drawable.ic_play)
                } else {
                    if (ttsEngineInstance == null) {
                        btnListen.text = getString(R.string.tts_loading)
                        ttsEngineInstance = TextToSpeech(this@ImageViewerActivity) { status ->
                            runOnUiThread {
                                if (status == TextToSpeech.SUCCESS) {
                                    try {
                                        val langRes = ttsEngineInstance?.setLanguage(Locale.forLanguageTag("hi-IN"))
                                        if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                                            ttsEngineInstance?.language = Locale.forLanguageTag("en-IN")
                                        }
                                        ttsEngineInstance?.setSpeechRate(0.95f)
                                        ttsEngineInstance?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                            override fun onStart(utteranceId: String?) {
                                                runOnUiThread {
                                                    btnListen.text = getString(R.string.tts_stop)
                                                    btnListen.setIconResource(R.drawable.ic_stop)
                                                }
                                            }
                                            override fun onDone(utteranceId: String?) {
                                                runOnUiThread {
                                                    btnListen.text = getString(R.string.tts_listen)
                                                    btnListen.setIconResource(R.drawable.ic_play)
                                                }
                                            }
                                            @Deprecated("Deprecated in Java")
                                            override fun onError(utteranceId: String?) {
                                                runOnUiThread {
                                                    btnListen.text = getString(R.string.tts_listen)
                                                    btnListen.setIconResource(R.drawable.ic_play)
                                                }
                                            }
                                        })
                                        speakNow()
                                    } catch (e: Throwable) {
                                        e.printStackTrace()
                                        btnListen.text = getString(R.string.tts_listen)
                                        btnListen.setIconResource(R.drawable.ic_play)
                                    }
                                } else {
                                    btnListen.text = getString(R.string.tts_listen)
                                    btnListen.setIconResource(R.drawable.ic_play)
                                    Toast.makeText(this@ImageViewerActivity, "Text-to-speech not available", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    } else {
                        speakNow()
                    }
                }
            } catch (e: Throwable) {
                e.printStackTrace()
                btnListen.text = getString(R.string.tts_listen)
                btnListen.setIconResource(R.drawable.ic_play)
            }
        }
    }

    private fun stopTtsEngine() {
        try {
            if (ttsEngineInstance?.isSpeaking == true) {
                ttsEngineInstance?.stop()
            }
        } catch (_: Exception) {}
    }

    private fun copyToClipboard(label: String, text: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        clipboard?.setPrimaryClip(clip)
        Toast.makeText(this, "Copied to clipboard!", Toast.LENGTH_SHORT).show()
    }
}

class ThumbnailStripAdapter(
    private val onThumbnailClick: (Int) -> Unit
) : RecyclerView.Adapter<ThumbnailStripAdapter.ThumbnailViewHolder>() {

    private var photos: List<LocalPhotoEntity> = emptyList()
    private var selectedPosition: Int = 0

    @SuppressLint("NotifyDataSetChanged")
    fun submitList(list: List<LocalPhotoEntity>, selectedPos: Int) {
        photos = list
        selectedPosition = selectedPos
        notifyDataSetChanged()
    }

    fun setSelectedPosition(position: Int) {
        if (selectedPosition != position && position in photos.indices) {
            val prev = selectedPosition
            selectedPosition = position
            notifyItemChanged(prev)
            notifyItemChanged(selectedPosition)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ThumbnailViewHolder {
        val card = MaterialCardView(parent.context).apply {
            val widthPx = (46 * parent.context.resources.displayMetrics.density).toInt()
            val heightPx = (54 * parent.context.resources.displayMetrics.density).toInt()
            layoutParams = ViewGroup.MarginLayoutParams(widthPx, heightPx).apply {
                marginEnd = (8 * parent.context.resources.displayMetrics.density).toInt()
            }
            radius = 10 * parent.context.resources.displayMetrics.density
            cardElevation = 2f
            setCardBackgroundColor("#1F2937".toColorInt())
        }

        val imageView = ImageView(parent.context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        card.addView(imageView)

        return ThumbnailViewHolder(card, imageView)
    }

    override fun onBindViewHolder(holder: ThumbnailViewHolder, position: Int) {
        val photo = photos[position]
        holder.bind(photo, position == selectedPosition) {
            onThumbnailClick(holder.bindingAdapterPosition)
        }
    }

    override fun getItemCount(): Int = photos.size

    class ThumbnailViewHolder(
        val card: MaterialCardView,
        val imageView: ImageView
    ) : RecyclerView.ViewHolder(card) {

        fun bind(photo: LocalPhotoEntity, isSelected: Boolean, onClick: () -> Unit) {
            val thumbFile = ThumbnailCacheManager.getThumbnailFile(photo.id)
            val loadUrl = thumbFile ?: PhotoUrlResolver.resolveUrl(imageView.context, photo)

            imageView.load(loadUrl) {
                size(140, 160)
                allowHardware(true)
                diskCacheKey(photo.id)
            }

            if (isSelected) {
                card.strokeWidth = (2 * imageView.context.resources.displayMetrics.density).toInt()
                card.strokeColor = Color.WHITE
                card.animate()
                    .scaleX(1.12f)
                    .scaleY(1.12f)
                    .alpha(1.0f)
                    .setDuration(180)
                    .start()
            } else {
                card.strokeWidth = 0
                card.animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .alpha(0.55f)
                    .setDuration(180)
                    .start()
            }

            card.setOnClickListener { onClick() }
        }
    }
}
