package com.anantgallery.anantgallery

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import coil.request.CachePolicy
import coil.size.Precision
import coil.size.Scale
import com.anantgallery.anantgallery.databinding.ItemDateHeaderBinding
import com.anantgallery.anantgallery.databinding.ItemPhotoBinding

sealed class GalleryItem {
    data class DateHeader(val id: String, val dateText: String, val photoCount: Int = 0) : GalleryItem()
    data class PhotoItem(val photo: LocalPhotoEntity) : GalleryItem()
}

class PhotoAdapter(
    private val onPhotoClick: (LocalPhotoEntity) -> Unit,
    private val onPhotoLongClick: (LocalPhotoEntity) -> Unit,
    private val onSelectToggle: (LocalPhotoEntity) -> Unit,
    private val onFavoriteToggle: (LocalPhotoEntity) -> Unit
) : ListAdapter<GalleryItem, RecyclerView.ViewHolder>(DiffCallback) {

    var isSelectionMode: Boolean = false
    var selectedIds: Set<String> = emptySet()

    fun getItemOrNull(position: Int): GalleryItem? {
        return if (position in 0 until currentList.size) getItem(position) else null
    }

    companion object {
        const val TYPE_HEADER = 0
        const val TYPE_PHOTO = 1
        const val PAYLOAD_SELECTION = "PAYLOAD_SELECTION"
        const val PAYLOAD_FAVORITE = "PAYLOAD_FAVORITE"

        private val DiffCallback = object : DiffUtil.ItemCallback<GalleryItem>() {
            override fun areItemsTheSame(oldItem: GalleryItem, newItem: GalleryItem): Boolean {
                return when {
                    oldItem is GalleryItem.DateHeader && newItem is GalleryItem.DateHeader -> oldItem.id == newItem.id
                    oldItem is GalleryItem.PhotoItem && newItem is GalleryItem.PhotoItem -> oldItem.photo.id == newItem.photo.id
                    else -> false
                }
            }

            override fun areContentsTheSame(oldItem: GalleryItem, newItem: GalleryItem): Boolean {
                return oldItem == newItem
            }
        }
    }

    fun updateSelectionState(isSelection: Boolean, selectedSet: Set<String>) {
        val oldSelectionMode = this.isSelectionMode
        val oldSelectedIds = this.selectedIds

        this.isSelectionMode = isSelection
        this.selectedIds = selectedSet

        if (itemCount > 0) {
            if (oldSelectionMode != isSelection) {
                notifyItemRangeChanged(0, itemCount, PAYLOAD_SELECTION)
            } else {
                val changedIds = (oldSelectedIds - selectedSet) + (selectedSet - oldSelectedIds)
                if (changedIds.isNotEmpty()) {
                    for (i in 0 until itemCount) {
                        val item = getItemOrNull(i) as? GalleryItem.PhotoItem ?: continue
                        if (changedIds.contains(item.photo.id)) {
                            notifyItemChanged(i, PAYLOAD_SELECTION)
                        }
                    }
                }
            }
        }
    }

    override fun getItemViewType(position: Int): Int {
        val item = getItemOrNull(position) ?: return TYPE_PHOTO
        return when (item) {
            is GalleryItem.DateHeader -> TYPE_HEADER
            is GalleryItem.PhotoItem -> TYPE_PHOTO
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            val binding = ItemDateHeaderBinding.inflate(inflater, parent, false)
            HeaderViewHolder(binding)
        } else {
            val binding = ItemPhotoBinding.inflate(inflater, parent, false)
            AnimationUtils.applySpringTouchEffect(binding.root)
            PhotoViewHolder(binding)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = getItemOrNull(position) ?: return
        when (item) {
            is GalleryItem.DateHeader -> (holder as? HeaderViewHolder)?.bind(item)
            is GalleryItem.PhotoItem -> (holder as? PhotoViewHolder)?.bind(item.photo)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty()) {
            val item = getItemOrNull(position) ?: return
            if (item is GalleryItem.PhotoItem && holder is PhotoViewHolder) {
                if (payloads.contains(PAYLOAD_SELECTION)) {
                    holder.bindSelectionOnly(item.photo)
                    return
                }
                if (payloads.contains(PAYLOAD_FAVORITE)) {
                    holder.bindFavoriteOnly(item.photo)
                    return
                }
            }
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        if (holder is PhotoViewHolder) {
            holder.binding.imgPhoto.dispose()
            holder.binding.cardFavoriteBadge.animate().cancel()
        }
        holder.itemView.animate().cancel()
        holder.itemView.alpha = 1.0f
        holder.itemView.scaleX = 1.0f
        holder.itemView.scaleY = 1.0f
    }

    inner class HeaderViewHolder(private val binding: ItemDateHeaderBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: GalleryItem.DateHeader) {
            binding.txtDateHeader.text = item.dateText
        }
    }

    inner class PhotoViewHolder(val binding: ItemPhotoBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(photo: LocalPhotoEntity) {
            val context = binding.root.context

            // Soft Ambient Dominant Color Card Background for Premium Transition
            val dominantColor = try {
                if (photo.dominantColorHex.startsWith("#")) Color.parseColor(photo.dominantColorHex) else Color.parseColor("#1A1A24")
            } catch (_: Exception) {
                Color.parseColor("#1A1A24")
            }
            binding.cardPhoto.setCardBackgroundColor(dominantColor)

            // 1. Instant Micro-Thumbnail Cache Lookup (0ms, 0 Disk I/O on Main Thread)
            val localThumb = ThumbnailCacheManager.getThumbnailFile(photo.id)
            val shimmerDrawable = ShimmerDrawable(context)
            val sanitizedUrl = FullscreenPhotoAdapter.getSanitizedUrl(photo, context)

            if (localThumb != null) {
                binding.imgPhoto.load(localThumb) {
                    size(400, 400)
                    scale(Scale.FILL)
                    precision(Precision.INEXACT)
                    bitmapConfig(Bitmap.Config.RGB_565)
                    allowHardware(true)
                    memoryCachePolicy(CachePolicy.ENABLED)
                    diskCachePolicy(CachePolicy.ENABLED)
                    diskCacheKey(sanitizedUrl)
                    memoryCacheKey("grid_thumb_$sanitizedUrl")
                    crossfade(200)
                    placeholder(shimmerDrawable)
                    error(R.drawable.ic_photos)
                    listener(
                        onSuccess = { _, _ ->
                            shimmerDrawable.stop()
                            binding.imgPhoto.scaleType = ImageView.ScaleType.CENTER_CROP
                        },
                        onError = { _, _ ->
                            shimmerDrawable.stop()
                        }
                    )
                }
            } else {
                val cloudUrl = PhotoUrlResolver.getCloudUrl(photo)
                val sanitizedCloudUrl = if (cloudUrl.startsWith("/api/")) "https://anant-gallery.vercel.app$cloudUrl" else cloudUrl

                fun loadFallbackCloudImage() {
                    if (sanitizedCloudUrl.isNotEmpty() && sanitizedUrl != sanitizedCloudUrl) {
                        val fallbackShimmer = ShimmerDrawable(context)
                        binding.imgPhoto.load(sanitizedCloudUrl) {
                            size(400, 400)
                            scale(Scale.FILL)
                            precision(Precision.INEXACT)
                            bitmapConfig(Bitmap.Config.RGB_565)
                            allowHardware(true)
                            memoryCachePolicy(CachePolicy.ENABLED)
                            diskCachePolicy(CachePolicy.ENABLED)
                            diskCacheKey(sanitizedCloudUrl)
                            memoryCacheKey("grid_thumb_$sanitizedCloudUrl")
                            crossfade(200)
                            placeholder(fallbackShimmer)
                            error(R.drawable.ic_photos)
                            listener(
                                onError = { _, _ ->
                                    fallbackShimmer.stop()
                                    binding.imgPhoto.scaleType = ImageView.ScaleType.CENTER
                                },
                                onSuccess = { _, result ->
                                    fallbackShimmer.stop()
                                    binding.imgPhoto.scaleType = ImageView.ScaleType.CENTER_CROP
                                    ThumbnailCacheManager.saveThumbnailFromDrawableAsync(context, photo.id, result.drawable)
                                }
                            )
                        }
                    } else {
                        shimmerDrawable.stop()
                        binding.imgPhoto.scaleType = ImageView.ScaleType.CENTER
                    }
                }

                if (sanitizedUrl.isNotEmpty()) {
                    binding.imgPhoto.load(sanitizedUrl) {
                        size(400, 400)
                        scale(Scale.FILL)
                        precision(Precision.INEXACT)
                        bitmapConfig(Bitmap.Config.RGB_565)
                        allowHardware(true)
                        memoryCachePolicy(CachePolicy.ENABLED)
                        diskCachePolicy(CachePolicy.ENABLED)
                        diskCacheKey(sanitizedUrl)
                        memoryCacheKey("grid_thumb_$sanitizedUrl")
                        crossfade(200)
                        placeholder(shimmerDrawable)
                        error(R.drawable.ic_photos)
                        listener(
                            onError = { _, _ ->
                                shimmerDrawable.stop()
                                loadFallbackCloudImage()
                            },
                            onSuccess = { _, result ->
                                shimmerDrawable.stop()
                                binding.imgPhoto.scaleType = ImageView.ScaleType.CENTER_CROP
                                ThumbnailCacheManager.saveThumbnailFromDrawableAsync(context, photo.id, result.drawable)
                            }
                        )
                    }
                } else {
                    loadFallbackCloudImage()
                }
            }

            // 3. Waterfall Fade-in Scale Animation on Bind
            if (itemView.alpha < 1f || itemView.scaleX < 1f) {
                itemView.alpha = 0f
                itemView.scaleX = 0.92f
                itemView.scaleY = 0.92f
                itemView.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(220)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }

            // 5. Private Vault Lock Badge
            if (photo.isHidden && !photo.isDeleted) {
                binding.cardPrivateVaultBadge.visibility = View.VISIBLE
            } else {
                binding.cardPrivateVaultBadge.visibility = View.GONE
            }

            // 6. Trash Badge & Pill Styling & Marked-for-Deletion Alpha
            if (photo.isTrashed || photo.isDeleted) {
                binding.layoutTrashPill.visibility = View.VISIBLE
                binding.cardFavoriteBadge.visibility = View.GONE
                binding.imgPhoto.alpha = 0.88f

                val trashedTime = if (photo.trashedAt > 0L) photo.trashedAt else (photo.deletedAt ?: System.currentTimeMillis())
                val elapsedMillis = System.currentTimeMillis() - trashedTime
                val thirtyDaysMillis = 30L * 24L * 60L * 60L * 1000L
                val remainingMillis = (thirtyDaysMillis - elapsedMillis).coerceAtLeast(0L)

                val remainingHours = (remainingMillis / (1000 * 60 * 60)).toInt()
                val remainingDays = remainingHours / 24

                when {
                    remainingHours < 24 -> {
                        binding.layoutTrashPill.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#EB991B1B"))
                        binding.imgTrashClockIcon.setColorFilter(Color.parseColor("#FCA5A5"))
                        binding.txtTrashBadge.setTextColor(Color.parseColor("#FEF2F2"))
                        binding.txtTrashBadge.text = if (remainingHours > 0) "${remainingHours}h left" else "Deletes soon"
                    }
                    remainingDays in 1..7 -> {
                        binding.layoutTrashPill.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#D9B45309"))
                        binding.imgTrashClockIcon.setColorFilter(Color.parseColor("#FDE68A"))
                        binding.txtTrashBadge.setTextColor(Color.parseColor("#FFFBEB"))
                        binding.txtTrashBadge.text = "${remainingDays}d left"
                    }
                    else -> {
                        binding.layoutTrashPill.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#D90F172A"))
                        binding.imgTrashClockIcon.setColorFilter(Color.parseColor("#94A3B8"))
                        binding.txtTrashBadge.setTextColor(Color.parseColor("#F8FAFC"))
                        binding.txtTrashBadge.text = "${remainingDays}d left"
                    }
                }
            } else {
                binding.layoutTrashPill.visibility = View.GONE
                binding.imgPhoto.alpha = 1.0f
            }

            bindFavoriteOnly(photo)
            bindSelectionOnly(photo)

            // 8. Click & Long Click Listeners
            binding.root.setOnClickListener {
                if (isSelectionMode) {
                    binding.root.animate()
                        .scaleX(0.95f)
                        .scaleY(0.95f)
                        .setDuration(80)
                        .withEndAction {
                            binding.root.animate().scaleX(1.0f).scaleY(1.0f).setDuration(80).start()
                        }
                        .start()
                    onSelectToggle(photo)
                } else {
                    onPhotoClick(photo)
                }
            }

            binding.root.setOnLongClickListener {
                onPhotoLongClick(photo)
                true
            }
        }

        fun bindSelectionOnly(photo: LocalPhotoEntity) {
            val isSelected = selectedIds.contains(photo.id)
            if (isSelectionMode) {
                binding.cardFavoriteBadge.visibility = View.GONE
                binding.viewSelectionOverlay.visibility = if (isSelected) View.VISIBLE else View.GONE
                if (isSelected) {
                    binding.cardPhoto.strokeWidth = dpToPx(itemView.context, 3)
                    binding.cardPhoto.strokeColor = Color.parseColor("#2196F3")
                    binding.cardPhoto.animate()
                        .scaleX(0.96f)
                        .scaleY(0.96f)
                        .setDuration(150)
                        .setInterpolator(DecelerateInterpolator())
                        .start()

                    if (binding.imgCheckMark.visibility != View.VISIBLE) {
                        binding.imgCheckMark.visibility = View.VISIBLE
                        binding.imgCheckMark.scaleX = 0f
                        binding.imgCheckMark.scaleY = 0f
                        binding.imgCheckMark.animate()
                            .scaleX(1.0f)
                            .scaleY(1.0f)
                            .setDuration(200)
                            .setInterpolator(OvershootInterpolator(2.2f))
                            .start()
                    } else {
                        binding.imgCheckMark.visibility = View.VISIBLE
                    }
                } else {
                    binding.cardPhoto.strokeWidth = 0
                    binding.cardPhoto.animate()
                        .scaleX(1.0f)
                        .scaleY(1.0f)
                        .setDuration(150)
                        .setInterpolator(DecelerateInterpolator())
                        .start()

                    binding.imgCheckMark.visibility = View.GONE
                }
            } else {
                if (!photo.isDeleted) {
                    binding.cardFavoriteBadge.visibility = View.VISIBLE
                } else {
                    binding.cardFavoriteBadge.visibility = View.GONE
                }
                binding.cardPhoto.strokeWidth = 0
                binding.cardPhoto.animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setDuration(150)
                    .setInterpolator(DecelerateInterpolator())
                    .start()

                binding.viewSelectionOverlay.visibility = View.GONE
                binding.imgCheckMark.visibility = View.GONE
            }
        }

        fun bindFavoriteOnly(photo: LocalPhotoEntity) {
            if (!isSelectionMode && !photo.isDeleted) {
                binding.cardFavoriteBadge.visibility = View.VISIBLE
                if (photo.isFavorite) {
                    binding.imgFavoriteIcon.setImageResource(R.drawable.ic_favorites)
                    binding.imgFavoriteIcon.setColorFilter(Color.parseColor("#FF2D55"))
                } else {
                    binding.imgFavoriteIcon.setImageResource(R.drawable.ic_heart_outline)
                    binding.imgFavoriteIcon.setColorFilter(Color.parseColor("#E6FFFFFF"))
                }

                binding.cardFavoriteBadge.setOnClickListener {
                    AnimationUtils.animateHeartPop(binding.cardFavoriteBadge, itemView.context)
                    onFavoriteToggle(photo)
                }
            } else {
                binding.cardFavoriteBadge.visibility = View.GONE
            }
        }

        private fun calculateDaysRemaining(deletedAt: Long?): Int {
            if (deletedAt == null) return 30
            val elapsed = System.currentTimeMillis() - deletedAt
            val days = (elapsed / (1000 * 60 * 60 * 24)).toInt()
            return (30 - days).coerceAtLeast(0)
        }

        private fun dpToPx(context: Context, dp: Int): Int {
            return (dp * context.resources.displayMetrics.density).toInt()
        }
    }
}
