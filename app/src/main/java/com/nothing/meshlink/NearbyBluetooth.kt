package com.nothing.meshlink

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.ParcelUuid
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class NearbyBluetooth(
    private val context: Context,
    private val onFound: (BluetoothDevice, Int, Boolean) -> Unit,
    private val onStatus: (String) -> Unit
) {
    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("6e6f7468-696e-472d-9a11-4d6573684c6b")
    }

    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private val seen = ConcurrentHashMap<String, Long>()

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            onStatus("Visible to nearby NotHING users")
        }
        override fun onStartFailure(errorCode: Int) {
            onStatus("Nearby visibility unavailable ($errorCode)")
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val address = try { device.address } catch (_: SecurityException) { return }
            val now = System.currentTimeMillis()
            seen[address] = now
            val isMeshLink = result.scanRecord?.serviceUuids?.any { it.uuid == SERVICE_UUID } == true
            onFound(device, result.rssi, isMeshLink)
        }
        override fun onScanFailed(errorCode: Int) {
            onStatus("Radar scan failed ($errorCode)")
        }
    }

    @SuppressLint("MissingPermission")
    fun startAdvertising() {
        try {
            val a = adapter ?: run { onStatus("Bluetooth unavailable"); return }
            advertiser = a.bluetoothLeAdvertiser
            val service = advertiser ?: run { onStatus("BLE advertising is not supported"); return }
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_LOW)
                .setConnectable(true)
                .build()
            val data = AdvertiseData.Builder()
                .addServiceUuid(ParcelUuid(SERVICE_UUID))
                .setIncludeDeviceName(false)
                .build()
            service.stopAdvertising(advertiseCallback)
            service.startAdvertising(settings, data, advertiseCallback)
        } catch (e: SecurityException) {
            onStatus("Bluetooth permission required")
        } catch (e: Exception) {
            onStatus("Nearby visibility could not start")
        }
    }

    private val classicReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothDevice.ACTION_FOUND) return
            @Suppress("DEPRECATION")
            val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE) as? BluetoothDevice ?: return
            val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
            val address = try { device.address } catch (_: SecurityException) { return }
            seen[address] = System.currentTimeMillis()
            onFound(device, rssi, false)
        }
    }
    private var receiverRegistered = false

    @SuppressLint("MissingPermission")
    fun startScan() {
        try {
            val a = adapter ?: run { onStatus("Bluetooth unavailable"); return }
            if (!a.isEnabled) { onStatus("Turn on Bluetooth to scan"); return }
            seen.clear()
            scanner = a.bluetoothLeScanner
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            try {
                scanner?.startScan(null, settings, scanCallback)
            } catch (_: Exception) {
                scanner = null
            }

            if (!receiverRegistered) {
                val filter = IntentFilter(BluetoothDevice.ACTION_FOUND)
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    context.registerReceiver(classicReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    context.registerReceiver(classicReceiver, filter)
                }
                receiverRegistered = true
            }
            a.cancelDiscovery()
            val classicStarted = a.startDiscovery()
            if (scanner == null && !classicStarted) {
                onStatus("Could not start radar scan")
                stopScan()
                return
            }
            onStatus("Searching nearby Bluetooth devices…")
        } catch (e: SecurityException) {
            onStatus("Bluetooth permission required")
        } catch (e: Exception) {
            onStatus("Could not start radar scan")
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        try { scanner?.stopScan(scanCallback) } catch (_: Exception) {}
        scanner = null
        try { adapter?.cancelDiscovery() } catch (_: Exception) {}
        if (receiverRegistered) {
            try { context.unregisterReceiver(classicReceiver) } catch (_: Exception) {}
            receiverRegistered = false
        }
    }

    @SuppressLint("MissingPermission")
    fun stopAll() {
        stopScan()
        try { advertiser?.stopAdvertising(advertiseCallback) } catch (_: Exception) {}
        advertiser = null
    }
}
