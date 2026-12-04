package com.anantgallery.anantgallery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * BroadcastReceiver triggered when a user swipes away or dismisses a Secure Chat notification.
 * Clears the per-chat persistent notification line buffer in SharedPreferences to ensure future notifications start fresh.
 */
class NotificationDismissReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val roomId = intent?.getStringExtra(AnantNotificationHelper.EXTRA_CHAT_ID)
            ?: intent?.getStringExtra("OPEN_ROOM_ID")
            ?: intent?.getStringExtra("chatId")
            ?: ""

        if (roomId.isNotBlank()) {
            AnantNotificationHelper.clearNotificationBuffer(roomId, context)
            if (context != null) {
                SecureChatStateManager.clearUnreadStack(context, roomId)
            }
        }
    }
}
