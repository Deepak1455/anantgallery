package com.anantgallery.anantgallery

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class CameraBackupObserver(
    private val context: Context,
    handler: Handler = Handler(Looper.getMainLooper())
) : ContentObserver(handler) {

    companion object {
        const val PREF_BACKUP_NETWORK_MODE = "pref_backup_network_mode"
        const val MODE_WIFI_ONLY = "WIFI_ONLY"
        const val MODE_WIFI_AND_MOBILE = "WIFI_AND_MOBILE"

        fun isWifiOnlyBackup(context: Context): Boolean {
            val prefs = context.getSharedPreferences("anant_gallery_prefs", Context.MODE_PRIVATE)
            return prefs.getString(PREF_BACKUP_NETWORK_MODE, MODE_WIFI_ONLY) == MODE_WIFI_ONLY
        }

        fun setWifiOnlyBackup(context: Context, wifiOnly: Boolean) {
            val prefs = context.getSharedPreferences("anant_gallery_prefs", Context.MODE_PRIVATE)
            val mode = if (wifiOnly) MODE_WIFI_ONLY else MODE_WIFI_AND_MOBILE
            prefs.edit { putString(PREF_BACKUP_NETWORK_MODE, mode) }
            OfflineUploadWorker.enqueueWork(context)
            AutoBackupWorker.registerPeriodicWork(context)
        }
    }

    private var lastProcessedUri: String? = null

    override fun onChange(selfChange: Boolean, uri: Uri?) {
        super.onChange(selfChange, uri)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (!isBatteryOk()) return@launch
                if (!isNetworkConnected()) return@launch

                val latestUri = getLatestCameraPhotoUri() ?: return@launch
                if (latestUri.toString() == lastProcessedUri) return@launch
                lastProcessedUri = latestUri.toString()

                val currentUser = FirebaseAuth.getInstance().currentUser ?: return@launch
                val uid = currentUser.uid
                val userName = currentUser.displayName ?: "User"
                val userEmail = currentUser.email ?: ""

                val wifiOnly = isWifiOnlyBackup(context)
                val isWifi = isWifiConnected()

                // Smart Network Mode: If Wi-Fi only mode is active and user is on Mobile Data,
                // queue photo to OfflineUploadWorker (runs automatically once Wi-Fi connects)
                if (wifiOnly && !isWifi) {
                    val db = AppDatabase.getInstance(context)
                    val offlineEntity = OfflineUploadEntity(
                        uriString = latestUri.toString(),
                        currentView = "CAMERA_AUTO"
                    )
                    db.offlineUploadDao().insert(offlineEntity)
                    OfflineUploadWorker.enqueueWork(context)
                    showAutoBackupNotification("Wi-Fi Only Backup enabled. Scheduled for full-speed upload on Wi-Fi connection.")
                    return@launch
                }

                // Wi-Fi or Mobile Data Allowed: Upload immediately at full speed
                val repository = PhotoRepository(context)
                val result = repository.uploadPhoto(
                    context = context,
                    uri = latestUri,
                    uid = uid,
                    userName = userName,
                    userEmail = userEmail,
                    currentView = "CAMERA_AUTO",
                    isPro = true,
                    onProgress = {}
                )

                if (result.isSuccess && result.getOrDefault(false)) {
                    showAutoBackupNotification("New camera photo safely backed up to Anant Cloud.")
                }
            } catch (_: Exception) {
                // Safe catch
            }
        }
    }

    private fun getLatestCameraPhotoUri(): Uri? {
        if (!ImageUtils.hasStoragePermission(context)) return null

        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_ADDED
        )
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

        return try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idIndex = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                    if (idIndex != -1) {
                        val id = cursor.getLong(idIndex)
                        return Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString())
                    }
                }
            }
            null
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun isBatteryOk(): Boolean {
        return try {
            val batteryStatus: Intent? = IntentFilter(Intent.ACTION_BATTERY_CHANGED).let { filter ->
                context.registerReceiver(null, filter)
            }
            val level: Int = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale: Int = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val batteryPct = if (scale > 0) (level * 100) / scale.toFloat() else 100f

            val status: Int = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL

            isCharging || batteryPct >= 20f
        } catch (_: Exception) {
            true
        }
    }

    private fun isNetworkConnected(): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    private fun isWifiConnected(): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        } catch (_: Exception) {
            false
        }
    }

    private fun showAutoBackupNotification(message: String) {
        try {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val largeIconBitmap = try {
                BitmapFactory.decodeResource(context.resources, R.drawable.app_logo)
                    ?: BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher)
            } catch (_: Exception) {
                null
            }

            val notificationBuilder = NotificationCompat.Builder(context, AnantGalleryApp.UPLOAD_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_photos)
                .setContentTitle("Auto Camera Backup")
                .setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setAutoCancel(true)

            if (largeIconBitmap != null) {
                notificationBuilder.setLargeIcon(largeIconBitmap)
            }

            notificationManager?.notify((System.currentTimeMillis() % 10000).toInt(), notificationBuilder.build())
        } catch (_: Exception) {
            // Safe catch
        }
    }
}
