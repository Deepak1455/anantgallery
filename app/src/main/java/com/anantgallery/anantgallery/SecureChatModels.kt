package com.anantgallery.anantgallery

import androidx.annotation.Keep
import androidx.recyclerview.widget.DiffUtil
import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName

@Keep
@IgnoreExtraProperties
data class UserProfile(
    val uid: String = "",
    val name: String = "",
    val email: String = "",
    val photoUrl: String = "",
    val chatLikesCount: Long = 0L
)

@Keep
@IgnoreExtraProperties
data class ChatRequest(
    val id: String = "",
    val fromUid: String = "",
    val toUid: String = "",
    val fromName: String = "",
    val fromEmail: String = "",
    val fromPhotoUrl: String = "",
    val toName: String = "",
    val toEmail: String = "",
    val toPhotoUrl: String = "",
    val participants: List<String> = emptyList(),
    val status: String = "pending", // "pending", "accepted", "declined", "blocked"
    val likedByFrom: Boolean = false,
    @get:PropertyName("createdAt")
    @set:PropertyName("createdAt")
    var createdAtRaw: Any? = null,
    @get:PropertyName("updatedAt")
    @set:PropertyName("updatedAt")
    var updatedAtRaw: Any? = null
) {
    @get:Exclude
    val createdAt: Long
        get() = parseToLong(createdAtRaw) ?: 0L

    @get:Exclude
    val updatedAt: Long
        get() = parseToLong(updatedAtRaw) ?: 0L
}

@Keep
@IgnoreExtraProperties
data class ChatProfileLike(
    val targetUid: String = "",
    val likerUid: String = "",
    @get:PropertyName("createdAt")
    @set:PropertyName("createdAt")
    var createdAtRaw: Any? = null
) {
    @get:Exclude
    val createdAt: Long
        get() = parseToLong(createdAtRaw) ?: 0L
}

class RequestDiffCallback : DiffUtil.ItemCallback<ChatRequest>() {
    override fun areItemsTheSame(oldItem: ChatRequest, newItem: ChatRequest): Boolean {
        return oldItem.id == newItem.id
    }

    override fun areContentsTheSame(oldItem: ChatRequest, newItem: ChatRequest): Boolean {
        return oldItem.id == newItem.id &&
                oldItem.status == newItem.status &&
                oldItem.likedByFrom == newItem.likedByFrom &&
                oldItem.fromName == newItem.fromName &&
                oldItem.fromEmail == newItem.fromEmail &&
                oldItem.fromPhotoUrl == newItem.fromPhotoUrl
    }
}

@Keep
@IgnoreExtraProperties
data class SecureChatRoom(
    val roomId: String = "",
    val participants: List<String> = emptyList(),
    val participantEmails: List<String> = emptyList(),
    val participantNames: Map<String, String> = emptyMap(),
    val participantPhotos: Map<String, String> = emptyMap(),
    val unreadCounts: Map<String, Any> = emptyMap(),
    val onlineUsers: Map<String, Any> = emptyMap(),
    val lastSenderUid: String = "",
    val lastSenderEmail: String = "",
    val lastSenderName: String = "",
    val lastMessage: String = "",
    val lastMessageId: String = "",
    val lastMessageSeen: Boolean = false,
    @get:PropertyName("updatedAt")
    @set:PropertyName("updatedAt")
    var updatedAtRaw: Any? = null
) {
    @get:Exclude
    val updatedAt: Long
        get() = parseToLong(updatedAtRaw) ?: 0L

    @get:Exclude
    var unreadCountForMe: Int = 0

    @get:Exclude
    var lastUpdatedMillis: Long = 0L

    @get:Exclude
    var isOtherTyping: Boolean = false

    @get:Exclude
    var lastTypingCheckTs: Long = 0L
}

@Keep
@IgnoreExtraProperties
data class SecureChatMessage(
    val messageId: String = "",
    val roomId: String = "",
    val senderUid: String = "",
    val senderEmail: String = "",
    val senderName: String = "",
    val senderPhotoUrl: String = "",
    val text: String = "",
    val photoUrl: String = "",
    val maxViews: Int = 1,
    val currentViews: Int = 0,
    val isRevoked: Boolean = false,
    val reactions: Map<String, String> = emptyMap(),
    @get:PropertyName("isSeen")
    @set:PropertyName("isSeen")
    var hasBeenSeen: Boolean? = null,
    @get:PropertyName("seen")
    @set:PropertyName("seen")
    var legacySeen: Boolean? = null,
    val deletedFor: List<String> = emptyList(),
    val replyToMessageId: String = "",
    val replyToSenderUid: String = "",
    val replyToSenderId: String = "",
    val replyToSenderName: String = "",
    val replyToText: String = "",
    val replyToPreview: String = "",
    val replyToType: String = "",
    @get:PropertyName("seenAt")
    @set:PropertyName("seenAt")
    var seenAtRaw: Any? = null,
    @get:PropertyName("createdAt")
    @set:PropertyName("createdAt")
    var createdAtRaw: Any? = null
) {
    @get:Exclude
    val resolvedReplySenderUid: String
        get() = replyToSenderUid.ifBlank { replyToSenderId }

    @get:Exclude
    val resolvedReplyText: String
        get() = replyToText.ifBlank { replyToPreview }

    @get:Exclude
    val isSeen: Boolean
        get() = (hasBeenSeen == true) || (legacySeen == true)

    @get:Exclude
    val seenAt: Long
        get() = parseToLong(seenAtRaw) ?: 0L

    @get:Exclude
    val createdAt: Long
        get() = parseToLong(createdAtRaw) ?: System.currentTimeMillis()
}

class MessageDiffCallback : DiffUtil.ItemCallback<SecureChatMessage>() {
    override fun areItemsTheSame(oldItem: SecureChatMessage, newItem: SecureChatMessage): Boolean {
        return oldItem.messageId == newItem.messageId
    }

    override fun areContentsTheSame(oldItem: SecureChatMessage, newItem: SecureChatMessage): Boolean {
        return oldItem.messageId == newItem.messageId &&
                oldItem.isSeen == newItem.isSeen &&
                oldItem.seenAt == newItem.seenAt &&
                oldItem.currentViews == newItem.currentViews &&
                oldItem.isRevoked == newItem.isRevoked &&
                oldItem.text == newItem.text &&
                oldItem.reactions.size == newItem.reactions.size &&
                oldItem.reactions.entries.all { newItem.reactions[it.key] == it.value }
    }
}

class RoomDiffCallback : DiffUtil.ItemCallback<SecureChatRoom>() {
    override fun areItemsTheSame(oldItem: SecureChatRoom, newItem: SecureChatRoom): Boolean {
        return oldItem.roomId == newItem.roomId
    }

    override fun areContentsTheSame(oldItem: SecureChatRoom, newItem: SecureChatRoom): Boolean {
        return oldItem.roomId == newItem.roomId &&
                oldItem.lastMessage == newItem.lastMessage &&
                oldItem.lastMessageId == newItem.lastMessageId &&
                oldItem.lastUpdatedMillis == newItem.lastUpdatedMillis &&
                oldItem.unreadCountForMe == newItem.unreadCountForMe &&
                oldItem.lastMessageSeen == newItem.lastMessageSeen &&
                oldItem.isOtherTyping == newItem.isOtherTyping
    }

    override fun getChangePayload(oldItem: SecureChatRoom, newItem: SecureChatRoom): Any? {
        if (oldItem.roomId == newItem.roomId &&
            oldItem.lastMessage == newItem.lastMessage &&
            oldItem.lastMessageId == newItem.lastMessageId &&
            oldItem.unreadCountForMe == newItem.unreadCountForMe &&
            oldItem.isOtherTyping != newItem.isOtherTyping
        ) {
            return "PAYLOAD_TYPING_STATE"
        }
        return super.getChangePayload(oldItem, newItem)
    }
}

fun parseToBoolean(value: Any?): Boolean {
    return when (value) {
        is Boolean -> value
        is String -> value.equals("true", ignoreCase = true)
        is Number -> value.toInt() != 0
        else -> false
    }
}
