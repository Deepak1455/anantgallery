package com.anantgallery.anantgallery

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.request.CachePolicy
import coil.size.Precision
import com.anantgallery.anantgallery.databinding.ItemBottomSheetAlbumBinding
import com.google.android.material.color.MaterialColors

class BottomSheetAlbumAdapter(
    private val onAlbumClick: (UserAlbum) -> Unit
) : ListAdapter<UserAlbum, BottomSheetAlbumAdapter.BSAlbumViewHolder>(DiffCallback) {

    private var photoCounts: Map<String, Int> = emptyMap()
    private var coverUrls: Map<String, String> = emptyMap()
    private var currentAlbumId: String? = null

    private fun getItemOrNull(position: Int): UserAlbum? {
        return if (position in 0 until currentList.size) getItem(position) else null
    }

    fun submitData(
        newAlbums: List<UserAlbum>,
        counts: Map<String, Int>,
        covers: Map<String, String>,
        selectedAlbumId: String? = null
    ) {
        this.photoCounts = counts
        this.coverUrls = covers
        this.currentAlbumId = selectedAlbumId
        submitList(newAlbums)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BSAlbumViewHolder {
        val binding = ItemBottomSheetAlbumBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        val viewHolder = BSAlbumViewHolder(binding)
        AnimationUtils.applySpringTouchEffect(binding.root)
        return viewHolder
    }

    override fun onBindViewHolder(holder: BSAlbumViewHolder, position: Int) {
        val item = getItemOrNull(position) ?: return
        holder.bind(item)
        AnimationUtils.applyCascadeEntrance(holder.itemView, position)
    }

    override fun onViewRecycled(holder: BSAlbumViewHolder) {
        super.onViewRecycled(holder)
        holder.itemView.animate().cancel()
        holder.itemView.alpha = 1.0f
        holder.itemView.translationY = 0f
        holder.itemView.scaleX = 1.0f
        holder.itemView.scaleY = 1.0f
    }

    inner class BSAlbumViewHolder(private val binding: ItemBottomSheetAlbumBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(album: UserAlbum) {
            val context = binding.root.context
            val primaryColor = MaterialColors.getColor(binding.root, androidx.appcompat.R.attr.colorPrimary)

            binding.txtBSAlbumName.text = album.name
            val count = photoCounts[album.id] ?: 0
            binding.txtBSPhotoCount.text = if (count == 1) "1 photo" else "$count photos"

            // --- Check-mark Logic (ONLY visible if photo belongs to this album) ---
            val isCurrent = !currentAlbumId.isNullOrEmpty() && album.id == currentAlbumId
            if (isCurrent) {
                binding.imgBSCheckMark.visibility = View.VISIBLE
                binding.cardBSAlbum.strokeColor = primaryColor
                binding.cardBSAlbum.strokeWidth = (2 * context.resources.displayMetrics.density).toInt()
            } else {
                binding.imgBSCheckMark.visibility = View.GONE
                val outlineColor = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOutlineVariant)
                binding.cardBSAlbum.strokeColor = outlineColor
                binding.cardBSAlbum.strokeWidth = (1 * context.resources.displayMetrics.density).toInt()
            }

            // --- Real Album Thumbnail Logic ---
            val rawCover = coverUrls[album.id] ?: album.coverImage
            val coverUrl = if (rawCover.startsWith("/api/")) "https://anant-gallery.vercel.app$rawCover" else rawCover

            if (coverUrl.isNotEmpty()) {
                binding.imgBSAlbumCover.imageTintList = null
                binding.imgBSAlbumCover.clearColorFilter()
                binding.imgBSAlbumCover.scaleType = ImageView.ScaleType.CENTER_CROP
                val shimmerDrawable = ShimmerDrawable()

                binding.imgBSAlbumCover.load(coverUrl) {
                    size(240, 240)
                    precision(Precision.INEXACT)
                    allowHardware(true)
                    memoryCachePolicy(CachePolicy.ENABLED)
                    diskCachePolicy(CachePolicy.ENABLED)
                    diskCacheKey(album.id)
                    memoryCacheKey(album.id)
                    crossfade(100)
                    placeholder(shimmerDrawable)
                    error(R.drawable.bg_gradient_folder)
                    listener(
                        onError = { _, _ ->
                            shimmerDrawable.stop()
                            binding.imgBSAlbumCover.imageTintList = ColorStateList.valueOf(primaryColor)
                            binding.imgBSAlbumCover.setImageResource(R.drawable.ic_folder)
                            binding.imgBSAlbumCover.scaleType = ImageView.ScaleType.CENTER
                        },
                        onSuccess = { _, _ ->
                            shimmerDrawable.stop()
                            binding.imgBSAlbumCover.imageTintList = null
                            binding.imgBSAlbumCover.scaleType = ImageView.ScaleType.CENTER_CROP
                        }
                    )
                }
            } else {
                binding.imgBSAlbumCover.imageTintList = ColorStateList.valueOf(primaryColor)
                binding.imgBSAlbumCover.setImageResource(R.drawable.ic_folder)
                binding.imgBSAlbumCover.scaleType = ImageView.ScaleType.CENTER
                binding.imgBSAlbumCover.setBackgroundResource(R.drawable.bg_gradient_folder)
            }

            binding.root.setOnClickListener {
                onAlbumClick(album)
            }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<UserAlbum>() {
            override fun areItemsTheSame(oldItem: UserAlbum, newItem: UserAlbum): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(oldItem: UserAlbum, newItem: UserAlbum): Boolean {
                return oldItem == newItem
            }
        }
    }
}
