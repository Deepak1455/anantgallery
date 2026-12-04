package com.anantgallery.anantgallery

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.request.CachePolicy
import coil.size.Precision
import com.anantgallery.anantgallery.databinding.ItemAlbumBinding
import com.anantgallery.anantgallery.databinding.ItemAlbumCreateGridBinding

class AlbumAdapter(
    private val onCreateNewAlbumClick: () -> Unit,
    private val onAlbumClick: (UserAlbum) -> Unit,
    private val onAlbumLongClick: ((UserAlbum) -> Unit)? = null
) : ListAdapter<UserAlbum, RecyclerView.ViewHolder>(DiffCallback) {

    private var photoCounts: Map<String, Int> = emptyMap()
    private var coverUrls: Map<String, String> = emptyMap()
    private var modularCardBgUrl: String = ""
    private var modularAccentColor: String = "#FFD700"
    var isSelectionMode: Boolean = false

    fun updateSelectionMode(isSelection: Boolean) {
        if (this.isSelectionMode != isSelection) {
            this.isSelectionMode = isSelection
            if (itemCount > 0) {
                notifyItemRangeChanged(0, itemCount)
            }
        }
    }

    private fun getAlbumAt(position: Int): UserAlbum? {
        val index = position - 1
        return if (index in 0 until currentList.size) getItem(index) else null
    }

    fun setModularTheme(cardBgUrl: String, accentColor: String) {
        this.modularCardBgUrl = cardBgUrl
        this.modularAccentColor = accentColor
        if (itemCount > 0) {
            notifyItemRangeChanged(0, itemCount)
        }
    }

    companion object {
        private const val TYPE_CREATE = 0
        private const val TYPE_ALBUM = 1

        private val DiffCallback = object : DiffUtil.ItemCallback<UserAlbum>() {
            override fun areItemsTheSame(oldItem: UserAlbum, newItem: UserAlbum): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(oldItem: UserAlbum, newItem: UserAlbum): Boolean {
                return oldItem == newItem
            }
        }
    }

    fun updateMetadata(counts: Map<String, Int>, covers: Map<String, String>) {
        this.photoCounts = counts
        this.coverUrls = covers
        if (itemCount > 0) {
            notifyItemRangeChanged(0, itemCount)
        }
    }

    override fun getItemViewType(position: Int): Int {
        return if (position == 0) TYPE_CREATE else TYPE_ALBUM
    }

    override fun getItemCount(): Int {
        return super.getItemCount() + 1
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_CREATE) {
            val binding = ItemAlbumCreateGridBinding.inflate(inflater, parent, false)
            AnimationUtils.applySpringTouchEffect(binding.root)
            CreateAlbumViewHolder(binding)
        } else {
            val binding = ItemAlbumBinding.inflate(inflater, parent, false)
            AnimationUtils.applySpringTouchEffect(binding.root)
            AlbumViewHolder(binding)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is CreateAlbumViewHolder) {
            holder.bind()
        } else if (holder is AlbumViewHolder) {
            val album = getAlbumAt(position) ?: return
            holder.bind(album)
            AnimationUtils.applyCascadeEntrance(holder.itemView, position)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        holder.itemView.animate().cancel()
        holder.itemView.alpha = 1.0f
        holder.itemView.translationY = 0f
        holder.itemView.scaleX = 1.0f
        holder.itemView.scaleY = 1.0f
    }

    inner class CreateAlbumViewHolder(private val binding: ItemAlbumCreateGridBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind() {
            binding.root.setOnClickListener {
                onCreateNewAlbumClick()
            }
        }
    }

    inner class AlbumViewHolder(private val binding: ItemAlbumBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(album: UserAlbum) {
            val count = photoCounts[album.id] ?: 0
            binding.txtAlbumName.text = album.name
            binding.txtAlbumCount.text = if (count == 1) "1 Photo" else "$count Photos"

            if (isSelectionMode) {
                binding.cardAlbum.strokeColor = Color.parseColor("#8B5CF6")
                binding.cardAlbum.strokeWidth = (2.5f * binding.root.context.resources.displayMetrics.density).toInt()
            } else if (modularCardBgUrl.isNotBlank()) {
                val strokeCol = try { Color.parseColor(modularAccentColor) } catch (_: Exception) { Color.parseColor("#FFD700") }
                binding.cardAlbum.strokeColor = strokeCol
                binding.cardAlbum.strokeWidth = (2 * binding.root.context.resources.displayMetrics.density).toInt()
            } else {
                binding.cardAlbum.strokeWidth = 0
            }

            val rawCover = coverUrls[album.id] ?: album.coverImage
            val coverUrl = if (rawCover.startsWith("/api/")) {
                "https://anant-gallery.vercel.app$rawCover"
            } else {
                rawCover
            }

            if (coverUrl.isNotEmpty()) {
                val shimmerDrawable = ShimmerDrawable()
                binding.imgAlbumCover.load(coverUrl) {
                    size(240, 240)
                    precision(Precision.INEXACT)
                    allowHardware(true)
                    memoryCachePolicy(CachePolicy.ENABLED)
                    diskCachePolicy(CachePolicy.ENABLED)
                    diskCacheKey(album.id)
                    memoryCacheKey(album.id)
                    crossfade(100)
                    placeholder(shimmerDrawable)
                    error(R.drawable.ic_photos)
                    listener(
                        onError = { _, _ ->
                            shimmerDrawable.stop()
                            binding.imgAlbumCover.scaleType = ImageView.ScaleType.CENTER
                        },
                        onSuccess = { _, _ ->
                            shimmerDrawable.stop()
                            binding.imgAlbumCover.scaleType = ImageView.ScaleType.CENTER_CROP
                        }
                    )
                }
            } else {
                binding.imgAlbumCover.setImageResource(R.drawable.ic_photos)
                binding.imgAlbumCover.scaleType = ImageView.ScaleType.CENTER
            }

            binding.root.setOnClickListener {
                onAlbumClick(album)
            }

            binding.root.setOnLongClickListener {
                onAlbumLongClick?.invoke(album)
                true
            }
        }
    }
}
