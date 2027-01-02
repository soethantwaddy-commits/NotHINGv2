package com.nothing.meshlink

import android.content.Context
import android.util.Base64
import com.nothing.meshlink.core.mesh.MeshHelper
import com.nothing.meshlink.core.security.MessageCrypto
import java.util.UUID

data class VerifiedPeerIdentity(
    val userId: String,
    val nodeId: String,
    val displayName: String = "NotHING User"
)

/** Stable local profile identity, separate from the transport node identifier. */
object ProfileIdentity {
    private const val USER_ID_KEY = "profile_user_id"

    fun userId(context: Context): String {
        val prefs = context.getSharedPreferences("nothing_prefs", Context.MODE_PRIVATE)
        val existing = prefs.getString(USER_ID_KEY, null)
        if (!existing.isNullOrBlank() && existing != MeshHelper.nodeId(context)) {
            try {
                UUID.fromString(existing)
                return existing
            } catch (_: Exception) { }
        }
        var created = UUID.randomUUID().toString()
        while (created == MeshHelper.nodeId(context)) created = UUID.randomUUID().toString()
        if (!prefs.edit().putString(USER_ID_KEY, created).commit()) {
            throw IllegalStateException("Could not persist the local Profile User ID")
        }
        return created
    }
}

/**
 * Two-step NotHING identity exchange. A profile name is shared only after
 * the remote endpoint has returned a valid app-level identity hello.
 */
object PeerHandshake {
    private const val HELLO_PREFIX = "NHLINK_HELLO|"
    private const val PROFILE_PREFIX = "NHLINK_PROFILE|"

    private fun protect(context: Context, payload: String): String? =
        if (MessageCrypto.isEnabled(context)) MessageCrypto.encrypt(context, payload) else payload

    private fun unprotect(context: Context, wire: String): String? = when {
        wire.startsWith("ENC1|") -> MessageCrypto.decrypt(context, wire)
        MessageCrypto.isEnabled(context) -> null
        else -> wire
    }

    private fun encodeLine(prefix: String, payload: String): String =
        prefix + Base64.encodeToString(payload.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    private fun decodeLine(prefix: String, line: String): String? {
        if (!line.startsWith(prefix) || line.length > 2048) return null
        return try {
            String(Base64.decode(line.removePrefix(prefix), Base64.DEFAULT), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun createHello(context: Context, userId: String, nodeId: String): String? {
        if (userId.isBlank() || nodeId.isBlank()) return null
        val protected = protect(context, "NHLINK|1|$userId|$nodeId") ?: return null
        return encodeLine(HELLO_PREFIX, protected)
    }

    fun parseHello(context: Context, line: String): VerifiedPeerIdentity? {
        val protected = decodeLine(HELLO_PREFIX, line) ?: return null
        val payload = unprotect(context, protected) ?: return null
        return try {
            val fields = payload.split("|", limit = 4)
            if (fields.size != 4 || fields[0] != "NHLINK" || fields[1] != "1") return null
            val userId = fields[2]
            val nodeId = fields[3]
            UUID.fromString(userId)
            UUID.fromString(nodeId)
            VerifiedPeerIdentity(userId, nodeId)
        } catch (_: Exception) {
            null
        }
    }

    fun createProfile(context: Context, displayName: String): String? {
        val safeName = displayName.trim().filterNot { it.isISOControl() }
            .replace("|", " ").take(32).ifBlank { "NotHING User" }
        val encodedName = Base64.encodeToString(safeName.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val protected = protect(context, "NHLINK_PROFILE|1|$encodedName") ?: return null
        return encodeLine(PROFILE_PREFIX, protected)
    }

    fun parseProfile(context: Context, line: String): String? {
        val protected = decodeLine(PROFILE_PREFIX, line) ?: return null
        val payload = unprotect(context, protected) ?: return null
        return try {
            val fields = payload.split("|", limit = 3)
            if (fields.size != 3 || fields[0] != "NHLINK_PROFILE" || fields[1] != "1") return null
            val name = String(Base64.decode(fields[2], Base64.DEFAULT), Charsets.UTF_8).trim()
            if (name.isBlank() || name.length > 32 || name.any { it.isISOControl() }) null else name
        } catch (_: Exception) {
            null
        }
    }
}
