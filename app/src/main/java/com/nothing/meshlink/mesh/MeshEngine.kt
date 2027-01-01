package com.nothing.meshlink.mesh

import android.content.Context
import java.io.OutputStream
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

object MeshEngine {
    private val seen = ConcurrentHashMap.newKeySet<Long>()
    private val rnd = SecureRandom()

    fun nodeId(): Long = (rnd.nextLong() and Long.MAX_VALUE)

    fun buildOutgoing(
        ctx: Context, srcId: Long, dstId: Long, type: Int, plain: ByteArray, ttl: Int = 4
    ): MeshPacket {
        val msgId = (System.currentTimeMillis() shl 16) xor (rnd.nextInt(65535).toLong())
        return if (MeshCrypto.isEnabled(ctx)) {
            val pair = MeshCrypto.encrypt(ctx, plain)
                ?: return MeshPacket(msgId, srcId, dstId, ttl, type, ByteArray(0), plain)
            MeshPacket(msgId, srcId, dstId, ttl, type, pair.first, pair.second)
        } else {
            MeshPacket(msgId, srcId, dstId, ttl, type, ByteArray(0), plain)
        }
    }

    fun sendOrQueue(ctx: Context, out: OutputStream?, packet: MeshPacket): Boolean {
        return try {
            if (out != null) {
                MeshProtocol.writePacket(out, packet)
                true
            } else {
                MeshStoreForward.enqueue(ctx, packet)
                false
            }
        } catch (_: Exception) {
            MeshStoreForward.enqueue(ctx, packet)
            false
        }
    }

    fun onReceived(ctx: Context, packet: MeshPacket, myId: Long, relayOut: OutputStream?): ByteArray? {
        if (!seen.add(packet.msgId)) return null
        if (seen.size > 500) seen.clear()

        val isForMe = packet.dstId == 0L || packet.dstId == myId
        if (isForMe) {
            MeshStoreForward.remove(ctx, packet.msgId)
            return if (packet.iv.isNotEmpty()) MeshCrypto.decrypt(ctx, packet.iv, packet.payload) else packet.payload
        }
        if (packet.canRelay()) {
            val relayed = packet.relayCopy()
            if (relayOut != null) {
                try { MeshProtocol.writePacket(relayOut, relayed) }
                catch (_: Exception) { MeshStoreForward.enqueue(ctx, relayed) }
            } else {
                MeshStoreForward.enqueue(ctx, relayed)
            }
        }
        return null
    }
}
