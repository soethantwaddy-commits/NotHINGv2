package com.nothing.meshlink

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private val adapter: BluetoothAdapter? by lazy {
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        manager.adapter
    }

    private val appName = "NotHING MeshLink"

    private val uuid = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")

    private val mint = Color.rgb(0, 230, 190)
    private val dark = Color.rgb(10, 15, 19)
    private val panel = Color.rgb(22, 31, 36)

    @Volatile
    private var socket: BluetoothSocket? = null

    @Volatile
    private var serverSocket: BluetoothServerSocket? = null

    private lateinit var status: TextView
    private lateinit var messages: TextView
    private lateinit var input: EditText
    private lateinit var deviceList: LinearLayout

    private val permissionRequest = 100
    private val enableRequest = 101

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hideSystemUI()
        showWelcome()
    }

    // ================= FULL SCREEN =================

    private fun hideSystemUI() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.insetsController?.let {
                    it.hide(WindowInsets.Type.systemBars())
                    it.systemBarsBehavior =
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility =
                    (View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
            }
        } catch (e: Exception) {
            // ignore
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUI()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    // ================= DESIGN HELPERS =================

    private fun makeRoot(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(20), dp(22), dp(20))
            setBackgroundColor(dark)
        }
    }

    private fun makeText(value: String, size: Float, color: Int = Color.WHITE): TextView {
        return TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
        }
    }

    private fun makeButton(textValue: String, action: () -> Unit): Button {
        return Button(this).apply {
            text = textValue
            textSize = 16f
            isAllCaps = false
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD

            background = GradientDrawable().apply {
                setColor(panel)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), mint)
            }

            setOnClickListener { action() }
        }
    }

    private fun buttonParams(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(58)
        ).apply {
            bottomMargin = dp(12)
        }
    }

    private fun setScreen(view: View) {
        setContentView(view)
        hideSystemUI()
    }

    // ================= LANGUAGE =================

    private fun setLanguage(langTag: String) {
        getSharedPreferences("lang_prefs", Context.MODE_PRIVATE)
            .edit().putString("app_lang", langTag).apply()
        AppCompatDelegate.setApplicationLocales(
            LocaleListCompat.forLanguageTags(langTag)
        )
        recreate()
    }

    // ================= WELCOME SCREEN =================

    private fun showWelcome() {
        val root = FrameLayout(this)

        val picture = ImageView(this).apply {
            setImageResource(R.drawable.welcome_community)
            scaleType = ImageView.ScaleType.CENTER_CROP
            isClickable = false
            isFocusable = false
            contentDescription = "Welcome to NotHING Community"
        }

        root.addView(
            picture,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val overlay = View(this).apply {
            setBackgroundColor(0x44000000)
            isClickable = false
        }

        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(25), dp(24), dp(20))
        }

        val logo = ImageView(this).apply {
            setImageResource(R.drawable.meshlink_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        content.addView(logo, LinearLayout.LayoutParams(dp(80), dp(80)))

        val title = makeText(getString(R.string.welcome_title), 28f)
        title.setTypeface(null, Typeface.BOLD)
        content.addView(title)

        val subtitle = makeText(getString(R.string.welcome_subtitle), 16f)
        subtitle.setPadding(0, dp(8), 0, dp(8))
        content.addView(subtitle)

        content.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        content.addView(makeText(getString(R.string.welcome_stay), 19f))

        val start = Button(this).apply {
            text = getString(R.string.get_started)
            textSize = 18f
            isAllCaps = false
            setTextColor(dark)
            typeface = Typeface.DEFAULT_BOLD

            background = GradientDrawable().apply {
                setColor(mint)
                cornerRadius = dp(18).toFloat()
            }

            setOnClickListener { showMainMenu() }
        }

        content.addView(
            start,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(58)
            ).apply {
                topMargin = dp(20)
            }
        )

        val footer = makeText(getString(R.string.just_nothing), 14f)
        footer.setPadding(0, dp(22), 0, dp(8))
        content.addView(footer)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(content)
        }

        root.addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        setScreen(root)
    }

    // ================= MAIN MENU =================

    private fun showMainMenu() {
        val root = makeRoot()

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val logo = ImageView(this).apply {
            setImageResource(R.drawable.meshlink_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        content.addView(logo, LinearLayout.LayoutParams(dp(105), dp(105)))

        val brand = makeText(getString(R.string.app_brand), 28f, mint)
        brand.setTypeface(null, Typeface.BOLD)
        content.addView(brand)

        content.addView(makeText(getString(R.string.app_subtitle), 23f))

        val tagline = makeText(getString(R.string.tagline), 14f, Color.LTGRAY)
        tagline.setPadding(0, dp(8), 0, dp(25))
        content.addView(tagline)

        content.addView(
            makeButton(getString(R.string.menu_chat)) {
                showBluetoothUI()
                checkPermissions()
            },
            buttonParams()
        )
        content.addView(
            makeButton(getString(R.string.menu_wifi)) { showComingSoon(getString(R.string.menu_wifi)) },
            buttonParams()
        )
        content.addView(
            makeButton(getString(R.string.menu_mesh)) { showComingSoon(getString(R.string.menu_mesh)) },
            buttonParams()
        )
        content.addView(
            makeButton(getString(R.string.menu_contacts)) { showComingSoon(getString(R.string.menu_contacts)) },
            buttonParams()
        )
        content.addView(
            makeButton(getString(R.string.menu_settings)) { showSettings() },
            buttonParams()
        )
        content.addView(
            makeButton(getString(R.string.menu_about)) { showAbout() },
            buttonParams()
        )

        val footer = makeText(getString(R.string.just_nothing), 13f, mint)
        footer.setPadding(0, dp(24), 0, dp(10))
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

        setScreen(root)
    }

    // ================= COMING SOON =================

    private fun showComingSoon(feature: String) {
        val root = makeRoot()
        root.addView(makeText(feature, 27f, mint))

        val message = makeText("Coming Soon", 20f)
        message.setPadding(0, dp(35), 0, dp(35))
        root.addView(message)

        root.addView(
            makeButton("Back to Main Menu") { showMainMenu() },
            buttonParams()
        )
        setScreen(root)
    }

    // ================= SETTINGS =================

    private fun showSettings() {
        val root = makeRoot()

        val title = makeText(getString(R.string.menu_settings), 27f, mint)
        title.setPadding(0, dp(20), 0, dp(25))
        root.addView(title)

        val langLabel = makeText(getString(R.string.settings_language), 18f, Color.WHITE)
        langLabel.setTypeface(null, Typeface.BOLD)
        langLabel.setPadding(0, dp(10), 0, dp(12))
        root.addView(langLabel)

        val currentLang = getSharedPreferences("lang_prefs", Context.MODE_PRIVATE)
            .getString("app_lang", "en-US") ?: "en-US"

        val langRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val enBtn = makeButton(getString(R.string.lang_english)) {
            setLanguage("en-US")
        }
        val myBtn = makeButton(getString(R.string.lang_burmese)) {
            setLanguage("my")
        }

        if (currentLang == "en-US") {
            enBtn.background = GradientDrawable().apply {
                setColor(mint)
                cornerRadius = dp(16).toFloat()
            }
            enBtn.setTextColor(dark)
        } else {
            myBtn.background = GradientDrawable().apply {
                setColor(mint)
                cornerRadius = dp(16).toFloat()
            }
            myBtn.setTextColor(dark)
        }

        langRow.addView(enBtn, LinearLayout.LayoutParams(0, dp(52), 1f).apply {
            rightMargin = dp(8)
        })
        langRow.addView(myBtn, LinearLayout.LayoutParams(0, dp(52), 1f).apply {
            leftMargin = dp(8)
        })

        root.addView(langRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(25)
        })

        val info = makeText(
            """
            NotHING MeshLink

            Version 1.0.0

            Developer: JUST NotHING

            Offline communication project.
            """.trimIndent(),
            16f,
            Color.LTGRAY
        )
        info.setPadding(0, dp(20), 0, dp(30))
        root.addView(info)

        root.addView(
            makeButton("Back to Main Menu") { showMainMenu() },
            buttonParams()
        )
        setScreen(root)
    }

    // ================= ABOUT =================

    private fun showAbout() {
        val root = makeRoot()
        root.addView(makeText(getString(R.string.menu_about) + " NotHING", 26f, mint))

        val info = makeText(
            "NotHING MeshLink\n\n" +
                getString(R.string.tagline) + "\n\n" +
                "Developer: JUST NotHING",
            17f,
            Color.LTGRAY
        )
        info.setPadding(0, dp(30), 0, dp(30))
        root.addView(info)

        root.addView(
            makeButton("Back to Main Menu") { showMainMenu() },
            buttonParams()
        )
        setScreen(root)
    }

    // ================= BLUETOOTH CHAT SCREEN =================

    private fun showBluetoothUI() {
        val root = makeRoot()

        val title = makeText("Bluetooth & Chat", 24f, mint)

        status = makeText("Bluetooth not connected", 15f, Color.LTGRAY)
        status.setPadding(0, dp(12), 0, dp(12))

        val listenButton = makeButton("Listen") { startListening() }
        val refreshButton = makeButton("Find Paired Devices") { showDevices() }

        deviceList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        messages = TextView(this).apply {
            text = "Chat messages will appear here"
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(15), dp(10), dp(15))
        }

        input = EditText(this).apply {
            hint = "Type a message"
            textSize = 16f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(panel)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), mint)
            }
        }

        val sendButton = makeButton("Send Message") { sendMessage() }

        root.addView(title)
        root.addView(status)
        root.addView(listenButton, buttonParams())
        root.addView(refreshButton, buttonParams())
        root.addView(deviceList)

        val messageWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(messages)
        }
        val messageScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            addView(messageWrapper)
        }

        root.addView(
            messageScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        root.addView(
            input,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(52)
            )
        )
        root.addView(sendButton, buttonParams())
        root.addView(
            makeButton("Back to Main Menu") { showMainMenu() },
            buttonParams()
        )

        setScreen(root)
    }

    // ================= BLUETOOTH PERMISSIONS =================

    private fun checkPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            val permissions = arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            )

            val missing = permissions.filter {
                checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
            }

            if (missing.isNotEmpty()) {
                requestPermissions(missing.toTypedArray(), permissionRequest)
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
        super.onRequestPermissionsResult(requestCode, permissions, results)

        if (requestCode == permissionRequest) {
            if (results.isNotEmpty() &&
                results.all { it == PackageManager.PERMISSION_GRANTED }
            ) {
                showDevices()
            } else {
                status.text = "Bluetooth permission required"
            }
        }
    }

    private fun hasPermission(): Boolean {
        return Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    }

    // ================= FIND PAIRED DEVICES =================

    private fun showDevices() {
        if (!hasPermission()) return

        val bluetooth = adapter ?: run {
            status.text = "Bluetooth not supported"
            return
        }

        try {
            if (!bluetooth.isEnabled) {
                @Suppress("DEPRECATION")
                startActivityForResult(
                    Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE),
                    enableRequest
                )
                return
            }

            deviceList.removeAllViews()

            val devices = bluetooth.bondedDevices

            if (devices.isEmpty()) {
                status.text = "No paired devices found"
                return
            }

            for (device in devices) {
                val button = Button(this).apply {
                    text = try {
                        device.name ?: device.address
                    } catch (_: SecurityException) {
                        device.address
                    }
                    isAllCaps = false
                    setOnClickListener { connectDevice(device) }
                }
                deviceList.addView(button)
            }

            status.text = "Select a paired device to connect"
        } catch (e: SecurityException) {
            status.text = "Bluetooth permission denied"
        }
    }

    // ================= LISTEN FOR CONNECTION =================

    private fun startListening() {
        if (!hasPermission()) {
            checkPermissions()
            return
        }

        val bluetooth = adapter ?: return

        thread {
            try {
                serverSocket =
                    bluetooth.listenUsingRfcommWithServiceRecord(appName, uuid)

                runOnUiThread { status.text = "Waiting for connection..." }

                val accepted = serverSocket!!.accept()
                socket = accepted
                serverSocket?.close()
                serverSocket = null

                runOnUiThread { status.text = "Connected!" }

                receiveMessages(accepted)
            } catch (e: IOException) {
                runOnUiThread {
                    status.text = "Connection closed"
                }
            }
        }
    }

// ================= CONNECT DEVICE =================

private fun connectDevice(device: BluetoothDevice) {
    if (!hasPermission()) {
        checkPermissions()
        return
    }

    thread {
        try {
            adapter?.cancelDiscovery()

            val newSocket = device.createRfcommSocketToServiceRecord(uuid)
            newSocket.connect()
            socket = newSocket

            val deviceName = try {
                device.name ?: "Device"
            } catch (_: SecurityException) {
                "Device"
            }

            runOnUiThread { status.text = "Connected to $deviceName" }
            receiveMessages(newSocket)
        } catch (e: Exception) {
            runOnUiThread {
                status.text = "Connection failed: ${e.message}"
            }
        }
    }
}

// ================= SEND MESSAGE =================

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
            runOnUiThread { status.text = "Send failed" }
        }
    }
}

// ================= RECEIVE MESSAGE =================

private fun receiveMessages(currentSocket: BluetoothSocket) {
    thread {
        try {
            val reader = currentSocket.inputStream.bufferedReader()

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
}}
