package com.anantgallery.anantgallery

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.annotation.Keep
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import coil.Coil
import coil.request.ImageRequest
import coil.transform.CircleCropTransformation
import com.anantgallery.anantgallery.notifications.ActiveChatState
import com.anantgallery.anantgallery.notifications.NotificationActionReceiver
import com.anantgallery.anantgallery.notifications.SmartNotificationManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Production Notification Helper for Anant Secure Chat v3.
 * Manages High-Priority MessagingStyle Push Notifications, Coil Avatar Loading,
 * Group Summary logic (only active when >= 2 distinct chats exist), and Thread-Safe Stacking.
 */
@Keep
object AnantNotificationHelper {

    const val CHANNEL_ID = "anant_cloud_backup"
    const val CHANNEL_NAME = "Cloud Backup & Uploads"
    const val NOTIFICATION_ID_PROGRESS = 9001
    const val NOTIFICATION_ID_COMPLETE = 9002

    const val CHAT_CHANNEL_ID = "anant_secure_chat_v3"
    const val CHAT_CHANNEL_NAME = "Anant Secure Chat Messages"
    const val CHAT_QUIET_CHANNEL_ID = "anant_secure_chat_quiet_v3"
    const val CHAT_QUIET_CHANNEL_NAME = "Anant Secure Chat (Quiet)"
    const val SUMMARY_NOTIFICATION_ID = 9999

    const val PREFS_NAME = "anant_notif_prefs"
    const val KEY_PRIVACY_MODE = "pref_privacy_mode"
    const val KEY_QUIET_HOURS_ENABLED = "pref_quiet_hours_enabled"
    const val KEY_QUIET_START_HOUR = "pref_quiet_start_hour"
    const val KEY_QUIET_END_HOUR = "pref_quiet_end_hour"
    const val KEY_IN_APP_BANNER_ENABLED = "pref_in_app_banner_enabled"
    const val KEY_MUTED_CHAT_IDS = "pref_muted_chat_ids"

    const val EXTRA_CHAT_ID = "EXTRA_CHAT_ID"
    const val EXTRA_OTHER_USER_EMAIL = "EXTRA_OTHER_USER_EMAIL"
    const val EXTRA_OTHER_USER_NAME = "EXTRA_OTHER_USER_NAME"
    const val EXTRA_OTHER_USER_UID = "EXTRA_OTHER_USER_UID"
    const val EXTRA_OTHER_USER_PHOTO = "EXTRA_OTHER_USER_PHOTO"

    const val ACTION_INLINE_REPLY = "com.anantgallery.anantgallery.ACTION_INLINE_REPLY"
    const val ACTION_MARK_AS_READ = "com.anantgallery.anantgallery.ACTION_MARK_AS_READ"
    const val KEY_TEXT_REPLY = "key_text_reply"

    fun isPrivacyModeEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_PRIVACY_MODE, false)
    }

    fun isInAppBannerEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_IN_APP_BANNER_ENABLED, true)
    }

    fun isQuietHoursActive(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_QUIET_HOURS_ENABLED, false)
        if (!enabled) return false

        val startHour = prefs.getInt(KEY_QUIET_START_HOUR, 23)
        val endHour = prefs.getInt(KEY_QUIET_END_HOUR, 7)

        val currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (startHour > endHour) {
            currentHour >= startHour || currentHour < endHour
        } else {
            currentHour in startHour until endHour
        }
    }

    fun isChatMuted(context: Context, roomId: String): Boolean {
        if (roomId.isBlank()) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mutedSet = prefs.getStringSet(KEY_MUTED_CHAT_IDS, emptySet()) ?: emptySet()
        return mutedSet.contains(roomId)
    }

    fun setChatMuted(context: Context, roomId: String, isMuted: Boolean) {
        if (roomId.isBlank()) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mutedSet = (prefs.getStringSet(KEY_MUTED_CHAT_IDS, emptySet()) ?: emptySet()).toMutableSet()
        if (isMuted) {
            mutedSet.add(roomId)
        } else {
            mutedSet.remove(roomId)
        }
        prefs.edit().putStringSet(KEY_MUTED_CHAT_IDS, mutedSet).apply()
        SmartNotificationManager.syncNotificationPreferencesToBackend(context)
    }

    data class NotificationMessageItem(
        val text: String,
        val timestamp: Long = System.currentTimeMillis(),
        val senderPerson: Person? = null,
        val isSelf: Boolean = false
    )

    private val chatMessageBufferMap = ConcurrentHashMap<String, MutableList<NotificationMessageItem>>()
    private val processedMessageIds = ConcurrentHashMap<String, Long>()
    private val lastProcessedMsgIdPerChat = ConcurrentHashMap<String, String>()
    private val lastAlertSoundTimeByChat = ConcurrentHashMap<String, Long>()

    fun clearNotificationBuffer(roomId: String, context: Context? = null) {
        if (roomId.isBlank()) return
        chatMessageBufferMap.remove(roomId)
        lastAlertSoundTimeByChat.remove(roomId)
        if (context != null) {
            AnantFirebaseMessagingService.clearChatNotification(context, roomId)
        }
    }

    fun clearAllBuffers(context: Context? = null) {
        chatMessageBufferMap.clear()
        processedMessageIds.clear()
        lastProcessedMsgIdPerChat.clear()
        lastAlertSoundTimeByChat.clear()
        if (context != null) {
            try {
                SecureChatStateManager.clearAllActiveUnreadChats(context)
                NotificationManagerCompat.from(context).cancel(SUMMARY_NOTIFICATION_ID)
            } catch (_: Exception) {}
        }
    }

    fun isMessageAlreadyProcessed(messageId: String): Boolean {
        if (messageId.isBlank()) return false
        val now = System.currentTimeMillis()
        if (processedMessageIds.size > 500) {
            processedMessageIds.entries.removeIf { now - it.value > 600000L }
        }
        val existing = processedMessageIds.putIfAbsent(messageId, now)
        return existing != null
    }

    fun shouldIgnoreRoomUpdate(roomId: String, lastMessageId: String, lastSenderUid: String, currentUid: String): Boolean {
        if (lastMessageId.isBlank()) return true
        if (lastSenderUid.isNotBlank() && lastSenderUid == currentUid) return true
        val prevMsgId = lastProcessedMsgIdPerChat[roomId]
        if (prevMsgId == lastMessageId) return true
        lastProcessedMsgIdPerChat[roomId] = lastMessageId
        return false
    }

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val importance = NotificationManager.IMPORTANCE_DEFAULT
            val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, importance).apply {
                description = "Real-time notifications for photo backup and cloud uploads"
                setShowBadge(true)
            }
            val notificationManager = context.getSystemService(NotificationManager::class.java)
            notificationManager?.createNotificationChannel(channel)
        }
    }

    fun createChatNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = context.getSystemService(NotificationManager::class.java)
            try {
                notificationManager?.deleteNotificationChannel("anant_secure_chat_channel")
                notificationManager?.deleteNotificationChannel("anant_secure_chat_v2")
            } catch (_: Exception) {}

            // 1. High-Priority Alert Channel
            val highChannel = NotificationChannel(CHAT_CHANNEL_ID, CHAT_CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Real-time high priority notifications for incoming secure chat messages and photos"
                setShowBadge(true)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 250, 150, 250)
                enableLights(true)
                lightColor = Color.parseColor("#10B981")
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), audioAttributes)
            }
            notificationManager?.createNotificationChannel(highChannel)

            // 2. Quiet Hours & Muted Chats Channel
            val quietChannel = NotificationChannel(CHAT_QUIET_CHANNEL_ID, CHAT_QUIET_CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW).apply {
                description = "Silent alerts for quiet hours and muted secure chats"
                setShowBadge(true)
                enableVibration(false)
                vibrationPattern = null
                enableLights(false)
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            notificationManager?.createNotificationChannel(quietChannel)
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun sanitizeCleanText(text: String): String {
        return text.replace(Regex("[\\p{So}\\p{Cn}]"), "").trim()
    }

    fun createCircularInitialsBitmap(nameOrEmail: String, sizePx: Int = 128): Bitmap {
        val initial = nameOrEmail.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "A"
        val colors = intArrayOf(
            Color.parseColor("#10B981"),
            Color.parseColor("#6D28D9"),
            Color.parseColor("#06B6D4"),
            Color.parseColor("#F59E0B"),
            Color.parseColor("#F43F5E"),
            Color.parseColor("#8B5CF6")
        )
        val colorIndex = Math.abs(nameOrEmail.lowercase(Locale.ROOT).hashCode()) % colors.size
        val bgColor = colors[colorIndex]

        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bgColor
            style = Paint.Style.FILL
        }
        val radius = sizePx / 2f
        canvas.drawCircle(radius, radius, radius, bgPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = sizePx * 0.45f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }

        val bounds = Rect()
        textPaint.getTextBounds(initial, 0, initial.length, bounds)
        val y = radius + (bounds.height() / 2f) - bounds.bottom

        canvas.drawText(initial, radius, y, textPaint)
        return bitmap
    }

    fun cacheUserPhotoUrl(context: Context, photoUrl: String) {
        if (photoUrl.isBlank()) return
        val sanitized = if (photoUrl.startsWith("/api/")) "https://anant-gallery.vercel.app$photoUrl" else photoUrl
        val prefs = context.applicationContext.getSharedPreferences("anant_user_profile", Context.MODE_PRIVATE)
        prefs.edit().putString("user_photo_url", sanitized).apply()
    }

    fun getCachedUserPhotoUrl(context: Context?): String {
        val userPhoto = FirebaseAuth.getInstance().currentUser?.photoUrl?.toString().orEmpty()
        if (userPhoto.isNotBlank()) {
            return if (userPhoto.startsWith("/api/")) "https://anant-gallery.vercel.app$userPhoto" else userPhoto
        }
        if (context != null) {
            val prefs = context.applicationContext.getSharedPreferences("anant_user_profile", Context.MODE_PRIVATE)
            return prefs.getString("user_photo_url", "").orEmpty()
        }
        return ""
    }

    fun createCircularBitmap(source: Bitmap): Bitmap {
        val size = Math.min(source.width, source.height)
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = Rect(0, 0, size, size)
        val rectF = RectF(rect)

        canvas.drawARGB(0, 0, 0, 0)
        canvas.drawRoundRect(rectF, size / 2f, size / 2f, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(source, null, rect, paint)
        return output
    }

    suspend fun getSenderProfileBitmap(
        context: Context,
        photoUrl: String,
        senderUid: String,
        senderName: String,
        senderEmail: String
    ): Bitmap = withContext(Dispatchers.IO) {
        var finalUrl = photoUrl.trim()

        if (finalUrl.startsWith("/api/")) {
            finalUrl = "https://anant-gallery.vercel.app$finalUrl"
        } else if (finalUrl.startsWith("api/")) {
            finalUrl = "https://anant-gallery.vercel.app/$finalUrl"
        }

        if (finalUrl.isBlank() && senderUid.isNotBlank()) {
            try {
                withTimeoutOrNull(1000L) {
                    val doc = FirebaseFirestore.getInstance()
                        .collection("users")
                        .document(senderUid)
                        .get()
                        .await()
                    val fetched = doc.getString("photoUrl")
                    if (!fetched.isNullOrBlank()) {
                        finalUrl = fetched
                    }
                }
            } catch (_: Exception) {}
        }

        if (finalUrl.startsWith("/api/")) {
            finalUrl = "https://anant-gallery.vercel.app$finalUrl"
        } else if (finalUrl.startsWith("api/")) {
            finalUrl = "https://anant-gallery.vercel.app/$finalUrl"
        }

        val sanitizedUrl = SecureChatActivity.sanitizeUrl(finalUrl)

        if (sanitizedUrl.isNotBlank()) {
            try {
                val bitmap = withTimeoutOrNull(4000L) {
                    val imageLoader = Coil.imageLoader(context)
                    val request = ImageRequest.Builder(context)
                        .data(sanitizedUrl)
                        .transformations(CircleCropTransformation())
                        .allowHardware(false)
                        .size(192, 192)
                        .build()
                    val drawable = imageLoader.execute(request).drawable
                    (drawable as? BitmapDrawable)?.bitmap
                }
                if (bitmap != null) {
                    return@withContext createCircularBitmap(bitmap)
                }
            } catch (_: Exception) {}
        }

        createCircularBitmap(createCircularInitialsBitmap(senderName.ifBlank { senderEmail }, 192))
    }

    fun updateGroupSummaryNotification(context: Context) {
        try {
            createChatNotificationChannel(context)
            if (!hasNotificationPermission(context)) return

            val activeChatIds = SecureChatStateManager.getActiveUnreadChatIds(context)
            if (activeChatIds.size >= 2) {
                val summaryNotification = NotificationCompat.Builder(context, CHAT_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_anant)
                    .setColor(Color.parseColor("#10B981"))
                    .setStyle(NotificationCompat.InboxStyle().setSummaryText("${activeChatIds.size} active chats"))
                    .setGroup("com.anantgallery.SECURE_CHAT_GROUP")
                    .setGroupSummary(true)
                    .setAutoCancel(true)
                    .build()

                try {
                    if (hasNotificationPermission(context)) {
                        NotificationManagerCompat.from(context).notify(SUMMARY_NOTIFICATION_ID, summaryNotification)
                    }
                } catch (_: SecurityException) {
                } catch (_: Exception) {}
            } else {
                try {
                    NotificationManagerCompat.from(context).cancel(SUMMARY_NOTIFICATION_ID)
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }

    suspend fun showSecureChatNotificationAsync(
        context: Context,
        roomId: String,
        senderName: String,
        senderEmail: String,
        senderPhotoUrl: String,
        messageText: String,
        isPhotoMessage: Boolean = false,
        messageId: String = "",
        senderUid: String = "",
        type: String = "chat_message"
    ) = withContext(Dispatchers.IO) {
        try {
            if (messageId.isNotBlank() && isMessageAlreadyProcessed(messageId)) {
                return@withContext
            }

            if (ActiveChatState.isViewingChat(roomId, senderUid)) {
                return@withContext
            }

            createChatNotificationChannel(context)
            if (!hasNotificationPermission(context)) return@withContext

            val cleanSenderName = sanitizeCleanText(senderName.ifBlank { SecureChatActivity.formatCleanName(senderEmail) })
            val cleanEmail = senderEmail.lowercase(Locale.ROOT)

            val isQuiet = isQuietHoursActive(context) || isChatMuted(context, roomId)
            val activeChannelId = if (isQuiet) CHAT_QUIET_CHANNEL_ID else CHAT_CHANNEL_ID
            val isPrivacy = isPrivacyModeEnabled(context)

            val bodyText = when {
                isPrivacy || AppLockManager.isAppLocked -> "New encrypted message"
                type == "chat_request" -> "$cleanSenderName sent you a secure chat request"
                type == "request_accepted" -> "$cleanSenderName accepted your chat request"
                isPhotoMessage || messageText.contains("Photo", ignoreCase = true) -> "Sent a view-limit protected photo"
                else -> sanitizeCleanText(messageText.ifBlank { "New secure message" })
            }

            val senderBitmap = getSenderProfileBitmap(context, senderPhotoUrl, senderUid, senderName, senderEmail)
            val senderIcon = IconCompat.createWithBitmap(senderBitmap)

            val senderPerson = Person.Builder()
                .setName(cleanSenderName)
                .setIcon(senderIcon)
                .setKey(senderUid.ifBlank { cleanEmail })
                .build()

            val currentAuthUser = FirebaseAuth.getInstance().currentUser
            val myUid = currentAuthUser?.uid ?: "my_uid"
            val userPerson = Person.Builder()
                .setName("You")
                .setKey(myUid)
                .build()

            // Persist per-chat message in SharedPreferences & fetch complete unread stack
            val unreadItems = SecureChatStateManager.pushUnreadMessage(
                context = context,
                chatId = roomId,
                senderName = cleanSenderName,
                text = bodyText,
                timestamp = System.currentTimeMillis(),
                messageId = messageId
            )

            val style = NotificationCompat.MessagingStyle(userPerson)
                .setConversationTitle(cleanSenderName)
                .setGroupConversation(false)

            for (item in unreadItems) {
                val itemPerson = Person.Builder()
                    .setName(item.senderName)
                    .setIcon(senderIcon)
                    .setKey(senderUid.ifBlank { cleanEmail })
                    .build()
                style.addMessage(item.text, item.timestamp, itemPerson)
            }

            val targetClass = when {
                AppLockManager.isAppLocked -> AppLockActivity::class.java
                type == "chat_request" -> SecureChatListActivity::class.java
                else -> SecureChatRoomActivity::class.java
            }

            val intent = Intent(context, targetClass).apply {
                putExtra(EXTRA_CHAT_ID, roomId)
                putExtra("OPEN_ROOM_ID", roomId)
                putExtra(EXTRA_OTHER_USER_EMAIL, cleanEmail)
                putExtra(EXTRA_OTHER_USER_NAME, cleanSenderName)
                putExtra(EXTRA_OTHER_USER_PHOTO, senderPhotoUrl)
                putExtra(EXTRA_OTHER_USER_UID, senderUid)
                if (type == "chat_request") {
                    putExtra("OPEN_TAB", "REQUESTS")
                }
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            }

            val notificationId = roomId.hashCode()

            val pendingIntent = PendingIntent.getActivity(
                context,
                notificationId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val dismissIntent = Intent(context, NotificationDismissReceiver::class.java).apply {
                putExtra(EXTRA_CHAT_ID, roomId)
                putExtra("OPEN_ROOM_ID", roomId)
            }
            val dismissPendingIntent = PendingIntent.getBroadcast(
                context,
                notificationId,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val shortcutId = "chat_${roomId}"
            try {
                val shortcutIntent = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    putExtra("open_secure_chat", true)
                    putExtra("OPEN_ROOM_ID", roomId)
                    putExtra(EXTRA_CHAT_ID, roomId)
                    putExtra("senderUid", senderUid)
                    putExtra("senderName", cleanSenderName)
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                }
                val shortcut = ShortcutInfoCompat.Builder(context, shortcutId)
                    .setShortLabel(cleanSenderName)
                    .setLongLabel(cleanSenderName)
                    .setIcon(senderIcon)
                    .setIntent(shortcutIntent)
                    .setPerson(senderPerson)
                    .setLongLived(true)
                    .setIsConversation()
                    .build()
                ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
            } catch (_: Exception) {}

            // Action 1: Inline Reply (RemoteInput)
            val remoteInput = RemoteInput.Builder(KEY_TEXT_REPLY)
                .setLabel("Reply to $cleanSenderName...")
                .build()

            val replyIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                action = ACTION_INLINE_REPLY
                putExtra(EXTRA_CHAT_ID, roomId)
                putExtra(EXTRA_OTHER_USER_EMAIL, cleanEmail)
                putExtra(EXTRA_OTHER_USER_NAME, cleanSenderName)
                putExtra(EXTRA_OTHER_USER_UID, senderUid)
                putExtra(EXTRA_OTHER_USER_PHOTO, senderPhotoUrl)
            }
            val replyPendingIntent = PendingIntent.getBroadcast(
                context,
                notificationId,
                replyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            val replyAction = NotificationCompat.Action.Builder(
                R.drawable.ic_send_reply,
                "Reply",
                replyPendingIntent
            ).addRemoteInput(remoteInput).build()

            // Action 2: Mark as Read
            val markReadIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                action = ACTION_MARK_AS_READ
                putExtra(EXTRA_CHAT_ID, roomId)
                putExtra(EXTRA_OTHER_USER_EMAIL, cleanEmail)
                putExtra(EXTRA_OTHER_USER_UID, senderUid)
            }
            val markReadPendingIntent = PendingIntent.getBroadcast(
                context,
                notificationId + 1000,
                markReadIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val markReadAction = NotificationCompat.Action.Builder(
                R.drawable.ic_done_all,
                "Mark as Read",
                markReadPendingIntent
            ).build()

            // 2000ms Rapid Burst Sound Cooldown Guard
            val now = System.currentTimeMillis()
            val lastSoundTime = lastAlertSoundTimeByChat[roomId] ?: 0L
            val isBurstRapidMessage = (now - lastSoundTime) < 2000L
            lastAlertSoundTimeByChat[roomId] = now

            val publicNotificationBuilder = NotificationCompat.Builder(context, activeChannelId)
                .setSmallIcon(R.drawable.ic_stat_anant)
                .setColor(Color.parseColor("#10B981"))
                .setContentTitle("Anant Secure Chat")
                .setContentText("New encrypted message")
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

            val builder = NotificationCompat.Builder(context, activeChannelId)
                .setSmallIcon(R.drawable.ic_stat_anant)
                .setColor(Color.parseColor("#10B981"))
                .setLargeIcon(senderBitmap)
                .setStyle(style)
                .setNumber(unreadItems.size)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(if (isQuiet) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicNotificationBuilder.build())
                .setDefaults(if (isQuiet) 0 else NotificationCompat.DEFAULT_ALL)
                .setOnlyAlertOnce(isBurstRapidMessage)
                .setGroup("com.anantgallery.SECURE_CHAT_GROUP")
                .setAutoCancel(true)
                .setShortcutId(shortcutId)
                .setContentIntent(pendingIntent)
                .setDeleteIntent(dismissPendingIntent)
                .setVibrate(longArrayOf(0, 250, 150, 250))
                .setLights(Color.parseColor("#10B981"), 500, 1500)
                .addAction(replyAction)
                .addAction(markReadAction)

            if (unreadItems.size > 1) {
                builder.setSubText("${unreadItems.size} new messages")
            }

            try {
                if (hasNotificationPermission(context)) {
                    NotificationManagerCompat.from(context).notify(notificationId, builder.build())
                    updateGroupSummaryNotification(context)
                }
            } catch (_: SecurityException) {
            } catch (_: Exception) {
                try {
                    val fallbackBuilder = NotificationCompat.Builder(context, CHAT_CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_stat_anant)
                        .setColor(Color.parseColor("#10B981"))
                        .setLargeIcon(senderBitmap)
                        .setContentTitle(cleanSenderName)
                        .setContentText(bodyText)
                        .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .setGroup("com.anantgallery.SECURE_CHAT_GROUP")
                        .setAutoCancel(true)
                        .setContentIntent(pendingIntent)
                    NotificationManagerCompat.from(context).notify(notificationId, fallbackBuilder.build())
                    updateGroupSummaryNotification(context)
                } catch (_: Exception) {}
            }
        } catch (_: SecurityException) {
        } catch (_: Exception) {}
    }

    fun addSelfReplyToBufferAndUpdate(
        context: Context,
        roomId: String,
        replyText: String,
        partnerName: String,
        partnerEmail: String,
        partnerPhotoUrl: String,
        partnerUid: String
    ) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                clearNotificationBuffer(roomId, context)
            } catch (_: Exception) {}
        }
    }

    fun cancelProgress(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_PROGRESS)
        } catch (_: Exception) {}
    }

    fun showUploadProgressNotification(
        context: Context,
        current: Int = 0,
        total: Int = 0,
        percentage: Int = 0,
        currentCount: Int = current,
        totalCount: Int = total,
        progressPercentage: Int = percentage
    ) {
        val cur = if (currentCount != 0) currentCount else current
        val tot = if (totalCount != 0) totalCount else total
        val pct = if (progressPercentage != 0) progressPercentage else percentage
        try {
            createNotificationChannel(context)
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_anant)
                .setContentTitle("Backing up photos")
                .setContentText("Uploading $cur of $tot ($pct%)")
                .setProgress(100, pct, false)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
            try {
                if (hasNotificationPermission(context)) {
                    NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_PROGRESS, notification)
                }
            } catch (_: SecurityException) {
            } catch (_: Exception) {}
        } catch (_: Exception) {}
    }

    fun showUploadCompleteNotification(
        context: Context,
        total: Int = 0,
        successCount: Int = 0,
        failedCount: Int = 0,
        skippedCount: Int = 0,
        totalCount: Int = total
    ) {
        val tot = if (totalCount != 0) totalCount else total
        val countText = if (successCount > 0) "$successCount photos" else "$tot photos"
        try {
            cancelProgress(context)
            createNotificationChannel(context)
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_anant)
                .setContentTitle("Cloud backup complete")
                .setContentText("Successfully backed up $countText")
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            try {
                if (hasNotificationPermission(context)) {
                    NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_COMPLETE, notification)
                }
            } catch (_: SecurityException) {
            } catch (_: Exception) {}
        } catch (_: Exception) {}
    }

    fun sendPushNotificationViaVercelApi(
        context: Context? = null,
        recipientUid: String,
        roomId: String,
        senderName: String,
        senderEmail: String,
        senderPhotoUrl: String = "",
        messageType: String = "text",
        messagePreview: String = "",
        messageId: String = "",
        partnerEmail: String = "",
        recipientFcmToken: String = "",
        targetChannelId: String = CHAT_CHANNEL_ID,
        type: String = "chat_message"
    ) {
        val currentUser = try { FirebaseAuth.getInstance().currentUser } catch (_: Exception) { null } ?: return
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val tokenResult = try { currentUser.getIdToken(false).await() } catch (_: Exception) { null }
                val idToken = tokenResult?.token ?: return@launch
                val jsonPayload = JSONObject().apply {
                    put("recipientUid", recipientUid)
                    if (recipientFcmToken.isNotBlank()) put("recipientFcmToken", recipientFcmToken)
                    put("targetChannelId", targetChannelId.ifBlank { CHAT_CHANNEL_ID })
                    put("chatId", roomId)
                    put("senderUid", currentUser.uid)
                    put("senderName", senderName)
                    put("senderEmail", senderEmail)
                    put("senderPhotoUrl", senderPhotoUrl)
                    put("messageType", messageType)
                    put("messagePreview", messagePreview)
                    put("messageId", messageId)
                    put("partnerEmail", partnerEmail)
                    put("type", type)
                }
                val mediaType = "application/json; charset=utf-8".toMediaTypeOrNull()
                val body = jsonPayload.toString().toRequestBody(mediaType)
                val req = Request.Builder()
                    .url("https://anant-gallery.vercel.app/api/send-chat-notification")
                    .addHeader("Authorization", "Bearer $idToken")
                    .post(body)
                    .build()
                try {
                    NetworkClient.okHttpClient.newCall(req).execute().close()
                } catch (_: Exception) {}
            } catch (_: Exception) {}
        }
    }
}
