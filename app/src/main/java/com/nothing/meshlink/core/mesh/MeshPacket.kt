package com.nothing.meshlink.core.mesh

data class MeshPacket(
    val packetId: String,
    val sourceNodeId: String,
    val destinationNodeId: String?,
    val ttl: Int,
    val payload: String
)
