package com.nothing.meshlink.core.security

import android.content.Context
import android.util.Base64
import com.nothing.meshlink.LocalVault
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Shared-key message encryption.
 *
 * ENC1 wire format is intentionally retained for compatibility:
 * Base64(16-byte salt || 12-byte IV || AES-GCM ciphertext+tag).
 */
object MessageCrypto {
    private const val KEY_PREF = "mesh_shared_key"
    private const val PREFS = "nothing_prefs"
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 150_000
    private const val KEY_BITS = 256
    private const val PREFIX = "ENC1|"

    private fun preferences(ctx: Context) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun setSharedKey(ctx: Context, passphrase: String): Boolean {
        if (passphrase.length < 12) return false
        val encrypted = LocalVault.encrypt(passphrase) ?: return false
        return preferences(ctx).edit().putString(KEY_PREF, encrypted).commit()
    }

    fun clearSharedKey(ctx: Context) {
        preferences(ctx).edit().remove(KEY_PREF).commit()
    }

    /**
     * A stored key means encryption remains enabled even if Android Keystore
     * cannot currently decrypt it. This prevents a corrupt/unavailable key
     * from silently downgrading outgoing messages to plaintext.
     */
    fun isEnabled(ctx: Context): Boolean =
        !preferences(ctx).getString(KEY_PREF, null).isNullOrBlank()

    private fun sharedPassphrase(ctx: Context): String? {
        val stored = preferences(ctx).getString(KEY_PREF, null) ?: return null
        return LocalVault.decrypt(stored)?.takeIf { it.isNotBlank() }
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return try {
            val keyBytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            try {
                SecretKeySpec(keyBytes, "AES")
            } finally {
                keyBytes.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }

    fun encrypt(ctx: Context, plainText: String): String? {
        val passphrase = sharedPassphrase(ctx) ?: return null
        return try {
            val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
            val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(TAG_BITS, iv))
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            PREFIX + Base64.encodeToString(salt + iv + encrypted, Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Decryption accepts only the authenticated ENC1 envelope. Plaintext is
     * never passed through this method as a compatibility fallback.
     */
    fun decrypt(ctx: Context, payload: String): String? {
        if (!payload.startsWith(PREFIX)) return null
        val passphrase = sharedPassphrase(ctx) ?: return null
        return try {
            val bytes = Base64.decode(payload.removePrefix(PREFIX), Base64.DEFAULT)
            if (bytes.size <= SALT_BYTES + IV_BYTES + TAG_BITS / 8) return null
            val salt = bytes.copyOfRange(0, SALT_BYTES)
            val iv = bytes.copyOfRange(SALT_BYTES, SALT_BYTES + IV_BYTES)
            val encrypted = bytes.copyOfRange(SALT_BYTES + IV_BYTES, bytes.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                deriveKey(passphrase, salt),
                GCMParameterSpec(TAG_BITS, iv)
            )
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}
