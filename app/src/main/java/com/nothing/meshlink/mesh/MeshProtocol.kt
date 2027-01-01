package com.nothing.meshlink.mesh

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

object MeshProtocol {
    private const val MAGIC = 0x4D4E
    private const val VERSION = 1
    private const val MAX_PAYLOAD = 2 * 1024 * 1024

    fun writePacket(out: OutputStream, p: MeshPacket) {
        val dos = DataOutputStream(out)
        dos.writeShort(MAGIC)
        dos.writeByte(VERSION)
        dos.writeByte(p.type)
        dos.writeByte(p.ttl)
        dos.writeLong(p.msgId)
        dos.writeLong(p.srcId)
        dos.writeLong(p.dstId)
        dos.writeInt(p.iv.size)
        dos.writeInt(p.payload.size)
        if (p.iv.isNotEmpty()) dos.write(p.iv)
        if (p.payload.isNotEmpty()) dos.write(p.payload)
        dos.flush()
    }

    fun readPacket(input: InputStream): MeshPacket? {
        val dis = DataInputStream(input)
        return try {
            val magic = dis.readUnsignedShort()
            if (magic != MAGIC) return null
            val ver = dis.readByte()
            if (ver.toInt() != VERSION) return null
            val type = dis.readByte().toInt()
            val ttl = dis.readByte().toInt()
            val msgId = dis.readLong()
            val srcId = dis.readLong()
            val dstId = dis.readLong()
            val ivLen = dis.readInt()
            val payLen = dis.readInt()
            if (ivLen < 0 || ivLen > 64 || payLen < 0 || payLen > MAX_PAYLOAD) return null
            val iv = ByteArray(ivLen).also { dis.readFully(it) }
            val payload = ByteArray(payLen).also { dis.readFully(it) }
            MeshPacket(msgId, srcId, dstId, ttl, type, iv, payload)
        } catch (_: Exception) { null }
    }
}
