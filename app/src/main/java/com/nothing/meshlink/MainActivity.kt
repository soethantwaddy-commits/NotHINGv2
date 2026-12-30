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
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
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
    private val gray = Color.rgb(170, 180, 185)

    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var serverSocket: BluetoothServerSocket? = null

    private lateinit var status: TextView
    private lateinit var messages: LinearLayout
    private lateinit var input: EditText
    private lateinit var deviceList: LinearLayout
    private lateinit var contactsList: LinearLayout

    private val permissionRequest = 100
    private val enableRequest = 101
    private var currentScreen = "welcome"

    private val prefs by lazy {
        getSharedPreferences("nothing_prefs", Context.MODE_PRIVATE)
    }
private val radar by lazy {
    RadarScan(this, { name, addr, type ->
        runOnUiThread { addRadarDevice(name, addr, type) }
    }, { msg -> runOnUiThread { radarStatus?.text = msg } })
}
private val wifiHelper by lazy { WifiDirectHelper(this) }
private var radarStatus: TextView? = null
private var radarList: LinearLayout? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when (currentScreen) {
                    "home", "welcome" -> showExitDialog()
                    else -> showMainMenu()
                }
            }
        })

        hideSystemUI()
        showWelcome()
    }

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
        } catch (_: Exception) {}
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUI()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun makeRoot(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(22), dp(20), dp(22), dp(20))
        setBackgroundColor(dark)
    }

    private fun makeText(value: String, size: Float, color: Int = Color.WHITE): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
        }

    private fun makeButton(textValue: String, action: () -> Unit): Button =
        Button(this).apply {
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

    private fun buttonParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(58)
        ).apply { bottomMargin = dp(12) }

    private fun setScreen(view: View) {
        setContentView(view)
        hideSystemUI()
    }

    private fun setLanguage(langTag: String) {
        prefs.edit().putString("app_lang", langTag).apply()
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(langTag))
        recreate()
    }

    private fun showWelcome() {
        currentScreen = "welcome"
        val root = FrameLayout(this)
        root.setBackgroundColor(dark)

        val glow1 = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.argb(70, 0, 230, 190), Color.TRANSPARENT)
            ).apply { shape = GradientDrawable.OVAL }
        }
        root.addView(glow1, FrameLayout.LayoutParams(dp(320), dp(320)).apply {
            gravity = Gravity.TOP or Gravity.END; topMargin = dp(-100); rightMargin = dp(-100)
        })

        val glow2 = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.BR_TL,
                intArrayOf(Color.argb(45, 0, 230, 190), Color.TRANSPARENT)
            ).apply { shape = GradientDrawable.OVAL }
        }
        root.addView(glow2, FrameLayout.LayoutParams(dp(280), dp(280)).apply {
            gravity = Gravity.BOTTOM or Gravity.START; bottomMargin = dp(-100); leftMargin = dp(-100)
        })

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(25), dp(24), dp(20))
        }

        val logo = ImageView(this).apply {
            setImageResource(R.drawable.meshlink_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        content.addView(logo, LinearLayout.LayoutParams(dp(100), dp(100)))

        val brand = makeText(getString(R.string.app_brand), 30f, mint)
        brand.setTypeface(null, Typeface.BOLD)
        brand.setPadding(0, dp(10), 0, 0)
        content.addView(brand)

        val subtitle = makeText(getString(R.string.welcome_subtitle), 16f, gray)
        subtitle.setPadding(0, dp(12), 0, dp(8))
        content.addView(subtitle)

        content.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        content.addView(makeText(getString(R.string.welcome_stay), 20f))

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
        content.addView(start, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(58)
        ).apply { topMargin = dp(20) })

        val footer = makeText(getString(R.string.just_nothing), 14f, mint)
        footer.setPadding(0, dp(22), 0, dp(8))
        content.addView(footer)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(content)
        }
        root.addView(scroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        setScreen(root)
    }

    private fun showMainMenu() {
        currentScreen = "home"
        val root = makeRoot()
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        val logo = ImageView(this).apply {
            setImageResource(R.drawable.meshlink_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        content.addView(logo, LinearLayout.LayoutParams(dp(80), dp(80)))

        val brand = makeText(getString(R.string.app_brand), 26f, mint)
        brand.setTypeface(null, Typeface.BOLD)
        content.addView(brand)

        val tagline = makeText(getString(R.string.tagline), 13f, gray)
        tagline.setPadding(0, dp(6), 0, dp(16))
        content.addView(tagline)

        val items = listOf(
            Triple("Home", R.drawable.ic_nav_home) { showMainMenu() },
            Triple(getString(R.string.menu_chat), R.drawable.ic_nav_chat) { showBluetoothUI(); checkPermissions() },
            Triple("Radar", R.drawable.ic_nav_radar) { showRadarScreen() },
            Triple(getString(R.string.menu_settings), R.drawable.ic_nav_settings) { showSettings() },
            Triple(getString(R.string.menu_contacts), R.drawable.ic_nav_contacts) { showContactsScreen() },
            Triple(getString(R.string.menu_wifi), R.drawable.ic_nav_wifi) { showWifiScreen() },
            Triple(getString(R.string.menu_mesh), R.drawable.ic_nav_mesh) { showMeshScreen() },
            Triple(getString(R.string.menu_about), R.drawable.ic_nav_about) { showAbout() }
        )

        var row: LinearLayout? = null
        items.forEachIndexed { index, item ->
            if (index % 4 == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    weightSum = 4f
                }
                content.addView(row, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) })
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(12), dp(6), dp(12))
                background = GradientDrawable().apply {
                    setColor(panel)
                    cornerRadius = dp(16).toFloat()
                    setStroke(dp(1), Color.argb(80, 0, 230, 190))
                }
                setOnClickListener { item.third.invoke() }
            }
            card.addView(ImageView(this).apply {
                setImageResource(item.second)
                setColorFilter(mint)
            }, LinearLayout.LayoutParams(dp(28), dp(28)))

            card.addView(makeText(item.first, 11f, Color.WHITE).apply {
                setPadding(0, dp(6), 0, 0)
            })

            row?.addView(card, LinearLayout.LayoutParams(0, dp(95), 1f).apply {
                marginEnd = if (index % 4 == 3) 0 else dp(8)
            })
        }

        val footer = makeText(getString(R.string.just_nothing), 13f, mint)
        footer.setPadding(0, dp(24), 0, dp(10))
        content.addView(footer)

        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setScreen(root)
    }

    private fun showBluetoothUI() {
        currentScreen = "chat"
        val root = makeRoot()
        root.addView(makeText(getString(R.string.bt_title), 24f, mint))

        status = makeText(getString(R.string.bt_status_default), 15f, gray)
        status.setPadding(0, dp(12), 0, dp(12))
        root.addView(status)

        val listenButton = makeButton(getString(R.string.bt_listen)) { startListening() }
        val refreshButton = makeButton(getString(R.string.bt_find)) { showDevices() }

        deviceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        messages = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        input = EditText(this).apply {
            hint = getString(R.string.bt_hint)
            textSize = 16f
            setTextColor(Color.WHITE)
            setHintTextColor(gray)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(panel)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), mint)
            }
        }

        val sendButton = makeButton(getString(R.string.bt_send)) { sendMessage() }

        root.addView(listenButton, buttonParams())
        root.addView(refreshButton, buttonParams())
        root.addView(deviceList)

        val messageScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            addView(messages)
        }
        root.addView(messageScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        root.addView(input, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(52)
        ).apply { topMargin = dp(8) })
        root.addView(sendButton, buttonParams())
        root.addView(makeButton(getString(R.string.back_menu)) { showMainMenu() }, buttonParams())

        setScreen(root)
    }

    private fun addBubble(text: String, isMe: Boolean) {
        val bubble = TextView(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(if (isMe) dark else Color.WHITE)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(if (isMe) mint else panel)
                cornerRadius = dp(14).toFloat()
                if (!isMe) setStroke(dp(1), mint)
            }
            maxWidth = dp(260)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (isMe) Gravity.END else Gravity.START
            setPadding(dp(4), dp(4), dp(4), dp(4))
            addView(bubble)
        }
        messages.addView(row)
    }

    private fun showWifiScreen() {
        currentScreen = "wifi"
        val root = makeRoot()
        root.addView(makeText(getString(R.string.wifi_title), 26f, mint))
        val desc = makeText(getString(R.string.wifi_desc), 16f, gray)
        desc.setPadding(0, dp(20), 0, dp(20))
        root.addView(desc)

        val result = makeText("", 15f, Color.WHITE)
        result.setPadding(0, dp(10), 0, dp(10))
        root.addView(result)

        root.addView(makeButton(getString(R.string.wifi_btn)) {
            result.text = "Searching peers... (Wi-Fi P2P module pending)"
        }, buttonParams())

        root.addView(makeButton(getString(R.string.back_menu)) { showMainMenu() }, buttonParams())
        setScreen(root)
    }

    private fun showMeshScreen() {
        currentScreen = "mesh"
        val root = makeRoot()
        root.addView(makeText(getString(R.string.mesh_title), 26f, mint))
        val desc = makeText(getString(R.string.mesh_desc), 16f, gray)
        desc.setPadding(0, dp(20), 0, dp(20))
        root.addView(desc)

        val info = makeText(
            "Nodes connected: 0\nActive hops: 0\nRelay mode: OFF",
            16f, Color.WHITE
        )
        info.setPadding(0, dp(20), 0, dp(30))
        root.addView(info)

        root.addView(makeButton(getString(R.string.back_menu)) { showMainMenu() }, buttonParams())
        setScreen(root)
    }
private fun showRadarScreen() {
    currentScreen = "radar"
    val root = makeRoot()
    root.addView(makeText("Radar Scan", 26f, mint))
    radarStatus = makeText("Tap Start to scan", 14f, gray)
    root.addView(radarStatus)
    radarList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    root.addView(ScrollView(this).apply { addView(radarList) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    root.addView(makeButton("Start Scan") {
        radar.start(adapter)
    }, buttonParams())
    root.addView(makeButton("Stop Scan") {
        radar.stop(adapter)
    }, buttonParams())
    root.addView(makeButton(getString(R.string.back_menu)) { showMainMenu() }, buttonParams())
    setScreen(root)
}

private fun addRadarDevice(name: String, addr: String, type: String) {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(8))
        background = GradientDrawable().apply {
            setColor(panel); cornerRadius = dp(10).toFloat(); setStroke(dp(1), Color.argb(80, 0, 230, 190))
        }
    }
    row.addView(makeText(name, 15f, Color.WHITE))
    row.addView(makeText("$type • $addr", 12f, gray))
    radarList?.addView(row, LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = dp(6) })
}
    private fun showContactsScreen() {
        currentScreen = "contacts"
        val root = makeRoot()
        root.addView(makeText(getString(R.string.contacts_title), 26f, mint))

        contactsList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(15), 0, dp(15))
        }

        val saved = prefs.getStringSet("contacts", emptySet())?.toMutableList() ?: mutableListOf()
        if (saved.isEmpty()) {
            contactsList.addView(makeText(getString(R.string.contacts_empty), 16f, gray))
        } else {
            for (c in saved) {
                contactsList.addView(makeText("• $c", 16f, Color.WHITE))
            }
        }

        val scroll = ScrollView(this).apply { addView(contactsList) }
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        root.addView(makeButton(getString(R.string.contacts_add)) {
            val edit = EditText(this).apply {
                hint = "Contact name / ID"
                setTextColor(Color.WHITE)
                setHintTextColor(gray)
                inputType = InputType.TYPE_CLASS_TEXT
            }
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.contacts_add))
                .setView(edit)
                .setPositiveButton("OK") { _, _ ->
                    val name = edit.text.toString().trim()
                    if (name.isNotEmpty()) {
                        val set = prefs.getStringSet("contacts", emptySet())?.toMutableSet() ?: mutableSetOf()
                        set.add(name)
                        prefs.edit().putStringSet("contacts", set).apply()
                        showContactsScreen()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }, buttonParams())

        root.addView(makeButton(getString(R.string.back_menu)) { showMainMenu() }, buttonParams())
        setScreen(root)
    }

    private fun showSettings() {
        currentScreen = "settings"
        val root = makeRoot()
        val title = makeText(getString(R.string.menu_settings), 27f, mint)
        title.setPadding(0, dp(20), 0, dp(25))
        root.addView(title)

        val langLabel = makeText(getString(R.string.settings_language), 18f, Color.WHITE)
        langLabel.setTypeface(null, Typeface.BOLD)
        langLabel.setPadding(0, dp(10), 0, dp(12))
        root.addView(langLabel)

        val currentLang = prefs.getString("app_lang", "en-US") ?: "en-US"
        val langRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val enBtn = makeButton(getString(R.string.lang_english)) { setLanguage("en-US") }
        val myBtn = makeButton(getString(R.string.lang_burmese)) { setLanguage("my") }

        if (currentLang == "en-US") {
            enBtn.background = GradientDrawable().apply {
                setColor(mint); cornerRadius = dp(16).toFloat()
            }
            enBtn.setTextColor(dark)
        } else {
            myBtn.background = GradientDrawable().apply {
                setColor(mint); cornerRadius = dp(16).toFloat()
            }
            myBtn.setTextColor(dark)
        }

        langRow.addView(enBtn, LinearLayout.LayoutParams(0, dp(52), 1f).apply { rightMargin = dp(8) })
        langRow.addView(myBtn, LinearLayout.LayoutParams(0, dp(52), 1f).apply { leftMargin = dp(8) })

        root.addView(langRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(25) })

        val info = makeText(getString(R.string.settings_info), 16f, gray)
        info.setPadding(0, dp(20), 0, dp(30))
                root.addView(info)

        root.addView(makeButton(getString(R.string.back_menu)) { showMainMenu() }, buttonParams())
        setScreen(root)
    }

    private fun showAbout() {
        currentScreen = "about"
        val root = makeRoot()
        root.addView(makeText(getString(R.string.about_title), 26f, mint))
        val info = makeText(getString(R.string.about_desc), 17f, gray)
        info.setPadding(0, dp(30), 0, dp(30))
        root.addView(info)
        root.addView(makeButton(getString(R.string.back_menu)) { showMainMenu() }, buttonParams())
        setScreen(root)
    }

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
            if (results.isNotEmpty() && results.all { it == PackageManager.PERMISSION_GRANTED }) {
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

    private fun showDevices() {
        if (!hasPermission()) return
        val bluetooth = adapter ?: run {
            status.text = "Bluetooth not supported"; return
        }
        try {
            if (!bluetooth.isEnabled) {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), enableRequest)
                return
            }
            deviceList.removeAllViews()
            val devices = bluetooth.bondedDevices
            if (devices.isEmpty()) {
                status.text = "No paired devices found"; return
            }
            for (device in devices) {
                val button = Button(this).apply {
                    text = try { device.name ?: device.address } catch (_: SecurityException) { device.address }
                    isAllCaps = false
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        setColor(panel); cornerRadius = dp(12).toFloat(); setStroke(dp(1), mint)
                    }
                    setOnClickListener { connectDevice(device) }
                }
                deviceList.addView(button, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(50)
                ).apply { bottomMargin = dp(6) })
            }
            status.text = "Select a paired device to connect"
        } catch (e: SecurityException) {
            status.text = "Bluetooth permission denied"
        }
    }

    private fun startListening() {
        if (!hasPermission()) { checkPermissions(); return }
        val bluetooth = adapter ?: return
        thread {
            try {
                serverSocket = bluetooth.listenUsingRfcommWithServiceRecord(appName, uuid)
                runOnUiThread { status.text = "Waiting for connection..." }
                val accepted = serverSocket!!.accept()
                socket = accepted
                serverSocket?.close(); serverSocket = null
                runOnUiThread { status.text = "Connected!" }
                receiveMessages(accepted)
            } catch (e: Exception) {
                runOnUiThread { status.text = "Listen failed: ${e.message}" }
            }
        }
    }

    private fun connectDevice(device: BluetoothDevice) {
        if (!hasPermission()) { checkPermissions(); return }
        thread {
            try {
                adapter?.cancelDiscovery()
                val newSocket = device.createRfcommSocketToServiceRecord(uuid)
                newSocket.connect()
                socket = newSocket
                val deviceName = try { device.name ?: "Device" } catch (_: SecurityException) { "Device" }
                runOnUiThread { status.text = "Connected to $deviceName" }
                receiveMessages(newSocket)
            } catch (e: Exception) {
                runOnUiThread { status.text = "Connection failed: ${e.message}" }
            }
        }
    }

    private fun sendMessage() {
        val message = input.text.toString().trim()
        if (message.isEmpty()) return
        val currentSocket = socket
        if (currentSocket == null || !currentSocket.isConnected) {
            status.text = "Connect to a device first"; return
        }
        thread {
            try {
                currentSocket.outputStream.write((message + "\n").toByteArray(Charsets.UTF_8))
                currentSocket.outputStream.flush()
                runOnUiThread {
                    addBubble(message, true)
                    input.text.clear()
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Send failed" }
            }
        }
    }

    private fun receiveMessages(currentSocket: BluetoothSocket) {
        thread {
            try {
                val reader = currentSocket.inputStream.bufferedReader()
                while (currentSocket.isConnected) {
                    val message = reader.readLine() ?: break
                    runOnUiThread { addBubble(message, false) }
                }
            } catch (e: IOException) {
                runOnUiThread { status.text = "Connection closed" }
            }
        }
    }

    private fun showExitDialog() {
        AlertDialog.Builder(this)
            .setTitle("Exit App")
            .setMessage("Are you sure you want to exit?")
            .setPositiveButton("Yes, Exit") { _, _ -> finish() }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
