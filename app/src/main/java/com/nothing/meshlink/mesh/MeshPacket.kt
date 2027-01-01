package com.nothing.meshlink.mesh

object MeshType {
    const val TEXT = 1
    const val IMAGE = 2
    const val FILE = 3
    const val ACK = 4
    const val TYPING = 5
    const val HELLO = 6
}

data class MeshPacket(
    val msgId: Long,
    val srcId: Long,
    val dstId: Long,
    val ttl: Int = 4,
    val type: Int = MeshType.TEXT,
    val iv: ByteArray = ByteArray(0),
    val payload: ByteArray = ByteArray(0)
) {
    fun isBroadcast(): Boolean = dstId == 0L
    fun canRelay(): Boolean = ttl > 1
    fun relayCopy(): MeshPacket = copy(ttl = ttl - 1)
}
