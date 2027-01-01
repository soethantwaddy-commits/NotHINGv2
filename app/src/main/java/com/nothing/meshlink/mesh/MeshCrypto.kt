package com.nothing.meshlink.mesh

import android.content.Context
import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object MeshCrypto {
    private const val PREFS = "nothing_crypto"
    private const val KEY_B64 = "aes_key"
    private const val SALT = "NotHING_Mesh_Salt_2026"
    private const val ITERATIONS = 12000
    private const val TAG_BITS = 128
    private const val IV_SIZE = 12

    fun setPassphrase(ctx: Context, passphrase: String) {
        val spec = PBEKeySpec(passphrase.toCharArray(), SALT.toByteArray(), ITERATIONS, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val key = factory.generateSecret(spec).encoded
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_B64, Base64.encodeToString(key, Base64.NO_WRAP)).apply()
    }

    fun clearKey(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_B64).apply()
    }

    fun isEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_B64, null) != null

    private fun getKey(ctx: Context): SecretKeySpec? {
        val b64 = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_B64, null) ?: return null
        return SecretKeySpec(Base64.decode(b64, Base64.NO_WRAP), "AES")
    }

    fun encrypt(ctx: Context, plain: ByteArray): Pair<ByteArray, ByteArray>? {
        val key = getKey(ctx) ?: return null
        val iv = ByteArray(IV_SIZE).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        return Pair(iv, cipher.doFinal(plain))
    }

    fun decrypt(ctx: Context, iv: ByteArray, encrypted: ByteArray): ByteArray? {
        val key = getKey(ctx) ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(encrypted)
        } catch (_: Exception) { null }
    }
}
