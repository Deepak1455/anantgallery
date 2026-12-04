package com.anantgallery.anantgallery

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * Smart Utility to launch Google Play Store for rating, reviews, or app updates.
 *
 * Prevents OEM App Stores (such as Xiaomi GetApps, Oppo App Market, Vivo V-Appstore,
 * Samsung Galaxy Store) from hijacking the market:// intent and displaying "Unpublished" errors.
 */
object PlayStoreUtils {

    private const val PLAY_STORE_PACKAGE = "com.android.vending"

    /**
     * Directly opens the app page on Google Play Store.
     *
     * 1. Attempts direct launch via com.android.vending (Play Store App).
     * 2. Attempts HTTPS launch via com.android.vending.
     * 3. Fallback: Opens Play Store Web page in Chrome or default web browser.
     * 4. Ultimate Fallback: Displays a thank you toast message.
     */
    fun openPlayStore(context: Context, appPackageName: String = context.packageName) {
        // Step 1: Explicit Intent directly to Google Play Store app via market:// URI
        val marketIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("market://details?id=$appPackageName")
        ).apply {
            setPackage(PLAY_STORE_PACKAGE)
            addFlags(
                Intent.FLAG_ACTIVITY_NO_HISTORY or
                Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                Intent.FLAG_ACTIVITY_MULTIPLE_TASK
            )
        }

        try {
            context.startActivity(marketIntent)
        } catch (_: Exception) {
            // Step 2: Explicit Intent to Google Play Store app via HTTPS URI
            val playStoreHttpIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=$appPackageName")
            ).apply {
                setPackage(PLAY_STORE_PACKAGE)
            }

            try {
                context.startActivity(playStoreHttpIntent)
            } catch (_: Exception) {
                // Step 3: Web Browser Fallback (Opens HTTPS Play Store URL in Chrome/Edge/Firefox)
                val browserIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=$appPackageName")
                )
                try {
                    context.startActivity(browserIntent)
                } catch (_: Exception) {
                    Toast.makeText(
                        context,
                        "Redirecting to Google Play Store",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }
}
