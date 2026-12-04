package com.anantgallery.anantgallery

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object CryptoSecurityManager {

    val MAGIC_HEADER = "AGENC1".toByteArray(Charsets.UTF_8)
    private const val MASTER_SECRET = "AnantGallery_Master_Vault_Key_2026_DK_Indus"
    private const val IV_SIZE = 12
    private const val TAG_SIZE_BITS = 128

    private val secretKey: SecretKeySpec by lazy {
        val digest = MessageDigest.getInstance("SHA-256")
        val keyBytes = digest.digest(MASTER_SECRET.toByteArray(Charsets.UTF_8))
        SecretKeySpec(keyBytes, "AES")
    }

    fun isEncrypted(bytes: ByteArray): Boolean {
        if (bytes.size <= MAGIC_HEADER.size + IV_SIZE) return false
        for (i in MAGIC_HEADER.indices) {
            if (bytes[i] != MAGIC_HEADER[i]) return false
        }
        return true
    }

    fun encryptBytes(plainBytes: ByteArray): ByteArray {
        if (plainBytes.isEmpty()) return plainBytes
        if (isEncrypted(plainBytes)) return plainBytes
        return try {
            val iv = ByteArray(IV_SIZE)
            SecureRandom().nextBytes(iv)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val spec = GCMParameterSpec(TAG_SIZE_BITS, iv)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, spec)
            val cipherText = cipher.doFinal(plainBytes)

            val result = ByteArray(MAGIC_HEADER.size + iv.size + cipherText.size)
            System.arraycopy(MAGIC_HEADER, 0, result, 0, MAGIC_HEADER.size)
            System.arraycopy(iv, 0, result, MAGIC_HEADER.size, iv.size)
            System.arraycopy(cipherText, 0, result, MAGIC_HEADER.size + iv.size, cipherText.size)
            result
        } catch (e: Exception) {
            e.printStackTrace()
            plainBytes
        }
    }

    fun decryptIfEncrypted(inputBytes: ByteArray): ByteArray {
        if (!isEncrypted(inputBytes)) {
            return inputBytes
        }
        return try {
            val iv = inputBytes.copyOfRange(MAGIC_HEADER.size, MAGIC_HEADER.size + IV_SIZE)
            val cipherText = inputBytes.copyOfRange(MAGIC_HEADER.size + IV_SIZE, inputBytes.size)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val spec = GCMParameterSpec(TAG_SIZE_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
            cipher.doFinal(cipherText)
        } catch (e: Exception) {
            e.printStackTrace()
            inputBytes
        }
    }
}
