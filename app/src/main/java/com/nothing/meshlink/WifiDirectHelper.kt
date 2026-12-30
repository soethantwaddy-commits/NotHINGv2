package com.nothing.meshlink

import android.content.Context
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.WifiP2pConfig
import android.os.Looper

class WifiDirectHelper(private val context: Context) {
    private val manager: WifiP2pManager? =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null

    fun init() {
        channel = manager?.initialize(context, Looper.getMainLooper()) {}
    }

    fun discover(onDone: (Boolean, String) -> Unit) {
        manager?.discoverPeers(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = onDone(true, "Discovering…")
            override fun onFailure(reason: Int) = onDone(false, "Failed: $reason")
        })
    }

    fun connect(device: WifiP2pDevice, onDone: (Boolean, String) -> Unit) {
        val config = WifiP2pManager.WifiP2pConfig().apply {
            deviceAddress = device.deviceAddress
        }
        manager?.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = onDone(true, "Connecting…")
            override fun onFailure(reason: Int) = onDone(false, "Connect failed: $reason")
        })
    }

    fun disconnect(onDone: (Boolean, String) -> Unit) {
        manager?.removeGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = onDone(true, "Disconnected")
            override fun onFailure(reason: Int) = onDone(false, "Disconnect failed: $reason")
        })
    }

    fun requestPeers(onPeers: (List<WifiP2pDevice>) -> Unit) {
        try {
            manager?.requestPeers(channel) { peers ->
                onPeers(peers?.deviceList?.toList() ?: emptyList())
            }
        } catch (_: SecurityException) {}
    }
}
