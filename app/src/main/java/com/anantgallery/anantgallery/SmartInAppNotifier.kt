package com.anantgallery.anantgallery

import android.app.Activity

/**
 * Global In-App Toast Redirection Engine.
 * Forwards legacy calls directly to the central [AnantCardBoardToast].
 */
object SmartInAppNotifier {

    fun show(
        activity: Activity?,
        senderName: String,
        messageText: String,
        roomId: String
    ) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return
        AnantCardBoardToast.show(
            roomId = roomId,
            senderName = senderName,
            senderEmail = "",
            senderPhotoUrl = "",
            messageText = messageText,
            isPhotoMessage = messageText.contains("Photo", ignoreCase = true)
        )
    }
}
