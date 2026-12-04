package com.anantgallery.anantgallery.notifications

import android.content.Context
import androidx.annotation.Keep
import com.anantgallery.anantgallery.AnantFirebaseMessagingService
import com.anantgallery.anantgallery.SecureChatStateManager

/**
 * Global Thread-Safe Active Chat State for Anant Secure Chat.
 * Tracks currentOpenChatId and suppresses notifications while viewing a chat.
 * Automatically clears system notification & cached history when a chat is opened.
 */
@Keep
object ActiveChatState {

    @Volatile
    var currentOpenChatId: String? = null
        set(value) {
            field = value
            SecureChatStateManager.activeChatId = value
        }

    fun onChatOpened(context: Context, chatId: String) {
        if (chatId.isBlank()) return
        currentOpenChatId = chatId
        AnantFirebaseMessagingService.clearChatNotification(context, chatId)
    }

    fun onChatClosed(context: Context? = null, chatId: String? = null) {
        if (chatId == null || currentOpenChatId == chatId) {
            currentOpenChatId = null
            SecureChatStateManager.clearActiveChat()
        }
    }

    fun isViewingChat(chatId: String, senderUid: String = "", canonicalId: String = ""): Boolean {
        val active = currentOpenChatId ?: return false
        if (active.isBlank()) return false
        if (active == chatId || (canonicalId.isNotBlank() && active == canonicalId)) return true
        if (senderUid.isNotBlank() && active.contains(senderUid)) return true
        if (chatId.isNotBlank() && (active.contains(chatId) || chatId.contains(active))) return true
        return false
    }
}
