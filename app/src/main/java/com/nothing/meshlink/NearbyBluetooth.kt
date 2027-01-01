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
import android.os.ParcelUuid
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class NearbyBluetooth(
    context: Context,
    private val onFound: (BluetoothDevice, Int) -> Unit,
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
            val previous = seen.put(address, now)
            if (previous == null || now - previous > 2500L) onFound(device, result.rssi)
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

    @SuppressLint("MissingPermission")
    fun startScan() {
        try {
            val a = adapter ?: run { onStatus("Bluetooth unavailable"); return }
            if (!a.isEnabled) { onStatus("Turn on Bluetooth to scan"); return }
            scanner = a.bluetoothLeScanner
            val activeScanner = scanner ?: run { onStatus("BLE scanning unavailable"); return }
            seen.clear()
            val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE_UUID)).build()
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            activeScanner.startScan(listOf(filter), settings, scanCallback)
            onStatus("Searching for NotHING users…")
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
    }

    @SuppressLint("MissingPermission")
    fun stopAll() {
        stopScan()
        try { advertiser?.stopAdvertising(advertiseCallback) } catch (_: Exception) {}
        advertiser = null
    }
}
