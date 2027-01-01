package com.nothing.meshlink

import android.content.Context
import android.util.Base64
import com.nothing.meshlink.core.security.MessageCrypto
import java.util.UUID

data class VerifiedPeerIdentity(
    val userId: String,
    val nodeId: String,
    val displayName: String
)

/** Stable local profile identity, separate from the transport/mesh node identifier. */
object ProfileIdentity {
    private const val USER_ID_KEY = "profile_user_id"

    fun userId(context: Context): String {
        val prefs = context.getSharedPreferences("nothing_prefs", Context.MODE_PRIVATE)
        val existing = prefs.getString(USER_ID_KEY, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(USER_ID_KEY, created).commit()
        return created
    }
}

/**
 * App-level protocol handshake over the encrypted, paired RFCOMM socket.
 * If a shared chat key is enabled, the hello must pass AES-GCM authentication.
 */
object PeerHandshake {
    private const val WIRE_PREFIX = "NHLINK_HELLO|"

    fun createHello(
        context: Context,
        userId: String,
        nodeId: String,
        displayName: String
    ): String? {
        if (userId.isBlank() || nodeId.isBlank()) return null
        val safeName = displayName.trim().replace(Regex("[\\r\\n|]"), " ").take(32)
            .ifBlank { "NotHING User" }
        val encodedName = Base64.encodeToString(safeName.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val payload = "NHLINK|1|$userId|$nodeId|$encodedName"
        val protected = if (MessageCrypto.isEnabled(context)) {
            MessageCrypto.encrypt(context, payload) ?: return null
        } else payload
        val wire = Base64.encodeToString(protected.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return WIRE_PREFIX + wire
    }

    fun parseHello(context: Context, line: String): VerifiedPeerIdentity? {
        if (!line.startsWith(WIRE_PREFIX) || line.length > 2048) return null
        return try {
            val wireBytes = Base64.decode(line.removePrefix(WIRE_PREFIX), Base64.DEFAULT)
            val protected = String(wireBytes, Charsets.UTF_8)
            val payload = when {
                protected.startsWith("ENC1|") -> MessageCrypto.decrypt(context, protected) ?: return null
                MessageCrypto.isEnabled(context) -> return null
                else -> protected
            }
            val fields = payload.split("|", limit = 5)
            if (fields.size != 5 || fields[0] != "NHLINK" || fields[1] != "1") return null
            val userId = fields[2]
            val nodeId = fields[3]
            UUID.fromString(userId)
            UUID.fromString(nodeId)
            val nameBytes = Base64.decode(fields[4], Base64.DEFAULT)
            val name = String(nameBytes, Charsets.UTF_8).trim()
            if (name.isBlank() || name.length > 32 || name.any { it.isISOControl() }) return null
            VerifiedPeerIdentity(userId, nodeId, name)
        } catch (_: Exception) {
            null
        }
    }
}
