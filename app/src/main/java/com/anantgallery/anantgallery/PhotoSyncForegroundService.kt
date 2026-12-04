package com.anantgallery.anantgallery

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log

class PhotoSyncForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        OfflineUploadWorker.enqueueWork(this)
        stopSelf()
        return START_NOT_STICKY
    }

    companion object {
        private const val NOTIFICATION_ID = 8801

        fun startSync(context: Context) {
            try {
                OfflineUploadWorker.enqueueWork(context)
            } catch (e: Exception) {
                Log.e("PhotoSyncService", "Failed to start sync work: ${e.localizedMessage}")
            }
        }

        fun stopSync(context: Context) {
            try {
                val notificationManager = context.getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
                notificationManager?.cancel(NOTIFICATION_ID)
            } catch (e: Exception) {
                Log.e("PhotoSyncService", "Failed to stop sync service: ${e.localizedMessage}")
            }
        }
    }
}
