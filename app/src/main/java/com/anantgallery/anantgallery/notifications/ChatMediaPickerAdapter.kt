package com.anantgallery.anantgallery.notifications

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.Keep
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.size.Precision
import coil.size.Scale
import com.anantgallery.anantgallery.LocalPhotoEntity
import com.anantgallery.anantgallery.R
import com.anantgallery.anantgallery.SecureChatActivity
import com.google.android.material.card.MaterialCardView

typealias PickerPhotoItem = MediaPickerItem

sealed class MediaPickerItem {
    abstract val id: String
    abstract val stableKey: String
    abstract val timestamp: Long
    abstract val displayUrl: String

    data class Cloud(
        val entity: LocalPhotoEntity,
        override val stableKey: String
    ) : MediaPickerItem() {
        override val id: String get() = entity.id
        override val timestamp: Long get() = entity.createdAt
        override val displayUrl: String
            get() {
                val raw = entity.imageUrl.trim()
                return if (raw.startsWith("/api/")) {
                    "https://anant-gallery.vercel.app$raw"
                } else if (raw.startsWith("api/")) {
                    "https://anant-gallery.vercel.app/$raw"
                } else {
                    SecureChatActivity.sanitizeUrl(raw)
                }
            }
    }

    data class Phone(
        val uri: Uri,
        override val timestamp: Long,
        val fileName: String = "",
        val bucketName: String = "Gallery",
        override val stableKey: String = "local_${uri}"
    ) : MediaPickerItem() {
        override val id: String get() = uri.toString()
        override val displayUrl: String get() = uri.toString()
    }
}

@Keep
class ChatMediaPickerAdapter(
    private val onItemClick: (MediaPickerItem) -> Unit,
    private val onItemLongClick: (MediaPickerItem) -> Unit,
    private val onGetSelectedCount: () -> Int
) : RecyclerView.Adapter<ChatMediaPickerAdapter.MediaViewHolder>() {

    private var items: List<MediaPickerItem> = emptyList()
    private var selectionOrder: Map<String, Int> = emptyMap()

    fun submitItems(newItems: List<MediaPickerItem>, newSelectionOrder: Map<String, Int>) {
        this.items = newItems
        this.selectionOrder = newSelectionOrder
        notifyDataSetChanged()
    }

    fun updateSelectionOrder(newOrder: Map<String, Int>) {
        this.selectionOrder = newOrder
        if (items.isNotEmpty()) {
            notifyItemRangeChanged(0, items.size, PAYLOAD_SELECTION)
        }
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MediaViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_chat_media_picker, parent, false)
        return MediaViewHolder(view)
    }

    override fun onBindViewHolder(holder: MediaViewHolder, position: Int) {
        onBindViewHolder(holder, position, mutableListOf())
    }

    override fun onBindViewHolder(holder: MediaViewHolder, position: Int, payloads: MutableList<Any>) {
        if (position !in items.indices) return
        val item = items[position]
        val order = selectionOrder[item.stableKey] ?: 0

        if (payloads.contains(PAYLOAD_SELECTION)) {
            holder.bindSelectionState(order)
        } else {
            holder.bind(item, order)
        }
    }

    inner class MediaViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val cardContainer: MaterialCardView = itemView.findViewById(R.id.cardMediaContainer)
        private val ivThumbnail: ImageView = itemView.findViewById(R.id.ivMediaThumbnail)
        private val viewOverlay: View = itemView.findViewById(R.id.viewSelectionOverlay)
        private val cardCloudPill: View = itemView.findViewById(R.id.cardCloudPill)
        private val cardUnselectedBadge: View = itemView.findViewById(R.id.cardUnselectedBadge)
        private val cardSelectionBadge: MaterialCardView = itemView.findViewById(R.id.cardSelectionBadge)
        private val tvIndex: TextView = itemView.findViewById(R.id.tvSelectionIndex)

        init {
            itemView.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION || pos !in items.indices) return@setOnClickListener

                try {
                    itemView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                } catch (_: Exception) {}

                val item = items[pos]
                Log.d("AnantPicker", "TAP pos=$pos key=${item.stableKey} count=${onGetSelectedCount()}")
                onItemClick(item)
            }

            itemView.setOnLongClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION || pos !in items.indices) return@setOnLongClickListener true

                try {
                    itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                } catch (_: Exception) {}

                onItemLongClick(items[pos])
                true
            }
        }

        fun bind(item: MediaPickerItem, selectionNum: Int) {
            ivThumbnail.load(item.displayUrl) {
                size(420, 420)
                scale(Scale.FILL)
                precision(Precision.EXACT)
                bitmapConfig(Bitmap.Config.ARGB_8888)
                crossfade(120)
                allowHardware(true)
                placeholder(R.drawable.bg_pill_badge)
                error(R.drawable.bg_pill_badge)
            }

            if (item is MediaPickerItem.Cloud) {
                cardCloudPill.visibility = View.VISIBLE
            } else {
                cardCloudPill.visibility = View.GONE
            }

            bindSelectionState(selectionNum)
        }

        fun bindSelectionState(selectionNum: Int) {
            val isItemSelected = selectionNum > 0
            val density = itemView.resources.displayMetrics.density

            if (isItemSelected) {
                viewOverlay.visibility = View.VISIBLE
                cardUnselectedBadge.visibility = View.GONE
                cardSelectionBadge.visibility = View.VISIBLE
                tvIndex.text = selectionNum.toString()
                cardContainer.strokeColor = Color.parseColor("#5E4AE3")
                cardContainer.strokeWidth = (2.5f * density).toInt()
                cardContainer.scaleX = 0.94f
                cardContainer.scaleY = 0.94f
            } else {
                viewOverlay.visibility = View.GONE
                cardUnselectedBadge.visibility = View.VISIBLE
                cardSelectionBadge.visibility = View.GONE
                cardContainer.strokeColor = Color.parseColor("#E2E8F0")
                cardContainer.strokeWidth = (1f * density).toInt()
                cardContainer.scaleX = 1.0f
                cardContainer.scaleY = 1.0f
            }
        }
    }

    companion object {
        const val PAYLOAD_SELECTION = "payload_selection"
    }
}
