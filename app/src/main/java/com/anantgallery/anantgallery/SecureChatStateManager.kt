package com.anantgallery.anantgallery

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.Keep
import org.json.JSONArray
import org.json.JSONObject

/**
 * Data class representing a persisted unread notification message entry.
 */
@Keep
data class NotificationStackItem(
    val senderName: String,
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val messageId: String = ""
)

/**
 * Thread-safe Global State Manager & Persistent Notification Stack for Anant Secure Chat.
 * Manages the currently active chat room ID, partner UID, total unread count across the app lifecycle,
 * per-chat unread notification line persistence, and active unread chat set in SharedPreferences ("anant_notif_stack").
 */
@Keep
object SecureChatStateManager {

    private const val PREFS_NAME = "anant_notif_stack"
    private const val STACK_KEY_PREFIX = "stack_"
    private const val ACTIVE_CHATS_KEY = "active_unread_chats"
    private const val MAX_STACK_SIZE = 8

    @Volatile
    var activeChatId: String? = null

    @Volatile
    var activeOtherUid: String? = null

    @Volatile
    var totalUnreadCount: Int = 0

    val isChatActive: Boolean
        get() = !activeChatId.isNullOrBlank()

    fun isViewingRoom(roomId: String, senderUid: String = "", canonicalId: String = ""): Boolean {
        val currentActive = activeChatId ?: return false
        val currentOther = activeOtherUid
        if (currentActive.isBlank()) return false

        if (currentActive == roomId || (canonicalId.isNotBlank() && currentActive == canonicalId)) return true
        if (senderUid.isNotBlank() && ((currentOther != null && currentOther == senderUid) || currentActive.contains(senderUid))) return true
        if (roomId.isNotBlank() && (currentActive.contains(roomId) || roomId.contains(currentActive))) return true
        return false
    }

    fun clearActiveChat() {
        activeChatId = null
        activeOtherUid = null
    }

    private fun getPrefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @Synchronized
    fun addActiveUnreadChat(context: Context, chatId: String): Set<String> {
        if (chatId.isBlank()) return getActiveUnreadChatIds(context)
        val prefs = getPrefs(context)
        val set = prefs.getStringSet(ACTIVE_CHATS_KEY, emptySet())?.toMutableSet() ?: mutableSetOf()
        set.add(chatId)
        prefs.edit().putStringSet(ACTIVE_CHATS_KEY, set).commit()
        return set
    }

    @Synchronized
    fun removeActiveUnreadChat(context: Context, chatId: String): Set<String> {
        if (chatId.isBlank()) return emptySet()
        val prefs = getPrefs(context)
        val set = prefs.getStringSet(ACTIVE_CHATS_KEY, emptySet())?.toMutableSet() ?: mutableSetOf()
        set.remove(chatId)
        prefs.edit().putStringSet(ACTIVE_CHATS_KEY, set).commit()
        return set
    }

    @Synchronized
    fun getActiveUnreadChatIds(context: Context): Set<String> {
        val prefs = getPrefs(context)
        return prefs.getStringSet(ACTIVE_CHATS_KEY, emptySet())?.toSet() ?: emptySet()
    }

    @Synchronized
    fun clearAllActiveUnreadChats(context: Context) {
        val prefs = getPrefs(context)
        prefs.edit().remove(ACTIVE_CHATS_KEY).commit()
    }

    @Synchronized
    fun pushUnreadMessage(
        context: Context,
        chatId: String,
        senderName: String,
        text: String,
        timestamp: Long = System.currentTimeMillis(),
        messageId: String = ""
    ): List<NotificationStackItem> {
        if (chatId.isBlank()) return emptyList()
        val currentStack = getUnreadStack(context, chatId).toMutableList()
        if (messageId.isNotBlank() && currentStack.any { it.messageId.isNotBlank() && it.messageId == messageId }) {
            return currentStack
        }
        currentStack.add(NotificationStackItem(senderName, text, timestamp, messageId))
        val trimmedStack = if (currentStack.size > MAX_STACK_SIZE) {
            currentStack.takeLast(MAX_STACK_SIZE)
        } else {
            currentStack
        }
        saveUnreadStack(context, chatId, trimmedStack)
        addActiveUnreadChat(context, chatId)
        return trimmedStack
    }

    @Synchronized
    fun getUnreadStack(context: Context, chatId: String): List<NotificationStackItem> {
        if (chatId.isBlank()) return emptyList()
        val prefs = getPrefs(context)
        val rawJson = prefs.getString("$STACK_KEY_PREFIX$chatId", null) ?: return emptyList()
        val list = mutableListOf<NotificationStackItem>()
        try {
            val jsonArray = JSONArray(rawJson)
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val sender = obj.optString("senderName", "")
                val txt = obj.optString("text", "")
                val ts = obj.optLong("timestamp", System.currentTimeMillis())
                val msgId = obj.optString("messageId", "")
                list.add(NotificationStackItem(sender, txt, ts, msgId))
            }
        } catch (_: Exception) {}
        return list
    }

    @Synchronized
    fun saveUnreadStack(context: Context, chatId: String, items: List<NotificationStackItem>) {
        if (chatId.isBlank()) return
        val prefs = getPrefs(context)
        val jsonArray = JSONArray()
        for (item in items) {
            val obj = JSONObject()
            obj.put("senderName", item.senderName)
            obj.put("text", item.text)
            obj.put("timestamp", item.timestamp)
            if (item.messageId.isNotBlank()) {
                obj.put("messageId", item.messageId)
            }
            jsonArray.put(obj)
        }
        prefs.edit().putString("$STACK_KEY_PREFIX$chatId", jsonArray.toString()).commit()
    }

    @Synchronized
    fun clearUnreadStack(context: Context, chatId: String): Set<String> {
        if (chatId.isBlank()) return getActiveUnreadChatIds(context)
        val prefs = getPrefs(context)
        prefs.edit().remove("$STACK_KEY_PREFIX$chatId").commit()
        return removeActiveUnreadChat(context, chatId)
    }
}
