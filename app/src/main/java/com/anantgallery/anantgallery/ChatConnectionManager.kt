package com.anantgallery.anantgallery

import android.util.Log
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Locale

object ChatConnectionManager {

    private const val TAG = "ChatConnectionManager"
    private val firestore by lazy { FirebaseFirestore.getInstance() }
    private val scope = CoroutineScope(Dispatchers.IO)

    fun getRoomId(uid1: String, uid2: String): String {
        return listOf(uid1.trim(), uid2.trim()).filter { it.isNotBlank() }.sorted().joinToString("_")
    }

    fun getLikeDocId(targetUid: String, likerUid: String): String {
        return "${targetUid.trim()}_${likerUid.trim()}"
    }

    /**
     * Sends a new chat request to another user.
     */
    fun sendChatRequest(
        fromUser: UserProfile,
        toUser: UserProfile,
        onResult: (Boolean, String?) -> Unit
    ) {
        if (fromUser.uid.isBlank() || toUser.uid.isBlank() || fromUser.uid == toUser.uid) {
            onResult(false, "Invalid user request target")
            return
        }

        scope.launch {
            try {
                val roomId = getRoomId(fromUser.uid, toUser.uid)
                val requestData = hashMapOf<String, Any?>(
                    "id" to roomId,
                    "fromUid" to fromUser.uid,
                    "toUid" to toUser.uid,
                    "fromName" to fromUser.name,
                    "fromEmail" to fromUser.email.lowercase(Locale.ROOT),
                    "fromPhotoUrl" to fromUser.photoUrl,
                    "toName" to toUser.name,
                    "toEmail" to toUser.email.lowercase(Locale.ROOT),
                    "toPhotoUrl" to toUser.photoUrl,
                    "participants" to listOf(fromUser.uid, toUser.uid),
                    "status" to "pending",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )

                firestore.collection("chat_requests")
                    .document(roomId)
                    .set(requestData, SetOptions.merge())
                    .await()

                // Trigger push notification to toUser via Vercel endpoint
                AnantNotificationHelper.sendPushNotificationViaVercelApi(
                    context = null,
                    recipientUid = toUser.uid,
                    roomId = roomId,
                    senderName = fromUser.name,
                    senderEmail = fromUser.email,
                    senderPhotoUrl = fromUser.photoUrl,
                    messageType = "chat_request",
                    messagePreview = "${fromUser.name} sent you a secure chat request",
                    messageId = "req_$roomId",
                    partnerEmail = toUser.email,
                    type = "chat_request"
                )

                withContext(Dispatchers.Main) {
                    onResult(true, null)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to send chat request: ${e.localizedMessage}")
                withContext(Dispatchers.Main) {
                    onResult(false, e.localizedMessage ?: "Failed to send chat request")
                }
            }
        }
    }

    /**
     * Accepts an incoming chat request and ensures a valid secure chat room document exists.
     */
    fun acceptChatRequest(
        roomId: String,
        onResult: (Boolean, String?) -> Unit
    ) {
        if (roomId.isBlank()) {
            onResult(false, "Invalid room ID")
            return
        }

        scope.launch {
            try {
                val requestDoc = firestore.collection("chat_requests")
                    .document(roomId)
                    .get()
                    .await()

                if (!requestDoc.exists()) {
                    withContext(Dispatchers.Main) {
                        onResult(false, "Chat request no longer exists")
                    }
                    return@launch
                }

                val req = requestDoc.safeToObject(ChatRequest::class.java)
                val fromUid = req?.fromUid.orEmpty()
                val toUid = req?.toUid.orEmpty()
                val fromName = req?.fromName.orEmpty()
                val toName = req?.toName.orEmpty()
                val fromEmail = req?.fromEmail.orEmpty()
                val toEmail = req?.toEmail.orEmpty()
                val fromPhoto = req?.fromPhotoUrl.orEmpty()
                val toPhoto = req?.toPhotoUrl.orEmpty()

                val updates = hashMapOf<String, Any>(
                    "status" to "accepted",
                    "updatedAt" to FieldValue.serverTimestamp()
                )

                firestore.collection("chat_requests")
                    .document(roomId)
                    .update(updates)
                    .await()

                // Create or merge into secure_chats collection
                if (fromUid.isNotBlank() && toUid.isNotBlank()) {
                    val roomData = hashMapOf<String, Any>(
                        "roomId" to roomId,
                        "participants" to listOf(fromUid, toUid),
                        "participantEmails" to listOf(fromEmail, toEmail).filter { it.isNotBlank() },
                        "participantNames" to mapOf(fromUid to fromName, toUid to toName),
                        "participantPhotos" to mapOf(fromUid to fromPhoto, toUid to toPhoto),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )

                    firestore.collection("secure_chats")
                        .document(roomId)
                        .set(roomData, SetOptions.merge())
                        .await()

                    // Trigger push notification to fromUid via Vercel endpoint
                    AnantNotificationHelper.sendPushNotificationViaVercelApi(
                        context = null,
                        recipientUid = fromUid,
                        roomId = roomId,
                        senderName = toName,
                        senderEmail = toEmail,
                        senderPhotoUrl = toPhoto,
                        messageType = "request_accepted",
                        messagePreview = "$toName accepted your chat request",
                        messageId = "acc_$roomId",
                        partnerEmail = fromEmail,
                        type = "request_accepted"
                    )
                }

                withContext(Dispatchers.Main) {
                    onResult(true, null)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to accept chat request: ${e.localizedMessage}")
                withContext(Dispatchers.Main) {
                    onResult(false, e.localizedMessage ?: "Failed to accept chat request")
                }
            }
        }
    }

    /**
     * Declines an incoming chat request.
     */
    fun declineChatRequest(
        roomId: String,
        onResult: (Boolean, String?) -> Unit
    ) {
        if (roomId.isBlank()) {
            onResult(false, "Invalid room ID")
            return
        }

        scope.launch {
            try {
                val updates = hashMapOf<String, Any>(
                    "status" to "declined",
                    "updatedAt" to FieldValue.serverTimestamp()
                )

                firestore.collection("chat_requests")
                    .document(roomId)
                    .update(updates)
                    .await()

                withContext(Dispatchers.Main) {
                    onResult(true, null)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to decline chat request: ${e.localizedMessage}")
                withContext(Dispatchers.Main) {
                    onResult(false, e.localizedMessage ?: "Failed to decline chat request")
                }
            }
        }
    }

    /**
     * Blocks an incoming chat request.
     */
    fun blockChatRequest(
        roomId: String,
        onResult: (Boolean, String?) -> Unit
    ) {
        if (roomId.isBlank()) {
            onResult(false, "Invalid room ID")
            return
        }

        scope.launch {
            try {
                val updates = hashMapOf<String, Any>(
                    "status" to "blocked",
                    "updatedAt" to FieldValue.serverTimestamp()
                )

                firestore.collection("chat_requests")
                    .document(roomId)
                    .update(updates)
                    .await()

                withContext(Dispatchers.Main) {
                    onResult(true, null)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to block chat request: ${e.localizedMessage}")
                withContext(Dispatchers.Main) {
                    onResult(false, e.localizedMessage ?: "Failed to block chat request")
                }
            }
        }
    }

    /**
     * Cancels an outgoing pending chat request.
     */
    fun cancelChatRequest(
        roomId: String,
        onResult: (Boolean, String?) -> Unit
    ) {
        if (roomId.isBlank()) {
            onResult(false, "Invalid room ID")
            return
        }

        scope.launch {
            try {
                firestore.collection("chat_requests")
                    .document(roomId)
                    .delete()
                    .await()

                withContext(Dispatchers.Main) {
                    onResult(true, null)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to cancel chat request: ${e.localizedMessage}")
                withContext(Dispatchers.Main) {
                    onResult(false, e.localizedMessage ?: "Failed to cancel chat request")
                }
            }
        }
    }

    /**
     * Removes a connection and deletes conversation data.
     */
    fun removeConnection(
        roomId: String,
        onResult: (Boolean, String?) -> Unit
    ) {
        if (roomId.isBlank()) {
            onResult(false, "Invalid room ID")
            return
        }

        scope.launch {
            try {
                firestore.collection("chat_requests").document(roomId).delete().await()
                firestore.collection("secure_chats").document(roomId).delete().await()

                withContext(Dispatchers.Main) {
                    onResult(true, null)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to remove connection: ${e.localizedMessage}")
                withContext(Dispatchers.Main) {
                    onResult(false, e.localizedMessage ?: "Failed to remove connection")
                }
            }
        }
    }

    /**
     * Toggles profile like (1 User = 1 Like) and updates target user's chatLikesCount atomically.
     */
    fun toggleProfileLike(
        targetUid: String,
        likerUid: String,
        onResult: (isLiked: Boolean, newCount: Long) -> Unit
    ) {
        if (targetUid.isBlank() || likerUid.isBlank() || targetUid == likerUid) {
            onResult(false, 0L)
            return
        }

        scope.launch {
            try {
                val likeDocId = getLikeDocId(targetUid, likerUid)
                val likeRef = firestore.collection("chat_profile_likes").document(likeDocId)
                val userRef = firestore.collection("users").document(targetUid)

                val doc = likeRef.get().await()
                var nowLiked = false

                if (doc.exists()) {
                    // Unlike
                    likeRef.delete().await()
                    userRef.set(mapOf("chatLikesCount" to FieldValue.increment(-1L)), SetOptions.merge()).await()
                    nowLiked = false
                } else {
                    // Like
                    val likeData = hashMapOf(
                        "targetUid" to targetUid,
                        "likerUid" to likerUid,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                    likeRef.set(likeData, SetOptions.merge()).await()
                    userRef.set(mapOf("chatLikesCount" to FieldValue.increment(1L)), SetOptions.merge()).await()
                    nowLiked = true
                }

                val userSnap = userRef.get().await()
                val currentCount = (userSnap.getSafeLong("chatLikesCount") ?: 0L).coerceAtLeast(0L)

                withContext(Dispatchers.Main) {
                    onResult(nowLiked, currentCount)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to toggle profile like: ${e.localizedMessage}")
                withContext(Dispatchers.Main) {
                    onResult(false, 0L)
                }
            }
        }
    }

    /**
     * Checks if current user has liked target user's chat profile.
     */
    fun checkIsProfileLiked(
        targetUid: String,
        likerUid: String,
        onResult: (Boolean) -> Unit
    ) {
        if (targetUid.isBlank() || likerUid.isBlank()) {
            onResult(false)
            return
        }

        scope.launch {
            try {
                val likeDocId = getLikeDocId(targetUid, likerUid)
                val doc = firestore.collection("chat_profile_likes").document(likeDocId).get().await()
                val isLiked = doc.exists()

                withContext(Dispatchers.Main) {
                    onResult(isLiked)
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(false)
                }
            }
        }
    }

    /**
     * Fetches current chat likes count for target user.
     */
    fun getChatLikesCount(
        targetUid: String,
        onResult: (Long) -> Unit
    ) {
        if (targetUid.isBlank()) {
            onResult(0L)
            return
        }

        scope.launch {
            try {
                val userSnap = firestore.collection("users").document(targetUid).get().await()
                val count = (userSnap.getSafeLong("chatLikesCount") ?: 0L).coerceAtLeast(0L)

                withContext(Dispatchers.Main) {
                    onResult(count)
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(0L)
                }
            }
        }
    }

    /**
     * Fetches a ChatRequest object for a given roomId.
     */
    fun getChatRequest(
        roomId: String,
        onResult: (ChatRequest?) -> Unit
    ) {
        if (roomId.isBlank()) {
            onResult(null)
            return
        }

        scope.launch {
            try {
                val doc = firestore.collection("chat_requests").document(roomId).get().await()
                val req = if (doc.exists()) doc.safeToObject(ChatRequest::class.java) else null

                withContext(Dispatchers.Main) {
                    onResult(req)
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(null)
                }
            }
        }
    }
}
