package com.nothing.meshlink.data.model

data class Peer(
    val id: String,
    val displayName: String,
    val transport: Transport,
    val isConnected: Boolean = false
) {
    enum class Transport { BLUETOOTH, WIFI_DIRECT }
}
