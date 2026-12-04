package com.anantgallery.anantgallery

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.anantgallery.anantgallery.databinding.DialogLikedByBinding
import com.anantgallery.anantgallery.databinding.ItemLikerUserBinding
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Locale

data class LikerInfo(
    val likerUid: String = "",
    val likerName: String = "",
    val likerEmail: String = "",
    val likerPhotoUrl: String = "",
    val createdAt: Long = 0L
)

object ChatLikesAndRoomSync {

    private const val TAG = "ChatLikesAndRoomSync"
    private val firestore by lazy { FirebaseFirestore.getInstance() }
    private val scope = CoroutineScope(Dispatchers.IO)

    /**
     * Attaches a real-time SnapshotListener to chat_profile_likes for targetUid.
     * Never resets count to 0 on reopen, always returns exact snapshot size & liker list.
     */
    fun observeUserLikes(
        targetUid: String,
        currentUid: String,
        onUpdate: (likesCount: Int, isLikedByMe: Boolean, likers: List<LikerInfo>) -> Unit
    ): ListenerRegistration? {
        if (targetUid.isBlank()) return null

        return firestore.collection("chat_profile_likes")
            .whereEqualTo("targetUid", targetUid)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) {
                    Log.e(TAG, "Failed to observe likes for $targetUid: ${error?.localizedMessage}")
                    return@addSnapshotListener
                }

                val likers = snapshot.documents.mapNotNull { doc ->
                    val likerUid = doc.getString("likerUid").orEmpty()
                    val likerName = doc.getString("likerName").orEmpty()
                    val likerEmail = doc.getString("likerEmail").orEmpty()
                    val likerPhotoUrl = doc.getString("likerPhotoUrl").orEmpty()
                    val createdAt = parseToLong(doc.get("createdAt")) ?: 0L

                    if (likerUid.isNotBlank()) {
                        LikerInfo(
                            likerUid = likerUid,
                            likerName = likerName,
                            likerEmail = likerEmail,
                            likerPhotoUrl = likerPhotoUrl,
                            createdAt = createdAt
                        )
                    } else null
                }.sortedByDescending { it.createdAt }

                val likesCount = snapshot.size()
                val isLikedByMe = likers.any { it.likerUid == currentUid }

                CoroutineScope(Dispatchers.Main).launch {
                    onUpdate(likesCount, isLikedByMe, likers)
                }
            }
    }

    /**
     * Toggles profile like with 1 User = 1 Like enforcement and atomic user.chatLikesCount increment/decrement.
     */
    fun toggleLikeForUser(
        targetUid: String,
        currentUid: String,
        currentName: String,
        currentEmail: String,
        currentPhotoUrl: String,
        onResult: (isLiked: Boolean, newCount: Int) -> Unit
    ) {
        if (targetUid.isBlank() || currentUid.isBlank() || targetUid == currentUid) {
            onResult(false, 0)
            return
        }

        scope.launch {
            try {
                val likeDocId = ChatConnectionManager.getLikeDocId(targetUid, currentUid)
                val likeRef = firestore.collection("chat_profile_likes").document(likeDocId)
                val userRef = firestore.collection("users").document(targetUid)

                val doc = likeRef.get().await()
                val nowLiked: Boolean

                if (doc.exists()) {
                    // Unlike
                    likeRef.delete().await()
                    userRef.set(mapOf("chatLikesCount" to FieldValue.increment(-1L)), SetOptions.merge()).await()
                    nowLiked = false
                } else {
                    // Like
                    val likeData = hashMapOf(
                        "targetUid" to targetUid,
                        "likerUid" to currentUid,
                        "likerName" to currentName,
                        "likerEmail" to currentEmail.lowercase(Locale.ROOT),
                        "likerPhotoUrl" to currentPhotoUrl,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                    likeRef.set(likeData, SetOptions.merge()).await()
                    userRef.set(mapOf("chatLikesCount" to FieldValue.increment(1L)), SetOptions.merge()).await()
                    nowLiked = true
                }

                // Query total likes count for targetUid
                val likesSnap = firestore.collection("chat_profile_likes")
                    .whereEqualTo("targetUid", targetUid)
                    .get()
                    .await()

                val newCount = likesSnap.size()

                withContext(Dispatchers.Main) {
                    onResult(nowLiked, newCount)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to toggle profile like: ${e.localizedMessage}")
                withContext(Dispatchers.Main) {
                    onResult(false, 0)
                }
            }
        }
    }

    /**
     * Displays a Dark CardBoard "Liked By" Dialog listing every person who liked the target user.
     */
    fun showLikedByDialog(
        activity: Activity?,
        targetUid: String,
        targetName: String
    ): Dialog? {
        if (activity == null || activity.isFinishing || activity.isDestroyed || targetUid.isBlank()) return null

        val binding = DialogLikedByBinding.inflate(LayoutInflater.from(activity))
        val dialog = Dialog(activity)

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(binding.root)

        val window = dialog.window
        if (window != null) {
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            window.setGravity(Gravity.CENTER)
        }

        binding.tvLikersTitle.text = if (targetName.isNotBlank()) "Liked By ($targetName)" else "Liked By"

        val likerAdapter = LikerAdapter()
        binding.rvLikersList.apply {
            layoutManager = LinearLayoutManager(activity)
            adapter = likerAdapter
        }

        val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
        var listener: ListenerRegistration? = null

        listener = observeUserLikes(targetUid, currentUid) { likesCount, _, likers ->
            binding.tvLikersSubtitle.text = "$likesCount Person${if (likesCount != 1) "s" else ""} liked this profile"

            if (likers.isEmpty()) {
                binding.tvEmptyLikers.visibility = View.VISIBLE
                binding.rvLikersList.visibility = View.GONE
            } else {
                binding.tvEmptyLikers.visibility = View.GONE
                binding.rvLikersList.visibility = View.VISIBLE
                likerAdapter.submitList(likers)
            }
        }

        binding.btnCloseLikersDialog.setOnClickListener {
            listener?.remove()
            try {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    dialog.dismiss()
                }
            } catch (_: Exception) {}
        }

        dialog.setOnDismissListener {
            listener?.remove()
        }

        try {
            dialog.show()
        } catch (_: Exception) {}

        return dialog
    }

    /**
     * Synchronizes secure_chats/{roomId} on sending a message/photo.
     * Ensures room document is ALWAYS created/updated with current timestamp and participants.
     */
    fun syncRoomOnMessageSent(
        roomId: String,
        currentUid: String,
        otherUid: String,
        currentName: String,
        otherName: String,
        currentEmail: String,
        otherEmail: String,
        currentPhoto: String,
        otherPhoto: String,
        lastMessage: String
    ) {
        if (roomId.isBlank()) return

        scope.launch {
            try {
                val cleanCurrentEmail = currentEmail.lowercase(Locale.ROOT)
                val cleanOtherEmail = otherEmail.lowercase(Locale.ROOT)

                val roomData = hashMapOf<String, Any?>(
                    "roomId" to roomId,
                    "participants" to listOf(currentUid, otherUid).filter { it.isNotBlank() },
                    "participantEmails" to listOf(cleanCurrentEmail, cleanOtherEmail).filter { it.isNotBlank() },
                    "participantNames" to mapOf(currentUid to currentName, otherUid to otherName),
                    "participantPhotos" to mapOf(currentUid to currentPhoto, otherUid to otherPhoto),
                    "lastMessage" to lastMessage,
                    "lastSenderUid" to currentUid,
                    "lastSenderEmail" to cleanCurrentEmail,
                    "lastSenderName" to currentName,
                    "lastMessageSeen" to false,
                    "lastUpdatedTimestamp" to FieldValue.serverTimestamp(),
                    "lastUpdatedMillis" to System.currentTimeMillis(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )

                if (otherUid.isNotBlank()) {
                    roomData["unreadCount_$otherUid"] = FieldValue.increment(1L)
                }
                if (cleanOtherEmail.isNotBlank()) {
                    roomData["unreadCount_$cleanOtherEmail"] = FieldValue.increment(1L)
                }

                firestore.collection("secure_chats")
                    .document(roomId)
                    .set(roomData, SetOptions.merge())
                    .await()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to sync room on message sent: ${e.localizedMessage}")
            }
        }
    }
}

// Likers RecyclerView Adapter
class LikerAdapter : RecyclerView.Adapter<LikerAdapter.LikerViewHolder>() {

    private val likersList = ArrayList<LikerInfo>()

    fun submitList(newLikers: List<LikerInfo>) {
        likersList.clear()
        likersList.addAll(newLikers)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LikerViewHolder {
        val binding = ItemLikerUserBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return LikerViewHolder(binding)
    }

    override fun onBindViewHolder(holder: LikerViewHolder, position: Int) {
        holder.bind(likersList[position])
    }

    override fun getItemCount(): Int = likersList.size

    inner class LikerViewHolder(private val binding: ItemLikerUserBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(liker: LikerInfo) {
            val displayName = liker.likerName.ifBlank { SecureChatActivity.formatCleanName(liker.likerEmail) }
            binding.tvLikerName.text = displayName
            binding.tvLikerEmail.text = liker.likerEmail

            val photoUrl = SecureChatActivity.sanitizeUrl(liker.likerPhotoUrl)
            if (photoUrl.isNotBlank()) {
                binding.ivLikerAvatarImage.visibility = View.VISIBLE
                binding.tvLikerAvatarInitial.visibility = View.GONE
                binding.ivLikerAvatarImage.load(photoUrl) {
                    crossfade(true)
                }
            } else {
                binding.ivLikerAvatarImage.visibility = View.GONE
                binding.tvLikerAvatarInitial.visibility = View.VISIBLE
                val initial = displayName.trim().firstOrNull()?.uppercaseChar() ?: 'U'
                binding.tvLikerAvatarInitial.text = initial.toString()
            }
        }
    }
}
