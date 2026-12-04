package com.anantgallery.anantgallery

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log

/**
 * Adaptive Network Concurrency & Auto-Resume Upload Queue Controller.
 * Monitors real-time internet connectivity drops and recoveries.
 * Automatically triggers background sync/upload worker as soon as network returns.
 */
object NetworkStateMonitor {

    @Volatile
    private var isRegistered = false

    fun register(context: Context) {
        if (isRegistered) return
        val appContext = context.applicationContext
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return

        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()

            cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    super.onAvailable(network)
                    Log.d("NetworkStateMonitor", "Internet available - auto-resuming pending cloud upload queue")
                    PhotoSyncForegroundService.startSync(appContext)
                }

                override fun onLost(network: Network) {
                    super.onLost(network)
                    Log.d("NetworkStateMonitor", "Internet connection lost")
                }
            })
            isRegistered = true
        } catch (e: Exception) {
            Log.e("NetworkStateMonitor", "Failed to register network callback: ${e.localizedMessage}")
        }
    }
}
