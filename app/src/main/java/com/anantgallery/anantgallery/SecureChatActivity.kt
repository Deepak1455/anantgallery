package com.anantgallery.anantgallery

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.annotation.Keep
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

/**
 * Backward-Compatible Router & Companion Provider for Anant Secure Chat.
 * Routes intent calls to [SecureChatRoomActivity] or [SecureChatListActivity] seamlessly.
 */
class SecureChatActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        super.onCreate(savedInstanceState)
        routeIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        routeIntent(intent)
    }

    private fun routeIntent(intent: Intent?) {
        val openRoomId = intent?.getStringExtra("OPEN_ROOM_ID")
            ?: intent?.getStringExtra("EXTRA_CHAT_ID")
            ?: intent?.getStringExtra(AnantNotificationHelper.EXTRA_CHAT_ID)

        if (!openRoomId.isNullOrBlank()) {
            val targetIntent = Intent(this, SecureChatRoomActivity::class.java).apply {
                putExtras(intent ?: Intent())
                putExtra(SecureChatRoomActivity.EXTRA_CHAT_ID, openRoomId)
                flags = Intent.FLAG_ACTIVITY_FORWARD_RESULT
            }
            startActivity(targetIntent)
        } else {
            val targetIntent = Intent(this, SecureChatListActivity::class.java).apply {
                putExtras(intent ?: Intent())
                flags = Intent.FLAG_ACTIVITY_FORWARD_RESULT
            }
            startActivity(targetIntent)
        }
        finish()
    }

    companion object {
        const val EXTRA_PHOTO_URL = "EXTRA_PHOTO_URL"
        const val EXTRA_PRESELECTED_PHOTO = "EXTRA_PRESELECTED_PHOTO"

        var activeRoomId: String?
            get() = SecureChatStateManager.activeChatId
            set(value) {
                SecureChatStateManager.activeChatId = value
            }

        var activeChatId: String?
            get() = SecureChatStateManager.activeChatId
            set(value) {
                SecureChatStateManager.activeChatId = value
            }

        fun sanitizeUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
            if (trimmed.startsWith("/api/")) return "https://anant-gallery.vercel.app$trimmed"
            if (trimmed.startsWith("api/")) return "https://anant-gallery.vercel.app/$trimmed"
            return trimmed
        }

        fun formatCleanName(email: String, rawName: String? = null): String {
            if (!rawName.isNullOrBlank() && !rawName.equals("Google User", ignoreCase = true) && !rawName.contains("@")) {
                return rawName.trim()
            }
            val prefix = email.substringBefore("@").trim()
            if (prefix.isEmpty()) return "Anant User"
            return prefix.split(".", "_", "-")
                .filter { it.isNotEmpty() }
                .joinToString(" ") { part ->
                    part.lowercase(Locale.ROOT).replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
                }
        }
    }
}
