package com.anantgallery.anantgallery

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import com.anantgallery.anantgallery.R
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.anantgallery.anantgallery.databinding.ActivityAboutBinding
import com.google.android.material.color.MaterialColors
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class AboutActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAboutBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupWindowInsets()
        PrivacyShieldHelper.attachPrivacyShield(this)

        binding.txtAppVersionAbout.text = "v${BuildConfig.VERSION_NAME} Stable Release"

        setupListeners()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        PrivacyShieldHelper.onUserLeaveHint(this)
    }

    override fun onResume() {
        super.onResume()
        PrivacyShieldHelper.onResume(this)
    }

    override fun onPause() {
        super.onPause()
        PrivacyShieldHelper.onPause(this)
    }

    private fun setupWindowInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootAboutLayout) { _, insets ->
            val statusBarInsets = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navBarInsets = insets.getInsets(WindowInsetsCompat.Type.navigationBars())

            binding.appBarAbout.updatePadding(
                top = statusBarInsets.top,
                left = statusBarInsets.left,
                right = statusBarInsets.right
            )

            binding.nestedScrollAbout.updatePadding(
                bottom = navBarInsets.bottom + 24
            )

            insets
        }
    }

    private fun setupListeners() {
        binding.btnBackAbout.setOnClickListener {
            finish()
        }

        binding.btnCheckUpdates.setOnClickListener {
            checkForUpdates()
        }

        binding.btnRateUs.setOnClickListener {
            openPlayStoreRating()
        }

        binding.btnInstagram.setOnClickListener {
            openInstagramPage()
        }

        binding.btnEmailSupport.setOnClickListener {
            openSupportEmail()
        }

        binding.btnPrivacyPolicyAbout.setOnClickListener {
            openPrivacyPolicy()
        }
    }

    private fun checkForUpdates() {
        AnantPopupUI.showBanner(
            activity = this,
            message = "Checking for official updates...",
            iconRes = R.drawable.ic_cloud_sync,
            accentColorHex = "#3B82F6"
        )

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val db = FirebaseFirestore.getInstance()
                val snapshot = db.collection("app_config")
                    .document("app_update")
                    .get()
                    .await()

                val latestCode = snapshot.getSafeLong("latest_version_code")
                    ?: snapshot.getSafeLong("latestVersionCode")
                    ?: 0L

                val latestName = snapshot.getString("version_name")
                    ?: snapshot.getString("latest_version_name")
                    ?: snapshot.getString("latestVersionName")
                    ?: snapshot.getString("versionName")
                    ?: ""

                val releaseNotes = snapshot.getString("release_notes")
                    ?: snapshot.getString("notes")
                    ?: snapshot.getString("releaseNotes")
                    ?: "Screenshot-Blocked Anant Secure Chat with View-Limit Photos, Real-Time Presence, and performance enhancements."

                val currentCode = BuildConfig.VERSION_CODE.toLong()

                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext

                    if (latestCode > currentCode) {
                        val displayVersion = if (latestName.isBlank()) "v2.2.0"
                        else if (latestName.startsWith("v", ignoreCase = true)) latestName
                        else "v$latestName"

                        AnantPopupUI.showCardDialog(
                            activity = this@AboutActivity,
                            title = "Update Available ($displayVersion)",
                            message = "A new version of Anant Gallery is published on Google Play.\n\nWhat's New:\n$releaseNotes",
                            iconRes = R.drawable.ic_cloud_sync,
                            subtitleBadge = "Build $latestCode Available",
                            positiveButtonText = "Update Now",
                            negativeButtonText = "Later",
                            accentColorHex = "#3B82F6",
                            isChatTheme = true,
                            onPositive = {
                                AppUpdateManager.openPlayStoreForUpdate(this@AboutActivity)
                            }
                        )
                    } else {
                        AnantPopupUI.showCardDialog(
                            activity = this@AboutActivity,
                            title = "Latest Version Installed",
                            message = "You are on Anant Gallery v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}). You have all latest zero-knowledge security and secure chat features.",
                            iconRes = R.drawable.ic_check,
                            subtitleBadge = "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                            positiveButtonText = "Got It",
                            negativeButtonText = null,
                            accentColorHex = "#10B981",
                            isChatTheme = true
                        )
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        AnantPopupUI.showCardDialog(
                            activity = this@AboutActivity,
                            title = "Latest Version Installed",
                            message = "You are on Anant Gallery v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}). You have all latest zero-knowledge security and secure chat features.",
                            iconRes = R.drawable.ic_check,
                            subtitleBadge = "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                            positiveButtonText = "Got It",
                            negativeButtonText = null,
                            accentColorHex = "#10B981",
                            isChatTheme = true
                        )
                    }
                }
            }
        }
    }

    private fun openPlayStoreRating() {
        PlayStoreUtils.openPlayStore(this)
    }

    private fun openInstagramPage() {
        val url = "https://www.instagram.com/anant_gallery_official?exln=NWduMjVlbzE3ZnVu"
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage("com.instagram.android")
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(this, "Instagram: @anant_gallery_official", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun openSupportEmail() {
        try {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:anantgalleryogr@gmail.com")
                putExtra(Intent.EXTRA_SUBJECT, "Anant Gallery Support & Feedback")
                putExtra(Intent.EXTRA_TEXT, "Hello Anant Gallery Support Team,\n\nI need assistance with:\n")
            }
            startActivity(Intent.createChooser(intent, "Send Email via..."))
        } catch (_: Exception) {
            Toast.makeText(this, "Email: anantgalleryogr@gmail.com", Toast.LENGTH_LONG).show()
        }
    }

    private fun openPrivacyPolicy() {
        val url = "https://anant-gallery.vercel.app/privacy.html"
        try {
            PrivacyShieldHelper.markInAppNavigation()

            val primaryColor = MaterialColors.getColor(
                binding.root,
                androidx.appcompat.R.attr.colorPrimary,
                Color.parseColor("#6750A4")
            )

            val colorParams = CustomTabColorSchemeParams.Builder()
                .setToolbarColor(primaryColor)
                .build()

            val customTabsIntent = CustomTabsIntent.Builder()
                .setDefaultColorSchemeParams(colorParams)
                .setShowTitle(true)
                .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                .build()

            customTabsIntent.launchUrl(this, Uri.parse(url))
        } catch (_: Exception) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(this, "Privacy Policy: $url", Toast.LENGTH_LONG).show()
            }
        }
    }
}
