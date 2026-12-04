package com.anantgallery.anantgallery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class AutoBackupBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return

        val action = intent.action
        if (Intent.ACTION_BOOT_COMPLETED == action || Intent.ACTION_MY_PACKAGE_REPLACED == action) {
            try {
                Log.d("AutoBackupBootReceiver", "Boot completed. Registering background sync trigger and content observer.")
                AutoBackupWorker.registerPeriodicWork(context)
                UniversalMediaObserver.register(context)
                PhotoSyncForegroundService.startSync(context)
            } catch (e: Exception) {
                Log.e("AutoBackupBootReceiver", "Failed to initialize boot triggers: ${e.localizedMessage}")
            }
        }
    }
}
