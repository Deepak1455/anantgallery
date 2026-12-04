package com.anantgallery.anantgallery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.anantgallery.anantgallery.notifications.NotificationActionReceiver

/**
 * Legacy compatibility receiver delegating to NotificationActionReceiver.
 */
class ChatNotificationActionReceiver : BroadcastReceiver() {
    private val delegate = NotificationActionReceiver()

    override fun onReceive(context: Context, intent: Intent?) {
        delegate.onReceive(context, intent)
    }
}
