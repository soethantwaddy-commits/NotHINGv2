package com.nothing.meshlink.domain.model

data class ConnectionOverview(
    val bluetoothPeers: Int = 0,
    val wifiDirectPeers: Int = 0,
    val meshPeers: Int = 0
)
