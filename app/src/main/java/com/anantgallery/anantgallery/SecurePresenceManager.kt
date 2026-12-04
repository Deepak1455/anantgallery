package com.anantgallery.anantgallery

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object SecurePresenceManager : Application.ActivityLifecycleCallbacks {

    private const val TAG = "SecurePresenceManager"
    private const val HEARTBEAT_INTERVAL_MS = 120_000L // 2 minutes (120s)
    const val STALE_THRESHOLD_MS = 300_000L // 5 minutes (300s) freshness window

    @Volatile
    var startedActivitiesCount = 0
        private set

    private val scope = CoroutineScope(Dispatchers.IO)
    private var heartbeatJob: Job? = null
    private var authListener: FirebaseAuth.AuthStateListener? = null

    fun init(application: Application) {
        application.registerActivityLifecycleCallbacks(this)
        setupAuthStateListener()
    }

    private fun setupAuthStateListener() {
        if (authListener != null) return
        authListener = FirebaseAuth.AuthStateListener { auth ->
            val user = auth.currentUser
            if (user != null && startedActivitiesCount > 0) {
                updatePresence(user.uid, isOnline = true)
                startHeartbeat(user.uid)
            }
        }
        try {
            FirebaseAuth.getInstance().addAuthStateListener(authListener!!)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach auth state listener: ${e.localizedMessage}")
        }
    }

    override fun onActivityStarted(activity: Activity) {
        startedActivitiesCount++
        if (startedActivitiesCount == 1) {
            onAppForeground()
        }
    }

    override fun onActivityStopped(activity: Activity) {
        startedActivitiesCount = (startedActivitiesCount - 1).coerceAtLeast(0)
        if (startedActivitiesCount == 0) {
            onAppBackground()
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}

    fun onAppForeground() {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        val currentUid = user.uid
        if (currentUid.isBlank()) return

        updatePresence(currentUid, isOnline = true)
        startHeartbeat(currentUid)
        SecureChatNotificationManager.startListening(AnantGalleryApp.instance)
    }

    fun onAppBackground() {
        cancelHeartbeat()
        val user = FirebaseAuth.getInstance().currentUser ?: return
        val currentUid = user.uid
        if (currentUid.isBlank()) return

        updatePresence(currentUid, isOnline = false)
        SecureChatNotificationManager.stopListening()
    }

    fun onUserSignOut(currentUid: String) {
        cancelHeartbeat()
        if (currentUid.isNotBlank()) {
            updatePresence(currentUid, isOnline = false)
        }
    }

    private fun startHeartbeat(uid: String) {
        cancelHeartbeat()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(HEARTBEAT_INTERVAL_MS.milliseconds)
                if (startedActivitiesCount > 0 && FirebaseAuth.getInstance().currentUser?.uid == uid) {
                    updatePresence(uid, isOnline = true)
                } else {
                    break
                }
            }
        }
    }

    private fun cancelHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    private fun updatePresence(uid: String, isOnline: Boolean) {
        scope.launch {
            try {
                val now = System.currentTimeMillis()
                val updates = hashMapOf<String, Any>(
                    "isOnline" to isOnline,
                    "lastSeen" to FieldValue.serverTimestamp(),
                    "lastSeenMillis" to now
                )
                FirebaseFirestore.getInstance()
                    .collection("users")
                    .document(uid)
                    .set(updates, SetOptions.merge())
            } catch (e: Exception) {
                Log.e(TAG, "Failed to update presence: ${e.localizedMessage}")
            }
        }
    }

    /**
     * Anti-Ghost-Online Stale Check:
     * Only treats user as Active if isOnline == true AND (now - lastSeenMillis) <= 120_000L.
     */
    fun isUserActiveNow(isOnline: Boolean?, lastSeenMillis: Long): Boolean {
        if (isOnline != true) return false
        if (lastSeenMillis <= 0L) return false
        val diff = System.currentTimeMillis() - lastSeenMillis
        return diff <= STALE_THRESHOLD_MS
    }

    /**
     * Human-Readable "Last Active" Formatter cleanly in local time.
     * Replaces "Last seen ..." with Instagram-style "Last active ..." timestamps.
     */
    fun formatLastActive(lastSeenMillis: Long): String {
        if (lastSeenMillis <= 0L) return "Offline"

        val now = System.currentTimeMillis()
        val diffMs = (now - lastSeenMillis).coerceAtLeast(0L)
        val diffSecs = diffMs / 1000
        val diffMins = diffSecs / 60
        val diffHours = diffMins / 60

        if (diffMins < 1) {
            return "Last active just now"
        }
        if (diffMins < 60) {
            return "Last active ${diffMins}m ago"
        }

        val lastSeenCalendar = Calendar.getInstance(Locale.getDefault()).apply {
            timeInMillis = lastSeenMillis
        }
        val nowCalendar = Calendar.getInstance(Locale.getDefault()).apply {
            timeInMillis = now
        }

        val lastSeenDay = lastSeenCalendar.get(Calendar.DAY_OF_YEAR)
        val lastSeenYear = lastSeenCalendar.get(Calendar.YEAR)
        val nowDay = nowCalendar.get(Calendar.DAY_OF_YEAR)
        val nowYear = nowCalendar.get(Calendar.YEAR)

        val isSameDay = (lastSeenYear == nowYear && lastSeenDay == nowDay)

        if (isSameDay) {
            return if (diffHours in 1..6) {
                "Last active ${diffHours}h ago"
            } else {
                val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())
                "Last active today at ${timeFormat.format(Date(lastSeenMillis))}"
            }
        }

        val isYesterday = when {
            lastSeenYear == nowYear -> (nowDay - lastSeenDay == 1)
            nowYear - lastSeenYear == 1 -> {
                val tempCal = Calendar.getInstance().apply { timeInMillis = lastSeenMillis }
                tempCal.add(Calendar.DAY_OF_YEAR, 1)
                tempCal.get(Calendar.YEAR) == nowYear && tempCal.get(Calendar.DAY_OF_YEAR) == nowDay
            }
            else -> false
        }

        if (isYesterday) {
            val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())
            return "Last active yesterday at ${timeFormat.format(Date(lastSeenMillis))}"
        }

        return if (lastSeenYear == nowYear) {
            val dateFormat = SimpleDateFormat("dd MMM", Locale.getDefault())
            "Last active ${dateFormat.format(Date(lastSeenMillis))}"
        } else {
            val dateFormat = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
            "Last active ${dateFormat.format(Date(lastSeenMillis))}"
        }
    }

    /**
     * Backward-compatible alias for formatLastActive.
     */
    fun formatLastSeen(lastSeenMillis: Long): String = formatLastActive(lastSeenMillis)
}