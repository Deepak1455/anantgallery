package com.anantgallery.anantgallery

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.anantgallery.anantgallery.notifications.ActiveChatState
import com.anantgallery.anantgallery.notifications.SmartNotificationManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Collections
import java.util.Locale

/**
 * High-Reliability Android FCM Service for Anant Secure Chat.
 * Handles background & killed state push notifications, token synchronization, and deduplication.
 */
class AnantFirebaseMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        SmartNotificationManager.registerDeviceOnVercelBackend(this, forceSync = true)
    }

    private fun isAppInForegroundProcess(): Boolean {
        return try {
            val appProcessInfo = ActivityManager.RunningAppProcessInfo()
            ActivityManager.getMyMemoryState(appProcessInfo)
            val isForegroundProcess = appProcessInfo.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            val currentAct = AnantActivityTracker.currentActivity
            val hasActiveActivity = currentAct != null && !currentAct.isFinishing
            isForegroundProcess && hasActiveActivity
        } catch (_: Exception) {
            AnantActivityTracker.currentActivity != null
        }
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)

        try {
            Log.e("AnantPush", "ON_MSG data=${remoteMessage.data} notifTitle=${remoteMessage.notification?.title} notifBody=${remoteMessage.notification?.body}")

            val dataMap: Map<String, String> = remoteMessage.data

            val notificationTitle = remoteMessage.notification?.title ?: ""
            val notificationBody = remoteMessage.notification?.body ?: ""

            val chatId: String = dataMap["chatId"]
                ?: dataMap["roomId"]
                ?: notificationTitle.substringAfter("chat:").trim().takeIf { it.isNotBlank() }
                ?: ""

            val type: String = dataMap["type"] ?: "chat_message"
            val messagePreview: String = dataMap["messagePreview"]
                ?: notificationBody.ifBlank { "New secure message" }
            val messageId: String = dataMap["messageId"] ?: remoteMessage.messageId ?: ""
            val senderUid: String = dataMap["senderUid"] ?: ""
            val senderEmail: String = (dataMap["senderEmail"] ?: "").lowercase(Locale.ROOT)
            val senderName: String = dataMap["senderName"] ?: notificationTitle.ifBlank { "Anant User" }
            val senderPhotoUrl: String = dataMap["senderPhotoUrl"] ?: ""
            val messageType: String = dataMap["messageType"] ?: "text"

            val auth = FirebaseAuth.getInstance()
            val currentUser = auth.currentUser
            val myUid = currentUser?.uid ?: ""
            val myEmail = currentUser?.email?.lowercase(Locale.ROOT) ?: ""

            if (type == "test_push") {
                serviceScope.launch {
                    val userPhoto = currentUser?.photoUrl?.toString().orEmpty().ifBlank { AnantNotificationHelper.getCachedUserPhotoUrl(this@AnantFirebaseMessagingService) }
                    val userName = currentUser?.displayName.orEmpty().ifBlank { "You (Test Push)" }
                    AnantNotificationHelper.showSecureChatNotificationAsync(
                        context = this@AnantFirebaseMessagingService.applicationContext,
                        roomId = "test_push_room",
                        senderName = userName,
                        senderEmail = myEmail,
                        senderPhotoUrl = userPhoto,
                        messageText = messagePreview.ifBlank { "Test notification delivered successfully!" },
                        isPhotoMessage = false,
                        messageId = "test_${System.currentTimeMillis()}",
                        senderUid = myUid,
                        type = "test_push"
                    )
                }
                return
            }

            if (chatId.isBlank() && notificationTitle.isBlank() && notificationBody.isBlank()) return

            if (messageId.isNotBlank() && isMessageIdProcessed(messageId)) {
                return
            }

            if (myUid.isNotBlank() && (senderUid == myUid || (senderEmail.isNotBlank() && senderEmail == myEmail))) {
                return
            }

            val canonicalRoomId = if (myUid.isNotBlank() && senderUid.isNotBlank()) {
                listOf(myUid, senderUid).sorted().joinToString("_")
            } else {
                chatId
            }

            val isViewingThisRoom = ActiveChatState.isViewingChat(chatId, senderUid, canonicalRoomId)
                || SecureChatStateManager.isViewingRoom(chatId, senderUid, canonicalRoomId)
            val isAppInForeground = isAppInForegroundProcess() && !AppLockManager.isAppLocked

            if (isViewingThisRoom) {
                if (myUid.isNotBlank()) markMessagesAsSeenAsync(chatId, myUid)
                return
            }

            val isPhotoMessage = messageType.equals("photo", ignoreCase = true) || messagePreview.contains("Photo", ignoreCase = true)

            serviceScope.launch {
                try {
                    if (isAppInForeground) {
                        val currentActivity = AnantActivityTracker.currentActivity
                        if (currentActivity != null && !currentActivity.isFinishing && !currentActivity.isDestroyed) {
                            AnantCardBoardToast.show(
                                roomId = chatId,
                                senderName = senderName,
                                senderEmail = senderEmail,
                                senderPhotoUrl = senderPhotoUrl,
                                messageText = messagePreview,
                                isPhotoMessage = isPhotoMessage,
                                senderUid = senderUid
                            )
                        }
                    } else {
                        AnantNotificationHelper.showSecureChatNotificationAsync(
                            context = this@AnantFirebaseMessagingService.applicationContext,
                            roomId = chatId,
                            senderName = senderName,
                            senderEmail = senderEmail,
                            senderPhotoUrl = senderPhotoUrl,
                            messageText = messagePreview,
                            isPhotoMessage = isPhotoMessage,
                            messageId = messageId,
                            senderUid = senderUid,
                            type = type
                        )
                    }
                } catch (e: Exception) {
                    Log.e("AnantPush", "Error processing FCM notification in coroutine: ${e.localizedMessage}", e)
                }
            }
        } catch (e: Exception) {
            Log.e("AnantPush", "ERR in onMessageReceived: ${e.localizedMessage}", e)
        }
    }

    private fun markMessagesAsSeenAsync(roomId: String, myUid: String) {
        serviceScope.launch {
            try {
                val firestore = FirebaseFirestore.getInstance()
                val unreadSnap = firestore.collection("secure_chats")
                    .document(roomId)
                    .collection("messages")
                    .whereEqualTo("isSeen", false)
                    .get()
                    .await()

                if (!unreadSnap.isEmpty) {
                    val batch = firestore.batch()
                    unreadSnap.documents.forEach { doc ->
                        val senderUid = doc.getString("senderUid").orEmpty()
                        if (senderUid.isNotBlank() && senderUid != myUid) {
                            batch.update(doc.reference, mapOf("isSeen" to true, "seen" to true))
                        }
                    }
                    batch.commit().await()
                }

                firestore.collection("secure_chats")
                    .document(roomId)
                    .set(
                        mapOf("unreadCount_$myUid" to 0L, "lastMessageSeen" to true),
                        SetOptions.merge()
                    )
                    .await()
            } catch (_: Exception) {}
        }
    }

    companion object {
        private const val MAX_CACHE = 150
        private val processedMessageIdsSet: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())

        fun isMessageIdProcessed(messageId: String): Boolean {
            if (messageId.isBlank()) return false
            synchronized(processedMessageIdsSet) {
                if (processedMessageIdsSet.contains(messageId)) return true
                if (processedMessageIdsSet.size >= MAX_CACHE) {
                    val firstKey = processedMessageIdsSet.iterator().next()
                    processedMessageIdsSet.remove(firstKey)
                }
                processedMessageIdsSet.add(messageId)
                return false
            }
        }

        fun syncFcmTokenNow(context: Context? = null) {
            SmartNotificationManager.registerDeviceOnVercelBackend(context)
        }

        fun syncTokenToFirestore(context: Context? = null, fcmToken: String? = null) {
            SmartNotificationManager.registerDeviceOnVercelBackend(context)
        }

        fun clearChatNotification(context: Context, chatId: String) {
            if (chatId.isBlank()) return
            val sanitizedChatId = chatId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            try {
                val remainingChats = SecureChatStateManager.clearUnreadStack(context, chatId)
                val manager = NotificationManagerCompat.from(context)
                manager.cancel(chatId.hashCode())
                manager.cancel(sanitizedChatId, 0)
                if (remainingChats.size < 2) {
                    manager.cancel(AnantNotificationHelper.SUMMARY_NOTIFICATION_ID)
                }
            } catch (e: Exception) {
                Log.e("AnantFcmService", "Error clearing local notification: ${e.localizedMessage}")
            }

            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val user = FirebaseAuth.getInstance().currentUser ?: return@launch
                    val idToken = user.getIdToken(false).await().token ?: return@launch

                    val payload = JSONObject().apply {
                        put("type", "clear_thread")
                        put("chatId", chatId)
                    }

                    val mediaType = "application/json; charset=utf-8".toMediaTypeOrNull()
                    val body = payload.toString().toRequestBody(mediaType)

                    val request = Request.Builder()
                        .url("https://anant-gallery.vercel.app/api/send-chat-notification")
                        .addHeader("Authorization", "Bearer $idToken")
                        .post(body)
                        .build()

                    NetworkClient.okHttpClient.newCall(request).execute().close()
                    Log.d("AnantFcmService", "Dispatched clear_thread POST for chatId=$chatId")
                } catch (e: Exception) {
                    Log.e("AnantFcmService", "Error sending clear_thread POST: ${e.localizedMessage}")
                }
            }
        }

        fun clearTokenInFirestore() {
            SmartNotificationManager.unregisterDeviceOnVercelBackend()
        }
    }
}
