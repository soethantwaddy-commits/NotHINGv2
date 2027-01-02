package com.nothing.meshlink

import com.nothing.meshlink.core.mesh.MeshHelper
import com.nothing.meshlink.core.security.MessageCrypto

import android.Manifest
import android.bluetooth.*
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.nothing.meshlink.ThemeHelper.btn
import com.nothing.meshlink.ThemeHelper.dp
import com.nothing.meshlink.ThemeHelper.params
import com.nothing.meshlink.ThemeHelper.root
import com.nothing.meshlink.ThemeHelper.text
import java.io.BufferedReader
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import java.util.concurrent.Executors

private data class RadarDevice(
    val device: BluetoothDevice,
    val rssi: Int,
    val isMeshLink: Boolean
)

class MainActivity : AppCompatActivity() {
    val adapter: BluetoothAdapter? by lazy { (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter }
    val uuid = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")
    var btSocket: BluetoothSocket? = null
    val btPeers = CopyOnWriteArrayList<BluetoothSocket>()
    val localNodeId by lazy { MeshHelper.nodeId(this) }
    val localUserId by lazy { ProfileIdentity.userId(this) }
    @Volatile private var connectedPeerNodeId: String? = null
    @Volatile private var currentConversationId: String = ""
    @Volatile var serverSocket: BluetoothServerSocket? = null
    @Volatile var currentScreen = "welcome"
    var status: TextView? = null
    var messages: LinearLayout? = null
    var input: EditText? = null
    var deviceList: LinearLayout? = null
    var msgScroll: ScrollView? = null
    var radarStatus: TextView? = null
    var radarList: LinearLayout? = null
    private var radarView: RadarView? = null
    private var radarUsers: LinearLayout? = null
    private var radarUserScroll: ScrollView? = null
    private var internetMessageListener: com.google.firebase.firestore.ListenerRegistration? = null
    private var googleSignInFeedback: TextView? = null
    private val googleSignInRequestCode = 7401
    @Volatile private var radarScanning = false
    private var connectedNearbyName: String? = null
    private val nearbyDevices = linkedMapOf<String, RadarDevice>()
    private val verifiedPeerNames = ConcurrentHashMap<String, String>()
    private val reconnectHandler = Handler(Looper.getMainLooper())
    @Volatile private var appResumed = false
    private var reconnectScheduled = false
    private var reconnectRunnable: Runnable? = null
    private var reconnectAttempts = 0
    private var pendingBondAddress: String? = null
    private var pendingAudioPairAddress: String? = null
    private val connectedAudioReceiverAddresses = ConcurrentHashMap.newKeySet<String>()
    private val receiverBatteryLevels = ConcurrentHashMap<String, Int>()
    private val batteryReadStarted = ConcurrentHashMap.newKeySet<String>()
    private var bondReceiver: BroadcastReceiver? = null
    private var outboxRetryRunnable: Runnable? = null
    private val nearbyBluetooth: NearbyBluetooth by lazy {
        NearbyBluetooth(this, { device, rssi, isMeshLink ->
            runOnUiThread {
                if (currentScreen == "home" || currentScreen == "radar") {
                    try {
                        val address = device.address
                        val previous = nearbyDevices[address]
                        nearbyDevices[address] = RadarDevice(
                            device,
                            rssi,
                            isMeshLink || (previous?.isMeshLink == true)
                        )
                    } catch (_: SecurityException) {}
                    radarView?.setState(
                        radarScanning,
                        btPeers.any { it.isConnected },
                        nearbyDevices.size,
                        connectedNearbyName ?: prefs.getString("last_peer_display_name", null)
                    )
                    renderNearbyUsers()
                    val meshCount = nearbyDevices.values.count { it.isMeshLink }
                    val ordinaryCount = nearbyDevices.size - meshCount
                    radarStatus?.text = tr(
                        "${meshCount} NotHING user(s) • ${ordinaryCount} other Bluetooth device(s)",
                        "NotHING အသုံးပြုသူ ${meshCount} ဦး • အခြား Bluetooth ပစ္စည်း ${ordinaryCount} ခု"
                    )
                }
            }
        }, { message ->
            runOnUiThread {
                radarStatus?.text = localizeBluetoothStatus(message)
                val scanFailed = message.startsWith("Radar scan failed") ||
                    message == "Bluetooth unavailable" ||
                    message == "Turn on Bluetooth to scan" ||
                    message == "BLE scanning unavailable" ||
                    message == "Bluetooth permission required" ||
                    message == "Could not start radar scan"
                if (scanFailed) {
                    radarScanning = false
                    nearbyBluetooth.stopAll()
                    stopBluetoothListenerIfIdle()
                    radarView?.setState(false, btPeers.any { it.isConnected }, nearbyDevices.size, connectedNearbyName)
                }
            }
        })
    }
    val history = mutableListOf<Pair<Boolean, String>>()
    lateinit var sound: SoundManager
    private val packetExecutor = Executors.newSingleThreadExecutor()
    private val notificationHelper by lazy { NotificationHelper(this) }
    val prefs by lazy { getSharedPreferences("nothing_prefs", Context.MODE_PRIVATE) }
    val radar by lazy { RadarScan(this, { n, a, t -> runOnUiThread { addRadar(n, a, t) } }, { m -> runOnUiThread { radarStatus?.text = m } }) }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeHelper.apply(this, prefs.getString("theme_mode", "dark"))
        sound = SoundManager(this); sound.enabled = prefs.getBoolean("sound_enabled", true)
        currentConversationId = prefs.getString("last_peer_user_id", "") ?: ""
        history.addAll(ChatStorage.load(this, currentConversationId).filterNot {
            it.second.startsWith("IMG|") || it.second.startsWith("FILE_") ||
                it.second.startsWith("🎤 Voice note")
        })
        bondReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
                @Suppress("DEPRECATION")
                val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE) as? BluetoothDevice ?: return
                val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                val address = try { device.address } catch (_: SecurityException) { return }
                if (state == BluetoothDevice.BOND_BONDED && pendingAudioPairAddress == address) {
                    pendingAudioPairAddress = null
                    radarStatus?.text = tr("Receiver paired • Opening audio connection settings…", "Receiver Pair ပြီးပါပြီ • အသံချိတ်ဆက်မှု ဆက်တင်ဖွင့်နေသည်…")
                    renderNearbyUsers()
                    openAudioReceiverSettings(device)
                } else if (state == BluetoothDevice.BOND_NONE && pendingAudioPairAddress == address) {
                    pendingAudioPairAddress = null
                    radarStatus?.text = tr("Receiver pairing cancelled", "Receiver Pairing ပယ်ဖျက်လိုက်သည်")
                    renderNearbyUsers()
                } else if (state == BluetoothDevice.BOND_BONDED && pendingBondAddress == address) {
                    pendingBondAddress = null
                    radarStatus?.text = tr("Paired • Connecting to NotHING user…", "Pairing ပြီးပါပြီ • NotHING အသုံးပြုသူထံ ချိတ်ဆက်နေသည်…")
                    connectDev(device)
                } else if (state == BluetoothDevice.BOND_NONE && pendingBondAddress == address) {
                    pendingBondAddress = null
                    radarStatus?.text = tr("Pairing cancelled", "Pairing ပယ်ဖျက်လိုက်သည်")
                }
            }
        }
        val bondFilter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(bondReceiver, bondFilter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(bondReceiver, bondFilter)
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when (currentScreen) {
                    "home", "menu", "welcome" -> exitDialog()
                    "permission_setup" -> showPermissionSetup()
                    "policies" -> showWelcome()
                    "settings_notifications", "settings_chat", "settings_account", "about" -> showSettings()
                    else -> showDashboard()
                }
            }
        })
        hideSys()
        if (!hasStartupPermissions()) {
            showPermissionSetup()
        } else if (prefs.getBoolean("policies_accepted", false)) {
            if (intent.getBooleanExtra("open_chat", false)) showChat() else showDashboard()
        } else showWelcome()
    }

    @Deprecated("Deprecated in Android API")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100) {
            if (hasStartupPermissions()) {
                prefs.edit().putBoolean("startup_permissions_checked", true).apply()
                if (prefs.getBoolean("policies_accepted", false)) showDashboard() else showWelcome()
            } else {
                showPermissionSetup()
            }
        } else if (requestCode == 102) {
            val scanAndConnectGranted = if (Build.VERSION.SDK_INT >= 31) {
                checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                    checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            } else {
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            }
            if (scanAndConnectGranted) {
                if (Build.VERSION.SDK_INT >= 31 &&
                    checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED) {
                    Toast.makeText(
                        this,
                        tr("Discovery can continue, but this phone will not be visible to others until Advertise permission is enabled.",
                            "ရှာဖွေနိုင်သော်လည်း Advertise ခွင့်ပြုချက် မဖွင့်မချင်း အခြားဖုန်းများက ဤဖုန်းကို မတွေ့နိုင်ပါ။"),
                        Toast.LENGTH_LONG
                    ).show()
                }
                startRadarScan()
            } else {
                radarScanning = false
                radarView?.setState(false, btPeers.any { it.isConnected }, nearbyDevices.size)
                radarStatus?.text = tr(
                    "Bluetooth permission is needed to search nearby users",
                    "အနီးအနားအသုံးပြုသူများကို ရှာဖွေရန် Bluetooth ခွင့်ပြုချက် လိုအပ်သည်"
                )
            }
        } else if (requestCode == 103) {
            val granted = grantResults.isNotEmpty() &&
                grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            if (!granted) {
                prefs.edit().putBoolean("notifications_enabled", false).apply()
                Toast.makeText(this, "Notification permission was not granted", Toast.LENGTH_LONG).show()
                showNotificationSettings()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("open_chat", false) && prefs.getBoolean("policies_accepted", false)) {
            showChat()
        }
    }

    override fun onResume() {
        super.onResume()
        appResumed = true
        if (com.nothing.meshlink.data.remote.FirebaseRuntime.isConfigured(this) &&
            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null) {
            com.nothing.meshlink.data.remote.MeshLinkPresenceRepository().setOnline(true)
        }
        if (btPeers.any { it.isConnected }) {
            flushOutbox()
            startBluetoothForegroundService(connectedNearbyName ?: "NotHING user")
            if (currentScreen == "home" || currentScreen == "radar") {
                radarStatus?.text = tr(
                    "Connected • ${connectedNearbyName ?: "NotHING user"}",
                    "ချိတ်ဆက်ထားသည် • ${connectedNearbyName ?: "NotHING user"}"
                )
            }
        } else {
            nearbyDevices.values.filter { !it.isMeshLink && isAudioReceiver(it.device) &&
                try { it.device.bondState == BluetoothDevice.BOND_BONDED } catch (_: SecurityException) { false }
            }.forEach { refreshAudioReceiverConnection(it.device) }
            if (currentScreen == "home" || currentScreen == "radar") {
                radarStatus?.text = tr(
                    "Ready to discover nearby NotHING users",
                    "အနီးအနား NotHING အသုံးပြုသူများကို ရှာဖွေရန် အသင့်ဖြစ်သည်"
                )
            }
            prefs.getString("last_peer_address", null)?.let { scheduleReconnect(it) }
        }
    }

    override fun onPause() {
        appResumed = false
        if (com.nothing.meshlink.data.remote.FirebaseRuntime.isConfigured(this) &&
            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null) {
            com.nothing.meshlink.data.remote.MeshLinkPresenceRepository().setOnline(false)
        }
        reconnectHandler.removeCallbacksAndMessages(null)
        reconnectScheduled = false
        reconnectRunnable = null
        outboxRetryRunnable = null
        radar.stop(adapter)
        nearbyBluetooth.stopAll()
        radarScanning = false
        if (btPeers.none { it.isConnected } && nearbyDevices.values.none { !it.isMeshLink && isAudioReceiver(it.device) }) {
            nearbyDevices.clear()
            renderNearbyUsers()
        }
        if (verifiedPeerNames.isEmpty()) stopBluetoothListener()
        radarView?.setState(
            false,
            btPeers.any { it.isConnected },
            nearbyDevices.size,
            connectedNearbyName
        )
        if (currentScreen == "home" || currentScreen == "radar") {
            radarStatus?.text = if (btPeers.any { it.isConnected }) {
                tr(
                    "Connected • ${connectedNearbyName ?: "NotHING user"}",
                    "ချိတ်ဆက်ထားသည် • ${connectedNearbyName ?: "NotHING user"}"
                )
            } else tr("Radar paused • Tap to search again", "Radar ရပ်ထားသည် • ပြန်ရှာရန်နှိပ်ပါ")
        }
        super.onPause()
    }

    override fun onDestroy() {
        stopBluetoothForegroundService()
        reconnectHandler.removeCallbacksAndMessages(null)
        try { bondReceiver?.let { unregisterReceiver(it) } } catch (_: Exception) {}
        bondReceiver = null
        btPeers.toList().forEach { try { it.close() } catch (_: Exception) {} }; btPeers.clear()
        try { btSocket?.close() } catch (_: Exception) {}
        try { serverSocket?.close() } catch (_: Exception) {}
        packetExecutor.shutdown()
        internetMessageListener?.remove()
        internetMessageListener = null
        try { sound.release() } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        ThemeHelper.apply(this, prefs.getString("theme_mode", "dark"))
        when (currentScreen) {
            "home" -> showDashboard()
            "chat" -> showChat()
            "profile" -> showProfile()
            "settings" -> showSettings()
            "settings_notifications" -> showNotificationSettings()
            "settings_chat" -> showChatSettings()
            "settings_account" -> showAccountSettings()
            "about" -> showAbout()
            "permission_setup" -> showPermissionSetup()
            "welcome" -> showWelcome()
            "contacts" -> showContacts()
            "radar" -> showRadar()
            "internet_account" -> showInternetAccount()
            "internet_profile" -> showInternetProfileSetup()
            "internet_chat" -> {
                val peer = prefs.getString("last_internet_peer_uid", null)
                if (!peer.isNullOrBlank()) showInternetChat(peer,
                    prefs.getString("last_internet_peer_name", "MeshLink user") ?: "MeshLink user")
                else showContacts()
            }
            else -> showDashboard()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSys()
    }

    fun hideSys() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                window.insetsController?.let {
                    it.hide(WindowInsets.Type.systemBars())
                    it.systemBarsBehavior =
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_FULLSCREEN
                    )
            }
        } catch (_: Exception) {}
    }

    private fun exitDialog(): Unit {
        AlertDialog.Builder(this)
            .setTitle(tr("Exit NotHING MeshLink?", "NotHING MeshLink မှ ထွက်မလား?"))
            .setMessage(tr("Your saved conversations will remain on this device.", "သိမ်းထားသော စကားပြောမှတ်တမ်းများကို ဤဖုန်းတွင် ဆက်လက်သိမ်းထားမည်။"))
            .setNegativeButton(tr("Cancel", "မလုပ်တော့ပါ"), null)
            .setPositiveButton(tr("Exit", "ထွက်မည်")) { _, _ -> finish() }
            .show()
    }

    fun setScreen(v: View) {
        if (currentScreen != "internet_chat") {
            internetMessageListener?.remove()
            internetMessageListener = null
        }
        v.alpha = 0f
        v.translationY = dp(this, 8).toFloat()
        setContentView(v)
        v.animate().alpha(1f).translationY(0f).setDuration(240L).start()
        hideSys()
    }
    private fun tr(english: String, myanmar: String): String =
        if (prefs.getString("app_lang", "en-GB") == "my") myanmar else english

    fun setLang(l: String) {
        prefs.edit().putString("app_lang", l).apply()
        if (btPeers.any { it.isConnected }) {
            startBluetoothForegroundService(connectedNearbyName ?: "NotHING user")
        }
        showSettings()
    }

    private fun localizeBluetoothStatus(message: String): String = when (message) {
        "Visible to nearby NotHING users" -> tr(message, "အနီးအနား NotHING အသုံးပြုသူများက ရှာတွေ့နိုင်သည်")
        "Bluetooth unavailable" -> tr(message, "Bluetooth မရရှိနိုင်ပါ")
        "Bluetooth permission required" -> tr(message, "Bluetooth ခွင့်ပြုချက် လိုအပ်သည်")
        "Turn on Bluetooth to scan" -> tr(message, "ရှာဖွေရန် Bluetooth ဖွင့်ပါ")
        "BLE scanning unavailable" -> tr(message, "BLE ရှာဖွေမှု မရရှိနိုင်ပါ")
        "Could not start radar scan" -> tr(message, "Radar ရှာဖွေမှု မစတင်နိုင်ပါ")
        "Radar paused • No users found" -> tr(message, "Radar ရပ်ထားသည် • အသုံးပြုသူ မတွေ့ပါ")
        "Searching for NotHING users…" -> tr(message, "NotHING အသုံးပြုသူများကို ရှာဖွေနေသည်…")
        "Searching nearby Bluetooth devices…" -> tr(message, "အနီးအနား Bluetooth ပစ္စည်းများကို ရှာဖွေနေသည်…")
        else -> message
    }


    private fun startupPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_ADVERTISE)
    } else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasStartupPermissions(): Boolean =
        startupPermissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun requestStartupPermissions() {
        val missing = startupPermissions().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            prefs.edit().putBoolean("startup_permissions_checked", true).apply()
            if (prefs.getBoolean("policies_accepted", false)) showDashboard() else showWelcome()
        } else requestPermissions(missing.toTypedArray(), 100)
    }

    private fun hasNearbyPermissions(): Boolean =
        if (Build.VERSION.SDK_INT >= 31) {
            checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestNearbyPermissions() {
        val needed = if (Build.VERSION.SDK_INT >= 31) {
            buildList {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
            }
        } else listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        val missing = needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 102)
    }

    private fun startRadarScan() {
        if (btPeers.any { it.isConnected }) return
        if (!hasNearbyPermissions()) {
            radarStatus?.text = tr("Bluetooth permission is required to search", "ရှာဖွေရန် Bluetooth ခွင့်ပြုချက် လိုအပ်သည်")
            requestNearbyPermissions()
            return
        }
        if (adapter?.isEnabled != true) {
            radarScanning = false
            radarView?.setState(false, false, nearbyDevices.size)
            radarStatus?.text = tr("Turn on Bluetooth to search nearby users", "အနီးအနားအသုံးပြုသူများကို ရှာရန် Bluetooth ဖွင့်ပါ")
            return
        }
        nearbyDevices.clear()
        renderNearbyUsers()
        radarScanning = true
        radarView?.setState(true, false, 0)
        val canAdvertise = Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
        radarStatus?.text = if (canAdvertise) {
            tr("Searching nearby Bluetooth devices…", "အနီးအနား Bluetooth ပစ္စည်းများကို ရှာဖွေနေသည်…")
        } else {
            tr("Searching • This phone is not discoverable", "ရှာဖွေနေသည် • ဤဖုန်းကို အခြားသူများ မတွေ့နိုင်ပါ")
        }
        prefs.getString("last_peer_address", null)?.let { scheduleReconnect(it) }
        if (canAdvertise) nearbyBluetooth.startAdvertising()
        nearbyBluetooth.startScan()
        if (serverSocket == null) startListen()
    }

    private fun stopBluetoothListener() {
        val listener = serverSocket
        serverSocket = null
        try { listener?.close() } catch (_: Exception) {}
    }

    private fun stopBluetoothListenerIfIdle() {
        if (btPeers.none { it.isConnected }) stopBluetoothListener()
    }

    private fun stopRadarScan(clearResults: Boolean = false) {
        nearbyBluetooth.stopAll()
        stopBluetoothListenerIfIdle()
        radarScanning = false
        if (clearResults) {
            nearbyDevices.clear()
            renderNearbyUsers()
        }
        radarView?.setState(false, btPeers.any { it.isConnected }, nearbyDevices.size)
        radarStatus?.text = if (nearbyDevices.isEmpty()) tr("Radar paused • No users found", "Radar ရပ်ထားသည် • အသုံးပြုသူ မတွေ့ပါ")
            else tr("${nearbyDevices.size} Bluetooth device(s) found", "Bluetooth ပစ္စည်း ${nearbyDevices.size} ခု တွေ့ရှိသည်")
    }

    private fun disconnectPeer() {
        reconnectRunnable?.let { reconnectHandler.removeCallbacks(it) }
        reconnectRunnable = null
        reconnectScheduled = false
        reconnectAttempts = 0
        outboxRetryRunnable?.let { reconnectHandler.removeCallbacks(it) }
        outboxRetryRunnable = null
        prefs.edit().remove("last_peer_address").apply()
        radarScanning = false
        nearbyBluetooth.stopAll()
        stopBluetoothListener()
        stopBluetoothForegroundService()
        btPeers.toList().forEach { try { it.close() } catch (_: Exception) {} }
        btPeers.clear()
        btSocket = null
        verifiedPeerNames.clear()
        connectedPeerNodeId = null
        connectedNearbyName = null
        nearbyDevices.clear()
        renderNearbyUsers()
        radarView?.setState(false, false, 0, null)
        radarStatus?.text = tr("Disconnected • Tap Radar to search again", "ချိတ်ဆက်မှု ဖြုတ်ပြီး • ပြန်ရှာရန် Radar ကိုနှိပ်ပါ")
        status?.text = tr("Bluetooth disconnected", "Bluetooth ချိတ်ဆက်မှု ဖြုတ်ပြီး")
    }

    private fun bluetoothCategory(device: BluetoothDevice): Pair<String, String> {
        val bluetoothClass = try { device.bluetoothClass } catch (_: SecurityException) { null }
        val major = bluetoothClass?.majorDeviceClass ?: 0
        val deviceClass = bluetoothClass?.deviceClass ?: 0
        return when (major) {
            0x0200 -> "Phone" to "ဖုန်း"
            0x0100 -> "Computer" to "ကွန်ပျူတာ"
            0x0400 -> when (deviceClass) {
                0x0404, 0x0408 -> "Headphones / Headset" to "နားကြပ်"
                0x0414, 0x0418 -> "Speaker" to "စပီကာ"
                0x0410 -> "Audio device" to "အသံပစ္စည်း"
                else -> "Audio device" to "အသံပစ္စည်း"
            }
            0x0700 -> "Wearable" to "လက်ပတ်နာရီ / Wearable"
            0x0500 -> "Peripheral" to "အပိုပစ္စည်း"
            0x0600 -> "Imaging" to "ကင်မရာ / ပုံရိပ်ပစ္စည်း"
            0x0800 -> "Toy" to "အရုပ်"
            0x0900 -> "Health device" to "ကျန်းမာရေးပစ္စည်း"
            0x0300 -> "Network device" to "ကွန်ရက်ပစ္စည်း"
            else -> "Other Bluetooth device" to "အခြား Bluetooth ပစ္စည်း"
        }
    }

    private fun renderNearbyUsers() {
        val list = radarUsers ?: return
        list.removeAllViews()
        radarUserScroll?.visibility = if (nearbyDevices.isEmpty()) View.GONE else View.VISIBLE
        nearbyDevices.values.forEach { nearby ->
            val device = nearby.device
            val category = bluetoothCategory(device)
            val name = try { device.name?.takeIf { it.isNotBlank() } } catch (_: SecurityException) { null }
                ?: try { device.address } catch (_: SecurityException) { "Unknown device" }
            val signal = if (nearby.rssi == Short.MIN_VALUE.toInt()) "Signal unavailable" else "${nearby.rssi} dBm"
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(this@MainActivity, 8), dp(this@MainActivity, 3),
                    dp(this@MainActivity, 8), dp(this@MainActivity, 3))
                background = GradientDrawable().apply {
                    setColor(ThemeHelper.panel)
                    cornerRadius = dp(this@MainActivity, 9).toFloat()
                    setStroke(dp(this@MainActivity, 1), ThemeHelper.border)
                }
            }
            val details = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
            }
            details.addView(text(this, name, 12f, ThemeHelper.textPrimary).apply {
                gravity = Gravity.START
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            val categoryLabel = if (prefs.getString("app_lang", "en-GB") == "my") category.second else category.first
            val typeLabel = if (nearby.isMeshLink) {
                tr("NotHING MeshLink user", "NotHING MeshLink အသုံးပြုသူ")
            } else categoryLabel
            details.addView(text(this, "$typeLabel  •  $signal", 10f, ThemeHelper.gray).apply {
                gravity = Gravity.START
                maxLines = 1
            })
            val audioReceiver = !nearby.isMeshLink && isAudioReceiver(device)
            if (audioReceiver) {
                val address = try { device.address } catch (_: SecurityException) { "" }
                val battery = receiverBatteryLevels[address]?.let { "${it}%" }
                val audioManager = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                val maxVolume = audioManager.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val volume = audioManager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100 / maxVolume
                details.addView(text(this, "${battery ?: tr("Battery unavailable", "Battery မရရှိနိုင်ပါ")}  •  ${tr("Media volume", "အသံအတိုးအကျယ်")} $volume%", 9f, ThemeHelper.gray).apply {
                    gravity = Gravity.START
                    maxLines = 1
                })
            }
            row.addView(details, LinearLayout.LayoutParams(0, -1, 1f))
            if (nearby.isMeshLink) {
                row.addView(btn(this, tr("Connect", "ချိတ်ဆက်ရန်")) { connectNearbyDevice(device) },
                    LinearLayout.LayoutParams(dp(this, 82), dp(this, 34)))
            } else if (audioReceiver) {
                val paired = try { device.bondState == BluetoothDevice.BOND_BONDED } catch (_: SecurityException) { false }
                val connected = connectedAudioReceiverAddresses.contains(try { device.address } catch (_: SecurityException) { "" })
                row.addView(btn(this, if (connected) tr("Connected", "ချိတ်ဆက်ပြီး") else if (paired) tr("Connect", "ချိတ်ဆက်ရန်") else tr("Pair", "တွဲရန်")) {
                    pairAudioReceiver(device)
                }, LinearLayout.LayoutParams(dp(this, 82), dp(this, 34)))
            } else {
                row.addView(text(this, tr("Nearby", "အနီးအနား"), 9f, ThemeHelper.gray).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(dp(this, 48), -1))
            }
            list.addView(row, LinearLayout.LayoutParams(-1, dp(this, if (audioReceiver) 66 else 52)).apply {
                bottomMargin = dp(this@MainActivity, 4)
            })
        }
    }

    private fun isAudioReceiver(device: BluetoothDevice): Boolean {
        val deviceClass = try { device.bluetoothClass?.deviceClass ?: 0 } catch (_: SecurityException) { 0 }
        return deviceClass in setOf(0x0404, 0x0408, 0x0410, 0x0414, 0x0418, 0x041c, 0x0420, 0x0428)
    }

    private fun pairAudioReceiver(device: BluetoothDevice) {
        try {
            if (device.bondState == BluetoothDevice.BOND_BONDED) { openAudioReceiverSettings(device); return }
            pendingAudioPairAddress = device.address
            val started = device.createBond()
            radarStatus?.text = if (started || device.bondState == BluetoothDevice.BOND_BONDING)
                tr("Confirm pairing in the Android Bluetooth prompt…", "Android Bluetooth Pairing တောင်းဆိုမှုကို အတည်ပြုပါ…")
            else { pendingAudioPairAddress = null; tr("Could not start receiver pairing", "Receiver Pairing မစတင်နိုင်ပါ") }
        } catch (_: SecurityException) { requestNearbyPermissions() }
    }

    private fun refreshAudioReceiverConnection(device: BluetoothDevice) {
        try {
            val listener = object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    if (profile != BluetoothProfile.A2DP) return
                    val connected = try { proxy.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED }
                        catch (_: SecurityException) { false }
                    adapter?.closeProfileProxy(profile, proxy)
                    if (connected) {
                        connectedAudioReceiverAddresses.add(device.address)
                        readReceiverBattery(device)
                    } else connectedAudioReceiverAddresses.remove(device.address)
                    if (currentScreen == "home" || currentScreen == "radar") renderNearbyUsers()
                }
                override fun onServiceDisconnected(profile: Int) = Unit
            }
            adapter?.getProfileProxy(this, listener, BluetoothProfile.A2DP)
        } catch (_: Exception) {}
    }

    private fun readReceiverBattery(device: BluetoothDevice) {
        val address = try { device.address } catch (_: SecurityException) { return }
        if (!batteryReadStarted.add(address)) return
        try {
            val callback = object : BluetoothGattCallback() {
                private fun finish(gatt: BluetoothGatt) {
                    try { gatt.disconnect() } catch (_: Exception) {}
                    try { gatt.close() } catch (_: Exception) {}
                    batteryReadStarted.remove(address)
                }
                private fun handleBattery(gatt: BluetoothGatt, value: ByteArray, status: Int) {
                    if (status == BluetoothGatt.GATT_SUCCESS && value.isNotEmpty()) {
                        receiverBatteryLevels[address] = value[0].toInt() and 0xff
                        runOnUiThread { if (currentScreen == "home" || currentScreen == "radar") renderNearbyUsers() }
                    }
                    finish(gatt)
                }
                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                        try { gatt.discoverServices() } catch (_: SecurityException) { finish(gatt) }
                    } else finish(gatt)
                }
                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    val service = gatt.getService(UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb"))
                    val battery = service?.getCharacteristic(UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb"))
                    if (status != BluetoothGatt.GATT_SUCCESS || battery == null || !gatt.readCharacteristic(battery)) finish(gatt)
                }
                @Deprecated("Deprecated in API 33")
                override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                    if (characteristic.uuid == UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")) {
                        handleBattery(gatt, characteristic.value ?: byteArrayOf(), status)
                    }
                }
                override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic,
                    value: ByteArray, status: Int) {
                    if (characteristic.uuid == UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")) {
                        handleBattery(gatt, value, status)
                    }
                }
            }
            val gatt = device.connectGatt(this, false, callback, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) batteryReadStarted.remove(address)
        } catch (_: SecurityException) {
            batteryReadStarted.remove(address)
        } catch (_: Exception) {
            batteryReadStarted.remove(address)
        }
    }

    private fun openAudioReceiverSettings(device: BluetoothDevice) {
        try {
            val listener = object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    if (profile != BluetoothProfile.A2DP) return
                    val connected = try { proxy.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED }
                        catch (_: SecurityException) { false }
                    adapter?.closeProfileProxy(profile, proxy)
                    if (connected) {
                        connectedAudioReceiverAddresses.add(device.address)
                        readReceiverBattery(device)
                        radarStatus?.text = tr("Audio receiver connected", "Audio Receiver ချိတ်ဆက်ပြီးပါပြီ")
                        renderNearbyUsers()
                    } else {
                        connectedAudioReceiverAddresses.remove(device.address)
                        renderNearbyUsers()
                        radarStatus?.text = tr("Paired • Select the receiver in Bluetooth settings to connect", "Pair ပြီးပါပြီ • ချိတ်ဆက်ရန် Bluetooth Settings တွင် Receiver ကို ရွေးပါ")
                        startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
                    }
                }
                override fun onServiceDisconnected(profile: Int) = Unit
            }
            val requested = adapter?.getProfileProxy(this, listener, BluetoothProfile.A2DP) ?: false
            if (!requested) startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
        } catch (_: SecurityException) { requestNearbyPermissions() }
        catch (_: Exception) { startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }
    }

    private fun connectNearbyDevice(device: BluetoothDevice) {
        try {
            reconnectRunnable?.let { reconnectHandler.removeCallbacks(it) }
            reconnectRunnable = null
            reconnectScheduled = false
            reconnectAttempts = 0
            when (device.bondState) {
                BluetoothDevice.BOND_BONDED -> connectDev(device)
                BluetoothDevice.BOND_BONDING -> {
                    pendingBondAddress = device.address
                    radarStatus?.text = tr("Bluetooth pairing in progress…", "Bluetooth Pairing လုပ်နေသည်…")
                }
                else -> {
                    pendingBondAddress = device.address
                    val started = device.createBond()
                    if (!started && device.bondState != BluetoothDevice.BOND_BONDING) pendingBondAddress = null
                    radarStatus?.text = if (started || device.bondState == BluetoothDevice.BOND_BONDING)
                        tr("Confirm Bluetooth pairing…", "Bluetooth Pairing ကို အတည်ပြုပါ…")
                    else tr("Could not start pairing", "Pairing မစတင်နိုင်ပါ")
                }
            }
        } catch (_: SecurityException) {
            requestNearbyPermissions()
        }
    }

    private fun showPermissionSetup() {
        currentScreen = "permission_setup"
        val screen = FrameLayout(this).apply { setBackgroundColor(ThemeHelper.dark) }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(this@MainActivity, 28), dp(this@MainActivity, 24),
                dp(this@MainActivity, 28), dp(this@MainActivity, 24))
        }
        content.addView(ImageView(this).apply {
            setImageResource(R.drawable.app_icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "NotHING MeshLink"
        }, LinearLayout.LayoutParams(dp(this, 82), dp(this, 82)).apply {
            bottomMargin = dp(this@MainActivity, 18)
        })
        content.addView(text(this, tr("Preparing NotHING MeshLink", "NotHING MeshLink ကို ပြင်ဆင်နေသည်"),
            21f, ThemeHelper.textPrimary).apply { gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD })
        content.addView(text(this, tr(
            "Allow the required Bluetooth permissions together to use Radar, discover nearby devices and connect to audio receivers.",
            "Radar အသုံးပြုရန်၊ အနီးအနား Bluetooth ပစ္စည်းများ ရှာဖွေရန်နှင့် Audio Receiver ချိတ်ဆက်ရန် လိုအပ်သော Bluetooth ခွင့်ပြုချက်များကို တစ်ခါတည်း ခွင့်ပြုပေးပါ။"
        ), 13f, ThemeHelper.gray).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(this@MainActivity, 12), 0, dp(this@MainActivity, 20))
        })
        content.addView(btn(this, tr("Allow all required permissions", "လိုအပ်သော ခွင့်ပြုချက်အားလုံး ခွင့်ပြုမည်")) {
            requestStartupPermissions()
        }, LinearLayout.LayoutParams(-1, dp(this, 48)))
        content.addView(btn(this, tr("Open App Settings", "App Settings ဖွင့်ရန်")) {
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.parse("package:$packageName")
            })
        }, LinearLayout.LayoutParams(-1, dp(this, 44)).apply { topMargin = dp(this@MainActivity, 8) })
        content.addView(text(this, tr(
            "Android requires you to approve system permission prompts. NotHING cannot accept permissions automatically.",
            "Android စနစ်၏ Permission တောင်းခံမှုများကို အသုံးပြုသူကိုယ်တိုင် ခွင့်ပြုပေးရပါမည်။ NotHING က အလိုအလျောက် Allow မလုပ်နိုင်ပါ။"
        ), 10f, ThemeHelper.gray).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(this@MainActivity, 16), 0, 0)
        })
        screen.addView(content, FrameLayout.LayoutParams(-1, -1))
        setScreen(screen)
    }

    fun showWelcome() {
        if (!hasStartupPermissions()) { showPermissionSetup(); return }
        currentScreen = "welcome"
        val root = FrameLayout(this).apply { setBackgroundColor(ThemeHelper.dark) }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(this@MainActivity, 28), dp(this@MainActivity, 24),
                dp(this@MainActivity, 28), dp(this@MainActivity, 24))
        }

        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val welcomeLogo = ImageView(this).apply {
            setImageResource(R.drawable.app_icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "NotHING MeshLink"
            alpha = 0f
        }
        brand.addView(welcomeLogo, LinearLayout.LayoutParams(dp(this, 76), dp(this, 76)).apply {
            bottomMargin = dp(this@MainActivity, 8)
        })
        welcomeLogo.animate().alpha(1f).setDuration(700L).start()

        val brandName = text(this, "NotHING", 27f, ThemeHelper.mint).apply {
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            alpha = 0f
            translationY = dp(this@MainActivity, 10).toFloat()
        }
        val separator = text(this, "×", 18f, ThemeHelper.textPrimary).apply {
            gravity = Gravity.CENTER
            alpha = 0f
        }
        val creator = text(this, "SoE tHant WADDY", 21f, ThemeHelper.textPrimary).apply {
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            alpha = 0f
            translationY = dp(this@MainActivity, 10).toFloat()
        }
        brand.addView(brandName)
        brand.addView(separator)
        brand.addView(creator)
        content.addView(brand, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(this@MainActivity, 28)
        })
        brandName.animate().alpha(1f).translationY(0f).setDuration(650L).start()
        separator.animate().alpha(1f).setStartDelay(180L).setDuration(500L).start()
        creator.animate().alpha(1f).translationY(0f).setStartDelay(320L).setDuration(650L).start()

        val progressLabel = text(this, "0%", 12f, ThemeHelper.mint).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(ThemeHelper.mint)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(ThemeHelper.panel)
        }
        content.addView(progressLabel, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(this@MainActivity, 7)
        })
        content.addView(progress, LinearLayout.LayoutParams(-1, dp(this, 5)).apply {
            bottomMargin = dp(this@MainActivity, 22)
        })

        val policyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val termsLink = text(this, "Terms & Conditions", 11f, ThemeHelper.gray).apply {
            isClickable = true
            isFocusable = true
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Terms & Conditions")
                    .setMessage("NotHING MeshLink is an offline Bluetooth text-messaging app. You are responsible for the content you send and for obtaining permission before sharing another person's content. Do not use the app to harass, threaten, deceive, or distribute unlawful content. Connections depend on device compatibility, Bluetooth radio range, pairing, and Android permissions. Message delivery may be delayed or fail if a device is unavailable. Use the app lawfully and respectfully.")
                    .setPositiveButton("Close", null).show()
            }
        }
        val policyDivider = text(this, "  •  ", 10f, ThemeHelper.gray)
        val privacyLink = text(this, "Privacy Policy", 11f, ThemeHelper.gray).apply {
            isClickable = true
            isFocusable = true
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Privacy Policy")
                    .setMessage("NotHING MeshLink is designed for direct Bluetooth communication and does not require an online account or cloud service. Chat history and pending messages are stored on this device using Android Keystore-backed encryption. Nearby discovery uses Bluetooth Low Energy and classic Bluetooth only while Radar search is active. Required Bluetooth permissions are requested together during first-launch setup; notifications remain optional. Optional shared-key encryption protects message payloads when enabled on both devices. The app does not upload your chat history to a server.")
                    .setPositiveButton("Close", null).show()
            }
        }
        policyRow.addView(termsLink)
        policyRow.addView(policyDivider)
        policyRow.addView(privacyLink)
        content.addView(policyRow)

        val accepted = CheckBox(this).apply {
            text = "I have read all & I accept"
            textSize = 11f
            setTextColor(ThemeHelper.gray)
            gravity = Gravity.CENTER
            buttonTintList = android.content.res.ColorStateList.valueOf(ThemeHelper.mint)
            setPadding(0, dp(this@MainActivity, 8), 0, 0)
        }
        content.addView(accepted, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(this@MainActivity, 5)
        })
        accepted.setOnCheckedChangeListener { _, checked ->
            if (!checked) return@setOnCheckedChangeListener
            accepted.isEnabled = false
            prefs.edit().putBoolean("policies_accepted", true).apply()
            sound.click()
            val animator = android.animation.ValueAnimator.ofInt(0, 100).apply {
                duration = 1500L
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener { value ->
                    val percent = value.animatedValue as Int
                    progress.progress = percent
                    progressLabel.text = "$percent%"
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        showMainMenu()
                    }
                })
            }
            animator.start()
        }

        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        setScreen(root)
    }

    fun showPolicies() {
        showWelcome()
    }

    private fun addBottomNavigation(target: LinearLayout, selected: String) {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(ThemeHelper.panel)
                cornerRadius = dp(this@MainActivity, 18).toFloat()
                setStroke(dp(this@MainActivity, 1), ThemeHelper.border)
            }
            setPadding(dp(this@MainActivity, 4), dp(this@MainActivity, 5),
                dp(this@MainActivity, 4), dp(this@MainActivity, 5))
        }
        val entries = listOf(
            Triple("home", R.drawable.ic_nav_home, tr("Home", "ပင်မ")),
            Triple("chats", R.drawable.ic_nav_chat, tr("Chat", "စာများ")),
            Triple("contacts", R.drawable.ic_nav_contacts, tr("Contacts", "အဆက်အသွယ်")),
            Triple("radar", R.drawable.ic_nav_home, tr("Radar", "Radar")),
            Triple("settings", R.drawable.ic_nav_settings, tr("Settings", "ဆက်တင်များ"))
        )
        entries.forEach { (key, iconRes, label) ->
            val active = selected == key
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                contentDescription = label
                setOnClickListener {
                    if (!active) {
                        sound.click()
                        if ((currentScreen == "home" || currentScreen == "radar") && radarScanning) stopRadarScan(clearResults = true)
                        when (key) {
                            "home" -> showDashboard()
                            "chats" -> showChat()
                            "contacts" -> showContacts()
                            "radar" -> showRadar()
                            "settings" -> showSettings()
                        }
                    }
                }
            }
            val icon = ImageView(this).apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
                imageTintList = android.content.res.ColorStateList.valueOf(
                    if (active) ThemeHelper.textPrimary else ThemeHelper.gray
                )
            }
            item.addView(icon, LinearLayout.LayoutParams(dp(this, 22), dp(this, 22)))
            item.addView(text(this, label, 10f, if (active) ThemeHelper.textPrimary else ThemeHelper.gray).apply {
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            })
            bar.addView(item, LinearLayout.LayoutParams(0, -1, 1f))
        }
        target.addView(bar, LinearLayout.LayoutParams(-1, dp(this, 58)).apply {
            topMargin = dp(this@MainActivity, 8)
        })
    }

    fun showMainMenu() = showDashboard()

    fun showDashboard() {
        currentScreen = "home"
        val screen = root(this)
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@MainActivity, 2), dp(this@MainActivity, 4),
                dp(this@MainActivity, 2), dp(this@MainActivity, 12))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.app_icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "NotHING"
        }, LinearLayout.LayoutParams(dp(this, 42), dp(this, 42)))
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@MainActivity, 9), 0, 0, 0)
        }
        brand.addView(text(this, "NotHING", 21f, ThemeHelper.textPrimary).apply { typeface = Typeface.DEFAULT_BOLD })
        brand.addView(text(this, "MESH LINK • INTERNET FIRST", 9f, ThemeHelper.gray))
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(btn(this, "●") { showProfile() }, LinearLayout.LayoutParams(dp(this, 42), dp(this, 42)))
        content.addView(header)
        content.addView(text(this, tr("Your connected world", "သင့်ရဲ့ ချိတ်ဆက်ထားသော ကမ္ဘာ"), 23f, ThemeHelper.textPrimary).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(this@MainActivity, 22), 0, dp(this@MainActivity, 3))
        })
        content.addView(text(this, tr("Messages and people, wherever you are.", "ဘယ်နေရာမှာရှိရှိ မိတ်ဆွေများနှင့် ဆက်သွယ်ပါ။"), 12f, ThemeHelper.gray))
        val firebaseConfigured = com.nothing.meshlink.data.remote.FirebaseRuntime.isConfigured(this)
        val internetAvailable = hasValidatedInternet()
        val connectionCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@MainActivity, 14), dp(this@MainActivity, 13),
                dp(this@MainActivity, 14), dp(this@MainActivity, 13))
            background = GradientDrawable().apply {
                setColor(ThemeHelper.panel)
                cornerRadius = dp(this@MainActivity, 14).toFloat()
                setStroke(dp(this@MainActivity, 1), ThemeHelper.border)
            }
        }
        connectionCard.addView(text(this, tr("INTERNET CONNECTION", "အင်တာနက် ချိတ်ဆက်မှု"), 10f, ThemeHelper.gray).apply {
            typeface = Typeface.DEFAULT_BOLD
        })
        connectionCard.addView(text(this,
            if (internetAvailable && firebaseConfigured) tr("Internet connected • Firebase configured", "Internet ချိတ်ဆက်ပြီး • Firebase ပြင်ဆင်ပြီး")
            else if (!internetAvailable) tr("No validated Internet connection", "အင်တာနက် ချိတ်ဆက်မှု မရသေးပါ")
            else tr("Firebase setup required", "Firebase ပြင်ဆင်ရန် လိုအပ်သည်"),
            15f, ThemeHelper.textPrimary).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(this@MainActivity, 5), 0, dp(this@MainActivity, 3))
        })
        connectionCard.addView(text(this,
            if (internetAvailable && firebaseConfigured) tr("Sign in to find people and send Internet messages.", "အကောင့်ဝင်ပြီး လူရှာကာ Internet မှ စာပို့နိုင်ပါသည်။")
            else if (!internetAvailable) tr("Internet is unavailable. Nearby Bluetooth chat remains available.", "Internet မရသေးပါ။ အနီးအနား Bluetooth Chat ကို အသုံးပြုနိုင်ပါသည်။")
            else tr("Firebase configuration is missing. Restore the owner's app configuration and rebuild.", "Firebase Configuration မရှိသေးပါ။ ပိုင်ရှင်၏ App Configuration ဖြင့် Build ပြန်လုပ်ပါ။"),
            11f, ThemeHelper.gray))
        content.addView(connectionCard, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(this@MainActivity, 16)
        })
        content.addView(btn(this, tr("Set up Internet account", "Internet အကောင့် စတင်ရန်")) {
            showInternetAccount()
        }, params(this, 46))
        content.addView(text(this, tr("QUICK ACCESS", "အမြန်ဝင်ရန်"), 10f, ThemeHelper.gray).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(this@MainActivity, 19), 0, dp(this@MainActivity, 7))
        })
        val quick = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        quick.addView(btn(this, tr("Find people", "လူရှာရန်")) { showContacts() },
            LinearLayout.LayoutParams(0, dp(this, 46), 1f).apply { rightMargin = dp(this@MainActivity, 5) })
        quick.addView(btn(this, tr("Open Radar", "Radar ဖွင့်ရန်")) { showRadar() },
            LinearLayout.LayoutParams(0, dp(this, 46), 1f).apply { leftMargin = dp(this@MainActivity, 5) })
        content.addView(quick)
        content.addView(text(this, tr("RECENT CHATS", "လတ်တလော စကားပြောမှုများ"), 10f, ThemeHelper.gray).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(this@MainActivity, 19), 0, dp(this@MainActivity, 7))
        })
        val recentName = prefs.getString("last_internet_peer_name", null) ?: connectedNearbyName ?: prefs.getString("last_peer_display_name", null)
        val recent = btn(this, recentName ?: tr("No conversations yet • Start chatting", "စကားပြောမှတ်တမ်းမရှိသေးပါ • စတင်စကားပြောပါ")) {
            showChat()
        }
        content.addView(recent, params(this, 50))
        content.addView(text(this, tr("GROUPS & COMMUNITIES", "အဖွဲ့များနှင့် အသိုင်းအဝိုင်းများ"), 10f, ThemeHelper.gray).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(this@MainActivity, 16), 0, dp(this@MainActivity, 7))
        })
        content.addView(btn(this, tr("Groups and community channels", "Group များနှင့် Community Channel များ")) {
            AlertDialog.Builder(this).setMessage(tr("Groups & Communities will be available after the Internet account and backend are configured.", "Internet အကောင့်နှင့် Backend ချိတ်ဆက်ပြီးနောက် Groups နှင့် Communities ကို အသုံးပြုနိုင်ပါမည်။"))
                .setPositiveButton("OK", null).show()
        }, params(this, 48))
        scroll.addView(content)
        screen.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        addBottomNavigation(screen, "home")
        setScreen(screen)
    }

    private fun continueAfterInternetSignIn() {
        val repository = com.nothing.meshlink.data.remote.MeshLinkAccountRepository()
        repository.loadCurrentProfile { result ->
            runOnUiThread {
                result.onSuccess { profile ->
                    if (profile == null) {
                        showInternetProfileSetup()
                    } else {
                        prefs.edit()
                            .putString("internet_username", profile.username)
                            .putString("profile_display_name", profile.displayName)
                            .putString("profile_bio", profile.bio)
                            .apply()
                        showDashboard()
                    }
                }.onFailure { error ->
                    Toast.makeText(this, error.localizedMessage ?: tr("Could not load your account.", "အကောင့်အချက်အလက် မဖွင့်နိုင်ပါ။"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun showInternetProfileSetup() {
        currentScreen = "internet_profile"
        val screen = root(this)
        screen.addView(text(this, tr("Create your MeshLink identity", "MeshLink ကိုယ်ပိုင်အကောင့် ဖန်တီးရန်"), 23f, ThemeHelper.textPrimary).apply {
            typeface = Typeface.DEFAULT_BOLD
        })
        screen.addView(text(this, tr("Choose a unique username. Your phone number stays private.", "မတူညီသော Username ရွေးပါ။ ဖုန်းနံပါတ်ကို အများမမြင်ရပါ။"), 12f, ThemeHelper.gray))
        fun field(hintText: String, multiline: Boolean = false) = EditText(this).apply {
            hint = hintText
            setTextColor(ThemeHelper.textPrimary)
            setHintTextColor(ThemeHelper.gray)
            if (multiline) { minLines = 2; maxLines = 3 }
            else setSingleLine(true)
            background = GradientDrawable().apply {
                setColor(ThemeHelper.panel)
                cornerRadius = dp(this@MainActivity, 12).toFloat()
                setStroke(dp(this@MainActivity, 1), ThemeHelper.border)
            }
            setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 8), dp(this@MainActivity, 12), dp(this@MainActivity, 8))
        }
        val username = field("@username")
        val displayName = field(tr("Display name", "ပြသမည့်အမည်"))
        val bio = field(tr("Bio (optional)", "ကိုယ်ရေးအကျဉ်း (မဖြစ်မနေမဟုတ်ပါ)"), true)
        val feedback = text(this, "", 11f, ThemeHelper.gray)
        listOf(username, displayName, bio).forEach { view ->
            screen.addView(view, LinearLayout.LayoutParams(-1, if (view === bio) dp(this, 82) else dp(this, 48)).apply {
                topMargin = dp(this@MainActivity, 10)
            })
        }
        screen.addView(feedback, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(this@MainActivity, 8)
        })
        screen.addView(btn(this, tr("Create account", "အကောင့်ဖန်တီးမည်")) {
            val name = displayName.text.toString().trim()
            if (name.isBlank()) {
                feedback.text = tr("Enter a display name.", "ပြသမည့်အမည် ထည့်ပါ။")
            } else {
                try {
                    val repo = com.nothing.meshlink.data.remote.MeshLinkAccountRepository()
                    feedback.text = tr("Saving your profile…", "ကိုယ်ရေးအချက်အလက် သိမ်းနေသည်…")
                    repo.createProfile(username.text.toString(), name, bio.text.toString()) { result ->
                        runOnUiThread {
                            result.onSuccess {
                                prefs.edit().putString("internet_username", username.text.toString().trim().removePrefix("@").lowercase())
                                    .putString("profile_display_name", name).putString("profile_bio", bio.text.toString().trim()).apply()
                                Toast.makeText(this, tr("MeshLink account created", "MeshLink အကောင့် ဖန်တီးပြီးပါပြီ"), Toast.LENGTH_SHORT).show()
                                showDashboard()
                            }.onFailure { error ->
                                feedback.text = error.localizedMessage ?: tr("Could not create profile", "Profile ဖန်တီးမရပါ")
                            }
                        }
                    }
                } catch (error: Exception) {
                    feedback.text = error.localizedMessage ?: tr("Check your username and try again.", "Username စစ်ဆေးပြီး ထပ်ကြိုးစားပါ။")
                }
            }
        }, params(this, 46))
        screen.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        addBottomNavigation(screen, "settings")
        setScreen(screen)
    }

    fun showInternetChat(peerUid: String, peerName: String) {
        prefs.edit().putString("last_internet_peer_uid", peerUid)
            .putString("last_internet_peer_name", peerName).apply()
        if (!com.nothing.meshlink.data.remote.FirebaseRuntime.isConfigured(this) ||
            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) {
            showInternetAccount()
            return
        }
        currentScreen = "internet_chat"
        internetMessageListener?.remove()
        val screen = root(this)
        screen.addView(text(this, peerName, 22f, ThemeHelper.textPrimary).apply {
            typeface = Typeface.DEFAULT_BOLD
        })
        val connection = text(this, tr("Internet • End-to-end encryption not yet enabled", "Internet • End-to-end Encryption မဖွင့်ရသေးပါ"), 11f, ThemeHelper.gray)
        screen.addView(connection)
        val messageList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@MainActivity, 2), dp(this@MainActivity, 10), dp(this@MainActivity, 2), dp(this@MainActivity, 10))
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(messageList) }
        screen.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val inputBox = EditText(this).apply {
            hint = tr("Write a message…", "စာရိုက်ပါ…")
            textSize = 15f
            maxLines = 4
            setTextColor(ThemeHelper.textPrimary)
            setHintTextColor(ThemeHelper.gray)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            background = GradientDrawable().apply {
                setColor(ThemeHelper.panel)
                cornerRadius = dp(this@MainActivity, 14).toFloat()
                setStroke(dp(this@MainActivity, 1), ThemeHelper.border)
            }
            setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 8), dp(this@MainActivity, 12), dp(this@MainActivity, 8))
        }
        val feedback = text(this, "", 10f, ThemeHelper.gray)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(inputBox, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(this@MainActivity, 6) })
        row.addView(Button(this).apply {
            text = "➤"
            textSize = 18f
            isAllCaps = false
            setTextColor(ThemeHelper.dark)
            background = GradientDrawable().apply { setColor(ThemeHelper.mint); cornerRadius = dp(this@MainActivity, 14).toFloat() }
            setOnClickListener {
                val body = inputBox.text.toString().trim()
                if (body.isNotEmpty()) {
                    isEnabled = false
                    com.nothing.meshlink.data.remote.MeshLinkMessageRepository().sendText(peerUid, body) { sent ->
                        runOnUiThread {
                            isEnabled = true
                            sent.onSuccess {
                                inputBox.text.clear()
                                feedback.text = tr("Sent", "ပို့ပြီးပါပြီ")
                            }.onFailure { error ->
                                feedback.text = error.localizedMessage ?: tr("Message failed to send.", "စာမပို့နိုင်ပါ။")
                            }
                        }
                    }
                }
            }
        }, LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)))
        screen.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(this@MainActivity, 8) })
        screen.addView(feedback)
        addBottomNavigation(screen, "chats")
        setScreen(screen)
        internetMessageListener = try {
            com.nothing.meshlink.data.remote.MeshLinkMessageRepository().observeConversation(
                peerUid,
                { items ->
                    runOnUiThread {
                        if (currentScreen != "internet_chat") return@runOnUiThread
                        messageList.removeAllViews()
                        val myUid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
                        items.forEach { item ->
                            val mine = item.senderUid == myUid
                            val bubble = TextView(this).apply {
                                text = if (item.deleted) tr("Message deleted", "စာကို ဖျက်ပြီးပါပြီ") else item.text +
                                    if (mine) "\n" + item.status else ""
                                textSize = 14f
                                setTextColor(if (mine) ThemeHelper.dark else ThemeHelper.textPrimary)
                                setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 8), dp(this@MainActivity, 12), dp(this@MainActivity, 8))
                                background = GradientDrawable().apply {
                                    setColor(if (mine) ThemeHelper.mint else ThemeHelper.panel)
                                    cornerRadius = dp(this@MainActivity, 14).toFloat()
                                }
                                maxWidth = dp(this@MainActivity, 270)
                                if (mine && !item.deleted) {
                                    setOnLongClickListener {
                                        val actions = arrayOf(
                                            tr("Edit message", "စာပြင်ရန်"),
                                            tr("Delete message", "စာဖျက်ရန်")
                                        )
                                        AlertDialog.Builder(this@MainActivity)
                                            .setItems(actions) { _, which ->
                                                val repository = com.nothing.meshlink.data.remote.MeshLinkMessageRepository()
                                                if (which == 0) {
                                                    val editor = EditText(this@MainActivity).apply {
                                                        setText(item.text)
                                                        setSelection(text.length)
                                                        setTextColor(ThemeHelper.textPrimary)
                                                    }
                                                    AlertDialog.Builder(this@MainActivity)
                                                        .setTitle(tr("Edit message", "စာပြင်ရန်"))
                                                        .setView(editor)
                                                        .setNegativeButton(tr("Cancel", "မလုပ်တော့ပါ"), null)
                                                        .setPositiveButton(tr("Save", "သိမ်းမည်")) { _, _ ->
                                                            repository.editText(item.id, editor.text.toString()) { result ->
                                                                runOnUiThread {
                                                                    result.onFailure {
                                                                        Toast.makeText(this@MainActivity, it.localizedMessage ?: tr("Edit failed.", "ပြင်ဆင်မရပါ။"), Toast.LENGTH_LONG).show()
                                                                    }
                                                                }
                                                            }
                                                        }.show()
                                                } else if (which == 1) {
                                                    AlertDialog.Builder(this@MainActivity)
                                                        .setMessage(tr("Delete this message for both people?", "နှစ်ဖက်စလုံးအတွက် ဒီစာကို ဖျက်မလား။"))
                                                        .setNegativeButton(tr("Cancel", "မလုပ်တော့ပါ"), null)
                                                        .setPositiveButton(tr("Delete", "ဖျက်မည်")) { _, _ ->
                                                            repository.softDelete(item.id) { result ->
                                                                runOnUiThread {
                                                                    result.onFailure {
                                                                        Toast.makeText(this@MainActivity, it.localizedMessage ?: tr("Delete failed.", "ဖျက်မရပါ။"), Toast.LENGTH_LONG).show()
                                                                    }
                                                                }
                                                            }
                                                        }.show()
                                                }
                                            }.show()
                                        true
                                    }
                                }
                            }
                            messageList.addView(LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = if (mine) Gravity.END else Gravity.START
                                setPadding(0, dp(this@MainActivity, 3), 0, dp(this@MainActivity, 3))
                                addView(bubble)
                            })
                            if (!mine && item.status == "sent") {
                                com.nothing.meshlink.data.remote.MeshLinkMessageRepository().markDelivered(item.id) {}
                            } else if (!mine && item.status == "delivered") {
                                com.nothing.meshlink.data.remote.MeshLinkMessageRepository().markRead(item.id) {}
                            }
                        }
                        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                    }
                },
                { error -> runOnUiThread { feedback.text = error.localizedMessage ?: tr("Could not load messages.", "စာများ မဖွင့်နိုင်ပါ။") } }
            )
        } catch (error: Exception) {
            feedback.text = error.localizedMessage ?: tr("Internet chat unavailable.", "Internet Chat မရနိုင်ပါ။")
            null
        }
    }

    private fun startGoogleSignIn(feedback: TextView?) {
        feedback?.text = tr("Opening Google Sign-In…", "Google Sign-In ဖွင့်နေသည်…")
        if (!com.nothing.meshlink.data.remote.FirebaseRuntime.isConfigured(this)) {
            feedback?.text = tr("Firebase is not configured.", "Firebase မချိတ်ဆက်ရသေးပါ။")
            return
        }
        val resourceId = resources.getIdentifier("default_web_client_id", "string", packageName)
        if (resourceId == 0) {
            feedback?.text = tr(
                "Google sign-in setup is incomplete. Add the Web OAuth client in Firebase/Google Cloud and rebuild.",
                "Google Sign-In မပြည့်စုံသေးပါ။ Firebase/Google Cloud တွင် Web OAuth Client ထည့်ပြီး Build ပြန်လုပ်ပါ။"
            )
            return
        }
        try {
            val webClientId = getString(resourceId)
            val options = com.google.android.gms.auth.api.signin.GoogleSignInOptions.Builder(
                com.google.android.gms.auth.api.signin.GoogleSignInOptions.DEFAULT_SIGN_IN
            ).requestIdToken(webClientId).requestEmail().build()
            googleSignInFeedback = feedback
            val client = com.google.android.gms.auth.api.signin.GoogleSignIn.getClient(this, options)
            startActivityForResult(client.signInIntent, googleSignInRequestCode)
        } catch (error: Exception) {
            feedback?.text = error.localizedMessage ?: tr("Could not start Google Sign-In.", "Google Sign-In မစတင်နိုင်ပါ။")
        }
    }

    @Deprecated("Google Sign-In activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != googleSignInRequestCode) return
        val feedback = googleSignInFeedback
        try {
            val account = com.google.android.gms.auth.api.signin.GoogleSignIn
                .getSignedInAccountFromIntent(data)
                .getResult(com.google.android.gms.common.api.ApiException::class.java)
            val token = account.idToken
            if (token.isNullOrBlank()) {
                feedback?.text = tr("Google did not return an ID token. Check the Web OAuth client.", "Google ID Token မပေးပါ။ Web OAuth Client ကို စစ်ဆေးပါ။")
                return
            }
            feedback?.text = tr("Signing in with Google…", "Google ဖြင့် အကောင့်ဝင်နေသည်…")
            com.nothing.meshlink.data.remote.MeshLinkAccountRepository()
                .signInWithGoogleIdToken(token) { result ->
                    runOnUiThread {
                        result.onSuccess {
                            feedback?.text = tr("Google account verified.", "Google အကောင့် အတည်ပြုပြီးပါပြီ။")
                            continueAfterInternetSignIn()
                        }.onFailure { error ->
                            feedback?.text = error.localizedMessage ?: tr("Google sign-in failed.", "Google အကောင့်ဝင်မရပါ။")
                        }
                    }
                }
        } catch (error: com.google.android.gms.common.api.ApiException) {
            feedback?.text = if (error.statusCode == 12501) {
                tr("Google sign-in cancelled.", "Google အကောင့်ဝင်ခြင်း ပယ်ဖျက်လိုက်သည်။")
            } else {
                error.localizedMessage ?: tr("Google sign-in failed. Check OAuth configuration.", "Google အကောင့်ဝင်မရပါ။ OAuth ဆက်တင်စစ်ဆေးပါ။")
            }
        } catch (error: Exception) {
            feedback?.text = error.localizedMessage ?: tr("Google sign-in failed.", "Google အကောင့်ဝင်မရပါ။")
        }
    }

    fun showInternetAccount() {
        currentScreen = "internet_account"
        val screen = root(this)
        screen.addView(text(this, tr("Internet account", "Internet အကောင့်"), 24f, ThemeHelper.textPrimary).apply {
            typeface = Typeface.DEFAULT_BOLD
        })
        val feedback = text(this, "", 11f, ThemeHelper.gray)
        screen.addView(feedback, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(this@MainActivity, 8) })
        screen.addView(text(this, tr("Sign in with your phone number and a one-time SMS code.", "ဖုန်းနံပါတ်နှင့် SMS OTP ဖြင့် အကောင့်ဝင်ပါ။"), 12f, ThemeHelper.gray))
        screen.addView(text(this, tr("Choose either sign-in method. Both use the same MeshLink profile system.", "အကောင့်ဝင်နည်းတစ်ခုကို ရွေးပါ။ နှစ်မျိုးလုံးတွင် MeshLink Profile စနစ်တူညီသည်။"), 12f, ThemeHelper.gray))
        screen.addView(btn(this, tr("Continue with Google", "Google ဖြင့် ဆက်လက်ရန်")) {
            startGoogleSignIn(feedback)
        }, params(this, 48))
        screen.addView(text(this, tr("OR", "သို့မဟုတ်"), 11f, ThemeHelper.gray).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(this@MainActivity, 6), 0, dp(this@MainActivity, 6))
        })
        if (!com.nothing.meshlink.data.remote.FirebaseRuntime.isConfigured(this)) {
            screen.addView(text(this, tr(
                "Firebase is not configured yet. Add the project owner's app/google-services.json, enable Phone Authentication in Firebase Console, then rebuild.",
                "Firebase မချိတ်ဆက်ရသေးပါ။ ပိုင်ရှင်၏ app/google-services.json ထည့်ပြီး Firebase Console တွင် Phone Authentication ဖွင့်ကာ Build ပြန်လုပ်ပါ။"
            ), 13f, ThemeHelper.textPrimary).apply {
                setPadding(0, dp(this@MainActivity, 18), 0, dp(this@MainActivity, 12))
            })
            screen.addView(btn(this, tr("Back to Home", "ပင်မသို့ပြန်ရန်")) { showDashboard() }, params(this, 46))
            screen.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
            addBottomNavigation(screen, "settings")
            setScreen(screen)
            return
        }
        if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null) {
            continueAfterInternetSignIn()
            return
        }
        val phone = EditText(this).apply {
            hint = tr("Phone number (+95…)", "ဖုန်းနံပါတ် (+95…) ")
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            setTextColor(ThemeHelper.textPrimary)
            setHintTextColor(ThemeHelper.gray)
            background = GradientDrawable().apply {
                setColor(ThemeHelper.panel)
                cornerRadius = dp(this@MainActivity, 12).toFloat()
                setStroke(dp(this@MainActivity, 1), ThemeHelper.border)
            }
            setPadding(dp(this@MainActivity, 12), 0, dp(this@MainActivity, 12), 0)
        }
        val code = EditText(this).apply {
            hint = tr("SMS verification code", "SMS အတည်ပြုကုဒ်")
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            visibility = View.GONE
            setTextColor(ThemeHelper.textPrimary)
            setHintTextColor(ThemeHelper.gray)
            background = GradientDrawable().apply {
                setColor(ThemeHelper.panel)
                cornerRadius = dp(this@MainActivity, 12).toFloat()
                setStroke(dp(this@MainActivity, 1), ThemeHelper.border)
            }
            setPadding(dp(this@MainActivity, 12), 0, dp(this@MainActivity, 12), 0)
        }

        var verificationId: String? = null
        var waitingForCode = false
        screen.addView(phone, LinearLayout.LayoutParams(-1, dp(this, 48)).apply { topMargin = dp(this@MainActivity, 20) })
        screen.addView(code, LinearLayout.LayoutParams(-1, dp(this, 48)).apply { topMargin = dp(this@MainActivity, 8) })
        screen.addView(feedback, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(this@MainActivity, 8) })
        screen.addView(btn(this, tr("Send OTP", "OTP ပို့ရန်")) {
            val repo = com.nothing.meshlink.data.remote.MeshLinkAccountRepository()
            if (!waitingForCode) {
                val number = phone.text.toString().trim()
                try {
                    repo.requestPhoneOtp(this, number, object : com.google.firebase.auth.PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
                        override fun onVerificationCompleted(credential: com.google.firebase.auth.PhoneAuthCredential) {
                            com.google.firebase.auth.FirebaseAuth.getInstance().signInWithCredential(credential)
                                .addOnSuccessListener {
                                    runOnUiThread {
                                        feedback.text = tr("Phone verified. Signed in.", "ဖုန်းအတည်ပြုပြီး အကောင့်ဝင်ပြီးပါပြီ။")
                                        continueAfterInternetSignIn()
                                    }
                                }.addOnFailureListener { error ->
                                    runOnUiThread { feedback.text = error.localizedMessage ?: "Sign-in failed" }
                                }
                        }
                        override fun onVerificationFailed(error: com.google.firebase.FirebaseException) {
                            feedback.text = error.localizedMessage ?: tr("OTP request failed", "OTP တောင်းဆိုမှု မအောင်မြင်ပါ")
                        }
                        override fun onCodeSent(id: String, token: com.google.firebase.auth.PhoneAuthProvider.ForceResendingToken) {
                            verificationId = id
                            waitingForCode = true
                            code.visibility = View.VISIBLE
                            (screen.getChildAt(8) as? Button)?.text = tr("Verify and sign in", "အတည်ပြုပြီး အကောင့်ဝင်ရန်")
                            feedback.text = tr("OTP sent. Enter the code from SMS.", "SMS မှ OTP ကုဒ်ကို ထည့်ပါ။")
                        }
                    })
                    feedback.text = tr("Requesting OTP…", "OTP တောင်းနေသည်…")
                } catch (error: Exception) {
                    feedback.text = error.localizedMessage ?: tr("Check the phone number", "ဖုန်းနံပါတ် စစ်ဆေးပါ")
                }
            } else {
                val id = verificationId
                if (id.isNullOrBlank() || code.text.isNullOrBlank()) {
                    feedback.text = tr("Enter the SMS code first.", "SMS ကုဒ်ကို အရင်ထည့်ပါ။")
                } else {
                    val credential = com.google.firebase.auth.PhoneAuthProvider.getCredential(id, code.text.toString().trim())
                    com.google.firebase.auth.FirebaseAuth.getInstance().signInWithCredential(credential)
                        .addOnSuccessListener {
                            feedback.text = tr("Signed in successfully.", "အကောင့်ဝင်ပြီးပါပြီ။")
                            continueAfterInternetSignIn()
                        }.addOnFailureListener { error ->
                            feedback.text = error.localizedMessage ?: tr("OTP verification failed", "OTP အတည်ပြုမှု မအောင်မြင်ပါ")
                        }
                }
            }
        }, params(this, 46))
        screen.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        addBottomNavigation(screen, "settings")
        setScreen(screen)
    }

    fun showContacts() {
        currentScreen = "contacts"
        val screen = root(this)
        screen.addView(text(this, tr("Contacts", "အဆက်အသွယ်များ"), 24f, ThemeHelper.textPrimary).apply {
            typeface = Typeface.DEFAULT_BOLD
        })
        screen.addView(text(this, tr("Find people by their unique MeshLink username.", "MeshLink Username ဖြင့် အသုံးပြုသူများကို ရှာပါ။"), 12f, ThemeHelper.gray))
        val search = EditText(this).apply {
            hint = tr("Search username", "Username ရှာရန်")
            setSingleLine(true)
            setTextColor(ThemeHelper.textPrimary)
            setHintTextColor(ThemeHelper.gray)
            background = GradientDrawable().apply {
                setColor(ThemeHelper.panel)
                cornerRadius = dp(this@MainActivity, 12).toFloat()
                setStroke(dp(this@MainActivity, 1), ThemeHelper.border)
            }
            setPadding(dp(this@MainActivity, 12), 0, dp(this@MainActivity, 12), 0)
        }
        screen.addView(search, LinearLayout.LayoutParams(-1, dp(this, 48)).apply {
            topMargin = dp(this@MainActivity, 16)
        })
        val result = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        result.addView(text(this, tr("Search a username to start an Internet chat.", "Internet Chat စတင်ရန် Username ရှာပါ။"), 12f, ThemeHelper.gray))
        screen.addView(result, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(this@MainActivity, 12)
        })
        screen.addView(btn(this, tr("Search", "ရှာရန်")) {
            if (!com.nothing.meshlink.data.remote.FirebaseRuntime.isConfigured(this)) {
                result.removeAllViews()
                result.addView(text(this, tr("Firebase configuration is required.", "Firebase ချိတ်ဆက်မှု လိုအပ်သည်။"), 12f, ThemeHelper.gray))
            } else if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) {
                showInternetAccount()
            } else {
                val username = search.text.toString().trim()
                result.removeAllViews()
                result.addView(text(this, tr("Searching…", "ရှာဖွေနေသည်…"), 12f, ThemeHelper.gray))
                com.nothing.meshlink.data.remote.MeshLinkAccountRepository().findByUsername(username) { lookup ->
                    runOnUiThread {
                        result.removeAllViews()
                        lookup.onSuccess { user ->
                            if (user.uid == com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid) {
                                result.addView(text(this, tr("This is your own account.", "ဤအကောင့်သည် သင့်ကိုယ်ပိုင်အကောင့်ဖြစ်သည်။"), 12f, ThemeHelper.gray))
                            } else {
                                result.addView(text(this, user.displayName.ifBlank { user.username }, 18f, ThemeHelper.textPrimary).apply {
                                    typeface = Typeface.DEFAULT_BOLD
                                })
                                result.addView(text(this, "@${user.username} • " +
                                    if (user.online) tr("Online", "အွန်လိုင်း") else tr("Offline", "အော့ဖ်လိုင်း"),
                                    12f, ThemeHelper.gray))
                                if (user.bio.isNotBlank()) result.addView(text(this, user.bio, 12f, ThemeHelper.gray))
                                result.addView(btn(this, tr("Message", "စာပို့ရန်")) {
                                    showInternetChat(user.uid, user.displayName.ifBlank { "@${user.username}" })
                                }, params(this, 46))
                            }
                        }.onFailure { error ->
                            result.addView(text(this, error.localizedMessage ?: tr("User not found.", "အသုံးပြုသူ မတွေ့ပါ။"), 12f, ThemeHelper.gray))
                        }
                    }
                }
            }
        }, params(this, 44))
        addBottomNavigation(screen, "contacts")
        setScreen(screen)
    }


    fun showRadar() {
        currentScreen = "radar"
        val screen = root(this)
        screen.addView(text(this, tr("Radar", "Radar"), 23f, ThemeHelper.textPrimary).apply {
            typeface = Typeface.DEFAULT_BOLD
        })
        screen.addView(text(this, tr("Discover nearby MeshLink users and Bluetooth devices.", "အနီးအနား MeshLink အသုံးပြုသူများနှင့် Bluetooth ပစ္စည်းများကို ရှာပါ။"), 11f, ThemeHelper.gray))
        radarStatus = text(this,
            if (radarScanning) tr("Searching for nearby devices…", "အနီးအနားပစ္စည်းများ ရှာဖွေနေသည်…")
            else tr("Radar is ready", "Radar အသင့်ဖြစ်သည်"), 12f, ThemeHelper.gray)
        screen.addView(radarStatus)
        radarView = RadarView(this).apply {
            setState(radarScanning, btPeers.any { it.isConnected }, nearbyDevices.size,
                connectedNearbyName ?: prefs.getString("last_peer_display_name", null))
            contentDescription = tr("Tap to start or stop Radar", "Radar စတင်ရန် သို့မဟုတ် ရပ်ရန် နှိပ်ပါ")
            setOnClickListener {
                if (btPeers.any { it.isConnected }) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(tr("Disconnect from peer?", "ချိတ်ဆက်မှု ဖြုတ်မလား။"))
                        .setNegativeButton(tr("Cancel", "မလုပ်တော့ပါ"), null)
                        .setPositiveButton(tr("Disconnect", "ဖြုတ်မည်")) { _, _ -> disconnectPeer() }
                        .show()
                } else if (radarScanning) stopRadarScan() else startRadarScan()
            }
        }
        screen.addView(radarView, LinearLayout.LayoutParams(-1, 0, 1f))
        val userList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        radarUsers = userList
        val userScroll = ScrollView(this).apply {
            addView(userList)
            visibility = if (nearbyDevices.isEmpty()) View.GONE else View.VISIBLE
        }
        radarUserScroll = userScroll
        renderNearbyUsers()
        screen.addView(userScroll, LinearLayout.LayoutParams(-1, dp(this, 116)))
        screen.addView(text(this, tr("MeshLink users can connect. Other Bluetooth devices are Radar-only.", "MeshLink အသုံးပြုသူများကိုသာ ချိတ်ဆက်နိုင်သည်။ အခြား Bluetooth ပစ္စည်းများသည် Radar အတွက်သာဖြစ်သည်။"), 10f, ThemeHelper.gray))
        addBottomNavigation(screen, "radar")
        setScreen(screen)
    }

    fun showProfile() {
        currentScreen = "profile"
        val screen = root(this)
        screen.addView(text(this, tr("Profile", "ကိုယ်ရေးအချက်အလက်"), 23f, ThemeHelper.textPrimary).apply {
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.START
        })
        screen.addView(text(this, tr("USER ID", "အသုံးပြုသူ ID"), 10f, ThemeHelper.gray).apply {
            gravity = Gravity.START
            setPadding(0, dp(this@MainActivity, 18), 0, dp(this@MainActivity, 4))
        })
        screen.addView(text(this, localUserId, 12f, ThemeHelper.textPrimary).apply {
            gravity = Gravity.START
            setTextIsSelectable(true)
        })
        screen.addView(text(this, tr("MESH NODE ID", "MESH NODE ID"), 10f, ThemeHelper.gray).apply {
            gravity = Gravity.START
            setPadding(0, dp(this@MainActivity, 12), 0, dp(this@MainActivity, 4))
        })
        screen.addView(text(this, localNodeId, 11f, ThemeHelper.textPrimary).apply {
            gravity = Gravity.START
            setTextIsSelectable(true)
        })
        val nameInput = EditText(this).apply {
            setSingleLine(true)
            hint = tr("Display name", "ပြသမည့်အမည်")
            setTextColor(ThemeHelper.textPrimary)
            setHintTextColor(ThemeHelper.gray)
            setText(prefs.getString("profile_display_name", "NotHING User"))
            filters = arrayOf(android.text.InputFilter.LengthFilter(32))
            background = GradientDrawable().apply {
                setColor(ThemeHelper.panel)
                cornerRadius = dp(this@MainActivity, 12).toFloat()
                setStroke(dp(this@MainActivity, 1), ThemeHelper.border)
            }
            setPadding(dp(this@MainActivity, 12), 0, dp(this@MainActivity, 12), 0)
        }
        screen.addView(nameInput, LinearLayout.LayoutParams(-1, dp(this, 48)).apply {
            topMargin = dp(this@MainActivity, 18)
        })
        val bioInput = EditText(this).apply {
            hint = tr("Bio", "ကိုယ်ရေးအကျဉ်း")
            setTextColor(ThemeHelper.textPrimary)
            setHintTextColor(ThemeHelper.gray)
            setText(prefs.getString("profile_bio", ""))
            background = GradientDrawable().apply {
                setColor(ThemeHelper.panel)
                cornerRadius = dp(this@MainActivity, 12).toFloat()
                setStroke(dp(this@MainActivity, 1), ThemeHelper.border)
            }
            setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 8),
                dp(this@MainActivity, 12), dp(this@MainActivity, 8))
            minLines = 2
            maxLines = 3
        }
        screen.addView(bioInput, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(this@MainActivity, 8)
        })
        screen.addView(btn(this, tr("Save Profile", "သိမ်းမည်")) {
            prefs.edit()
                .putString("profile_display_name", nameInput.text.toString().trim().ifBlank { "NotHING User" })
                .putString("profile_bio", bioInput.text.toString().trim())
                .apply()
            Toast.makeText(this, tr("Profile saved on this device", "ကိုယ်ရေးအချက်အလက်ကို ဖုန်းထဲတွင် သိမ်းပြီးပါပြီ"), Toast.LENGTH_SHORT).show()
        }, params(this, 46))
        screen.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        addBottomNavigation(screen, "profile")
        setScreen(screen)
    }

    private fun hasValidatedInternet(): Boolean {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun showChat() {
        if (hasValidatedInternet() &&
            com.nothing.meshlink.data.remote.FirebaseRuntime.isConfigured(this) &&
            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null) {
            val peerUid = prefs.getString("last_internet_peer_uid", null)
            if (!peerUid.isNullOrBlank()) {
                showInternetChat(peerUid, prefs.getString("last_internet_peer_name", "MeshLink user") ?: "MeshLink user")
            } else {
                showContacts()
            }
            return
        }
        currentScreen = "chat"
        val screen = root(this)
        val peerName = connectedNearbyName
            ?: prefs.getString("last_peer_display_name", null)
        screen.addView(text(
            this,
            peerName ?: tr("Messages", "မက်ဆေ့ချ်များ"),
            22f,
            ThemeHelper.textPrimary
        ).apply {
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.START
            setPadding(0, 0, 0, dp(this@MainActivity, 6))
        })
        status = text(
            this,
            if (btPeers.any { it.isConnected }) tr("Bluetooth connected", "ဘလူးတုသ် ချိတ်ဆက်ထားသည်")
            else if (peerName != null) tr("Not connected • Conversation saved", "မချိတ်ဆက်ရသေးပါ • စကားပြောမှတ်တမ်း သိမ်းထားသည်")
            else tr("Not connected", "မချိတ်ဆက်ရသေးပါ"),
            12f,
            ThemeHelper.gray
        ).apply { gravity = Gravity.START }
        screen.addView(status)
        messages = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@MainActivity, 2), dp(this@MainActivity, 8),
                dp(this@MainActivity, 2), dp(this@MainActivity, 8))
        }
        msgScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(messages)
        }
        screen.addView(msgScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        history.forEach { (me, value) -> addBubble(value, me, false) }
        msgScroll?.post { msgScroll?.fullScroll(ScrollView.FOCUS_DOWN) }

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        input = EditText(this).apply {
            hint = tr("Write a message…", "စာရိုက်ပါ…")
            textSize = 15f
            maxLines = 4
            setTextColor(ThemeHelper.textPrimary)
            setHintTextColor(ThemeHelper.gray)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            background = GradientDrawable().apply {
                setColor(ThemeHelper.panel)
                cornerRadius = dp(this@MainActivity, 14).toFloat()
                setStroke(dp(this@MainActivity, 1), ThemeHelper.border)
            }
            setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 8),
                dp(this@MainActivity, 12), dp(this@MainActivity, 8))
            if (prefs.getBoolean("draft_autosave", true)) setText(prefs.getString("chat_draft", ""))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (prefs.getBoolean("draft_autosave", true)) {
                        prefs.edit().putString("chat_draft", s?.toString().orEmpty()).apply()
                    }
                }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND &&
                    prefs.getBoolean("send_on_enter", false)) {
                    sendText(this.text.toString().trim())
                    true
                } else false
            }
        }
        inputRow.addView(input, LinearLayout.LayoutParams(0, -2, 1f).apply {
            rightMargin = dp(this@MainActivity, 6)
        })
        inputRow.addView(Button(this).apply {
            text = "➤"
            textSize = 18f
            isAllCaps = false
            setTextColor(ThemeHelper.dark)
            background = GradientDrawable().apply {
                setColor(ThemeHelper.mint)
                cornerRadius = dp(this@MainActivity, 14).toFloat()
            }
            setOnClickListener { sendText(input?.text.toString().trim()) }
        }, LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)))
        screen.addView(inputRow, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(this@MainActivity, 8)
            bottomMargin = dp(this@MainActivity, 2)
        })
        addBottomNavigation(screen, "chats")
        setScreen(screen)
        flushPendingReadReceipts()
    }

    fun showDevices() { deviceList?.removeAllViews(); try { adapter?.bondedDevices?.forEach { d -> deviceList?.addView(btn(this, d.name ?: d.address) { connectDev(d) }, params(this, 40)) } } catch (_: Exception) {} }
    private fun sendPeerHello(socket: BluetoothSocket): Boolean {
        val line = PeerHandshake.createHello(this, localUserId, localNodeId) ?: return false
        return writeHandshakeLine(socket, line)
    }

    private fun sendPeerProfile(socket: BluetoothSocket): Boolean {
        val line = PeerHandshake.createProfile(
            this,
            prefs.getString("profile_display_name", "NotHING User") ?: "NotHING User"
        ) ?: return false
        return writeHandshakeLine(socket, line)
    }

    private fun writeHandshakeLine(socket: BluetoothSocket, line: String): Boolean = try {
        synchronized(socket) {
            socket.outputStream.write((line + "\n").toByteArray(Charsets.UTF_8))
            socket.outputStream.flush()
        }
        true
    } catch (_: Exception) {
        false
    }

    private fun startBluetoothForegroundService(peerName: String) {
        if (!prefs.getBoolean("background_connection_enabled", false)) return
        val serviceIntent = Intent(this, BluetoothConnectionService::class.java).apply {
            action = BluetoothConnectionService.ACTION_START
            putExtra(BluetoothConnectionService.EXTRA_PEER_NAME, peerName)
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent)
            else startService(serviceIntent)
        } catch (_: Exception) {
            status?.text = tr(
                "Bluetooth is connected, but background protection could not start",
                "Bluetooth ချိတ်ဆက်ထားသော်လည်း Background ကာကွယ်မှု မစတင်နိုင်ပါ"
            )
        }
    }

    private fun stopBluetoothForegroundService() {
        try { stopService(Intent(this, BluetoothConnectionService::class.java)) } catch (_: Exception) {}
    }

    private fun scheduleReconnect(address: String) {
        if (address.isBlank() || !appResumed || !hasNearbyPermissions() ||
            btPeers.any { it.isConnected } || reconnectScheduled) return
        if (adapter?.isEnabled != true) {
            val message = tr("Turn on Bluetooth to reconnect", "ပြန်ချိတ်ဆက်ရန် Bluetooth ဖွင့်ပါ")
            if (currentScreen == "home" || currentScreen == "radar") radarStatus?.text = message else status?.text = message
            return
        }
        if (reconnectAttempts >= 8) {
            runOnUiThread {
                val message = tr(
                    "Could not reconnect • Tap Radar to search manually",
                    "ပြန်ချိတ်ဆက်မရပါ • ကိုယ်တိုင်ရှာရန် Radar ကိုနှိပ်ပါ"
                )
                if (currentScreen == "home" || currentScreen == "radar") radarStatus?.text = message else status?.text = message
            }
            return
        }
        reconnectAttempts += 1
        val delayMs = minOf(30_000L, 1_000L * (1L shl (reconnectAttempts - 1)))
        reconnectScheduled = true
        val retry = Runnable {
            reconnectRunnable = null
            reconnectScheduled = false
            if (!appResumed || btPeers.any { it.isConnected }) return@Runnable
            val device = try { adapter?.getRemoteDevice(address) } catch (_: Exception) { null }
            if (device == null || device.bondState != BluetoothDevice.BOND_BONDED) {
                val message = tr(
                    "Pair with this peer again to reconnect",
                    "ပြန်ချိတ်ဆက်ရန် ဤအသုံးပြုသူနှင့် Pairing ပြန်လုပ်ပါ"
                )
                if (currentScreen == "home" || currentScreen == "radar") radarStatus?.text = message else status?.text = message
                return@Runnable
            }
            connectDev(device)
        }
        reconnectRunnable = retry
        reconnectHandler.postDelayed(retry, delayMs)
        val message = tr(
            "Reconnecting to the last NotHING peer…",
            "နောက်ဆုံးချိတ်ဆက်ခဲ့သော NotHING အသုံးပြုသူထံ ပြန်ချိတ်ဆက်နေသည်…"
        )
        if (currentScreen == "home" || currentScreen == "radar") radarStatus?.text = message else status?.text = message
    }

    fun startListen(): Unit {
        thread(name = "mesh-bt-listener") {
        try {
            val previousServer = serverSocket
            serverSocket = null
            try { previousServer?.close() } catch (_: Exception) {}
            try { adapter?.cancelDiscovery() } catch (_: Exception) {}
            val listener = adapter?.listenUsingRfcommWithServiceRecord("NotHING", uuid)
                ?: throw IllegalStateException("Bluetooth is unavailable")
            if (!radarScanning || !appResumed) {
                try { listener.close() } catch (_: Exception) {}
                return@thread
            }
            serverSocket = listener
            runOnUiThread { status?.text = "Bluetooth is listening for peers…" }
            while (serverSocket === listener) {
                val socket = listener.accept()
                if (!sendPeerHello(socket)) {
                    try { socket.close() } catch (_: Exception) {}
                    continue
                }
                btSocket = socket
                btPeers.add(socket)
                runOnUiThread {
                    connectedNearbyName = "Verifying NotHING user…"
                    radarScanning = false
                    nearbyBluetooth.stopAll()
                    radarView?.setState(false, true, 1)
                    radarStatus?.text = tr("Verifying NotHING user…", "NotHING အသုံးပြုသူကို စစ်ဆေးနေသည်…")
                    status?.text = "Bluetooth connection established • Verifying app"
                }
                readBt(socket)
                return@thread
            }
        } catch (e: Exception) {
            runOnUiThread {
                if (currentScreen == "chat") status?.text = "Bluetooth listener stopped: ${e.message ?: "closed"}"
            }
        }
    }
    }

    fun connectDev(device: BluetoothDevice) = thread(name = "mesh-bt-connect") {
        try {
            if (btPeers.any { it.isConnected && it.remoteDevice.address == device.address }) {
                runOnUiThread { status?.text = "Already connected to this device" }
                return@thread
            }
            try { adapter?.cancelDiscovery() } catch (_: Exception) {}
            val socket = device.createRfcommSocketToServiceRecord(uuid)
            socket.connect()
            if (!sendPeerHello(socket)) {
                try { socket.close() } catch (_: Exception) {}
                throw IOException("Not a compatible NotHING app")
            }
            btSocket = socket
            btPeers.add(socket)
            runOnUiThread {
                connectedNearbyName = "Verifying NotHING user…"
                radarScanning = false
                nearbyBluetooth.stopAll()
                radarView?.setState(false, true, 1)
                radarStatus?.text = "Verifying NotHING user…"
                status?.text = "Bluetooth connection established • Verifying app"
            }
            readBt(socket)
        } catch (e: Exception) {
            runOnUiThread {
                val failure = tr(
                    "Bluetooth connection failed • ${e.message ?: "unknown"}",
                    "Bluetooth ချိတ်ဆက်မှု မအောင်မြင်ပါ • ${e.message ?: "unknown"}"
                )
                if (currentScreen == "home" || currentScreen == "radar") radarStatus?.text = failure else status?.text = failure
                val targetAddress = try { device.address } catch (_: Exception) { "" }
                if (targetAddress.isNotBlank() &&
                    prefs.getString("last_peer_address", null) == targetAddress) {
                    scheduleReconnect(targetAddress)
                }
            }
        }
    }

    private fun readBoundedLine(reader: BufferedReader, maxChars: Int = 65_536): String? {
        val line = StringBuilder()
        while (true) {
            val next = reader.read()
            if (next == -1) return if (line.isEmpty()) null else line.toString()
            if (next == '\n'.code) return line.toString().removeSuffix("\r")
            if (line.length >= maxChars) throw IOException("Bluetooth packet exceeded the allowed size")
            line.append(next.toChar())
        }
    }

    fun readBt(socket: BluetoothSocket) = thread(name = "mesh-bt-reader") {
        val address = try { socket.remoteDevice.address } catch (_: Exception) { "" }
        try {
            val reader = BufferedReader(socket.inputStream.bufferedReader(Charsets.UTF_8))
            val hello = readBoundedLine(reader, 2048) ?: throw IOException("Peer closed before NotHING handshake")
            val helloIdentity = PeerHandshake.parseHello(this, hello)
                ?: throw IOException("Not a compatible or authenticated NotHING user")
            if (helloIdentity.userId == localUserId || helloIdentity.nodeId == localNodeId) {
                throw IOException("Duplicate local device identity")
            }
            if (!sendPeerProfile(socket)) throw IOException("Could not complete NotHING profile handshake")
            val profileLine = readBoundedLine(reader, 2048)
                ?: throw IOException("Peer closed before profile handshake")
            val peerName = PeerHandshake.parseProfile(this, profileLine)
                ?: throw IOException("Invalid NotHING profile handshake")
            val identity = helloIdentity.copy(displayName = peerName)
            if (address.isNotBlank()) {
                verifiedPeerNames[address] = identity.displayName
                prefs.edit()
                    .putString("last_peer_address", address)
                    .putString("last_peer_user_id", identity.userId)
                    .putString("last_peer_node_id", identity.nodeId)
                    .putString("last_peer_display_name", identity.displayName)
                    .apply()
            }
            connectedPeerNodeId = identity.nodeId
            radarScanning = false
            nearbyBluetooth.stopAll()
            val peerHistory = ChatStorage.load(this, identity.userId).filterNot {
                it.second.startsWith("IMG|") || it.second.startsWith("FILE_") ||
                    it.second.startsWith("🎤 Voice note")
            }
            val conversationChanged = currentConversationId != identity.userId
            currentConversationId = identity.userId
            // This is a one-to-one Bluetooth chat; stop accepting additional peers.
            stopBluetoothListener()
            reconnectAttempts = 0
            reconnectRunnable?.let { reconnectHandler.removeCallbacks(it) }
            reconnectRunnable = null
            reconnectScheduled = false
            runOnUiThread {
                connectedNearbyName = identity.displayName
                if (conversationChanged) {
                    history.clear()
                    history.addAll(peerHistory)
                    if (currentScreen == "chat") showChat()
                }
                radarScanning = false
                nearbyBluetooth.stopAll()
                nearbyDevices.clear()
                renderNearbyUsers()
                radarView?.setState(false, true, 0, identity.displayName)
                startBluetoothForegroundService(identity.displayName)
                radarStatus?.text = tr("Connected • ${identity.displayName}", "ချိတ်ဆက်ထားသည် • ${identity.displayName}")
                status?.text = tr("Bluetooth connected • ${identity.displayName}", "Bluetooth ချိတ်ဆက်ထားသည် • ${identity.displayName}")
            }
            if (!appResumed) notificationHelper.showConnection(identity.displayName)
            flushOutbox()
            while (socket.isConnected) {
                val line = readBoundedLine(reader) ?: break
                onLine(line)
            }
        } catch (_: Exception) {
            runOnUiThread {
                if (currentScreen == "chat") status?.text = tr("Bluetooth connection ended", "Bluetooth ချိတ်ဆက်မှု ပြတ်တောက်သွားသည်")
            }
        } finally {
            val disconnectedPeerName = if (address.isNotBlank()) verifiedPeerNames[address] else null
            if (!disconnectedPeerName.isNullOrBlank() && !appResumed) {
                notificationHelper.showDisconnected(disconnectedPeerName)
            }
            btPeers.remove(socket)
            if (address.isNotBlank()) verifiedPeerNames.remove(address)
            if (connectedPeerNodeId != null) connectedPeerNodeId = null
            if (verifiedPeerNames.isEmpty()) {
                stopBluetoothListener()
                if (radarScanning && appResumed) startListen()
            }
            try { socket.close() } catch (_: Exception) {}
            if (btSocket === socket) btSocket = btPeers.lastOrNull()
            runOnUiThread {
                if (btPeers.isEmpty()) {
                    stopBluetoothForegroundService()
                    connectedNearbyName = null
                    radarView?.setState(false, false, nearbyDevices.size, null)
                    if (currentScreen == "home" || currentScreen == "radar") radarStatus?.text = tr("Disconnected • Tap radar to search again", "ချိတ်ဆက်မှု ပြတ်တောက်သည် • ပြန်ရှာရန် Radar ကိုနှိပ်ပါ")
                    if (currentScreen == "chat") status?.text = tr("Bluetooth disconnected", "Bluetooth ချိတ်ဆက်မှု ပြတ်တောက်သွားသည်")
                    val saved = prefs.getString("last_peer_address", null)
                    if (!saved.isNullOrBlank() && saved == address) scheduleReconnect(saved)
                } else if (currentScreen == "chat") {
                    status?.text = "Bluetooth peers connected: ${btPeers.size}"
                }
            }
        }
    }

    fun sendPacket(packet: String, waitForWrite: Boolean = false): Boolean {
        return try {
            val task = packetExecutor.submit<Boolean> {
                var sent = false
                val bytes = (packet + "\n").toByteArray(Charsets.UTF_8)
                btPeers.toList().forEach { socket ->
                    try {
                        val remoteAddress = socket.remoteDevice.address
                        if (!verifiedPeerNames.containsKey(remoteAddress)) return@forEach
                        synchronized(socket) {
                            socket.outputStream.write(bytes)
                            socket.outputStream.flush()
                        }
                        sent = true
                    } catch (_: Exception) {
                        btPeers.remove(socket)
                        try { socket.close() } catch (_: Exception) {}
                    }
                }
                        sent
            }
            if (waitForWrite) task.get() else true
        } catch (_: Exception) { false }
    }

    fun sendText(t: String) {
        val message = t.trim()
        if (message.isEmpty()) return
        if (message.toByteArray(Charsets.UTF_8).size > 8_192) {
            Toast.makeText(this, tr("Messages are limited to 8 KB", "မက်ဆေ့ချ်အရွယ်အစား 8 KB ထက် မကျော်ရပါ"), Toast.LENGTH_LONG).show()
            return
        }
        val payload = MessagePayload.encodeText(message)
        val securePayload = if (MessageCrypto.isEnabled(this)) {
            MessageCrypto.encrypt(this, payload) ?: run {
                status?.text = tr("Encryption failed • message not sent", "စာဝှက်မရပါ • မပို့နိုင်ပါ")
                return
            }
        } else payload
        val destination = connectedPeerNodeId ?: prefs.getString("last_peer_node_id", null) ?: "ALL"
        val packet = MeshHelper.wrap(securePayload, 4, localNodeId, destination)
        if (!MessageStore.saveOutgoing(this, currentConversationId, message, packet)) {
            Toast.makeText(this, tr("Could not securely save this message", "မက်ဆေ့ချ်ကို လုံခြုံစွာ မသိမ်းနိုင်ပါ"), Toast.LENGTH_LONG).show()
            return
        }
        MeshHelper.parse(packet)?.let { MeshHelper.fresh(it[1]) }
        history.add(Pair(true, message))
        addBubble(message, true, false)
        sound.send()
        sendPacket(packet)
        if (btPeers.any { it.isConnected }) {
            status?.text = tr("Sending message…", "မက်ဆေ့ချ် ပို့နေသည်…")
            scheduleOutboxRetry()
        } else {
            status?.text = tr("Saved locally • waiting for a Bluetooth connection", "ဖုန်းထဲတွင် သိမ်းထားသည် • Bluetooth ချိတ်ဆက်မှုကို စောင့်နေသည်")
        }
        prefs.edit().remove("chat_draft").apply()
        input?.setText("")
    }

    fun sendControl(payload: String, destination: String) {
        val packet = MeshHelper.wrap(payload, 4, localNodeId, destination)
        MeshHelper.parse(packet)?.let { MeshHelper.fresh(it[1]) }
        sendPacket(packet)
    }

    fun flushPendingReadReceipts() {
        if (!prefs.getBoolean("read_receipts_enabled", true)) return
        if (btPeers.none { it.isConnected }) return
        MeshReceipts.unread(this).forEach { (messageId, senderId) ->
            sendControl("READ|$messageId", senderId)
            MeshReceipts.markRead(this, messageId)
        }
    }

    private fun pendingForCurrentPeer(): List<String> {
        val target = connectedPeerNodeId ?: return emptyList()
        return MeshOutbox.pending(this).filter { packet ->
            val parsed = MeshHelper.parse(packet)
            parsed != null && (parsed[4] == "ALL" || parsed[4] == target)
        }
    }

    private fun scheduleOutboxRetry() {
        outboxRetryRunnable?.let { reconnectHandler.removeCallbacks(it) }
        if (!appResumed || btPeers.none { it.isConnected } || pendingForCurrentPeer().isEmpty()) {
            outboxRetryRunnable = null
            return
        }
        val retry = Runnable {
            outboxRetryRunnable = null
            if (appResumed && btPeers.any { it.isConnected } && pendingForCurrentPeer().isNotEmpty()) {
                flushOutbox()
            }
        }
        outboxRetryRunnable = retry
        reconnectHandler.postDelayed(retry, 8_000L)
    }

    fun flushOutbox() {
        if (btPeers.none { it.isConnected }) return
        val pending = pendingForCurrentPeer()
        pending.forEach { packet ->
            MeshHelper.parse(packet)?.let { MeshHelper.fresh(it[1]) }
            sendPacket(packet)
        }
        if (pending.isNotEmpty()) {
            runOnUiThread { status?.text = "Sending ${pending.size} queued message(s)…" }
            scheduleOutboxRetry()
        } else {
            outboxRetryRunnable?.let { reconnectHandler.removeCallbacks(it) }
            outboxRetryRunnable = null
        }
        flushPendingReadReceipts()
    }

    private fun acknowledgePacket(packet: Array<String>) {
        val body = packet[5]
        val addressedHere = packet[4] == "ALL" || packet[4] == localNodeId
        if (packet[3] != localNodeId && addressedHere &&
            (body.startsWith("MSG|") || body.startsWith("MSG64|") || body.startsWith("IMG|") || body.startsWith("ENC1|"))) {
            sendControl("ACK|${packet[1]}", packet[3])
        }
    }

    fun onLine(raw: String) {
        val packet = MeshHelper.parse(raw) ?: return
        val messageId = packet[1]
        if (MeshSeenStore.contains(this, messageId) || MeshHelper.hasSeen(messageId)) {
            acknowledgePacket(packet)
            return
        }

        val isForThisNode = packet[4] == "ALL" || packet[4] == localNodeId
        if (!isForThisNode) return

        when {
            packet[5].startsWith("ACK|") -> {
                MeshOutbox.acknowledge(this, packet[5].removePrefix("ACK|"))
                MeshSeenStore.markProcessed(this, messageId)
                MeshHelper.fresh(messageId)
                val remaining = MeshOutbox.pending(this).size
                runOnUiThread {
                    status?.text = if (remaining == 0) tr("All messages delivered", "မက်ဆေ့ချ်အားလုံး ပို့ပြီးပါပြီ")
                    else tr("Message delivered • $remaining pending", "မက်ဆေ့ချ် ပို့ပြီးပါပြီ • $remaining ခု စောင့်နေသည်")
                    if (remaining == 0) {
                        outboxRetryRunnable?.let { reconnectHandler.removeCallbacks(it) }
                        outboxRetryRunnable = null
                    } else scheduleOutboxRetry()
                }
            }
            packet[5].startsWith("READ|") -> {
                MeshSeenStore.markProcessed(this, messageId)
                MeshHelper.fresh(messageId)
                runOnUiThread {
                    status?.text = tr("Message read by peer", "တစ်ဖက်အသုံးပြုသူက မက်ဆေ့ချ် ဖတ်ပြီးပါပြီ")
                }
            }
            packet[5].startsWith("MSG|") || packet[5].startsWith("MSG64|") ||
                packet[5].startsWith("IMG|") || packet[5].startsWith("ENC1|") -> {
                if (handlePayload(packet[5], false, messageId)) {
                    MeshHelper.fresh(messageId)
                    if (prefs.getBoolean("read_receipts_enabled", true)) {
                        MeshReceipts.recordIncoming(this, messageId, packet[3])
                        if (currentScreen == "chat") flushPendingReadReceipts()
                    }
                    acknowledgePacket(packet)
                }
            }
            else -> Unit
        }
        // Multi-hop mesh relay is disabled in the Bluetooth-first release.
    }

    fun handlePayload(body: String, isMe: Boolean, packetId: String? = null): Boolean {
        val isMessageContent = body.startsWith("MSG|") || body.startsWith("MSG64|")
        val decoded = when {
            body.startsWith("ENC1|") -> MessageCrypto.decrypt(this, body) ?: run {
                runOnUiThread {
                    status?.text = tr("Encrypted message rejected • check the shared key", "စာဝှက်ထားသော မက်ဆေ့ချ်ကို ပယ်ချသည် • Shared Key စစ်ဆေးပါ")
                }
                return false
            }
            MessageCrypto.isEnabled(this) && isMessageContent -> {
                runOnUiThread {
                    status?.text = tr("Unencrypted message rejected • encryption is required", "စာဝှက်မထားသော မက်ဆေ့ချ်ကို ပယ်ချသည် • Encryption လိုအပ်သည်")
                }
                return false
            }
            else -> body
        }
        val message = when {
            decoded.startsWith("MSG64|") -> MessagePayload.decodeText(decoded) ?: return false
            decoded.startsWith("MSG|") -> decoded.removePrefix("MSG|")
            else -> return false
        }
        // Persist on the reader thread before allowing the packet to be acknowledged.
        val persisted = if (!isMe && packetId != null) {
            MessageStore.saveIncoming(this, currentConversationId, packetId, message)
        } else {
            ChatStorage.append(this, currentConversationId, isMe, message)
        }
        if (!persisted) return false
        runOnUiThread {
            history.add(Pair(isMe, message))
            addBubble(message, isMe, false)
            if (isMe) sound.send() else sound.recv()
        }
        if (!isMe && (!appResumed || currentScreen != "chat")) {
            notificationHelper.showIncomingMessage(message)
        }
        return true
    }

    fun addBubble(t: String, me: Boolean, save: Boolean): Boolean {
        if (save && !ChatStorage.append(this, currentConversationId, me, t)) return false
        val bubble = TextView(this).apply {
            text = t
            textSize = 14f
            setTextColor(if (me) ThemeHelper.dark else ThemeHelper.textPrimary)
            setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 8),
                dp(this@MainActivity, 12), dp(this@MainActivity, 8))
            background = GradientDrawable().apply {
                setColor(if (me) ThemeHelper.mint else ThemeHelper.panel)
                cornerRadius = dp(this@MainActivity, 14).toFloat()
            }
            maxWidth = dp(this@MainActivity, 260)
        }
        messages?.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (me) Gravity.END else Gravity.START
            addView(bubble)
        })
        if (save) {
            history.add(Pair(me, t))
            if (me) sound.send() else sound.recv()
        }
        msgScroll?.post { msgScroll?.fullScroll(View.FOCUS_DOWN) }
        return true
    }

    fun searchMessages() {
        val queryInput = EditText(this).apply {
            hint = "Search chat history"
            setTextColor(ThemeHelper.textPrimary)
            setHintTextColor(ThemeHelper.gray)
        }
        AlertDialog.Builder(this).setTitle("Search messages").setView(queryInput)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Search") { _, _ ->
                val query = queryInput.text.toString().trim()
                if (query.isNotEmpty()) {
                    val matches = history.filter { it.second.contains(query, ignoreCase = true) }
                    val result = if (matches.isEmpty()) "No matching messages"
                    else matches.takeLast(30).joinToString("\n\n") {
                        (if (it.first) "You: " else "Peer: ") + it.second.take(220)
                    }
                    AlertDialog.Builder(this).setTitle("Search results")
                        .setMessage(result).setPositiveButton("OK", null).show()
                }
            }.show()
    }

    fun addRadar(n: String, a: String, t: String) {
        // Legacy callback retained; Home now uses NotHING-only BLE discovery.
    }

    private fun addSettingsSwitch(
        target: LinearLayout,
        label: String,
        key: String,
        defaultValue: Boolean = true,
        labelMyanmar: String = label
    ) {
        val toggle = Switch(this).apply {
            text = tr(label, labelMyanmar)
            textSize = 13f
            setTextColor(ThemeHelper.textPrimary)
            isChecked = prefs.getBoolean(key, defaultValue)
            setPadding(dp(this@MainActivity, 4), 0, dp(this@MainActivity, 4), 0)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(key, checked).apply()
                if (key == "draft_autosave" && !checked) {
                    prefs.edit().remove("chat_draft").apply()
                }
                if (key == "background_connection_enabled") {
                    if (checked && btPeers.any { it.isConnected }) {
                        startBluetoothForegroundService(connectedNearbyName ?: "NotHING user")
                    } else if (!checked) {
                        stopBluetoothForegroundService()
                    }
                }
                if (key == "notifications_enabled" && checked) {
                    notificationHelper.prepareForUserOptIn()
                    if (Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 103)
                    }
                }
            }
        }
        target.addView(toggle, LinearLayout.LayoutParams(-1, dp(this, 46)))
    }

    private fun settingsSubpage(title: String, titleMyanmar: String = title, builder: (LinearLayout) -> Unit) {
        val screen = root(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(this@MainActivity, tr(title, titleMyanmar), 22f, ThemeHelper.textPrimary).apply {
                gravity = Gravity.START
                typeface = Typeface.DEFAULT_BOLD
            })
            setPadding(0, 0, 0, dp(this@MainActivity, 8))
        }
        val scroll = ScrollView(this).apply { addView(content) }
        screen.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        builder(content)
        addBottomNavigation(screen, "settings")
        setScreen(screen)
    }

    fun showNotificationSettings() {
        currentScreen = "settings_notifications"
        settingsSubpage("Notifications", "အသိပေးချက်များ") { content ->
            addSettingsSwitch(content, "Enable notifications", "notifications_enabled", false, "အသိပေးချက်များ ဖွင့်ရန်")
            addSettingsSwitch(content, "New message alerts", "notify_new_message", true, "မက်ဆေ့ချ်အသစ် အသိပေးရန်")
            addSettingsSwitch(content, "Show message preview", "notification_preview", true, "မက်ဆေ့ချ်အကြိုကြည့်ရန်")
            addSettingsSwitch(content, "Connection changes", "notify_connection", true, "ချိတ်ဆက်မှု အခြေအနေပြောင်းလဲမှု")
            addSettingsSwitch(content, "Vibration", "notification_vibration", true, "တုန်ခါမှု")
            content.addView(text(this, tr("Notification sounds will be added after final verification.", "Final စမ်းသပ်မှု ပြီးမှ အသိပေးသံများ ထည့်သွင်းမည်။"), 11f, ThemeHelper.gray))
            addSettingsSwitch(content, "Hide message content", "hide_notification_content", false, "မက်ဆေ့ချ်အကြောင်းအရာ ဖျောက်ရန်")
            addSettingsSwitch(content, "Do not disturb", "notification_dnd", false, "မနှောင့်ယှက်ရန်")
        }
    }

    fun showChatSettings() {
        currentScreen = "settings_chat"
        settingsSubpage("Chat Settings", "Chat ဆက်တင်များ") { content ->
            addSettingsSwitch(content, "Send with Enter", "send_on_enter", false, "Enter နှိပ်လျှင် ပို့ရန်")
            addSettingsSwitch(content, "Save unfinished drafts", "draft_autosave", true, "မပြီးသေးသောစာကို အလိုအလျောက်သိမ်းရန်")
            addSettingsSwitch(content, "Read receipts", "read_receipts_enabled", true, "ဖတ်ပြီးကြောင်း ပြရန်")
            addSettingsSwitch(content, "Keep Bluetooth active in background", "background_connection_enabled", false, "Background တွင် Bluetooth ဆက်ထားရန်")
            content.addView(text(this, tr("Uses a persistent silent system notification while connected.", "ချိတ်ဆက်ထားစဉ် အသံမပါသော System Notification ကို ပြသထားမည်။"), 11f, ThemeHelper.gray))
            content.addView(text(this, tr("This release keeps conversations text-only. Media, voice and mesh features are not part of the Bluetooth-first chat.", "ယခုဗားရှင်းတွင် စာသား Chat သာ ပါဝင်သည်။ Media၊ Voice နှင့် Mesh မပါဝင်သေးပါ။"), 11f, ThemeHelper.gray))
        }
    }

    fun showAccountSettings() {
        currentScreen = "settings_account"
        settingsSubpage("Account & Privacy", "အကောင့်နှင့် ကိုယ်ရေးလုံခြုံမှု") { content ->
            val internetUser = if (com.nothing.meshlink.data.remote.FirebaseRuntime.isConfigured(this))
                com.google.firebase.auth.FirebaseAuth.getInstance().currentUser else null
            content.addView(text(this, tr("INTERNET ACCOUNT", "INTERNET အကောင့်"), 10f, ThemeHelper.gray).apply {
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(this@MainActivity, 8), 0, dp(this@MainActivity, 4))
            })
            if (internetUser == null) {
                content.addView(text(this, tr("Not signed in", "အကောင့်မဝင်ရသေးပါ"), 13f, ThemeHelper.textPrimary))
                content.addView(btn(this, tr("Sign in / Create Internet account", "Internet အကောင့်ဝင်ရန် / ဖန်တီးရန်")) {
                    showInternetAccount()
                }, params(this, 46))
            } else {
                content.addView(text(this, prefs.getString("internet_username", null)?.let { "@$it" }
                    ?: internetUser.phoneNumber.orEmpty(), 14f, ThemeHelper.textPrimary))
                content.addView(btn(this, tr("Manage Internet profile", "Internet Profile စီမံရန်")) {
                    continueAfterInternetSignIn()
                }, params(this, 44))
                content.addView(btn(this, tr("Sign out of Internet account", "Internet အကောင့်မှ ထွက်ရန်")) {
                    AlertDialog.Builder(this)
                        .setMessage(tr("Sign out of this MeshLink Internet account on this device?", "ဤဖုန်းရှိ MeshLink Internet အကောင့်မှ ထွက်မလား။"))
                        .setNegativeButton(tr("Cancel", "မလုပ်တော့ပါ"), null)
                        .setPositiveButton(tr("Sign out", "ထွက်မည်")) { _, _ ->
                            com.nothing.meshlink.data.remote.MeshLinkPresenceRepository().setOnline(false)
                            com.nothing.meshlink.data.remote.MeshLinkAccountRepository().signOut()
                            prefs.edit().remove("internet_username").remove("last_internet_peer_uid")
                                .remove("last_internet_peer_name").apply()
                            Toast.makeText(this, tr("Signed out", "အကောင့်မှ ထွက်ပြီးပါပြီ"), Toast.LENGTH_SHORT).show()
                            showSettings()
                        }.show()
                }, params(this, 44))
            }
            content.addView(text(this, tr("LOCAL DEVICE PROFILE", "ဖုန်းတွင်း Profile"), 10f, ThemeHelper.gray).apply {
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(this@MainActivity, 14), 0, dp(this@MainActivity, 4))
            })
            content.addView(text(this, tr("User ID", "အသုံးပြုသူ ID"), 11f, ThemeHelper.gray).apply {
                gravity = Gravity.START
                setPadding(0, dp(this@MainActivity, 12), 0, dp(this@MainActivity, 4))
            })
            content.addView(text(this, localUserId, 12f, ThemeHelper.textPrimary).apply {
                gravity = Gravity.START
                setTextIsSelectable(true)
            })
            content.addView(text(this, tr("Mesh Node ID", "Mesh Node ID"), 11f, ThemeHelper.gray).apply {
                gravity = Gravity.START
                setPadding(0, dp(this@MainActivity, 10), 0, dp(this@MainActivity, 4))
            })
            content.addView(text(this, localNodeId, 11f, ThemeHelper.textPrimary).apply {
                gravity = Gravity.START
                setTextIsSelectable(true)
            })
            content.addView(text(this, tr(
                "Nearby visibility is controlled by Radar. Your phone advertises only while Radar search is active and Advertise permission is granted.",
                "Nearby Visibility ကို Radar က ထိန်းချုပ်သည်။ Radar ရှာဖွေနေချိန်နှင့် Advertise ခွင့်ပြုချက်ရှိချိန်တွင်သာ ဤဖုန်းကို ရှာတွေ့နိုင်မည်။"
            ), 11f, ThemeHelper.gray))
            content.addView(btn(this, tr("Edit Profile", "Profile ပြင်ရန်")) { showProfile() }, params(this, 44))
        }
    }

    fun showSettings() {
        currentScreen = "settings"
        val screen = root(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(text(this, tr("Settings", "ဆက်တင်များ"), 24f, ThemeHelper.textPrimary).apply {
            gravity = Gravity.START
            typeface = Typeface.DEFAULT_BOLD
        })
        content.addView(text(this, tr("Appearance", "အသွင်အပြင်"), 12f, ThemeHelper.gray).apply {
            gravity = Gravity.START
            setPadding(0, dp(this@MainActivity, 8), 0, dp(this@MainActivity, 2))
        })
        content.addView(btn(this, if (ThemeHelper.mode == "dark") tr("Dark Mode  ✓", "အမှောင်ပုံစံ  ✓") else tr("Dark Mode", "အမှောင်ပုံစံ")) {
            prefs.edit().putString("theme_mode", "dark").apply()
            ThemeHelper.apply(this, "dark")
            showSettings()
        }, params(this, 40))
        content.addView(btn(this, if (ThemeHelper.mode == "light") tr("Light Mode  ✓", "အလင်းပုံစံ  ✓") else tr("Light Mode", "အလင်းပုံစံ")) {
            prefs.edit().putString("theme_mode", "light").apply()
            ThemeHelper.apply(this, "light")
            showSettings()
        }, params(this, 40))
        content.addView(btn(this, if (ThemeHelper.mode == "system") tr("System Default  ✓", "ဖုန်းစနစ်အတိုင်း  ✓") else tr("System Default", "ဖုန်းစနစ်အတိုင်း")) {
            prefs.edit().putString("theme_mode", "system").apply()
            ThemeHelper.apply(this, "system")
            showSettings()
        }, params(this, 40))
        content.addView(text(this, tr("Language", "ဘာသာစကား"), 12f, ThemeHelper.gray).apply {
            gravity = Gravity.START
            setPadding(0, dp(this@MainActivity, 8), 0, dp(this@MainActivity, 2))
        })
        content.addView(btn(this, "English (UK)") { setLang("en-GB") }, params(this, 40))
        content.addView(btn(this, "မြန်မာ") { setLang("my") }, params(this, 40))
        content.addView(btn(this, tr("Notifications", "အသိပေးချက်များ")) { showNotificationSettings() }, params(this, 44))
        content.addView(btn(this, tr("Chat Settings", "Chat ဆက်တင်များ")) { showChatSettings() }, params(this, 44))
        content.addView(btn(this, tr("Account & Privacy", "အကောင့်နှင့် ကိုယ်ရေးလုံခြုံမှု")) { showAccountSettings() }, params(this, 44))
        content.addView(btn(this, tr("About NotHING", "NotHING အကြောင်း")) { showAbout() }, params(this, 44))
        content.addView(text(
            this,
            tr("Sound effects will be added after final build and device verification.",
                "Final Build နှင့် ဖုန်းစမ်းသပ်မှု ပြီးမှ Sound Effects ထည့်သွင်းမည်။"),
            11f,
            ThemeHelper.gray
        ))
        content.addView(text(this, tr("Privacy & Security", "ကိုယ်ရေးလုံခြုံမှုနှင့် လုံခြုံရေး"), 12f, ThemeHelper.gray).apply {
            gravity = Gravity.START
            setPadding(0, dp(this@MainActivity, 8), 0, dp(this@MainActivity, 2))
        })
        content.addView(btn(this, if (MessageCrypto.isEnabled(this))
            "Shared-key encryption: ON • Change key" else "Set shared chat encryption key") {
            val keyInput = EditText(this).apply {
                hint = "At least 12 characters"
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                setTextColor(ThemeHelper.textPrimary)
                setHintTextColor(ThemeHelper.gray)
            }
            AlertDialog.Builder(this)
                .setTitle("Shared chat encryption")
                .setMessage("Set the same strong key on every device before sending. Text messages use AES-GCM encryption. The key must match on both devices.")
                .setView(keyInput)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save key") { _, _ ->
                    val saved = MessageCrypto.setSharedKey(this, keyInput.text.toString())
                    Toast.makeText(this, if (saved) "Shared-key encryption enabled" else "Use at least 12 characters", Toast.LENGTH_LONG).show()
                    showSettings()
                }.show()
        }, params(this, 50))
        if (MessageCrypto.isEnabled(this)) {
            content.addView(btn(this, "Disable shared-key encryption") {
                AlertDialog.Builder(this).setMessage("Turn off encrypted messaging on this device?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Disable") { _, _ ->
                        MessageCrypto.clearSharedKey(this)
                        showSettings()
                    }.show()
            }, params(this, 44))
        }
        val scroll = ScrollView(this).apply { addView(content) }
        screen.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        addBottomNavigation(screen, "settings")
        setScreen(screen)
    }
    fun showAbout() {
        currentScreen = "about"
        val screen = root(this)
        screen.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.app_icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "NotHING"
        }
        screen.addView(logo, LinearLayout.LayoutParams(dp(this, 88), dp(this, 88)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
        screen.addView(text(this, "NotHING × SoE tHant WADDY", 18f, ThemeHelper.textPrimary).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(this@MainActivity, 16), 0, dp(this@MainActivity, 20))
        })
        screen.addView(text(this, tr("Developer", "ဖန်တီးသူ"), 11f, ThemeHelper.gray).apply {
            gravity = Gravity.CENTER
        })
        screen.addView(text(this, "SoE tHant WADDY", 15f, ThemeHelper.textPrimary).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(this@MainActivity, 4), 0, dp(this@MainActivity, 24))
        })
        screen.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        addBottomNavigation(screen, "settings")
        setScreen(screen)
    }
}
