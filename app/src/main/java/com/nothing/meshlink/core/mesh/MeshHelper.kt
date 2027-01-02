package com.nothing.meshlink.core.mesh

import android.content.Context
import java.util.UUID

/**
 * Transport-neutral envelope helpers for the current line-based mesh transport.
 * This module deliberately contains no Activity, View, Bluetooth, or Wi-Fi code.
 */
object MeshHelper {
    private val seen = LinkedHashSet<String>()
    private const val ID_KEY = "mesh_node_id"
    private const val MAX_TTL = 12
    private const val MAX_SEEN = 1_000
    private const val MAX_PACKET_CHARS = 65_536

    fun nodeId(ctx: Context): String {
        val prefs = ctx.getSharedPreferences("nothing_prefs", Context.MODE_PRIVATE)
        val saved = prefs.getString(ID_KEY, null)
        if (!saved.isNullOrBlank()) {
            try {
                UUID.fromString(saved)
                return saved
            } catch (_: Exception) { }
        }
        val created = UUID.randomUUID().toString()
        if (!prefs.edit().putString(ID_KEY, created).commit()) {
            throw IllegalStateException("Could not persist the local Mesh Node ID")
        }
        return created
    }

    fun wrap(
        body: String,
        ttl: Int = 4,
        origin: String = "node",
        destination: String = "ALL"
    ): String {
        require(origin.isNotBlank()) { "Origin node ID must not be blank" }
        require(destination.isNotBlank()) { "Destination node ID must not be blank" }
        require(body.length <= MAX_PACKET_CHARS - 256) { "Packet body is too large" }
        val safeTtl = ttl.coerceIn(0, MAX_TTL)
        return "MESH|${UUID.randomUUID()}|$safeTtl|$origin|$destination|$body"
    }

    fun parse(raw: String): Array<String>? {
        if (raw.length > MAX_PACKET_CHARS) return null
        val parts = raw.split("|", limit = 6)
        if (parts.size != 6 || parts[0] != "MESH") return null
        if (parts[1].isBlank() || parts[3].isBlank() || parts[4].isBlank()) return null
        if (parts[3].length > 64 || parts[4].length > 64) return null
        try { UUID.fromString(parts[1]) } catch (_: Exception) { return null }
        val ttl = parts[2].toIntOrNull() ?: return null
        if (ttl !in 0..MAX_TTL) return null
        return parts.toTypedArray()
    }

    @Synchronized
    fun hasSeen(id: String): Boolean = id.isNotBlank() && seen.contains(id)

    @Synchronized
    fun fresh(id: String): Boolean {
        if (id.isBlank() || seen.contains(id)) return false
        seen.add(id)
        while (seen.size > MAX_SEEN) {
            val iterator = seen.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            } else {
                break
            }
        }
        return true
    }

    fun relay(packet: Array<String>): String? {
        if (packet.size != 6 || packet[0] != "MESH") return null
        val ttl = packet[2].toIntOrNull() ?: return null
        if (ttl !in 2..MAX_TTL) return null
        if (packet[1].isBlank() || packet[3].isBlank() || packet[4].isBlank()) return null
        return listOf(packet[0], packet[1], (ttl - 1).toString(), packet[3], packet[4], packet[5])
            .joinToString("|")
    }
}
