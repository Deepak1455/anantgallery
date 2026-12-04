package com.anantgallery.anantgallery

import android.content.Context
import java.security.MessageDigest

object VaultSecurityManager {

    private const val PREFS_NAME = "anant_gallery_prefs"
    const val PREF_VAULT_LOCK_ENABLED = "pref_vault_lock_enabled"
    const val PREF_VAULT_PIN = "pref_vault_pin"
    const val PREF_VAULT_PIN_HASH = "pref_vault_pin_hash"

    fun isVaultLockEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains(PREF_VAULT_LOCK_ENABLED)) {
            return prefs.getBoolean(PREF_VAULT_LOCK_ENABLED, true)
        }
        return hasVaultPin(context)
    }

    fun setVaultLockEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(PREF_VAULT_LOCK_ENABLED, enabled).apply()
    }

    fun hasVaultPin(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hash = prefs.getString(PREF_VAULT_PIN_HASH, "")
        val plain = prefs.getString(PREF_VAULT_PIN, "")
        return !hash.isNullOrEmpty() || !plain.isNullOrEmpty()
    }

    fun saveVaultPin(context: Context, pin: String) {
        val hash = hashSha256(pin)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(PREF_VAULT_PIN, pin)
            .putString(PREF_VAULT_PIN_HASH, hash)
            .putBoolean(PREF_VAULT_LOCK_ENABLED, true)
            .apply()
    }

    fun verifyVaultPin(context: Context, enteredPin: String): Boolean {
        if (!hasVaultPin(context)) return true
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val storedHash = prefs.getString(PREF_VAULT_PIN_HASH, "")
        val storedPlain = prefs.getString(PREF_VAULT_PIN, "")

        val enteredHash = hashSha256(enteredPin)

        if (!storedHash.isNullOrEmpty()) {
            return enteredHash.equals(storedHash, ignoreCase = true)
        }
        if (!storedPlain.isNullOrEmpty()) {
            return enteredPin == storedPlain
        }
        return true
    }

    fun clearVaultPin(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(PREF_VAULT_PIN)
            .remove(PREF_VAULT_PIN_HASH)
            .apply()
    }

    fun hashSha256(input: String): String {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
            bytes.joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            input
        }
    }
}
