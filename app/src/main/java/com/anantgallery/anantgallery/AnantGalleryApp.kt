package com.anantgallery.anantgallery

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import coil.Coil
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import com.anantgallery.anantgallery.notifications.SmartNotificationManager
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AnantGalleryApp : Application(), ImageLoaderFactory {

    companion object {
        const val UPLOAD_CHANNEL_ID = "anant_cloud_uploads"
        lateinit var instance: AnantGalleryApp
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this

        ThemeManager.init(this)
        registerActivityLifecycleCallbacks(AnantActivityTracker)
        AnantBiometricManager.init(this)
        SecurePresenceManager.init(this)
        Coil.setImageLoader(newImageLoader())
        PrivacyShieldHelper.init(this)
        AppLockManager.init(this)
        ThumbnailCacheManager.init(this)
        NetworkStateMonitor.register(this)
        BillingManager.getInstance(this)
        initFirebaseSafely()
        initFirestoreOfflineCacheSafely()
        createNotificationChannelSafely()
        initCameraObserverSafely()
        AutoBackupWorker.registerPeriodicWork(this)
        SecureChatNotificationManager.startListening(this)
    }

    /**
     * 1. Firebase सुरक्षित इनिशियलाइज़ेशन (Zero-Crash Guard)
     */
    private fun initFirebaseSafely() {
        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                FirebaseApp.initializeApp(this)
            }
        } catch (e: Exception) {
            Log.e("AnantGalleryApp", "Firebase init safely handled: ${e.localizedMessage}", e)
        }
    }

    /**
     * 2. Firestore 100% ऑफ़लाइन पर्सिस्टेंस (बिना इंटरनेट के भी फ़ोटो तुरंत स्क्रीन पर आएँगी)
     */
    private fun initFirestoreOfflineCacheSafely() {
        try {
            val db = FirebaseFirestore.getInstance()
            val settings = FirebaseFirestoreSettings.Builder()
                .setLocalCacheSettings(
                    PersistentCacheSettings.newBuilder()
                        .setSizeBytes(FirebaseFirestoreSettings.CACHE_SIZE_UNLIMITED)
                        .build()
                )
                .build()
            db.firestoreSettings = settings
        } catch (e: Exception) {
            Log.e("AnantGalleryApp", "Firestore offline cache setup: ${e.localizedMessage}")
        }
    }

    /**
     * 3. फ़ोटो अपलोड और सिंक के लिए Notification Channel (Android 8.0+ से Android 15 के लिए अनिवार्य)
     */
    private fun createNotificationChannelSafely() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val name = "Cloud Uploads & Sync"
                val descriptionText = "Shows real-time photo backup and sync progress"
                val importance = NotificationManager.IMPORTANCE_LOW
                val channel = NotificationChannel(UPLOAD_CHANNEL_ID, name, importance).apply {
                    description = descriptionText
                    setShowBadge(false)
                }
                val notificationManager = getSystemService(NotificationManager::class.java)
                notificationManager?.createNotificationChannel(channel)
                SmartNotificationManager.ensureNotificationChannels(this)
            } catch (e: Exception) {
                Log.e("AnantGalleryApp", "Notification channel error: ${e.localizedMessage}")
            }
        }
    }

    private var universalObserver: UniversalMediaObserver? = null

    private fun initCameraObserverSafely() {
        try {
            universalObserver = UniversalMediaObserver.register(this)
        } catch (e: Exception) {
            Log.e("AnantGalleryApp", "Universal media observer init: ${e.localizedMessage}")
        }
    }

    /**
     * 4. Coil इमेज इंजन (Fresh 500MB anant_hd_smart_cache_v2 Disk Cache + 20% RAM cap + GPU Acceleration)
     */
    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20) // Balanced 20% RAM cap for smooth bitmap caching
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("anant_hd_smart_cache_v2"))
                    .maxSizeBytes(500L * 1024 * 1024) // 500 MB self-cleaning LRU disk cache
                    .build()
            }
            .okHttpClient {
                NetworkClient.okHttpClient // Global OkHttp Client with Smart 2.5K QHD (>1.8MB) compression interceptor
            }
            .crossfade(100)
            .allowHardware(true) // Screen rendering GPU hardware acceleration enabled
            .respectCacheHeaders(false) // Permanently caches images regardless of missing HTTP cache headers
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .build()
    }

    /**
     * 5. Automatic RAM Trimmer (Zero Phone Lag & Overheating over long sessions)
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        try {
            if (level >= TRIM_MEMORY_RUNNING_MODERATE) {
                Coil.imageLoader(this).memoryCache?.clear()
            }
        } catch (_: Exception) {
            // Safe catch
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        try {
            Coil.imageLoader(this).memoryCache?.clear()
        } catch (_: Exception) {
            // Safe catch
        }
    }
}