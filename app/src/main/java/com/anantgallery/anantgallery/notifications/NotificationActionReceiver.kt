package com.anantgallery.anantgallery.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.anantgallery.anantgallery.AnantNotificationHelper
import com.anantgallery.anantgallery.ChatLikesAndRoomSync
import com.anantgallery.anantgallery.NetworkClient
import com.anantgallery.anantgallery.SecureChatActivity
import com.anantgallery.anantgallery.SecureChatStateManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Locale

/**
 * BroadcastReceiver for Anant Secure Chat inline notification actions:
 * 1. Direct Reply (RemoteInput) using explicit intent
 * 2. Mark as Read action
 *
 * Uses goAsync() + CoroutineScope(Dispatchers.IO) to perform Firestore operations,
 * clear persistent SharedPreferences unread notification stacks, cancel notifications,
 * and trigger push notification via Vercel endpoint.
 */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return
        val chatId = intent.getStringExtra(AnantNotificationHelper.EXTRA_CHAT_ID) ?: return
        if (chatId.isBlank()) return

        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val currentUser = FirebaseAuth.getInstance().currentUser
                if (currentUser == null) {
                    pendingResult.finish()
                    return@launch
                }
                val myUid = currentUser.uid
                val myEmail = (currentUser.email ?: "").lowercase(Locale.ROOT)
                val myName = currentUser.displayName.orEmpty().ifBlank { SecureChatActivity.formatCleanName(myEmail) }
                val myPhoto = currentUser.photoUrl?.toString().orEmpty()

                val partnerEmail = intent.getStringExtra(AnantNotificationHelper.EXTRA_OTHER_USER_EMAIL).orEmpty()
                val partnerName = intent.getStringExtra(AnantNotificationHelper.EXTRA_OTHER_USER_NAME).orEmpty()
                var partnerUid = intent.getStringExtra(AnantNotificationHelper.EXTRA_OTHER_USER_UID).orEmpty()
                val partnerPhoto = intent.getStringExtra(AnantNotificationHelper.EXTRA_OTHER_USER_PHOTO).orEmpty()

                val firestore = FirebaseFirestore.getInstance()

                if (partnerUid.isBlank() && partnerEmail.isNotBlank()) {
                    try {
                        val snap = firestore.collection("users")
                            .whereEqualTo("email", partnerEmail.lowercase(Locale.ROOT))
                            .limit(1)
                            .get()
                            .await()
                        partnerUid = snap.documents.firstOrNull()?.let { it.getString("uid") ?: it.id }.orEmpty()
                    } catch (_: Exception) {}
                }

                when (action) {
                    AnantNotificationHelper.ACTION_INLINE_REPLY -> {
                        val remoteInputResults: Bundle? = RemoteInput.getResultsFromIntent(intent)
                        val replyText = remoteInputResults
                            ?.getCharSequence(AnantNotificationHelper.KEY_TEXT_REPLY)
                            ?.toString()
                            ?.trim()
                            .orEmpty()

                        if (replyText.isNotBlank()) {
                            // Clear unread notification stack and cancel system notification
                            AnantNotificationHelper.clearNotificationBuffer(chatId, context)

                            // 1. Create message document in Firestore
                            val msgRef = firestore.collection("secure_chats")
                               .document(chatId)
                               .collection("messages")
                               .document()

                            val msgData = hashMapOf<String, Any?>(
                                "messageId" to msgRef.id,
                                "roomId" to chatId,
                                "senderUid" to myUid,
                                "senderEmail" to myEmail,
                                "senderName" to myName,
                                "senderPhotoUrl" to myPhoto,
                                "text" to replyText,
                                "photoUrl" to "",
                                "maxViews" to 1,
                                "currentViews" to 0,
                                "isRevoked" to false,
                                "reactions" to emptyMap<String, String>(),
                                "seen" to false,
                                "isSeen" to false,
                                "deletedFor" to emptyList<String>(),
                                "replyToMessageId" to "",
                                "replyToSenderId" to "",
                                "replyToSenderName" to "",
                                "replyToPreview" to "",
                                "replyToType" to "",
                                "seenAt" to null,
                                "createdAt" to FieldValue.serverTimestamp()
                            )

                            msgRef.set(msgData).await()

                            // 2. Sync chat room document metadata
                            ChatLikesAndRoomSync.syncRoomOnMessageSent(
                                roomId = chatId,
                                currentUid = myUid,
                                otherUid = partnerUid,
                                currentName = myName,
                                otherName = partnerName,
                                currentEmail = myEmail,
                                otherEmail = partnerEmail,
                                currentPhoto = myPhoto,
                                otherPhoto = partnerPhoto,
                                lastMessage = replyText
                            )

                            // 3. Mark incoming messages as seen
                            markMessagesAsSeen(firestore, chatId, myUid)

                            // 4. Trigger push notification via Vercel endpoint
                            sendPushNotification(
                                currentUser = currentUser,
                                recipientUid = partnerUid,
                                chatId = chatId,
                                senderName = myName,
                                senderEmail = myEmail,
                                senderPhotoUrl = myPhoto,
                                replyText = replyText,
                                messageId = msgRef.id,
                                partnerEmail = partnerEmail
                            )

                            // 5. Update notification shade with self-reply
                            AnantNotificationHelper.addSelfReplyToBufferAndUpdate(
                                context = context,
                                roomId = chatId,
                                replyText = replyText,
                                partnerName = partnerName,
                                partnerEmail = partnerEmail,
                                partnerPhotoUrl = partnerPhoto,
                                partnerUid = partnerUid
                            )
                        }
                    }

                    AnantNotificationHelper.ACTION_MARK_AS_READ -> {
                        markMessagesAsSeen(firestore, chatId, myUid)
                        SecureChatStateManager.clearUnreadStack(context, chatId)
                        try {
                            NotificationManagerCompat.from(context).cancel(chatId.hashCode())
                        } catch (_: Exception) {}
                        AnantNotificationHelper.clearNotificationBuffer(chatId, context)
                    }
                }
            } catch (e: Exception) {
                Log.e("NotifActionReceiver", "Error handling notification action $action: ${e.localizedMessage}", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun markMessagesAsSeen(firestore: FirebaseFirestore, roomId: String, myUid: String) {
        try {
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
                        batch.update(
                            doc.reference,
                            mapOf(
                                "isSeen" to true,
                                "seen" to true,
                                "seenAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                }
                batch.commit().await()
            }

            firestore.collection("secure_chats")
                .document(roomId)
                .set(
                    mapOf(
                        "unreadCount_$myUid" to 0L,
                        "lastMessageSeen" to true
                    ),
                    SetOptions.merge()
                )
                .await()
        } catch (_: Exception) {}
    }

    private suspend fun sendPushNotification(
        currentUser: FirebaseUser,
        recipientUid: String,
        chatId: String,
        senderName: String,
        senderEmail: String,
        senderPhotoUrl: String,
        replyText: String,
        messageId: String,
        partnerEmail: String
    ) {
        try {
            var targetUid = recipientUid.trim()
            if (targetUid.isBlank() && partnerEmail.isNotBlank()) {
                try {
                    val snap = FirebaseFirestore.getInstance().collection("users")
                        .whereEqualTo("email", partnerEmail.lowercase(Locale.ROOT))
                        .limit(1)
                        .get()
                        .await()
                    snap.documents.firstOrNull()?.let { doc ->
                        targetUid = doc.getString("uid") ?: doc.id
                    }
                } catch (_: Exception) {}
            }
            if (targetUid.isBlank()) return

            val tokenResult = try {
                currentUser.getIdToken(false).await()
            } catch (_: Exception) { null }

            val idToken = tokenResult?.token ?: return

            var partnerFcmToken = ""
            if (targetUid.isNotBlank()) {
                try {
                    val userDoc = FirebaseFirestore.getInstance().collection("users")
                        .document(targetUid)
                        .get()
                        .await()
                    partnerFcmToken = userDoc.getString("fcmToken") ?: userDoc.getString("pushToken") ?: ""
                } catch (_: Exception) {}
            }

            val jsonPayload = JSONObject().apply {
                put("recipientUid", targetUid)
                if (partnerFcmToken.isNotBlank()) put("recipientFcmToken", partnerFcmToken)
                put("targetChannelId", "anant_secure_chat_v3")
                put("chatId", chatId)
                put("senderUid", currentUser.uid)
                put("senderName", senderName)
                put("senderEmail", senderEmail)
                put("senderPhotoUrl", senderPhotoUrl)
                put("messageType", "text")
                put("messagePreview", replyText)
                put("messageId", messageId)
                put("type", "chat_message")
            }

            val mediaType = "application/json; charset=utf-8".toMediaTypeOrNull()
            val body = jsonPayload.toString().toRequestBody(mediaType)

            val request = Request.Builder()
                .url("https://anant-gallery.vercel.app/api/send-chat-notification")
                .addHeader("Authorization", "Bearer $idToken")
                .post(body)
                .build()

            try {
                NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                    val respBody = response.body?.string().orEmpty()
                    Log.e("AnantPush", "SEND_RES (Reply): code=${response.code} body=$respBody recipientUid=$targetUid")
                }
            } catch (e: Exception) {
                Log.e("NotifActionReceiver", "Failed to trigger Vercel push notification: ${e.localizedMessage}")
            }
        } catch (_: Exception) {}
    }
}
