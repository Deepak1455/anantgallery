package com.anantgallery.anantgallery.notifications

import android.Manifest
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.Keep
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.anantgallery.anantgallery.AppDatabase
import com.anantgallery.anantgallery.LocalPhotoEntity
import com.anantgallery.anantgallery.R
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dual-Source Smart Media Picker Bottom Sheet for Anant Secure Chat.
 * Luxury Light White Material 3 design (#FFFFFF), 82% screen height full-size 3-column grid, Outfit typography,
 * supports both Anant Cloud and Gallery with dynamic bucket filter chips, HD quality toggle, and quick preview.
 */
@Keep
class ChatMediaPickerBottomSheet : BottomSheetDialogFragment() {

    private val scope = CoroutineScope(Dispatchers.IO)

    var onSendMediaCallback: ((selectedItems: List<MediaPickerItem>, viewLimit: Int, isHd: Boolean) -> Unit)? = null
    var onBrowseSystemPickerCallback: (() -> Unit)? = null

    private var currentTab = TAB_CLOUD
    private var currentCloudFilter = FILTER_ALL
    private var currentFolderFilter = "All Photos"
    private var chosenViewLimit = 2
    private var isHdMode = true

    // Single source of truth for photo selections
    private val selectedMap = LinkedHashMap<String, MediaPickerItem>()

    private var allCloudPhotos = listOf<MediaPickerItem.Cloud>()
    private var allPhonePhotos = listOf<MediaPickerItem.Phone>()
    private var folderBucketNames = listOf<String>()

    private lateinit var rvGrid: RecyclerView
    private lateinit var adapter: ChatMediaPickerAdapter

    private lateinit var cardTabCloudContainer: MaterialCardView
    private lateinit var cardTabPhoneContainer: MaterialCardView
    private lateinit var btnTabCloud: LinearLayout
    private lateinit var btnTabPhone: LinearLayout
    private lateinit var ivTabCloudIcon: ImageView
    private lateinit var tvTabCloudText: TextView
    private lateinit var ivTabPhoneIcon: ImageView
    private lateinit var tvTabPhoneText: TextView

    private lateinit var tvPickerSubtitle: TextView
    private lateinit var tvSelectionCountPill: TextView
    private lateinit var tvClearSelectionBtn: TextView

    private lateinit var layoutFilterChips: View
    private lateinit var chipAll: TextView
    private lateinit var chipFavorites: TextView
    private lateinit var chipRecent: TextView

    private lateinit var layoutFolderChips: View
    private lateinit var containerFolderChips: LinearLayout

    private lateinit var cardPermissionBanner: MaterialCardView
    private lateinit var btnAllowPermission: MaterialButton
    private lateinit var btnBrowseSystemPicker: MaterialButton

    private lateinit var layoutEmptyState: View
    private lateinit var tvEmptyText: TextView
    private lateinit var tvEmptySubtext: TextView

    private lateinit var btnViewLimit1: TextView
    private lateinit var btnViewLimit2: TextView
    private lateinit var btnViewLimit5: TextView
    private lateinit var btnToggleHdMode: LinearLayout
    private lateinit var ivHdIcon: ImageView
    private lateinit var tvHdText: TextView
    private lateinit var btnSendMedia: MaterialButton
    private lateinit var pbSendProgress: ProgressBar

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val isGranted = permissions.values.any { it }
        if (isGranted) {
            cardPermissionBanner.visibility = View.GONE
            loadPhoneGalleryPhotos()
        } else {
            Toast.makeText(context, "Storage permission is required to view gallery", Toast.LENGTH_SHORT).show()
        }
    }

    private fun getSelectionOrderMap(): Map<String, Int> {
        val map = HashMap<String, Int>()
        selectedMap.keys.forEachIndexed { idx, key ->
            map[key] = idx + 1
        }
        return map
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = super.onCreateDialog(savedInstanceState) as BottomSheetDialog
        dialog.setOnShowListener {
            val bottomSheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (bottomSheet != null) {
                bottomSheet.setBackgroundColor(Color.parseColor("#FFFFFF"))
                val behavior = BottomSheetBehavior.from(bottomSheet)
                val targetHeight = (resources.displayMetrics.heightPixels * 0.82f).toInt()
                bottomSheet.layoutParams.height = targetHeight
                behavior.peekHeight = targetHeight
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
                behavior.skipCollapsed = true
                behavior.isDraggable = false
            }
        }
        return dialog
    }

    override fun onStart() {
        super.onStart()
        val dialog = dialog as? BottomSheetDialog ?: return
        val bottomSheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) ?: return
        val targetHeight = (resources.displayMetrics.heightPixels * 0.82f).toInt()
        bottomSheet.layoutParams.height = targetHeight
        val behavior = BottomSheetBehavior.from(bottomSheet)
        behavior.peekHeight = targetHeight
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
        behavior.skipCollapsed = true
        behavior.isDraggable = false
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val view = inflater.inflate(R.layout.bottom_sheet_chat_media_picker, container, false)
        initViews(view)
        setupInsets(view)
        setupRecyclerView()
        setupListeners(view)

        // Load initial Cloud Photos tab
        switchTab(TAB_CLOUD)
        loadCloudPhotos()

        return view
    }

    private fun initViews(v: View) {
        rvGrid = v.findViewById(R.id.rvMediaGrid)

        tvPickerSubtitle = v.findViewById(R.id.tvPickerSubtitle)
        tvSelectionCountPill = v.findViewById(R.id.tvSelectionCountPill)
        tvClearSelectionBtn = v.findViewById(R.id.tvClearSelectionBtn)

        cardTabCloudContainer = v.findViewById(R.id.cardTabCloudContainer)
        cardTabPhoneContainer = v.findViewById(R.id.cardTabPhoneContainer)
        btnTabCloud = v.findViewById(R.id.btnTabCloud)
        btnTabPhone = v.findViewById(R.id.btnTabPhone)
        ivTabCloudIcon = v.findViewById(R.id.ivTabCloudIcon)
        tvTabCloudText = v.findViewById(R.id.tvTabCloudText)
        ivTabPhoneIcon = v.findViewById(R.id.ivTabPhoneIcon)
        tvTabPhoneText = v.findViewById(R.id.tvTabPhoneText)

        layoutFilterChips = v.findViewById(R.id.layoutFilterChips)
        chipAll = v.findViewById(R.id.chipAll)
        chipFavorites = v.findViewById(R.id.chipFavorites)
        chipRecent = v.findViewById(R.id.chipRecent)

        layoutFolderChips = v.findViewById(R.id.layoutFolderChips)
        containerFolderChips = v.findViewById(R.id.containerFolderChips)

        cardPermissionBanner = v.findViewById(R.id.cardPermissionBanner)
        btnAllowPermission = v.findViewById(R.id.btnAllowPermission)
        btnBrowseSystemPicker = v.findViewById(R.id.btnBrowseSystemPicker)

        layoutEmptyState = v.findViewById(R.id.layoutEmptyState)
        tvEmptyText = v.findViewById(R.id.tvEmptyText)
        tvEmptySubtext = v.findViewById(R.id.tvEmptySubtext)

        btnViewLimit1 = v.findViewById(R.id.btnViewLimit1)
        btnViewLimit2 = v.findViewById(R.id.btnViewLimit2)
        btnViewLimit5 = v.findViewById(R.id.btnViewLimit5)
        btnToggleHdMode = v.findViewById(R.id.btnToggleHdMode)
        ivHdIcon = v.findViewById(R.id.ivHdIcon)
        tvHdText = v.findViewById(R.id.tvHdText)
        btnSendMedia = v.findViewById(R.id.btnSendMedia)
        pbSendProgress = v.findViewById(R.id.pbSendProgress)

        tvPickerSubtitle.text = "Select up to 5 photos from Anant Cloud or Gallery"
        tvTabPhoneText.text = "Gallery"
    }

    private fun setupInsets(v: View) {
        val bottomActionBar = v.findViewById<View>(R.id.layoutBottomActionBar)
        ViewCompat.setOnApplyWindowInsetsListener(bottomActionBar) { view, insets ->
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            view.setPadding(
                view.paddingLeft,
                view.paddingTop,
                view.paddingRight,
                navBars.bottom + (14 * resources.displayMetrics.density).toInt()
            )
            insets
        }
    }

    private fun setupRecyclerView() {
        adapter = ChatMediaPickerAdapter(
            onItemClick = { item -> handlePhotoTapped(item) },
            onItemLongClick = { item -> showQuickPreviewOverlay(item) },
            onGetSelectedCount = { selectedMap.size }
        )

        rvGrid.apply {
            layoutManager = GridLayoutManager(context, 3)
            adapter = this@ChatMediaPickerBottomSheet.adapter
            setHasFixedSize(true)
            setItemViewCacheSize(30)
            isNestedScrollingEnabled = true
        }
    }

    private fun handlePhotoTapped(item: MediaPickerItem) {
        if (selectedMap.containsKey(item.stableKey)) {
            selectedMap.remove(item.stableKey)
        } else {
            if (selectedMap.size >= 5) {
                Toast.makeText(context, "Maximum 5 photos can be selected", Toast.LENGTH_SHORT).show()
                return
            }
            selectedMap[item.stableKey] = item
        }
        adapter.updateSelectionOrder(getSelectionOrderMap())
        updateSendButtonState()
    }

    private fun setupListeners(v: View) {
        v.findViewById<ImageButton>(R.id.btnClosePicker).setOnClickListener {
            dismiss()
        }

        tvClearSelectionBtn.setOnClickListener {
            selectedMap.clear()
            adapter.updateSelectionOrder(emptyMap())
            updateSendButtonState(0)
        }

        btnTabCloud.setOnClickListener { switchTab(TAB_CLOUD) }
        btnTabPhone.setOnClickListener { switchTab(TAB_PHONE) }

        chipAll.setOnClickListener { selectCloudFilter(FILTER_ALL) }
        chipFavorites.setOnClickListener { selectCloudFilter(FILTER_FAVORITES) }
        chipRecent.setOnClickListener { selectCloudFilter(FILTER_RECENT) }

        btnAllowPermission.setOnClickListener { requestStoragePermission() }
        btnBrowseSystemPicker.setOnClickListener {
            dismiss()
            onBrowseSystemPickerCallback?.invoke()
        }

        btnViewLimit1.setOnClickListener { selectViewLimit(1) }
        btnViewLimit2.setOnClickListener { selectViewLimit(2) }
        btnViewLimit5.setOnClickListener { selectViewLimit(5) }

        btnToggleHdMode.setOnClickListener {
            isHdMode = !isHdMode
            updateHdModeUI()
        }

        btnSendMedia.setOnClickListener {
            val selected = selectedMap.values.toList()
            if (selected.isNotEmpty()) {
                btnSendMedia.isEnabled = false
                pbSendProgress.visibility = View.VISIBLE
                btnSendMedia.text = ""
                onSendMediaCallback?.invoke(selected, chosenViewLimit, isHdMode)
                dismiss()
            }
        }

        updateHdModeUI()
        selectViewLimit(2)
    }

    private fun updateHdModeUI() {
        if (isHdMode) {
            btnToggleHdMode.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#ECFDF5"))
            ivHdIcon.setColorFilter(Color.parseColor("#10B981"))
            tvHdText.text = "HD 2.5K"
            tvHdText.setTextColor(Color.parseColor("#047857"))
        } else {
            btnToggleHdMode.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#F8FAFC"))
            ivHdIcon.setColorFilter(Color.parseColor("#64748B"))
            tvHdText.text = "Standard"
            tvHdText.setTextColor(Color.parseColor("#64748B"))
        }
    }

    private fun switchTab(tab: Int) {
        currentTab = tab
        val density = resources.displayMetrics.density
        if (tab == TAB_CLOUD) {
            cardTabCloudContainer.setCardBackgroundColor(Color.parseColor("#FFFFFF"))
            cardTabCloudContainer.strokeColor = Color.parseColor("#335E4AE3")
            cardTabCloudContainer.strokeWidth = (1f * density).toInt()
            cardTabCloudContainer.cardElevation = 2f * density

            ivTabCloudIcon.setColorFilter(Color.parseColor("#5E4AE3"))
            tvTabCloudText.setTextColor(Color.parseColor("#0F172A"))

            cardTabPhoneContainer.setCardBackgroundColor(Color.TRANSPARENT)
            cardTabPhoneContainer.strokeWidth = 0
            cardTabPhoneContainer.cardElevation = 0f

            ivTabPhoneIcon.setColorFilter(Color.parseColor("#64748B"))
            tvTabPhoneText.setTextColor(Color.parseColor("#64748B"))

            layoutFilterChips.visibility = View.VISIBLE
            layoutFolderChips.visibility = View.GONE
            cardPermissionBanner.visibility = View.GONE

            applyCloudFilter()
        } else {
            cardTabPhoneContainer.setCardBackgroundColor(Color.parseColor("#FFFFFF"))
            cardTabPhoneContainer.strokeColor = Color.parseColor("#335E4AE3")
            cardTabPhoneContainer.strokeWidth = (1f * density).toInt()
            cardTabPhoneContainer.cardElevation = 2f * density

            ivTabPhoneIcon.setColorFilter(Color.parseColor("#5E4AE3"))
            tvTabPhoneText.setTextColor(Color.parseColor("#0F172A"))

            cardTabCloudContainer.setCardBackgroundColor(Color.TRANSPARENT)
            cardTabCloudContainer.strokeWidth = 0
            cardTabCloudContainer.cardElevation = 0f

            ivTabCloudIcon.setColorFilter(Color.parseColor("#64748B"))
            tvTabCloudText.setTextColor(Color.parseColor("#64748B"))

            layoutFilterChips.visibility = View.GONE

            if (hasStoragePermission()) {
                layoutFolderChips.visibility = View.VISIBLE
                cardPermissionBanner.visibility = View.GONE
                loadPhoneGalleryPhotos()
            } else {
                layoutFolderChips.visibility = View.GONE
                cardPermissionBanner.visibility = View.VISIBLE
                adapter.submitItems(emptyList(), getSelectionOrderMap())
                updateEmptyState(true, "Permission Required", "Allow storage access to select photos from gallery.")
            }
        }
    }

    private fun selectCloudFilter(filter: String) {
        currentCloudFilter = filter

        applyPillStyle(chipAll, filter == FILTER_ALL)
        applyPillStyle(chipFavorites, filter == FILTER_FAVORITES)
        applyPillStyle(chipRecent, filter == FILTER_RECENT)

        applyCloudFilter()
    }

    private fun selectViewLimit(limit: Int) {
        chosenViewLimit = limit

        applyPillStyle(btnViewLimit1, limit == 1)
        applyPillStyle(btnViewLimit2, limit == 2)
        applyPillStyle(btnViewLimit5, limit == 5)

        updateSendButtonState()
    }

    private fun applyPillStyle(pill: TextView, isSelected: Boolean) {
        if (isSelected) {
            pill.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#EEF2FF"))
            pill.setTextColor(Color.parseColor("#4338CA"))
            pill.typeface = Typeface.DEFAULT_BOLD
        } else {
            pill.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#F8FAFC"))
            pill.setTextColor(Color.parseColor("#475569"))
            pill.typeface = Typeface.DEFAULT
        }
    }

    private fun updateSendButtonState(count: Int = selectedMap.size) {
        if (count <= 0) {
            tvSelectionCountPill.visibility = View.GONE
            tvClearSelectionBtn.visibility = View.GONE
            btnSendMedia.isEnabled = false
            btnSendMedia.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#E2E8F0"))
            btnSendMedia.setTextColor(Color.parseColor("#94A3B8"))
            btnSendMedia.text = "Select Photo to Send"
        } else {
            tvSelectionCountPill.visibility = View.VISIBLE
            tvClearSelectionBtn.visibility = View.VISIBLE
            tvSelectionCountPill.text = "$count / 5"

            btnSendMedia.isEnabled = true
            btnSendMedia.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#5E4AE3"))
            btnSendMedia.setTextColor(Color.WHITE)
            val photoText = if (count == 1) "Photo" else "Photos"
            val viewText = if (chosenViewLimit == 1) "View" else "Views"
            btnSendMedia.text = "Send $count $photoText ($chosenViewLimit $viewText)"
        }
    }

    private fun loadCloudPhotos() {
        val ctx = context ?: return
        scope.launch {
            val user = FirebaseAuth.getInstance().currentUser
            val uid = user?.uid.orEmpty()

            val roomEntities = AppDatabase.getInstance(ctx).photoDao().getAllPhotosList(uid)
            val filteredEntities = roomEntities.filter { !it.isDeleted }

            val seenKeys = HashSet<String>()
            allCloudPhotos = filteredEntities.mapIndexed { index, entity ->
                val resolvedUrl = entity.imageUrl.trim()
                val baseId = entity.id.ifBlank { resolvedUrl }
                var key = "cloud_${baseId}"
                if (seenKeys.contains(key)) {
                    key = "cloud_${baseId}_${index}"
                }
                seenKeys.add(key)
                MediaPickerItem.Cloud(entity = entity, stableKey = key)
            }

            withContext(Dispatchers.Main) {
                if (currentTab == TAB_CLOUD) {
                    applyCloudFilter()
                }
            }
        }
    }

    private fun applyCloudFilter() {
        val filtered = when (currentCloudFilter) {
            FILTER_FAVORITES -> allCloudPhotos.filter { it.entity.isFavorite }
            FILTER_RECENT -> allCloudPhotos.take(50)
            else -> allCloudPhotos
        }

        adapter.submitItems(filtered, getSelectionOrderMap())
        if (filtered.isEmpty()) {
            updateEmptyState(true, "No Cloud Photos", "Upload photos to Anant Cloud to send them instantly.")
        } else {
            updateEmptyState(false)
        }
    }

    private fun loadPhoneGalleryPhotos() {
        val ctx = context ?: return
        scope.launch {
            val list = mutableListOf<MediaPickerItem.Phone>()
            val buckets = mutableSetOf<String>()
            buckets.add("All Photos")

            try {
                val projection = arrayOf(
                    MediaStore.Images.Media._ID,
                    MediaStore.Images.Media.DATE_ADDED,
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.BUCKET_DISPLAY_NAME
                )
                val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

                ctx.contentResolver.query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    sortOrder
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                    val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                    val bucketCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)

                    while (cursor.moveToNext() && list.size < 400) {
                        val id = cursor.getLong(idCol)
                        val dateAdded = cursor.getLong(dateCol) * 1000L
                        val name = cursor.getString(nameCol).orEmpty()
                        val bucket = if (bucketCol != -1) cursor.getString(bucketCol).orEmpty() else "Gallery"
                        val safeBucket = bucket.ifBlank { "Gallery" }

                        buckets.add(safeBucket)

                        val contentUri = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString())
                        val key = "local_${contentUri}"
                        list.add(MediaPickerItem.Phone(contentUri, dateAdded, name, safeBucket, stableKey = key))
                    }
                }
            } catch (_: Exception) {}

            allPhonePhotos = list
            folderBucketNames = buckets.toList()

            withContext(Dispatchers.Main) {
                renderFolderChips()
                if (currentTab == TAB_PHONE) {
                    applyFolderFilter()
                }
            }
        }
    }

    private fun renderFolderChips() {
        val ctx = context ?: return
        containerFolderChips.removeAllViews()

        for (bucket in folderBucketNames) {
            val pill = TextView(ctx).apply {
                text = bucket
                textSize = 12f
                setPadding((14 * resources.displayMetrics.density).toInt(), (6 * resources.displayMetrics.density).toInt(), (14 * resources.displayMetrics.density).toInt(), (6 * resources.displayMetrics.density).toInt())
                setBackgroundResource(R.drawable.bg_pill_badge)
                val isSel = (bucket == currentFolderFilter)
                applyPillStyle(this, isSel)

                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    setMargins(0, 0, (8 * resources.displayMetrics.density).toInt(), 0)
                }
                layoutParams = lp

                setOnClickListener {
                    currentFolderFilter = bucket
                    renderFolderChips()
                    applyFolderFilter()
                }
            }
            containerFolderChips.addView(pill)
        }
    }

    private fun applyFolderFilter() {
        val filtered = if (currentFolderFilter == "All Photos") {
            allPhonePhotos
        } else {
            allPhonePhotos.filter { it.bucketName.equals(currentFolderFilter, ignoreCase = true) }
        }

        adapter.submitItems(filtered, getSelectionOrderMap())
        if (filtered.isEmpty()) {
            updateEmptyState(true, "No Photos in $currentFolderFilter", "No photos found in this folder.")
        } else {
            updateEmptyState(false)
        }
    }

    private fun updateEmptyState(show: Boolean, title: String = "", subtext: String = "") {
        if (show) {
            layoutEmptyState.visibility = View.VISIBLE
            tvEmptyText.text = title
            tvEmptySubtext.text = subtext
        } else {
            layoutEmptyState.visibility = View.GONE
        }
    }

    private fun showQuickPreviewOverlay(item: MediaPickerItem) {
        val ctx = context ?: return
        try {
            val dialog = Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

            val layout = FrameLayout(ctx).apply {
                setBackgroundColor(Color.parseColor("#000000"))
            }

            val imageView = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                load(item.displayUrl) {
                    crossfade(true)
                }
            }
            layout.addView(imageView)

            val closeBtn = ImageButton(ctx).apply {
                setImageResource(R.drawable.ic_close)
                setColorFilter(Color.WHITE)
                setBackgroundResource(R.drawable.bg_pill_badge)
                backgroundTintList = ColorStateList.valueOf(Color.parseColor("#40000000"))
                setPadding(24, 24, 24, 24)
                val lp = FrameLayout.LayoutParams(110, 110, Gravity.TOP or Gravity.END).apply {
                    setMargins(0, 48, 48, 0)
                }
                layoutParams = lp
                setOnClickListener { dialog.dismiss() }
            }
            layout.addView(closeBtn)

            val selectBtn = TextView(ctx).apply {
                textSize = 13f
                setPadding(32, 16, 32, 16)
                setBackgroundResource(R.drawable.bg_pill_badge)
                val lp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                    setMargins(48, 48, 0, 0)
                }
                layoutParams = lp

                fun updatePill() {
                    val isSel = selectedMap.containsKey(item.stableKey)
                    val selNum = getSelectionOrderMap()[item.stableKey] ?: 0
                    if (isSel) {
                        text = "Selected (#$selNum)"
                        backgroundTintList = ColorStateList.valueOf(Color.parseColor("#5E4AE3"))
                        setTextColor(Color.WHITE)
                        typeface = Typeface.DEFAULT_BOLD
                    } else {
                        text = "Select Photo"
                        backgroundTintList = ColorStateList.valueOf(Color.parseColor("#EEF2FF"))
                        setTextColor(Color.parseColor("#4338CA"))
                        typeface = Typeface.DEFAULT_BOLD
                    }
                }

                updatePill()

                setOnClickListener {
                    handlePhotoTapped(item)
                    updatePill()
                }
            }
            layout.addView(selectBtn)

            dialog.setContentView(layout)
            dialog.show()
        } catch (_: Exception) {}
    }

    private fun hasStoragePermission(): Boolean {
        val ctx = context ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) { // API 34+
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) { // API 33
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStoragePermission() {
        val permissionsToRequest = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            permissionsToRequest.add(Manifest.permission.READ_MEDIA_IMAGES)
            permissionsToRequest.add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionsToRequest.add(Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            permissionsToRequest.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        permissionLauncher.launch(permissionsToRequest.toTypedArray())
    }

    companion object {
        const val TAG = "ChatMediaPickerBottomSheet"
        private const val TAB_CLOUD = 0
        private const val TAB_PHONE = 1

        private const val FILTER_ALL = "ALL"
        private const val FILTER_FAVORITES = "FAVORITES"
        private const val FILTER_RECENT = "RECENT"

        fun newInstance() = ChatMediaPickerBottomSheet()
    }
}
