package com.anantgallery.anantgallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import coil.request.CachePolicy
import coil.size.Precision
import com.anantgallery.anantgallery.databinding.ItemFullscreenPhotoBinding

class FullscreenPhotoAdapter(
    private val onScaleChanged: (isZoomed: Boolean) -> Unit,
    private val onPhotoTap: (() -> Unit)? = null
) : ListAdapter<LocalPhotoEntity, FullscreenPhotoAdapter.FullscreenViewHolder>(DiffCallback) {

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<LocalPhotoEntity>() {
            override fun areItemsTheSame(oldItem: LocalPhotoEntity, newItem: LocalPhotoEntity): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(oldItem: LocalPhotoEntity, newItem: LocalPhotoEntity): Boolean {
                return oldItem == newItem
            }
        }

        fun getSanitizedUrl(photo: LocalPhotoEntity, context: Context? = null): String {
            val cloudUrl = PhotoUrlResolver.getCloudUrl(photo)
            val primaryUrl = PhotoUrlResolver.resolveUrl(context, photo)
            val rawUrl = primaryUrl.ifEmpty { cloudUrl }
            return if (rawUrl.startsWith("/api/")) {
                "https://anant-gallery.vercel.app$rawUrl"
            } else {
                rawUrl
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FullscreenViewHolder {
        val binding = ItemFullscreenPhotoBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return FullscreenViewHolder(binding)
    }

    override fun onBindViewHolder(holder: FullscreenViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onViewRecycled(holder: FullscreenViewHolder) {
        super.onViewRecycled(holder)
        holder.binding.photoView.dispose()
        holder.binding.photoView.resetZoom(animate = false)
    }

    override fun onViewDetachedFromWindow(holder: FullscreenViewHolder) {
        super.onViewDetachedFromWindow(holder)
        holder.binding.photoView.dispose()
        holder.binding.photoView.resetZoom(animate = false)
    }

    inner class FullscreenViewHolder(val binding: ItemFullscreenPhotoBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(photo: LocalPhotoEntity) {
            val context = binding.root.context
            val sanitizedUrl = getSanitizedUrl(photo, context)
            val cloudUrl = PhotoUrlResolver.getCloudUrl(photo)
            val sanitizedCloudUrl = if (cloudUrl.startsWith("/api/")) "https://anant-gallery.vercel.app$cloudUrl" else cloudUrl

            val thumbFile = ThumbnailCacheManager.getThumbnailFile(photo.id)
            val thumbDrawable = thumbFile?.let { Drawable.createFromPath(it.absolutePath) }

            binding.photoView.apply {
                resetZoom(animate = false)
                onZoomChanged = { isZoomed ->
                    onScaleChanged(isZoomed)
                }
                onPhotoTap = {
                    this@FullscreenPhotoAdapter.onPhotoTap?.invoke()
                }
            }

            binding.progressBarLoading.visibility = View.VISIBLE

            fun loadFallbackCloud() {
                if (sanitizedCloudUrl.isNotEmpty() && sanitizedUrl != sanitizedCloudUrl) {
                    binding.photoView.load(sanitizedCloudUrl) {
                        size(2560, 2560)
                        precision(Precision.EXACT)
                        bitmapConfig(Bitmap.Config.ARGB_8888)
                        allowRgb565(false)
                        allowHardware(true)
                        if (thumbDrawable != null) {
                            placeholder(thumbDrawable)
                        } else {
                            placeholderMemoryCacheKey(photo.id)
                        }
                        crossfade(false)
                        diskCachePolicy(CachePolicy.ENABLED)
                        memoryCachePolicy(CachePolicy.ENABLED)
                        diskCacheKey(sanitizedCloudUrl)
                        memoryCacheKey("full_hd_$sanitizedCloudUrl")
                        listener(
                            onStart = {
                                binding.progressBarLoading.visibility = View.VISIBLE
                            },
                            onSuccess = { _, _ ->
                                binding.progressBarLoading.visibility = View.GONE
                            },
                            onError = { _, _ ->
                                binding.progressBarLoading.visibility = View.GONE
                            }
                        )
                    }
                } else {
                    binding.progressBarLoading.visibility = View.GONE
                }
            }

            if (sanitizedUrl.isNotEmpty()) {
                binding.photoView.load(sanitizedUrl) {
                    size(2560, 2560)
                    precision(Precision.EXACT)
                    bitmapConfig(Bitmap.Config.ARGB_8888)
                    allowRgb565(false)
                    allowHardware(true)
                    if (thumbDrawable != null) {
                        placeholder(thumbDrawable)
                    } else {
                        placeholderMemoryCacheKey(photo.id)
                    }
                    crossfade(false)
                    diskCachePolicy(CachePolicy.ENABLED)
                    memoryCachePolicy(CachePolicy.ENABLED)
                    diskCacheKey(sanitizedUrl)
                    memoryCacheKey("full_hd_$sanitizedUrl")
                    listener(
                        onStart = {
                            binding.progressBarLoading.visibility = View.VISIBLE
                        },
                        onSuccess = { _, _ ->
                            binding.progressBarLoading.visibility = View.GONE
                        },
                        onError = { _, _ ->
                            loadFallbackCloud()
                        }
                    )
                }
            } else {
                binding.progressBarLoading.visibility = View.GONE
            }
        }
    }
}
