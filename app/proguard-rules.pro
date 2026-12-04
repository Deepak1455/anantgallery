# Anant Gallery ProGuard / R8 Release Rules (v2.2.0)

# 1. Keep all classes & members annotated with @Keep
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep <fields>;
    @androidx.annotation.Keep <methods>;
}

# 2. Keep Room Database, Entities, and DAOs
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-dontwarn androidx.room.**

# 3. Keep Firebase & Firestore Models
-keep class com.google.firebase.** { *; }
-keep class com.anantgallery.anantgallery.AnantFirebaseMessagingService { *; }
-dontwarn com.google.firebase.**

# 4. Keep Broadcast Receivers & Services
-keep class com.anantgallery.anantgallery.AutoBackupBootReceiver { *; }
-keep class com.anantgallery.anantgallery.NotificationDismissReceiver { *; }
-keep class com.anantgallery.anantgallery.ChatNotificationActionReceiver { *; }
-keep class com.anantgallery.anantgallery.notifications.NotificationActionReceiver { *; }
-keep class com.anantgallery.anantgallery.PhotoSyncForegroundService { *; }

# 5. Keep Retrofit, OkHttp, and Gson Models
-keep class com.anantgallery.anantgallery.NetworkClient { *; }
-keep class retrofit2.** { *; }
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-dontwarn retrofit2.**
-dontwarn okhttp3.**

# 6. Keep Coil Image Loader
-keep class coil.** { *; }
-dontwarn coil.**

# 7. Keep Play Billing & Credential Manager
-keep class com.android.billingclient.** { *; }
-keep class androidx.credentials.** { *; }

# 8. Keep Custom Views inflated by LayoutInflater via reflection
-keep class com.anantgallery.anantgallery.ZoomableImageView { *; }
-keepclasseswithmembers class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}
