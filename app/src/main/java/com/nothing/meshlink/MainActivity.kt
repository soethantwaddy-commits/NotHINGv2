package com.nothing.meshlink

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import android.graphics.Color
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private val adapter: BluetoothAdapter? =
        BluetoothAdapter.getDefaultAdapter()

    private val appName = "NotHING MeshLink"

    private val uuid = UUID.fromString(
        "fa87c0d0-afac-11de-8a39-0800200c9a66"
    )

    private var socket: BluetoothSocket? = null
    private var serverSocket: BluetoothServerSocket? = null

    private lateinit var status: TextView
    private lateinit var messages: TextView
    private lateinit var input: EditText
    private lateinit var deviceList: LinearLayout

    private val permissionRequest = 100

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showWelcome()
    }

    private fun makeButton(
        textValue: String,
        action: () -> Unit
    ): Button {
        return Button(this).apply {
            text = textValue
            textSize = 17f
            isAllCaps = false
            setOnClickListener { action() }
        }
    }

    private fun makeRoot(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24, 24, 24, 24)
            setBackgroundColor(Color.WHITE)
        }
    }

    private fun showWelcome() {
        val root = makeRoot()

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val logo = ImageView(this).apply {
            setImageResource(R.drawable.meshlink_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        val logoSize =
            (95 * resources.displayMetrics.density).toInt()

        content.addView(
            logo,
            LinearLayout.LayoutParams(logoSize, logoSize)
        )

        val title = TextView(this).apply {
            text = "NotHING MeshLink"
            textSize = 27f
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
        }

        content.addView(title)

        val welcome = TextView(this).apply {
            text = "Welcome"
            textSize = 25f
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 8)
        }

        content.addView(welcome)

        val subtitle = TextView(this).apply {
            text = "Welcome to the NotHING Community"
            textSize = 17f
            setTextColor(Color.DKGRAY)
            gravity = Gravity.CENTER
        }

        content.addView(subtitle)

        val picture = ImageView(this).apply {
    setImageResource(R.drawable.welcome_community)
    scaleType = ImageView.ScaleType.FIT_CENTER
    contentDescription = "Myanmar ethnic children community"

    setOnClickListener {
        showMainMenu()
    }
        }

        content.addView(
            picture,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (340 * resources.displayMetrics.density).toInt()
            ).apply {
                topMargin = 12
                bottomMargin = 12
            }
        )

        val slogan = TextView(this).apply {
            text = "Let's Stay Connected"
            textSize = 18f
            setTextColor(Color.DKGRAY)
            gravity = Gravity.CENTER
        }

        content.addView(slogan)

        val start = makeButton("Get Started") {
            showMainMenu()
        }

        content.addView(
            start,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                60
            ).apply {
                topMargin = 20
            }
        )

        val footer = TextView(this).apply {
            text = "JUST NotHING"
            textSize = 14f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 12)
        }

        content.addView(footer)

        scroll.addView(content)
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        setContentView(root)
    }

    private fun showMainMenu() {
        val root = makeRoot()

        val logo = ImageView(this).apply {
            setImageResource(R.drawable.meshlink_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        val size =
            (110 * resources.displayMetrics.density).toInt()

        root.addView(
            logo,
            LinearLayout.LayoutParams(size, size)
        )

        val title = TextView(this).apply {
            text = "NotHING MeshLink"
            textSize = 25f
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 24)
        }

        root.addView(title)

        root.addView(
            makeButton("Bluetooth & Chat") {
                showBluetoothUI()
                checkPermissions()
            },
            buttonParams()
        )

        root.addView(
            makeButton("Wi-Fi Direct") {
                showComingSoon("Wi-Fi Direct")
            },
            buttonParams()
        )

        root.addView(
            makeButton("Mesh Network") {
                showComingSoon("Mesh Network")
            },
            buttonParams()
        )

        root.addView(
            makeButton("Settings") {
                showSettings()
            },
            buttonParams()
        )

        val footer = TextView(this).apply {
            text = "JUST NotHING"
            textSize = 14f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
            setPadding(0, 30, 0, 0)
        }

        root.addView(footer)

        setContentView(root)
    }

    private fun buttonParams(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            60
        ).apply {
            bottomMargin = 12
        }
    }

    private fun showComingSoon(feature: String) {
        val root = makeRoot()

        val title = TextView(this).apply {
            text = feature
            textSize = 25f
            setTextColor(Color.BLACK)
        }

        root.addView(title)

        val message = TextView(this).apply {
            text = "Coming Soon"
            textSize = 20f
            setTextColor(Color.DKGRAY)
            setPadding(0, 30, 0, 30)
        }

        root.addView(message)

        root.addView(makeButton("Back to Main Menu") {
            showMainMenu()
        })

        setContentView(root)
    }

    private fun showSettings() {
        val root = makeRoot()

        val title = TextView(this).apply {
            text = "Settings"
            textSize = 26f
            setTextColor(Color.BLACK)
        }

        root.addView(title)

        val info = TextView(this).apply {
            text = """
                NotHING MeshLink
                Version 1.0.0

                Developer: JUST NotHING

                Offline communication project.
            """.trimIndent()
            textSize = 17f
            setTextColor(Color.DKGRAY)
            setPadding(0, 24, 0, 24)
        }

        root.addView(info)

        root.addView(makeButton("Back to Main Menu") {
            showMainMenu()
        })

        setContentView(root)
    }

    private fun showBluetoothUI() {
        val root = makeRoot()

        val title = TextView(this).apply {
            text = "Bluetooth & Chat"
            textSize = 25f
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
        }

        status = TextView(this).apply {
            text = "Bluetooth not connected"
            textSize = 16f
            setTextColor(Color.DKGRAY)
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 16)
        }

        val listenButton = makeButton("Listen") {
            startListening()
        }

        val refreshButton = makeButton("Find Paired Devices") {
            showDevices()
        }

        deviceList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        messages = TextView(this).apply {
            text = "Chat messages will appear here"
            textSize = 16f
            setTextColor(Color.BLACK)
            setPadding(8, 16, 8, 16)
        }

        input = EditText(this).apply {
            hint = "Type a message"
            textSize = 16f
        }

        val sendButton = makeButton("Send Message") {
            sendMessage()
        }

        root.addView(title)
        root.addView(status)
        root.addView(listenButton)
        root.addView(refreshButton)
        root.addView(deviceList)

        val scroll = ScrollView(this)
        scroll.addView(messages)

        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        root.addView(input)
        root.addView(sendButton)

        root.addView(
            makeButton("Back to Main Menu") {
                showMainMenu()
            }
        )

        setContentView(root)
    }

    private fun checkPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            val permissions = arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            )

            val missing = permissions.filter {
                checkSelfPermission(it) !=
                    PackageManager.PERMISSION_GRANTED
            }

            if (missing.isNotEmpty()) {
                requestPermissions(
                    missing.toTypedArray(),
                    permissionRequest
                )
                return
            }
        }

        showDevices()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        results: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode, permissions, results
        )

        if (requestCode == permissionRequest &&
            results.all { it == PackageManager.PERMISSION_GRANTED }
        ) {
            showDevices()
        } else if (requestCode == permissionRequest) {
            status.text = "Bluetooth permission required"
        }
    }

    private fun showDevices() {
        if (!hasPermission()) return

        val bluetooth = adapter ?: run {
            status.text = "Bluetooth not supported"
            return
        }

        if (!bluetooth.isEnabled) {
            startActivityForResult(
                Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE),
                101
            )
            return
        }

        deviceList.removeAllViews()

        try {
            val devices = bluetooth.bondedDevices

            if (devices.isEmpty()) {
                status.text = "No paired devices found"
                return
            }

            for (device in devices) {
                val button = Button(this).apply {
                    text = device.name ?: device.address
                    setOnClickListener {
                        connectDevice(device)
                    }
                }

                deviceList.addView(button)
            }

            status.text = "Select a paired device to connect"

        } catch (e: SecurityException) {
            status.text = "Bluetooth permission denied"
        }
    }

    private fun hasPermission(): Boolean {
        return Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
    }

    private fun startListening() {
        if (!hasPermission()) {
            checkPermissions()
            return
        }

        val bluetooth = adapter ?: return

        thread {
            try {
                serverSocket =
                    bluetooth.listenUsingRfcommWithServiceRecord(
                        appName, uuid
                    )

                runOnUiThread {
                    status.text = "Waiting for connection..."
                }

                val accepted = serverSocket!!.accept()
                socket = accepted
                serverSocket?.close()

                runOnUiThread {
                    status.text = "Connected!"
                }

                receiveMessages(accepted)

            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Listen failed: ${e.message}"
                }
            }
        }
    }

    private fun connectDevice(device: BluetoothDevice) {
        if (!hasPermission()) {
            checkPermissions()
            return
        }

        thread {
            try {
                adapter?.cancelDiscovery()

                val newSocket =
                    device.createRfcommSocketToServiceRecord(uuid)

                newSocket.connect()
                socket = newSocket

                runOnUiThread {
                    status.text = "Connected to ${device.name}"
                }

                receiveMessages(newSocket)

            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Connection failed: ${e.message}"
                }
            }
        }
    }

    private fun sendMessage() {
        val message = input.text.toString().trim()

        if (message.isEmpty()) return

        val currentSocket = socket

        if (currentSocket == null || !currentSocket.isConnected) {
            status.text = "Connect to a device first"
            return
        }

        thread {
            try {
                currentSocket.outputStream.write(
                    (message + "\n").toByteArray(Charsets.UTF_8)
                )

                currentSocket.outputStream.flush()

                runOnUiThread {
                    messages.append("\nMe: $message")
                    input.text.clear()
                }

            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Send failed"
                }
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

                    runOnUiThread {
                        messages.append("\nFriend: $message")
                    }
                }

            } catch (e: IOException) {
                runOnUiThread {
                    status.text = "Connection closed"
                }
            }
        }
    }

    override fun onBackPressed() {
        showMainMenu()
    }

    override fun onDestroy() {
        try {
            socket?.close()
            serverSocket?.close()
        } catch (_: IOException) {
        }

        super.onDestroy()
    }
}
