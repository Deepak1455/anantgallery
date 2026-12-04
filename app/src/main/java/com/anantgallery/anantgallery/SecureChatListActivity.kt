package com.anantgallery.anantgallery

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.anantgallery.anantgallery.databinding.ActivitySecureChatBinding
import com.anantgallery.anantgallery.databinding.ItemChatRequestBinding
import com.anantgallery.anantgallery.databinding.ItemChatRoomBinding
import com.anantgallery.anantgallery.databinding.ItemSearchUserBinding
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SecureChatListActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySecureChatBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val firestore by lazy { FirebaseFirestore.getInstance() }

    private var roomsListener: ListenerRegistration? = null
    private var requestsListener: ListenerRegistration? = null
    private lateinit var roomAdapter: RoomChatAdapter
    private lateinit var searchAdapter: RoomSearchAdapter
    private lateinit var requestAdapter: RequestAdapter

    private var activeTab: String = "chats" // "chats" or "requests"
    private var requestsSubTab: String = "received" // "received" or "sent"

    private val receivedRequests = ArrayList<ChatRequest>()
    private val sentRequests = ArrayList<ChatRequest>()
    private val requestStatusMap = ConcurrentHashMap<String, String>()
    private var cachedRawRooms: List<SecureChatRoom> = emptyList()

    private val userProfilesCache = HashMap<String, UserProfile>()
    private lateinit var smartNotificationHelper: SmartNotificationHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        super.onCreate(savedInstanceState)
        binding = ActivitySecureChatBinding.inflate(layoutInflater)
        setContentView(binding.root)

        smartNotificationHelper = SmartNotificationHelper(this)

        binding.layoutRoomsScreen.visibility = View.VISIBLE
        binding.layoutChatScreen.visibility = View.GONE

        setupInsets()
        setupUI()
        setupListeners()
    }

    private fun setupInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootSecureChat) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val density = resources.displayMetrics.density
            val safeTop = (systemBars.top + (10 * density).toInt()).coerceAtLeast((44 * density).toInt())
            val bottomInset = systemBars.bottom

            binding.rootSecureChat.setPadding(0, safeTop, 0, bottomInset)
            insets
        }
    }

    private fun setupUI() {
        roomAdapter = RoomChatAdapter(
            fetchProfileProvider = { email, cb -> fetchAndCacheUserProfile(email, cb) },
            presenceMapProvider = { presenceMap },
            onRoomClick = { room -> openChatRoom(room) },
            onRoomDeleteClick = { room -> confirmDeleteRoom(room) }
        )

        roomAdapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) {
                if (positionStart == 0) {
                    binding.rvChatRooms.smoothScrollToPosition(0)
                }
            }

            override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) {
                if (toPosition == 0) {
                    binding.rvChatRooms.smoothScrollToPosition(0)
                }
            }

            override fun onItemRangeChanged(positionStart: Int, itemCount: Int) {
                if (positionStart == 0) {
                    binding.rvChatRooms.smoothScrollToPosition(0)
                }
            }
        })

        binding.rvChatRooms.apply {
            layoutManager = LinearLayoutManager(this@SecureChatListActivity)
            adapter = roomAdapter
            setHasFixedSize(true)
        }

        requestAdapter = RequestAdapter(
            currentUid = currentUserUid(),
            onAccept = { request ->
                ChatConnectionManager.acceptChatRequest(request.id) { success, error ->
                    if (success) {
                        AnantPopupUI.showBanner(
                            activity = this,
                            message = "Chat Request Accepted",
                            iconRes = R.drawable.ic_check,
                            accentColorHex = "#10B981"
                        )
                    } else {
                        Toast.makeText(this, error ?: "Failed to accept request", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onDecline = { request ->
                ChatConnectionManager.declineChatRequest(request.id) { success, _ ->
                    if (success) {
                        AnantPopupUI.showBanner(
                            activity = this,
                            message = "Request Declined",
                            iconRes = R.drawable.ic_close,
                            accentColorHex = "#EF4444"
                        )
                    }
                }
            },
            onBlock = { request ->
                ChatConnectionManager.blockChatRequest(request.id) { success, _ ->
                    if (success) {
                        AnantPopupUI.showBanner(
                            activity = this,
                            message = "User Blocked",
                            iconRes = R.drawable.ic_close,
                            accentColorHex = "#EF4444"
                        )
                    }
                }
            },
            onCancel = { request ->
                ModernDialogHelper.showConfirmDialog(
                    context = this,
                    title = "Cancel Chat Request",
                    message = "Are you sure you want to cancel your chat request?",
                    iconRes = R.drawable.ic_close,
                    isDangerous = true,
                    confirmButtonText = "Cancel Request",
                    cancelButtonText = "Keep Waiting"
                ) {
                    ChatConnectionManager.cancelChatRequest(request.id) { success, _ ->
                        if (success) {
                            AnantPopupUI.showBanner(
                                activity = this,
                                message = "Chat Request Cancelled",
                                iconRes = R.drawable.ic_check
                            )
                        }
                    }
                }
            },
            onLikeToggle = { request, callback ->
                val targetUid = if (request.fromUid == currentUserUid()) request.toUid else request.fromUid
                ChatConnectionManager.toggleProfileLike(targetUid, currentUserUid()) { newLiked, newCount ->
                    callback(newLiked, newCount)
                }
            }
        )

        binding.rvChatRequests.apply {
            layoutManager = LinearLayoutManager(this@SecureChatListActivity)
            adapter = requestAdapter
            setHasFixedSize(true)
        }

        searchAdapter = RoomSearchAdapter { selectedUser ->
            binding.etFriendEmail.text?.clear()
            hideSearchSuggestions()
            startOrOpenChatWithUser(selectedUser)
        }
        binding.rvSearchSuggestions.apply {
            layoutManager = LinearLayoutManager(this@SecureChatListActivity)
            adapter = searchAdapter
        }
    }

    private fun setupListeners() {
        binding.btnHeaderBack.setOnClickListener {
            triggerHapticFeedback()
            finish()
        }

        binding.btnTabChats.setOnClickListener {
            triggerHapticFeedback()
            switchTab("chats")
        }

        binding.btnTabRequests.setOnClickListener {
            triggerHapticFeedback()
            switchTab("requests")
        }

        binding.btnSubTabReceived.setOnClickListener {
            triggerHapticFeedback()
            switchRequestsSubTab("received")
        }

        binding.btnSubTabSent.setOnClickListener {
            triggerHapticFeedback()
            switchRequestsSubTab("sent")
        }

        binding.btnStartChat.setOnClickListener {
            triggerHapticFeedback()
            val input = binding.etFriendEmail.text.toString().trim()
            if (input.isNotBlank()) {
                performUserSearch(input, isExplicitSubmit = true)
            } else {
                Toast.makeText(this, "Enter name or Gmail address", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnClearSearch.setOnClickListener {
            triggerHapticFeedback()
            binding.etFriendEmail.text?.clear()
            hideSearchSuggestions()
        }

        binding.etFriendEmail.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString()?.trim().orEmpty()
                if (query.isNotEmpty()) {
                    binding.btnClearSearch.visibility = View.VISIBLE
                } else {
                    binding.btnClearSearch.visibility = View.GONE
                }

                if (query.length >= 2) {
                    performUserSearch(query, isExplicitSubmit = false)
                } else {
                    hideSearchSuggestions()
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private val presenceTickerHandler = Handler(Looper.getMainLooper())
    private var presenceTickerRunnable: Runnable? = null

    private fun startPresenceTicker() {
        stopPresenceTicker()
        presenceTickerRunnable = object : Runnable {
            override fun run() {
                if (!isFinishing && !isDestroyed) {
                    roomAdapter.notifyDataSetChanged()
                    presenceTickerHandler.postDelayed(this, 30_000L)
                }
            }
        }
        presenceTickerHandler.post(presenceTickerRunnable!!)
    }

    private fun stopPresenceTicker() {
        presenceTickerRunnable?.let { presenceTickerHandler.removeCallbacks(it) }
        presenceTickerRunnable = null
    }

    override fun onStart() {
        super.onStart()
        AnantFirebaseMessagingService.syncFcmTokenNow()
    }

    private val typingCheckHandler = Handler(Looper.getMainLooper())
    private val typingCheckRunnable = object : Runnable {
        override fun run() {
            checkStaleTypingStates()
            typingCheckHandler.postDelayed(this, 2000L)
        }
    }

    private fun checkStaleTypingStates() {
        if (cachedRawRooms.isEmpty()) return
        var changed = false
        val now = System.currentTimeMillis()
        val updatedList = cachedRawRooms.map { room ->
            if (room.isOtherTyping && (now - room.lastTypingCheckTs > 5000L)) {
                changed = true
                room.copy().apply {
                    isOtherTyping = false
                    lastTypingCheckTs = now
                }
            } else {
                room
            }
        }
        if (changed) {
            cachedRawRooms = updatedList
            filterAndDisplayRooms(cachedRawRooms)
        }
    }

    override fun onResume() {
        super.onResume()
        SecureChatStateManager.activeChatId = null
        loadChatRooms()
        observeChatRequests()
        startPresenceTicker()
        typingCheckHandler.post(typingCheckRunnable)
    }

    override fun onPause() {
        super.onPause()
        typingCheckHandler.removeCallbacks(typingCheckRunnable)
        stopPresenceTicker()
        presenceListener?.remove()
        presenceListener = null
        roomsListener?.remove()
        roomsListener = null
        requestsListener?.remove()
        requestsListener = null
    }

    override fun onDestroy() {
        super.onDestroy()
        typingCheckHandler.removeCallbacks(typingCheckRunnable)
        stopPresenceTicker()
        presenceListener?.remove()
        roomsListener?.remove()
        requestsListener?.remove()
    }

    private fun switchTab(tab: String) {
        activeTab = tab
        if (tab == "chats") {
            binding.btnTabChats.setCardBackgroundColor(Color.parseColor("#10B981"))
            binding.tvTabChatsText.setTextColor(Color.parseColor("#FFFFFF"))
            binding.btnTabRequests.setCardBackgroundColor(Color.TRANSPARENT)
            binding.tvTabRequestsText.setTextColor(Color.parseColor("#94A3B8"))

            binding.cardRequestsSubFilter.visibility = View.GONE
            binding.rvChatRequests.visibility = View.GONE
            binding.tvEmptyRequests.visibility = View.GONE
            binding.rvChatRooms.visibility = View.VISIBLE
            filterAndDisplayRooms(cachedRawRooms)
        } else {
            binding.btnTabRequests.setCardBackgroundColor(Color.parseColor("#10B981"))
            binding.tvTabRequestsText.setTextColor(Color.parseColor("#FFFFFF"))
            binding.btnTabChats.setCardBackgroundColor(Color.TRANSPARENT)
            binding.tvTabChatsText.setTextColor(Color.parseColor("#94A3B8"))

            binding.rvChatRooms.visibility = View.GONE
            binding.tvEmptyRooms.visibility = View.GONE
            binding.cardRequestsSubFilter.visibility = View.VISIBLE
            updateRequestsUiForActiveSubTab()
        }
    }

    private fun switchRequestsSubTab(subTab: String) {
        requestsSubTab = subTab
        if (subTab == "received") {
            binding.btnSubTabReceived.setCardBackgroundColor(Color.parseColor("#10B981"))
            binding.tvSubTabReceivedText.setTextColor(Color.parseColor("#FFFFFF"))
            binding.btnSubTabSent.setCardBackgroundColor(Color.TRANSPARENT)
            binding.tvSubTabSentText.setTextColor(Color.parseColor("#94A3B8"))
        } else {
            binding.btnSubTabSent.setCardBackgroundColor(Color.parseColor("#10B981"))
            binding.tvSubTabSentText.setTextColor(Color.parseColor("#FFFFFF"))
            binding.btnSubTabReceived.setCardBackgroundColor(Color.TRANSPARENT)
            binding.tvSubTabReceivedText.setTextColor(Color.parseColor("#94A3B8"))
        }
        updateRequestsUiForActiveSubTab()
    }

    private fun observeChatRequests() {
        val myUid = currentUserUid()
        if (myUid.isBlank()) return

        requestsListener?.remove()
        requestsListener = firestore.collection("chat_requests")
            .whereArrayContains("participants", myUid)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener

                val allRequests = snapshot.documents.mapNotNull { doc ->
                    doc.safeToObject(ChatRequest::class.java)?.copy(id = doc.id)
                }

                requestStatusMap.clear()
                allRequests.forEach { req ->
                    requestStatusMap[req.id] = req.status
                }

                receivedRequests.clear()
                receivedRequests.addAll(
                    allRequests.filter { it.toUid == myUid && it.status == "pending" }
                        .sortedByDescending { it.createdAt }
                )

                sentRequests.clear()
                sentRequests.addAll(
                    allRequests.filter { it.fromUid == myUid && it.status == "pending" }
                        .sortedByDescending { it.createdAt }
                )

                val pendingReceivedCount = receivedRequests.size
                val pendingSentCount = sentRequests.size

                if (pendingReceivedCount > 0) {
                    binding.txtRequestsBadge.visibility = View.VISIBLE
                    binding.txtRequestsBadge.text = pendingReceivedCount.toString()
                    binding.tvTabRequestsText.text = "Requests ($pendingReceivedCount)"
                } else {
                    binding.txtRequestsBadge.visibility = View.GONE
                    binding.tvTabRequestsText.text = "Requests"
                }

                binding.tvSubTabReceivedText.text = "Received ($pendingReceivedCount)"
                binding.tvSubTabSentText.text = "My Requests ($pendingSentCount)"

                if (activeTab == "requests") {
                    updateRequestsUiForActiveSubTab()
                }

                filterAndDisplayRooms(cachedRawRooms)
            }
    }

    private fun updateRequestsUiForActiveSubTab() {
        if (requestsSubTab == "received") {
            requestAdapter.submitList(ArrayList(receivedRequests))
            if (receivedRequests.isEmpty()) {
                binding.tvEmptyRequests.text = "No pending incoming chat requests."
                binding.tvEmptyRequests.visibility = View.VISIBLE
                binding.rvChatRequests.visibility = View.GONE
            } else {
                binding.tvEmptyRequests.visibility = View.GONE
                binding.rvChatRequests.visibility = View.VISIBLE
            }
        } else {
            requestAdapter.submitList(ArrayList(sentRequests))
            if (sentRequests.isEmpty()) {
                binding.tvEmptyRequests.text = "No pending outgoing chat requests."
                binding.tvEmptyRequests.visibility = View.VISIBLE
                binding.rvChatRequests.visibility = View.GONE
            } else {
                binding.tvEmptyRequests.visibility = View.GONE
                binding.rvChatRequests.visibility = View.VISIBLE
            }
        }
    }

    private fun loadChatRooms() {
        val currentUser = auth.currentUser
        if (currentUser == null) {
            finish()
            return
        }

        val myUid = currentUser.uid
        val myEmail = (currentUser.email ?: "").lowercase(Locale.ROOT)

        roomsListener?.remove()

        roomsListener = firestore.collection("secure_chats")
            .whereArrayContains("participants", myUid)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) {
                    loadChatRoomsByEmailFallback(myEmail, myUid)
                    return@addSnapshotListener
                }

                val rooms = snapshot.documents.mapNotNull { doc ->
                    val room = doc.safeToObject(SecureChatRoom::class.java)?.copy(roomId = doc.id)
                    if (room != null) {
                        val rawMillis = doc.getSafeLong("lastUpdatedTimestamp")
                            ?: doc.getSafeLong("lastUpdatedMillis")
                            ?: doc.getSafeLong("updatedAtMillis")
                            ?: doc.getSafeLong("lastMessageTime")
                            ?: doc.getSafeLong("updatedAt")
                            ?: 0L

                        val finalMillis = if (rawMillis > 0L) rawMillis else room.updatedAt
                        room.lastUpdatedMillis = if (finalMillis > 0L) finalMillis else room.updatedAt

                        val fieldCount = doc.get("unreadCount_$myUid") ?: doc.get("unreadCount_$myEmail")
                        val mapCount = (doc.get("unreadCounts") as? Map<*, *>)?.get(myUid) ?: (doc.get("unreadCounts") as? Map<*, *>)?.get(myEmail)

                        val rawCount = when {
                            fieldCount != null -> parseToInt(fieldCount)
                            mapCount != null -> parseToInt(mapCount)
                            else -> 0
                        }

                        val lastSenderUid = room.lastSenderUid
                        val lastSenderEmail = room.lastSenderEmail
                        val isFromMe = (lastSenderUid == myUid) ||
                                (lastSenderEmail.isNotBlank() && lastSenderEmail.equals(myEmail, ignoreCase = true))

                        val finalCount = if (isFromMe || room.lastMessageSeen) 0 else rawCount.coerceAtLeast(0)
                        room.unreadCountForMe = finalCount

                        val typingStatusMap = doc.get("typingStatus") as? Map<String, Any> ?: emptyMap()
                        val typingTimestampsMap = doc.get("typingTimestamps") as? Map<String, Any> ?: emptyMap()

                        val otherUid = room.participants.firstOrNull { it != myUid }.orEmpty()
                        val isTypingVal = parseToBoolean(typingStatusMap[otherUid])
                        val tsVal = parseToLong(typingTimestampsMap[otherUid]) ?: 0L
                        val isOtherTypingActive = isTypingVal && (System.currentTimeMillis() - tsVal <= 5000L)

                        room.isOtherTyping = isOtherTypingActive
                        room.lastTypingCheckTs = tsVal
                        room
                    } else null
                }

                updateRoomsList(rooms)
            }
    }

    private fun loadChatRoomsByEmailFallback(myEmail: String, myUid: String) {
        if (myEmail.isBlank()) return
        roomsListener?.remove()
        roomsListener = firestore.collection("secure_chats")
            .whereArrayContains("participantEmails", myEmail)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener

                val rooms = snapshot.documents.mapNotNull { doc ->
                    val room = doc.safeToObject(SecureChatRoom::class.java)?.copy(roomId = doc.id)
                    if (room != null) {
                        val rawMillis = doc.getSafeLong("lastUpdatedTimestamp")
                            ?: doc.getSafeLong("lastUpdatedMillis")
                            ?: doc.getSafeLong("updatedAtMillis")
                            ?: doc.getSafeLong("lastMessageTime")
                            ?: doc.getSafeLong("updatedAt")
                            ?: 0L

                        val finalMillis = if (rawMillis > 0L) rawMillis else room.updatedAt
                        room.lastUpdatedMillis = if (finalMillis > 0L) finalMillis else room.updatedAt

                        val fieldCount = doc.get("unreadCount_$myUid") ?: doc.get("unreadCount_$myEmail")
                        val mapCount = (doc.get("unreadCounts") as? Map<*, *>)?.get(myUid) ?: (doc.get("unreadCounts") as? Map<*, *>)?.get(myEmail)

                        val rawCount = when {
                            fieldCount != null -> parseToInt(fieldCount)
                            mapCount != null -> parseToInt(mapCount)
                            else -> 0
                        }

                        val lastSenderUid = room.lastSenderUid
                        val lastSenderEmail = room.lastSenderEmail
                        val isFromMe = (lastSenderUid == myUid) ||
                                (lastSenderEmail.isNotBlank() && lastSenderEmail.equals(myEmail, ignoreCase = true))

                        val finalCount = if (isFromMe || room.lastMessageSeen) 0 else rawCount.coerceAtLeast(0)
                        room.unreadCountForMe = finalCount

                        val typingStatusMap = doc.get("typingStatus") as? Map<String, Any> ?: emptyMap()
                        val typingTimestampsMap = doc.get("typingTimestamps") as? Map<String, Any> ?: emptyMap()

                        val otherUid = room.participants.firstOrNull { it != myUid }.orEmpty()
                        val isTypingVal = parseToBoolean(typingStatusMap[otherUid])
                        val tsVal = parseToLong(typingTimestampsMap[otherUid]) ?: 0L
                        val isOtherTypingActive = isTypingVal && (System.currentTimeMillis() - tsVal <= 5000L)

                        room.isOtherTyping = isOtherTypingActive
                        room.lastTypingCheckTs = tsVal
                        room
                    } else null
                }

                updateRoomsList(rooms)
            }
    }

    private var presenceListener: ListenerRegistration? = null
    private val presenceMap = ConcurrentHashMap<String, UserPresenceInfo>()

    data class UserPresenceInfo(
        val isOnline: Boolean = false,
        val lastSeenMillis: Long = 0L
    )

    private fun observeParticipantsPresence(rooms: List<SecureChatRoom>) {
        val myUid = currentUserUid()
        val allOtherUids = rooms.flatMap { it.participants }
            .filter { it.isNotBlank() && it != myUid }
            .distinct()

        if (allOtherUids.isEmpty()) return

        presenceListener?.remove()
        val chunks = allOtherUids.chunked(10)
        chunks.firstOrNull()?.let { chunk ->
            presenceListener = firestore.collection("users")
                .whereIn(FieldPath.documentId(), chunk)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) return@addSnapshotListener
                    for (doc in snapshot.documents) {
                        val isOnline = parseToBoolean(doc.get("isOnline"))
                        val lastSeenMillis = doc.getSafeLong("lastSeenMillis") ?: 0L
                        presenceMap[doc.id] = UserPresenceInfo(isOnline, lastSeenMillis)
                    }
                    roomAdapter.notifyDataSetChanged()
                }
        }
    }

    private fun updateRoomsList(rooms: List<SecureChatRoom>) {
        cachedRawRooms = rooms
        filterAndDisplayRooms(rooms)
    }

    private fun filterAndDisplayRooms(rooms: List<SecureChatRoom>) {
        val filtered = rooms.filter { room ->
            val status = requestStatusMap[room.roomId]
            status == null || status == "accepted"
        }.sortedByDescending { it.lastUpdatedMillis }

        observeParticipantsPresence(filtered)

        if (activeTab == "chats") {
            if (filtered.isEmpty()) {
                binding.tvEmptyRooms.visibility = View.VISIBLE
                binding.rvChatRooms.visibility = View.GONE
            } else {
                binding.tvEmptyRooms.visibility = View.GONE
                binding.rvChatRooms.visibility = View.VISIBLE
            }
        }
        roomAdapter.submitList(filtered)
    }

    private fun openChatRoom(room: SecureChatRoom) {
        val myUid = currentUserUid()
        val myEmail = currentUserEmail()

        val otherUid = room.participants.firstOrNull { it != myUid }.orEmpty()
        val otherEmail = room.participantEmails.firstOrNull { !it.equals(myEmail, ignoreCase = true) }.orEmpty()
        val otherName = room.participantNames[otherUid] ?: SecureChatActivity.formatCleanName(otherEmail)
        val otherPhoto = room.participantPhotos[otherUid] ?: ""

        val intent = Intent(this, SecureChatRoomActivity::class.java).apply {
            putExtra(SecureChatRoomActivity.EXTRA_CHAT_ID, room.roomId)
            putExtra(SecureChatRoomActivity.EXTRA_OTHER_USER_UID, otherUid)
            putExtra(SecureChatRoomActivity.EXTRA_OTHER_USER_EMAIL, otherEmail)
            putExtra(SecureChatRoomActivity.EXTRA_OTHER_USER_NAME, otherName)
            putExtra(SecureChatRoomActivity.EXTRA_OTHER_USER_PHOTO, otherPhoto)
        }
        startActivity(intent)
    }

    private fun confirmDeleteRoom(room: SecureChatRoom) {
        val myUid = currentUserUid()
        val myEmail = currentUserEmail()
        val otherUid = room.participants.firstOrNull { it != myUid }.orEmpty()
        val otherEmail = room.participantEmails.firstOrNull { !it.equals(myEmail, ignoreCase = true) }.orEmpty()
        val otherName = room.participantNames[otherUid] ?: SecureChatActivity.formatCleanName(otherEmail)

        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "Delete Conversation",
            message = "Are you sure you want to permanently delete conversation with '$otherName'?",
            iconRes = R.drawable.ic_trash,
            isDangerous = true,
            confirmButtonText = "Delete Conversation",
            cancelButtonText = "Cancel"
        ) {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    firestore.collection("secure_chats")
                        .document(room.roomId)
                        .delete()
                        .await()

                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@SecureChatListActivity, "Conversation deleted", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Log.e("SecureChatList", "Failed to delete room: ${e.localizedMessage}")
                }
            }
        }
    }

    private fun performUserSearch(query: String, isExplicitSubmit: Boolean) {
        val cleanQuery = query.lowercase(Locale.ROOT)
        val myEmail = currentUserEmail()

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val snapshot = firestore.collection("users")
                    .get()
                    .await()

                val results = ArrayList<UserProfile>()
                for (doc in snapshot.documents) {
                    val email = doc.getString("email")?.lowercase(Locale.ROOT).orEmpty()
                    val name = doc.getString("displayName") ?: doc.getString("name") ?: ""
                    val uid = doc.getString("uid") ?: doc.id
                    val photoUrl = doc.getString("photoUrl") ?: ""

                    if (email.isBlank() || email == myEmail) continue

                    if (email.contains(cleanQuery) || name.lowercase(Locale.ROOT).contains(cleanQuery)) {
                        results.add(UserProfile(uid = uid, name = name, email = email, photoUrl = photoUrl))
                    }
                }

                val deduplicatedResults = results.distinctBy { it.email.lowercase(Locale.ROOT) }

                withContext(Dispatchers.Main) {
                    if (deduplicatedResults.isNotEmpty()) {
                        binding.cardSegmentedTabs.visibility = View.GONE
                        binding.cardRequestsSubFilter.visibility = View.GONE
                        binding.rvChatRooms.visibility = View.GONE
                        binding.rvChatRequests.visibility = View.GONE
                        binding.tvEmptyRooms.visibility = View.GONE
                        binding.tvEmptyRequests.visibility = View.GONE
                        binding.cardSearchSuggestions.visibility = View.VISIBLE
                        binding.btnClearSearch.visibility = View.VISIBLE
                        searchAdapter.submitList(deduplicatedResults)
                    } else if (isExplicitSubmit && cleanQuery.contains("@")) {
                        hideSearchSuggestions()
                        startOrOpenChatWithEmail(cleanQuery)
                    } else {
                        hideSearchSuggestions()
                    }
                }
            } catch (e: Exception) {
                Log.e("SecureChatList", "User search failed: ${e.localizedMessage}")
            }
        }
    }

    private fun hideSearchSuggestions() {
        binding.cardSearchSuggestions.visibility = View.GONE
        binding.btnClearSearch.visibility = View.GONE
        binding.cardSegmentedTabs.visibility = View.VISIBLE
        if (activeTab == "chats") {
            binding.rvChatRooms.visibility = View.VISIBLE
            filterAndDisplayRooms(cachedRawRooms)
        } else {
            binding.cardRequestsSubFilter.visibility = View.VISIBLE
            updateRequestsUiForActiveSubTab()
        }
        searchAdapter.submitList(emptyList())
    }

    private fun startOrOpenChatWithUser(user: UserProfile) {
        openUserPreviewForTarget(user)
    }

    private fun startOrOpenChatWithEmail(
        targetEmail: String,
        knownName: String? = null,
        knownPhoto: String? = null,
        knownUid: String? = null
    ) {
        val cleanEmail = targetEmail.lowercase(Locale.ROOT)
        val myEmail = currentUserEmail()

        if (cleanEmail == myEmail) {
            Toast.makeText(this, "You cannot chat with yourself", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                var targetUid = knownUid.orEmpty()
                var targetName = knownName.orEmpty()
                var targetPhoto = knownPhoto.orEmpty()
                var likesCount = 0L

                if (targetUid.isBlank() || targetName.isBlank() || targetPhoto.isBlank()) {
                    val snap = firestore.collection("users")
                        .whereEqualTo("email", cleanEmail)
                        .limit(1)
                        .get()
                        .await()

                    snap.documents.firstOrNull()?.let { doc ->
                        targetUid = doc.getString("uid") ?: doc.id
                        targetName = doc.getString("displayName") ?: doc.getString("name") ?: SecureChatActivity.formatCleanName(cleanEmail)
                        targetPhoto = doc.getString("photoUrl") ?: ""
                        likesCount = (doc.getSafeLong("chatLikesCount") ?: 0L).coerceAtLeast(0L)
                    }
                } else {
                    val userSnap = firestore.collection("users").document(targetUid).get().await()
                    likesCount = (userSnap.getSafeLong("chatLikesCount") ?: 0L).coerceAtLeast(0L)
                }

                if (targetUid.isBlank()) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@SecureChatListActivity, "User not found", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                val targetUser = UserProfile(
                    uid = targetUid,
                    name = targetName.ifBlank { SecureChatActivity.formatCleanName(cleanEmail) },
                    email = cleanEmail,
                    photoUrl = targetPhoto,
                    chatLikesCount = likesCount
                )

                withContext(Dispatchers.Main) {
                    openUserPreviewForTarget(targetUser)
                }
            } catch (e: Exception) {
                Log.e("SecureChatList", "Failed to resolve user profile: ${e.localizedMessage}")
            }
        }
    }

    private fun openUserPreviewForTarget(targetUser: UserProfile) {
        val myUid = currentUserUid()
        val myEmail = currentUserEmail()
        if (targetUser.uid.isBlank() || targetUser.uid == myUid || targetUser.email == myEmail) {
            Toast.makeText(this, "You cannot chat with yourself", Toast.LENGTH_SHORT).show()
            return
        }

        val myUserProfile = UserProfile(
            uid = myUid,
            name = currentUserName(),
            email = myEmail,
            photoUrl = currentUserPhotoUrl()
        )

        val roomId = ChatConnectionManager.getRoomId(myUid, targetUser.uid)

        ChatConnectionManager.getChatRequest(roomId) { req ->
            val status = req?.status ?: "none"
            val fromUid = req?.fromUid.orEmpty()

            AnantPopupUI.showUserPreviewDialog(
                activity = this,
                user = targetUser,
                currentUid = myUid,
                connectionStatus = status,
                requestFromUid = fromUid,
                onSendRequest = {
                    ChatConnectionManager.sendChatRequest(myUserProfile, targetUser) { success, error ->
                        if (success) {
                            AnantPopupUI.showBanner(
                                activity = this,
                                message = "Chat Request Sent to ${targetUser.name.ifBlank { targetUser.email }}",
                                iconRes = R.drawable.ic_shield_chat,
                                accentColorHex = "#10B981"
                            )
                        } else {
                            Toast.makeText(this, error ?: "Failed to send request", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onAcceptRequest = {
                    ChatConnectionManager.acceptChatRequest(roomId) { success, error ->
                        if (success) {
                            AnantPopupUI.showBanner(
                                activity = this,
                                message = "Chat Request Accepted",
                                iconRes = R.drawable.ic_check,
                                accentColorHex = "#10B981"
                            )
                            openChatRoomDirectly(
                                roomId = roomId,
                                otherEmail = targetUser.email,
                                otherName = targetUser.name,
                                otherUid = targetUser.uid,
                                otherPhotoUrl = targetUser.photoUrl
                            )
                        } else {
                            Toast.makeText(this, error ?: "Failed to accept request", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onDeclineRequest = {
                    ChatConnectionManager.declineChatRequest(roomId) { success, _ ->
                        if (success) {
                            AnantPopupUI.showBanner(
                                activity = this,
                                message = "Request Declined",
                                iconRes = R.drawable.ic_close,
                                accentColorHex = "#EF4444"
                            )
                        }
                    }
                },
                onCancelRequest = {
                    ModernDialogHelper.showConfirmDialog(
                        context = this,
                        title = "Cancel Chat Request",
                        message = "Are you sure you want to cancel your chat request to '${targetUser.name.ifBlank { targetUser.email }}'?",
                        iconRes = R.drawable.ic_close,
                        isDangerous = true,
                        confirmButtonText = "Cancel Request",
                        cancelButtonText = "Keep Waiting"
                    ) {
                        ChatConnectionManager.cancelChatRequest(roomId) { success, _ ->
                            if (success) {
                                AnantPopupUI.showBanner(
                                    activity = this,
                                    message = "Chat Request Cancelled",
                                    iconRes = R.drawable.ic_check
                                )
                            }
                        }
                    }
                },
                onOpenChat = {
                    openChatRoomDirectly(
                        roomId = roomId,
                        otherEmail = targetUser.email,
                        otherName = targetUser.name,
                        otherUid = targetUser.uid,
                        otherPhotoUrl = targetUser.photoUrl
                    )
                }
            )
        }
    }

    private fun openChatRoomDirectly(
        roomId: String,
        otherEmail: String,
        otherName: String,
        otherUid: String = "",
        otherPhotoUrl: String = ""
    ) {
        val intent = Intent(this, SecureChatRoomActivity::class.java).apply {
            putExtra(SecureChatRoomActivity.EXTRA_CHAT_ID, roomId)
            putExtra(SecureChatRoomActivity.EXTRA_OTHER_USER_UID, otherUid)
            putExtra(SecureChatRoomActivity.EXTRA_OTHER_USER_EMAIL, otherEmail)
            putExtra(SecureChatRoomActivity.EXTRA_OTHER_USER_NAME, otherName)
            putExtra(SecureChatRoomActivity.EXTRA_OTHER_USER_PHOTO, otherPhotoUrl)
        }
        startActivity(intent)
    }

    private fun fetchAndCacheUserProfile(email: String, onResult: (UserProfile) -> Unit) {
        val cleanEmail = email.lowercase(Locale.ROOT)
        val cached = userProfilesCache[cleanEmail]
        if (cached != null) {
            onResult(cached)
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val snap = firestore.collection("users")
                    .whereEqualTo("email", cleanEmail)
                    .limit(1)
                    .get()
                    .await()

                val doc = snap.documents.firstOrNull()
                val profile = if (doc != null) {
                    UserProfile(
                        uid = doc.getString("uid") ?: doc.id,
                        name = doc.getString("displayName") ?: doc.getString("name") ?: SecureChatActivity.formatCleanName(cleanEmail),
                        email = cleanEmail,
                        photoUrl = doc.getString("photoUrl") ?: ""
                    )
                } else {
                    UserProfile(name = SecureChatActivity.formatCleanName(cleanEmail), email = cleanEmail)
                }

                userProfilesCache[cleanEmail] = profile
                withContext(Dispatchers.Main) { onResult(profile) }
            } catch (_: Exception) {
                val fallback = UserProfile(name = SecureChatActivity.formatCleanName(cleanEmail), email = cleanEmail)
                withContext(Dispatchers.Main) { onResult(fallback) }
            }
        }
    }

    private fun triggerHapticFeedback() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as? Vibrator
            }

            if (vibrator != null && vibrator.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(35L, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(35L)
                }
            }
        } catch (_: Exception) {}
    }

    private fun currentUserUid(): String = auth.currentUser?.uid.orEmpty()
    private fun currentUserEmail(): String = auth.currentUser?.email?.lowercase(Locale.ROOT).orEmpty()
    private fun currentUserName(): String = auth.currentUser?.displayName.takeIf { !it.isNullOrBlank() } ?: SecureChatActivity.formatCleanName(currentUserEmail())
    private fun currentUserPhotoUrl(): String = auth.currentUser?.photoUrl?.toString().orEmpty()
}

class RoomChatAdapter(
    private val fetchProfileProvider: (String, (UserProfile) -> Unit) -> Unit,
    private val presenceMapProvider: () -> Map<String, SecureChatListActivity.UserPresenceInfo>,
    private val onRoomClick: (SecureChatRoom) -> Unit,
    private val onRoomDeleteClick: (SecureChatRoom) -> Unit
) : ListAdapter<SecureChatRoom, RoomChatAdapter.RoomViewHolder>(RoomDiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RoomViewHolder {
        val binding = ItemChatRoomBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return RoomViewHolder(binding)
    }

    override fun onBindViewHolder(holder: RoomViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onBindViewHolder(holder: RoomViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains("PAYLOAD_TYPING_STATE")) {
            holder.bindTypingState(getItem(position))
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun onViewRecycled(holder: RoomViewHolder) {
        super.onViewRecycled(holder)
        holder.stopTypingDotAnimations()
    }

    inner class RoomViewHolder(private val binding: ItemChatRoomBinding) :
        RecyclerView.ViewHolder(binding.root) {

        private var dotAnimators: List<ValueAnimator>? = null

        fun stopTypingDotAnimations() {
            dotAnimators?.forEach { it.cancel() }
            dotAnimators = null
            binding.dotListTyping1.translationY = 0f
            binding.dotListTyping2.translationY = 0f
            binding.dotListTyping3.translationY = 0f
            binding.dotListTyping1.alpha = 0.5f
            binding.dotListTyping2.alpha = 0.5f
            binding.dotListTyping3.alpha = 0.5f
        }

        fun startTypingDotAnimations() {
            stopTypingDotAnimations()
            val dots = listOf(binding.dotListTyping1, binding.dotListTyping2, binding.dotListTyping3)
            val animators = mutableListOf<ValueAnimator>()

            dots.forEachIndexed { index, dotView ->
                val animator = ValueAnimator.ofFloat(0f, -5f, 0f).apply {
                    duration = 550
                    startDelay = index * 140L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.RESTART
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener { anim ->
                        val translationY = anim.animatedValue as Float
                        dotView.translationY = translationY
                        val progress = Math.abs(translationY) / 5f
                        dotView.alpha = 0.35f + progress * 0.65f
                    }
                }
                animator.start()
                animators.add(animator)
            }
            dotAnimators = animators
        }

        fun bindTypingState(room: SecureChatRoom) {
            val isTyping = room.isOtherTyping
            if (isTyping) {
                binding.tvLastMessage.visibility = View.GONE
                binding.layoutInlineTyping.visibility = View.VISIBLE
                binding.cardRoomPresenceDot.visibility = View.VISIBLE
                binding.cardRoomPresenceDot.setCardBackgroundColor(Color.parseColor("#10B981"))
                startTypingDotAnimations()
            } else {
                binding.layoutInlineTyping.visibility = View.GONE
                binding.tvLastMessage.visibility = View.VISIBLE
                stopTypingDotAnimations()
            }
        }

        fun bind(room: SecureChatRoom) {
            val myUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
            val myEmail = FirebaseAuth.getInstance().currentUser?.email?.lowercase(Locale.ROOT).orEmpty()

            val otherUid = room.participants.firstOrNull { it != myUid }.orEmpty()
            val otherEmail = room.participantEmails.firstOrNull { !it.equals(myEmail, ignoreCase = true) }.orEmpty()

            val storedName = room.participantNames[otherUid]
            val cleanName = storedName ?: SecureChatActivity.formatCleanName(otherEmail)

            val presenceMap = presenceMapProvider()
            val presence = presenceMap[otherUid]
            val isOnline = presence?.isOnline ?: false
            val lastSeenMillis = presence?.lastSeenMillis ?: 0L

            val isActiveNow = SecurePresenceManager.isUserActiveNow(isOnline, lastSeenMillis)

            if (isActiveNow) {
                binding.cardRoomPresenceDot.visibility = View.VISIBLE
                binding.cardRoomPresenceDot.setCardBackgroundColor(Color.parseColor("#10B981"))
                binding.cardAvatar.strokeColor = Color.parseColor("#10B981")
                binding.tvParticipantEmail.text = "Active now"
                binding.tvParticipantEmail.setTextColor(Color.parseColor("#10B981"))
                binding.tvParticipantEmail.setTypeface(null, Typeface.BOLD)
            } else {
                binding.cardRoomPresenceDot.visibility = if (lastSeenMillis > 0L) View.VISIBLE else View.GONE
                binding.cardRoomPresenceDot.setCardBackgroundColor(Color.parseColor("#64748B"))
                binding.cardAvatar.strokeColor = Color.parseColor("#475569")
                binding.tvParticipantEmail.text = if (lastSeenMillis > 0L) {
                    SecurePresenceManager.formatLastActive(lastSeenMillis)
                } else {
                    otherEmail
                }
                binding.tvParticipantEmail.setTextColor(Color.parseColor("#94A3B8"))
                binding.tvParticipantEmail.setTypeface(null, Typeface.NORMAL)
            }

            binding.tvParticipantName.text = cleanName

            val isFromMe = (room.lastSenderUid == myUid) ||
                    (room.lastSenderEmail.isNotBlank() && room.lastSenderEmail.equals(myEmail, ignoreCase = true))

            val tickSymbol = if (isFromMe) {
                if (room.lastMessageSeen) "✓✓ " else "✓ "
            } else ""

            val prefixText = if (isFromMe) "You: " else ""

            val isPhotoMsg = room.lastMessage.contains("Photo", ignoreCase = true) || room.lastMessage.contains("📷")
            val messageContent = if (isPhotoMsg) {
                "📷 Photo"
            } else if (room.lastMessage.isNotBlank()) {
                room.lastMessage
            } else {
                "Protected Conversation"
            }

            val unreadCount = room.unreadCountForMe

            val formattedMessage = "$prefixText$tickSymbol$messageContent"
            binding.tvLastMessage.text = formattedMessage
            if (isFromMe && room.lastMessageSeen) {
                binding.tvLastMessage.setTextColor(Color.parseColor("#34D399"))
            } else if (isFromMe) {
                binding.tvLastMessage.setTextColor(Color.parseColor("#94A3B8"))
            } else if (unreadCount > 0) {
                binding.tvLastMessage.setTextColor(Color.parseColor("#10B981"))
            } else {
                binding.tvLastMessage.setTextColor(Color.parseColor("#94A3B8"))
            }

            // Time String
            if (room.lastUpdatedMillis > 0) {
                binding.tvTime.text = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(room.lastUpdatedMillis))
            } else if (room.updatedAt > 0) {
                binding.tvTime.text = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(room.updatedAt))
            } else {
                binding.tvTime.text = ""
            }

            if (unreadCount > 0) {
                binding.txtRoomUnreadBadge.visibility = View.VISIBLE
                binding.txtRoomUnreadBadge.text = if (unreadCount > 99) "99+" else if (unreadCount > 9) "9+" else unreadCount.toString()
            } else {
                binding.txtRoomUnreadBadge.visibility = View.GONE
            }

            // Avatar Rendering
            val storedPhoto = room.participantPhotos[otherUid]
            if (!storedPhoto.isNullOrBlank()) {
                binding.ivAvatarImage.visibility = View.VISIBLE
                binding.tvAvatarInitial.visibility = View.GONE
                binding.ivAvatarImage.load(SecureChatActivity.sanitizeUrl(storedPhoto)) {
                    crossfade(true)
                    placeholder(R.drawable.ic_account)
                    error(R.drawable.ic_account)
                }
            } else if (otherEmail.isNotBlank()) {
                fetchProfileProvider(otherEmail) { profile ->
                    if (profile.photoUrl.isNotBlank()) {
                        binding.ivAvatarImage.visibility = View.VISIBLE
                        binding.tvAvatarInitial.visibility = View.GONE
                        binding.ivAvatarImage.load(SecureChatActivity.sanitizeUrl(profile.photoUrl)) {
                            crossfade(true)
                            placeholder(R.drawable.ic_account)
                        }
                    } else {
                        binding.ivAvatarImage.visibility = View.GONE
                        binding.tvAvatarInitial.visibility = View.VISIBLE
                        binding.tvAvatarInitial.text = cleanName.take(1).uppercase(Locale.ROOT)
                    }
                }
            } else {
                binding.ivAvatarImage.visibility = View.GONE
                binding.tvAvatarInitial.visibility = View.VISIBLE
                binding.tvAvatarInitial.text = cleanName.take(1).uppercase(Locale.ROOT)
            }

            binding.root.setOnClickListener { onRoomClick(room) }
            binding.btnDeleteRoom.setOnClickListener { onRoomDeleteClick(room) }

            bindTypingState(room)
        }
    }
}

// User Search Suggestions Adapter
class RoomSearchAdapter(
    private val onUserSelected: (UserProfile) -> Unit
) : RecyclerView.Adapter<RoomSearchAdapter.SearchViewHolder>() {

    private val users = ArrayList<UserProfile>()

    @SuppressLint("NotifyDataSetChanged")
    fun submitList(newList: List<UserProfile>) {
        users.clear()
        users.addAll(newList)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SearchViewHolder {
        val binding = ItemSearchUserBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return SearchViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SearchViewHolder, position: Int) {
        holder.bind(users[position])
    }

    override fun getItemCount(): Int = users.size

    inner class SearchViewHolder(private val binding: ItemSearchUserBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(user: UserProfile) {
            val myUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
            val cleanName = user.name.ifBlank { SecureChatActivity.formatCleanName(user.email) }
            binding.tvSearchUserName.text = cleanName
            binding.tvSearchUserEmail.text = user.email

            // Avatar
            val photo = SecureChatActivity.sanitizeUrl(user.photoUrl)
            if (photo.isNotBlank()) {
                binding.ivSearchAvatarImage.visibility = View.VISIBLE
                binding.tvSearchAvatarInitial.visibility = View.GONE
                binding.ivSearchAvatarImage.load(photo) {
                    crossfade(true)
                    placeholder(R.drawable.ic_account)
                }
            } else {
                binding.ivSearchAvatarImage.visibility = View.GONE
                binding.tvSearchAvatarInitial.visibility = View.VISIBLE
                binding.tvSearchAvatarInitial.text = cleanName.take(1).uppercase(Locale.ROOT)
            }

            // Likes Count
            ChatLikesAndRoomSync.observeUserLikes(user.uid, myUid) { count, _, _ ->
                binding.tvSearchLikesCount.text = count.toString()
            }

            binding.root.setOnClickListener { onUserSelected(user) }
            binding.btnSearchStatusPill.setOnClickListener { onUserSelected(user) }
        }
    }
}

// Chat Requests Adapter (Incoming & Outgoing Requests)
class RequestAdapter(
    private val currentUid: String,
    private val onAccept: (ChatRequest) -> Unit,
    private val onDecline: (ChatRequest) -> Unit,
    private val onBlock: (ChatRequest) -> Unit,
    private val onCancel: (ChatRequest) -> Unit,
    private val onLikeToggle: (ChatRequest, (Boolean, Long) -> Unit) -> Unit
) : ListAdapter<ChatRequest, RequestAdapter.RequestViewHolder>(RequestDiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RequestViewHolder {
        val binding = ItemChatRequestBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return RequestViewHolder(binding)
    }

    override fun onBindViewHolder(holder: RequestViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class RequestViewHolder(private val binding: ItemChatRequestBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(request: ChatRequest) {
            val isOutgoing = (request.fromUid == currentUid)

            val targetUid = if (isOutgoing) request.toUid else request.fromUid
            val targetName = if (isOutgoing) {
                request.toName.ifBlank { SecureChatActivity.formatCleanName(request.toEmail) }
            } else {
                request.fromName.ifBlank { SecureChatActivity.formatCleanName(request.fromEmail) }
            }
            val targetEmail = if (isOutgoing) request.toEmail else request.fromEmail
            val targetPhoto = if (isOutgoing) request.toPhotoUrl else request.fromPhotoUrl

            binding.tvRequesterName.text = targetName
            binding.tvRequesterEmail.text = targetEmail

            if (isOutgoing) {
                binding.tvRequestSubtitle.text = "Waiting for approval"
                binding.tvRequestSubtitle.setTextColor(Color.parseColor("#F59E0B"))

                binding.btnAcceptRequest.visibility = View.GONE
                binding.btnBlockRequest.visibility = View.GONE
                binding.btnDeclineRequest.visibility = View.VISIBLE
                binding.btnDeclineRequest.text = "Cancel Request"
                binding.btnDeclineRequest.strokeColor = ColorStateList.valueOf(Color.parseColor("#475569"))
                binding.btnDeclineRequest.setTextColor(Color.parseColor("#94A3B8"))
                binding.btnDeclineRequest.setOnClickListener { onCancel(request) }
            } else {
                binding.tvRequestSubtitle.text = "Wants to chat with you"
                binding.tvRequestSubtitle.setTextColor(Color.parseColor("#10B981"))

                binding.btnAcceptRequest.visibility = View.VISIBLE
                binding.btnAcceptRequest.text = "Accept"
                binding.btnAcceptRequest.setOnClickListener { onAccept(request) }

                binding.btnDeclineRequest.visibility = View.VISIBLE
                binding.btnDeclineRequest.text = "Decline"
                binding.btnDeclineRequest.strokeColor = ColorStateList.valueOf(Color.parseColor("#EF4444"))
                binding.btnDeclineRequest.setTextColor(Color.parseColor("#EF4444"))
                binding.btnDeclineRequest.setOnClickListener { onDecline(request) }

                binding.btnBlockRequest.visibility = View.VISIBLE
                binding.btnBlockRequest.setOnClickListener { onBlock(request) }
            }

            // Avatar Rendering
            val cleanPhoto = SecureChatActivity.sanitizeUrl(targetPhoto)
            if (cleanPhoto.isNotBlank()) {
                binding.ivRequesterAvatarImage.visibility = View.VISIBLE
                binding.tvRequesterAvatarInitial.visibility = View.GONE
                binding.ivRequesterAvatarImage.load(cleanPhoto) {
                    crossfade(true)
                }
            } else {
                binding.ivRequesterAvatarImage.visibility = View.GONE
                binding.tvRequesterAvatarInitial.visibility = View.VISIBLE
                val initial = targetName.trim().firstOrNull()?.uppercaseChar() ?: 'U'
                binding.tvRequesterAvatarInitial.text = initial.toString()
            }

            // Likes Counter & Heart State
            ChatConnectionManager.getChatLikesCount(targetUid) { count ->
                binding.tvLikesCount.text = count.toString()
            }

            ChatConnectionManager.checkIsProfileLiked(targetUid, currentUid) { isLiked ->
                binding.ivHeartIcon.setColorFilter(Color.parseColor(if (isLiked) "#EF4444" else "#94A3B8"))
            }

            binding.btnLikeRequester.setOnClickListener {
                binding.ivHeartIcon.animate().scaleX(1.3f).scaleY(1.3f).setDuration(120)
                    .setInterpolator(OvershootInterpolator(1.3f))
                    .withEndAction {
                        binding.ivHeartIcon.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start()
                    }.start()

                onLikeToggle(request) { newLiked, newCount ->
                    binding.tvLikesCount.text = newCount.toString()
                    binding.ivHeartIcon.setColorFilter(Color.parseColor(if (newLiked) "#EF4444" else "#94A3B8"))
                }
            }
        }
    }
}
