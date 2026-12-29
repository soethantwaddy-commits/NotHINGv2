package com.nothing.meshlink

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread

class ChatConnection(
    private val context: Context,
    private val appName: String = "NotHING MeshLink",
    private val uuid: UUID = UUID.fromString(
        "fa87c0d0-afac-11de-8a39-0800200c9a66"
    )
) {

    interface Listener {
        fun onStatus(message: String)
        fun onMessageReceived(message: String)
        fun onMessageSent(message: String)
        fun onConnected(deviceName: String?)
    }

    private val adapter: BluetoothAdapter? =
        BluetoothAdapter.getDefaultAdapter()

    private var socket: BluetoothSocket? = null
    private var serverSocket: BluetoothServerSocket? = null
    private var listener: Listener? = null

    fun setListener(l: Listener?) {
        listener = l
    }

    fun isBluetoothSupported(): Boolean = adapter != null

    fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

    fun getBondedDevices(): List<BluetoothDevice> {
        if (!hasPermission()) return emptyList()
        return try {
            adapter?.bondedDevices?.toList() ?: emptyList()
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    fun hasPermission(): Boolean {
        return Build.VERSION.SDK_INT < 31 ||
            context.checkSelfPermission(
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
    }

    fun cancelDiscovery() {
        try {
            adapter?.cancelDiscovery()
        } catch (_: SecurityException) {
        }
    }

    fun startListening() {
        if (!hasPermission()) {
            listener?.onStatus("Bluetooth permission required")
            return
        }
        val bluetooth = adapter ?: run {
            listener?.onStatus("Bluetooth not supported")
            return
        }

        cancelDiscovery()

        thread {
            try {
                serverSocket =
                    bluetooth.listenUsingRfcommWithServiceRecord(
                        appName, uuid
                    )

                listener?.onStatus("Waiting for connection...")

                val accepted = serverSocket!!.accept()
                socket = accepted
                serverSocket?.close()
                serverSocket = null

                listener?.onConnected(accepted.remoteDevice?.name)
                receiveMessages(accepted)

            } catch (e: Exception) {
                listener?.onStatus("Listen failed: ${e.message}")
            }
        }
    }

    fun connectToDevice(device: BluetoothDevice) {
        if (!hasPermission()) {
            listener?.onStatus("Bluetooth permission required")
            return
        }

        thread {
            try {
                cancelDiscovery()

                val newSocket =
                    device.createRfcommSocketToServiceRecord(uuid)

                newSocket.connect()
                socket = newSocket

                listener?.onConnected(device.name)
                receiveMessages(newSocket)

            } catch (e: Exception) {
                listener?.onStatus("Connection failed: ${e.message}")
            }
        }
    }

    fun sendMessage(message: String) {
        val currentSocket = socket

        if (currentSocket == null || !currentSocket.isConnected) {
            listener?.onStatus("Connect to a device first")
            return
        }

        thread {
            try {
                currentSocket.outputStream.write(
                    (message + "\n").toByteArray(Charsets.UTF_8)
                )
                currentSocket.outputStream.flush()

                listener?.onMessageSent(message)

            } catch (e: Exception) {
                listener?.onStatus("Send failed: ${e.message}")
                closeQuietly()
            }
        }
    }

    private fun receiveMessages(currentSocket: BluetoothSocket) {
        thread {
            try {
                val reader =
                    currentSocket.inputStream.bufferedReader()

                while (currentSocket.isConnected) {
                    val message = reader.readLine() ?: break
                    listener?.onMessageReceived(message)
                }
                listener?.onStatus("Connection closed")

            } catch (e: IOException) {
                listener?.onStatus("Connection closed")
            } finally {
                closeQuietly()
            }
        }
    }

    private fun closeQuietly() {
        try {
            socket?.close()
        } catch (_: IOException) {
        }
        try {
            serverSocket?.close()
        } catch (_: IOException) {
        }
        socket = null
        serverSocket = null
    }

    fun shutdown() {
        closeQuietly()
        listener = null
    }
}
