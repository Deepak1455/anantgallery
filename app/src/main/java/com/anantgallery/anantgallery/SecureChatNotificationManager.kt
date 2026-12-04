package com.anantgallery.anantgallery

import android.content.Context
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Global Real-Time Subcollection Message & In-App CardBoard Toast Notification Manager.
 * Listens directly to `secure_chats/{roomId}/messages` for instant heads-up status bar notifications & top floating card toasts.
 */
object SecureChatNotificationManager {

    private const val TAG = "SecureChatNotifManager"

    private var roomListListener: ListenerRegistration? = null
    private val subcollectionListeners = ConcurrentHashMap<String, ListenerRegistration>()
    private val notifiedMessageIds = ConcurrentHashMap<String, Boolean>()
    private val scope = CoroutineScope(Dispatchers.IO)
    @Volatile
    private var isListening = false

    fun startListening(context: Context) {
        val appContext = context.applicationContext
        val auth = FirebaseAuth.getInstance()
        val user = auth.currentUser ?: return
        val myEmail = user.email?.lowercase(Locale.ROOT).orEmpty()
        val myUid = user.uid

        if (myEmail.isBlank() && myUid.isBlank()) return
        if (isListening) return

        val firestore = FirebaseFirestore.getInstance()

        try {
            stopListening()

            roomListListener = firestore.collection("secure_chats")
                .whereArrayContains("participants", myUid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) {
                        listenByEmailFallback(appContext, firestore, myEmail, myUid)
                        return@addSnapshotListener
                    }

                    for (doc in snapshot.documents) {
                        val roomId = doc.id
                        attachSubcollectionListenerIfNeeded(appContext, firestore, roomId, myEmail, myUid)
                    }
                }

            isListening = true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start notification listener: ${e.localizedMessage}", e)
        }
    }

    private fun listenByEmailFallback(
        appContext: Context,
        firestore: FirebaseFirestore,
        myEmail: String,
        myUid: String
    ) {
        if (myEmail.isBlank()) return
        roomListListener?.remove()
        roomListListener = firestore.collection("secure_chats")
            .whereArrayContains("participantEmails", myEmail)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener
                for (doc in snapshot.documents) {
                    val roomId = doc.id
                    attachSubcollectionListenerIfNeeded(appContext, firestore, roomId, myEmail, myUid)
                }
            }
    }

    private fun attachSubcollectionListenerIfNeeded(
        appContext: Context,
        firestore: FirebaseFirestore,
        roomId: String,
        myEmail: String,
        myUid: String
    ) {
        if (subcollectionListeners.containsKey(roomId)) return

        var isFirstMessagesSnapshot = true

        val listener = firestore.collection("secure_chats")
            .document(roomId)
            .collection("messages")
            .orderBy("createdAt")
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener

                if (isFirstMessagesSnapshot) {
                    for (doc in snapshot.documents) {
                        notifiedMessageIds[doc.id] = true
                        AnantNotificationHelper.isMessageAlreadyProcessed(doc.id)
                    }
                    isFirstMessagesSnapshot = false
                    return@addSnapshotListener
                }

                for (change in snapshot.documentChanges) {
                    if (change.type == DocumentChange.Type.ADDED) {
                        val doc = change.document
                        val messageId = doc.id

                        if (notifiedMessageIds.containsKey(messageId) || AnantNotificationHelper.isMessageAlreadyProcessed(messageId)) {
                            continue
                        }
                        notifiedMessageIds[messageId] = true

                        val senderUid = doc.getString("senderUid") ?: doc.getString("senderId") ?: ""
                        val senderEmail = (doc.getString("senderEmail") ?: "").lowercase(Locale.ROOT)
                        val senderPhotoUrl = doc.getString("senderPhotoUrl") ?: ""
                        val isSeen = (doc.getBoolean("isSeen") == true) || (doc.getBoolean("seen") == true)

                        val isFromMe = (senderUid == myUid) ||
                                (senderEmail.isNotBlank() && senderEmail.equals(myEmail, ignoreCase = true))

                        if (isFromMe || isSeen) continue

                        val canonicalRoomId = if (myUid.isNotBlank() && senderUid.isNotBlank()) {
                            listOf(myUid, senderUid).sorted().joinToString("_")
                        } else {
                            roomId
                        }

                        val isViewingThisRoom = SecureChatStateManager.isViewingRoom(roomId, senderUid, canonicalRoomId)
                        val isAppInForeground = AnantActivityTracker.currentActivity != null && !AppLockManager.isAppLocked

                        // STRICT SUPPRESSION: Completely silent if user is actively viewing this chat room
                        if (isAppInForeground && isViewingThisRoom) {
                            scope.launch {
                                try {
                                    firestore.collection("secure_chats")
                                        .document(roomId)
                                        .set(
                                            mapOf("unreadCount_$myUid" to 0L, "lastMessageSeen" to true),
                                            SetOptions.merge()
                                        )
                                } catch (_: Exception) {}
                            }
                            continue
                        }

                        val text = doc.getString("text") ?: ""
                        val photoUrl = doc.getString("photoUrl") ?: ""
                        val rawSenderName = doc.getString("senderName") ?: ""
                        val senderName = if (rawSenderName.isNotBlank()) {
                            rawSenderName
                        } else {
                            SecureChatActivity.formatCleanName(senderEmail)
                        }

                        val isPhoto = photoUrl.isNotBlank()
                        val messagePreview = if (isPhoto) {
                            "Sent a view-limit protected photo"
                        } else {
                            text.ifBlank { "New secure message" }
                        }

                        if (isAppInForeground) {
                            // User is in foreground on another screen or different chat -> Floating Top Toast (plays chime)
                            AnantCardBoardToast.show(
                                roomId = roomId,
                                senderName = senderName,
                                senderEmail = senderEmail,
                                senderPhotoUrl = senderPhotoUrl,
                                messageText = messagePreview,
                                isPhotoMessage = isPhoto,
                                senderUid = senderUid
                            )
                        } else {
                            // App in Background / Killed -> High-Priority System Notification (Channel plays sound & shows banner)
                            scope.launch {
                                AnantNotificationHelper.showSecureChatNotificationAsync(
                                    context = appContext,
                                    roomId = roomId,
                                    senderName = senderName,
                                    senderEmail = senderEmail,
                                    senderPhotoUrl = senderPhotoUrl,
                                    messageText = messagePreview,
                                    isPhotoMessage = isPhoto,
                                    messageId = messageId
                                )
                            }
                        }
                    }
                }
            }

        subcollectionListeners[roomId] = listener
    }

    fun stopListening() {
        roomListListener?.remove()
        roomListListener = null

        subcollectionListeners.values.forEach { it.remove() }
        subcollectionListeners.clear()
        notifiedMessageIds.clear()

        AnantNotificationHelper.clearAllBuffers()

        isListening = false
    }
}
