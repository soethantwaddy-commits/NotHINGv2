package com.nothing.meshlink

import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.os.Handler
import android.os.Looper

class RadarScan(
    private val context: Context,
    private val onFound: (String, String, String) -> Unit,
    private val onStatus: (String) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var wifiManager: WifiP2pManager? = null
    private var wifiChannel: WifiP2pManager.Channel? = null
    private var scanning = false

    fun start(bt: BluetoothAdapter?) {
        if (scanning) return
        scanning = true
        onStatus("Scanning…")

        // 1. Paired Bluetooth
        try {
            bt?.bondedDevices?.forEach { d ->
                val name = try { d.name ?: d.address } catch (_: SecurityException) { d.address }
                onFound(name, d.address, "BT")
            }
        } catch (_: SecurityException) {}

        // 2. BLE Scan
        try {
            bt?.bluetoothLeScanner?.startScan(object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult?) {
                    val d = result?.device ?: return
                    val name = try { d.name ?: d.address } catch (_: SecurityException) { d.address }
                    handler.post { onFound(name, d.address, "BLE") }
                }
            })
        } catch (_: SecurityException) {}

        // 3. Wi-Fi Direct
        try {
            wifiManager = context.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
            wifiChannel = wifiManager?.initialize(context, Looper.getMainLooper()) {}
            wifiChannel?.let { ch ->
                wifiManager?.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() { onStatus("Wi-Fi P2P scanning…") }
                    override fun onFailure(reason: Int) { onStatus("Wi-Fi scan failed: $reason") }
                })
                wifiManager?.requestPeers(ch) { peers ->
                    peers?.deviceList?.forEach { dev: WifiP2pDevice ->
                        onFound(dev.deviceName, dev.deviceAddress, "WiFi")
                    }
                }
            }
        } catch (_: Exception) {}

        handler.postDelayed({ stop(bt) }, 12000)
    }

    fun stop(bt: BluetoothAdapter?) {
    scanning = false
    try {
        bt?.bluetoothLeScanner?.stopScan(object : ScanCallback() {})
    } catch (_: Exception) {}
    onStatus("Scan stopped")
    }
    fun isScanning() = scanning
}
