package com.nothing.meshlink

import android.Manifest
import android.bluetooth.*
import android.content.Context
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.animation.ValueAnimator
import android.view.animation.LinearInterpolator
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.nothing.meshlink.ThemeHelper.btn
import com.nothing.meshlink.ThemeHelper.dp
import com.nothing.meshlink.ThemeHelper.params
import com.nothing.meshlink.ThemeHelper.root
import com.nothing.meshlink.ThemeHelper.text
import java.io.BufferedReader
import java.io.InputStream
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {
    val adapter: BluetoothAdapter? by lazy { (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter }
    val uuid = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")
    var btSocket: BluetoothSocket? = null
    @Volatile private var reconnecting = false
    @Volatile private var reconnectAttempts = 0
    private val reconnectHandler = Handler(Looper.getMainLooper())
    var serverSocket: BluetoothServerSocket? = null
    var currentScreen = "welcome"
    var wifiSocket: WifiSocketHelper? = null
    var status: TextView? = null
    var messages: LinearLayout? = null
    var input: EditText? = null
    var deviceList: LinearLayout? = null
    var msgScroll: ScrollView? = null
    var radarStatus: TextView? = null
    var radarList: LinearLayout? = null
    val history = mutableListOf<Pair<Boolean, String>>()
    lateinit var sound: SoundManager
    lateinit var wifiHelper: WifiDirectHelper
    val prefs by lazy { getSharedPreferences("nothing_prefs", Context.MODE_PRIVATE) }
    val radar by lazy { RadarScan(this, { n, a, t -> runOnUiThread { addRadar(n, a, t) } }, { m -> runOnUiThread { radarStatus?.text = m } }) }
    val pickImg = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? -> if (uri != null) sendImage(uri) }
    private val backupLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) exportBackup(uri)
    }
    private val restoreLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importBackup(uri)
    }
    private var pendingPermissionAction: (() -> Unit)? = null
    private val qrScanner = registerForActivityResult(ScanContract()) { result ->
        val scanned = result.contents?.trim()
        if (!scanned.isNullOrEmpty()) addBuddyById(scanned)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sound = SoundManager(this); sound.enabled = prefs.getBoolean("sound_enabled", true)
        wifiHelper = WifiDirectHelper(this).also { it.init() }
        history.addAll(ChatStorage.load(this))
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentScreen == "home" || currentScreen == "welcome") exitDialog() else showMainMenu()
            }
        })
        hideSys(); showWelcome()
    }

    fun hideSys() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                window.insetsController?.let {
                    it.hide(WindowInsets.Type.systemBars())
                    it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
            }
        } catch (_: Exception) {}
    }

    fun setScreen(v: View) {
        v.alpha = 0f
        v.translationY = dp(this, 10).toFloat()
        setContentView(v)
        hideSys()
        v.animate().alpha(1f).translationY(0f).setDuration(280L)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }
    fun setLang(l: String) { prefs.edit().putString("app_lang", l).apply(); AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(l)); recreate() }
    private fun withFeaturePermission(feature: String, action: () -> Unit) {
        val required = when (feature) {
            "bluetooth" -> if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_CONNECT) else emptyList()
            "camera" -> listOf(Manifest.permission.CAMERA)
            "radar" -> buildList {
                if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_SCAN)
                if (Build.VERSION.SDK_INT <= 32) add(Manifest.permission.ACCESS_FINE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33 && applicationInfo.targetSdkVersion >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            "wifi" -> if (Build.VERSION.SDK_INT >= 33 && applicationInfo.targetSdkVersion >= 33)
                listOf(Manifest.permission.NEARBY_WIFI_DEVICES) else listOf(Manifest.permission.ACCESS_FINE_LOCATION)
            else -> emptyList()
        }
        val missing = required.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) { action(); return }
        val purpose = when (feature) {
            "bluetooth" -> getString(R.string.permission_bluetooth)
            "radar" -> getString(R.string.permission_radar)
            "camera" -> getString(R.string.permission_camera)
            else -> getString(R.string.permission_wifi)
        }
        AlertDialog.Builder(this).setTitle(getString(R.string.permission_title))
            .setMessage("$purpose ${getString(R.string.permission_denial_note)}")
            .setNegativeButton(getString(R.string.permission_not_now), null)
            .setPositiveButton(getString(R.string.permission_continue)) { _, _ ->
                pendingPermissionAction = action
                requestPermissions(missing.toTypedArray(), 100)
            }.show()
    }

    @Deprecated("Deprecated in Android API")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 100) return
        val action = pendingPermissionAction
        pendingPermissionAction = null
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) action?.invoke()
        else Toast.makeText(this, getString(R.string.permission_denied), Toast.LENGTH_SHORT).show()
    }
    fun exitDialog() {
        AlertDialog.Builder(this).setTitle("Exit").setMessage("Exit app?").setPositiveButton("Yes") { _, _ -> finish() }.setNegativeButton("No", null).show()
    }

    fun showWelcome() {
        currentScreen = "welcome"
        val r = FrameLayout(this).apply { setBackgroundColor(ThemeHelper.dark) }
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(this@MainActivity, 20), dp(this@MainActivity, 12), dp(this@MainActivity, 20), dp(this@MainActivity, 12))
        }
        val hero = FrameLayout(this)
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.meshlink_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "NotHING N Logo"
            setPadding(dp(this@MainActivity, 28), dp(this@MainActivity, 28), dp(this@MainActivity, 28), dp(this@MainActivity, 28))
        }
        hero.addView(logo, FrameLayout.LayoutParams(-1, -1))
        hero.addView(WelcomeNetworkOverlay(this), FrameLayout.LayoutParams(-1, -1))
        c.addView(hero, LinearLayout.LayoutParams(-1, 0, 1f))
        hero.alpha = 0.9f
        hero.animate().alpha(1f).setDuration(900L).start()
        c.addView(text(this, getString(R.string.welcome_title), 27f, ThemeHelper.mint).apply { typeface = Typeface.DEFAULT_BOLD })
        c.addView(text(this, getString(R.string.welcome_subtitle), 14f, ThemeHelper.gray))
        c.addView(text(this, getString(R.string.welcome_stay), 16f))
        val agreement = CheckBox(this).apply {
            text = "I AGREE TO ALL TERMS & PRIVACY POLICIES"; textSize = 12f
            setTextColor(Color.WHITE)
            buttonTintList = android.content.res.ColorStateList.valueOf(ThemeHelper.mint)
            isChecked = prefs.getString("accepted_policy_version", "") == "2"
        }
        c.addView(btn(this, "READ ALL POLICIES") { showPolicyDialog() }, LinearLayout.LayoutParams(-1, dp(this, 42)))
        c.addView(agreement, LinearLayout.LayoutParams(-1, -2))
        val start = Button(this).apply {
            text = getString(R.string.get_started); textSize = 17f; isAllCaps = false
            setTextColor(ThemeHelper.dark)
            background = GradientDrawable().apply { setColor(ThemeHelper.mint); cornerRadius = dp(this@MainActivity, 18).toFloat() }
            isEnabled = agreement.isChecked; alpha = if (isEnabled) 1f else 0.48f
            agreement.setOnCheckedChangeListener { _, checked -> isEnabled = checked; alpha = if (checked) 1f else 0.48f }
            setOnClickListener {
                if (!agreement.isChecked) return@setOnClickListener
                prefs.edit().putString("accepted_policy_version", "2").apply()
                sound.click(); showHomeDashboard()
            }
        }
        c.addView(start, LinearLayout.LayoutParams(-1, dp(this, 52)).apply { topMargin = dp(this@MainActivity, 6) })
        c.addView(text(this, getString(R.string.just_nothing), 12f, ThemeHelper.mint))
        r.addView(c, FrameLayout.LayoutParams(-1, -1)); setScreen(r)
    }

    private fun showPolicyDialog() {
        val policy = """
TERMS & CONDITIONS

1. Use the app respectfully and lawfully. Do not use it to harass, threaten, impersonate, or distribute unlawful content.
2. You are responsible for the messages and files you choose to send.
3. Nearby communication depends on device compatibility, permissions, radio conditions, and physical range. Delivery is not guaranteed.
4. Features may change as the project develops.

PRIVACY POLICY

1. The current local chat and buddy features do not require an account.
2. Buddy names and chat history are stored in this app's private local preferences on this device.
3. Bluetooth and nearby-device permissions support discovery and nearby communication. Wi-Fi Direct permissions support nearby Wi-Fi connections.
4. Messages are transmitted to connected devices. End-to-end encryption is not currently promised; do not send information you would not want the recipient to see.
5. You can manually export and restore your buddies, recent chat history, and sound preference as a JSON backup file. Backup files are not encrypted by this app; keep them private and secure. No cloud sync is provided. Uninstalling or clearing app data may remove local information.
6. No third-party analytics or advertising SDK is configured in this project version.
7. Saved buddies and local chat history can be removed using the available in-app controls.

IMPORTANT
This policy describes the current implementation and is not a legal guarantee. Review it before accepting. A future policy revision may require renewed agreement.
        """.trimIndent()
        val body = TextView(this).apply {
            text = policy; textSize = 13f; setTextColor(Color.WHITE)
            setLineSpacing(dp(this@MainActivity, 3).toFloat(), 1.05f)
            setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 12), dp(this@MainActivity, 16), dp(this@MainActivity, 12))
        }
        AlertDialog.Builder(this).setTitle("TERMS & PRIVACY")
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("CLOSE", null).show()
    }

    fun showHomeDashboard() {
        currentScreen = "home"
        val r = root(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 14), dp(this@MainActivity, 16), dp(this@MainActivity, 14))
        }
        content.addView(ImageView(this).apply { setImageResource(R.drawable.meshlink_logo); scaleType = ImageView.ScaleType.FIT_CENTER },
            LinearLayout.LayoutParams(dp(this, 96), dp(this, 96)))
        content.addView(text(this, "NotHING MeshLink", 23f, ThemeHelper.mint).apply { typeface = Typeface.DEFAULT_BOLD })
        content.addView(text(this, "STAY CONNECTED. ANYWHERE.", 11f, ThemeHelper.gray))
        val count = prefs.getStringSet("contacts", emptySet())?.size ?: 0
        val connected = btSocket?.isConnected == true
        content.addView(text(this, if (connected) "BLUETOOTH CONNECTED" else "NOT CONNECTED", 13f,
            if (connected) ThemeHelper.mint else ThemeHelper.gray))
        content.addView(text(this, "BUDDIES  " + count + "     SAVED MESSAGES  " + history.size, 13f, Color.WHITE))
        content.addView(btn(this, "MY PROFILE") { showProfile() }, params(this, 48))
        content.addView(btn(this, "OPEN CHAT") { showChat() }, params(this, 48))
        content.addView(btn(this, "MANAGE BUDDIES") { showContacts() }, params(this, 48))
        content.addView(btn(this, "NEARBY RADAR") { showRadar() }, params(this, 48))
        content.addView(btn(this, "MAIN MENU") { showMainMenu() }, params(this, 48))
        r.addView(ScrollView(this).apply { isFillViewport = true; addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setScreen(r)
    }

    fun showMainMenu() {
    currentScreen = "home"
    val r = root(this)
    val c = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(this@MainActivity, 12), dp(this@MainActivity, 10), dp(this@MainActivity, 12), dp(this@MainActivity, 10))
    }

    c.addView(ImageView(this).apply { setImageResource(R.drawable.meshlink_logo) },
        LinearLayout.LayoutParams(dp(this, 82), dp(this, 82)))
    c.addView(text(this, getString(R.string.app_brand), 24f, ThemeHelper.mint).apply { typeface = Typeface.DEFAULT_BOLD })
    c.addView(text(this, getString(R.string.tagline), 12f, ThemeHelper.gray).apply {
        setPadding(0, dp(this@MainActivity, 2), 0, dp(this@MainActivity, 8))
    })

    // Spacer 1 — Grid ကို အလယ်ရောက်စေဖို့
    c.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

    val items = listOf(
        Triple("Home", R.drawable.ic_nav_home) { showHomeDashboard() },
        Triple("MY PROFILE", R.drawable.ic_nav_contacts) { showProfile() },
        Triple(getString(R.string.menu_chat), R.drawable.ic_nav_chat) { showChat() },
        Triple("Radar", R.drawable.ic_nav_radar) { showRadar() },
        Triple(getString(R.string.menu_settings), R.drawable.ic_nav_settings) { showSettings() },
        Triple(getString(R.string.menu_contacts), R.drawable.ic_nav_contacts) { showContacts() },
        Triple(getString(R.string.menu_wifi), R.drawable.ic_nav_wifi) { showWifi() },
        Triple(getString(R.string.menu_mesh), R.drawable.ic_nav_mesh) { showMesh() },
        Triple(getString(R.string.menu_about), R.drawable.ic_nav_about) { showAbout() }
    )

    val columns = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 4 else 2
    val cardH = dp(this, if (columns == 4) 76 else 84)
    var row: LinearLayout? = null
    items.forEachIndexed { idx, item ->
        if (idx % columns == 0) {
            row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                weightSum = columns.toFloat()
            }
            c.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(this@MainActivity, 6)
            })
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(this@MainActivity, 2), dp(this@MainActivity, 6), dp(this@MainActivity, 2), dp(this@MainActivity, 6))
            background = GradientDrawable().apply {
                setColor(ThemeHelper.panel)
                cornerRadius = dp(this@MainActivity, 14).toFloat()
                setStroke(dp(this@MainActivity, 1), Color.argb(90, 0, 230, 190))
            }
            isClickable = true
            isFocusable = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        val activate: (View) -> Unit = {
            sound.click()
            item.third.invoke()
        }
        card.setOnClickListener { view ->
            view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(75L).withEndAction {
                view.animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
                activate(view)
            }.start()
        }
        card.alpha = 0f
        card.translationY = dp(this, 12).toFloat()
        card.addView(ImageView(this).apply {
            setImageResource(item.second)
            setColorFilter(ThemeHelper.mint)
            isClickable = false
            isFocusable = false
        }, LinearLayout.LayoutParams(dp(this, 26), dp(this, 26)))
        card.addView(text(this, item.first, 10f).apply {
            setPadding(0, dp(this@MainActivity, 4), 0, 0)
            maxLines = 2
            isClickable = false
            isFocusable = false
        })
        row?.addView(card, LinearLayout.LayoutParams(0, cardH, 1f).apply {
            marginEnd = if (idx % columns == columns - 1) 0 else dp(this@MainActivity, 6)
        })
        card.postDelayed({
            card.animate().alpha(1f).translationY(0f).setDuration(260L)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }, idx * 45L)
    }

    // Spacer 2 — Footer ကို အောက်ဆုံးပို့ဖို့
    c.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

    c.addView(text(this, getString(R.string.just_nothing), 12f, ThemeHelper.mint).apply {
        setPadding(0, dp(this@MainActivity, 6), 0, dp(this@MainActivity, 4))
    })

    r.addView(c, LinearLayout.LayoutParams(-1, -1))
    setScreen(r)
    }
    fun showChat() {
        currentScreen = "chat"
        val r = root(this); r.addView(text(this, getString(R.string.bt_title), 22f, ThemeHelper.mint).apply { typeface = Typeface.DEFAULT_BOLD })
        status = text(this, if (btSocket?.isConnected == true || wifiSocket?.isConnected() == true) "LINK READY" else "NOT CONNECTED", 13f, ThemeHelper.gray); r.addView(status)
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(btn(this, "Listen BT") { withFeaturePermission("bluetooth") { startListen() } }, LinearLayout.LayoutParams(0, dp(this@MainActivity, 44), 1f).apply { rightMargin = dp(this@MainActivity, 4) })
        row1.addView(btn(this, "Paired BT") { withFeaturePermission("bluetooth") { showDevices() } }, LinearLayout.LayoutParams(0, dp(this@MainActivity, 44), 1f).apply { leftMargin = dp(this@MainActivity, 4) })
        r.addView(row1)
        r.addView(btn(this, "RECONNECT LAST DEVICE") { withFeaturePermission("bluetooth") { reconnectLast() } }, params(this, 40))
        deviceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; r.addView(deviceList)
        messages = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        msgScroll = ScrollView(this).apply { addView(messages) }
        r.addView(msgScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        messages?.removeAllViews()
        history.forEach { (m, t) -> if (t.startsWith("IMG|")) addImgBubble(ImageHelper.toBitmap(t.removePrefix("IMG|")), m, false, t) else addBubble(t, m, false) }
        msgScroll?.post { msgScroll?.fullScroll(ScrollView.FOCUS_DOWN) }
        val inRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        input = EditText(this).apply {
            hint = getString(R.string.bt_hint); textSize = 15f; setTextColor(Color.WHITE); setHintTextColor(ThemeHelper.gray)
            background = GradientDrawable().apply { setColor(ThemeHelper.panel); cornerRadius = dp(this@MainActivity, 12).toFloat(); setStroke(dp(this@MainActivity, 1), ThemeHelper.mint) }
        }
        inRow.addView(input, LinearLayout.LayoutParams(0, dp(this, 44), 1f).apply { rightMargin = dp(this@MainActivity, 4) })
        inRow.addView(Button(this).apply {
            text = "➤"; textSize = 18f; setTextColor(ThemeHelper.dark)
            background = GradientDrawable().apply { setColor(ThemeHelper.mint); cornerRadius = dp(this@MainActivity, 12).toFloat() }
            setOnClickListener { sendText(input?.text.toString().trim()) }
        }, LinearLayout.LayoutParams(dp(this, 48), dp(this, 44)))
        r.addView(inRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(this@MainActivity, 4) })
        val aRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        aRow.addView(btn(this, "📷 Image") { pickImg.launch("image/*") }, LinearLayout.LayoutParams(0, dp(this@MainActivity, 42), 1f).apply { rightMargin = dp(this@MainActivity, 4) })
        aRow.addView(btn(this, "CLEAR") {
            AlertDialog.Builder(this).setTitle("CLEAR CHAT HISTORY?")
                .setMessage("Remove all saved messages from this device?")
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("CLEAR") { _, _ ->
                    messages?.removeAllViews()
                    history.clear()
                    ChatStorage.clear(this)
                }.show()
        }, LinearLayout.LayoutParams(0, dp(this@MainActivity, 42), 1f).apply { leftMargin = dp(this@MainActivity, 4) })
        r.addView(aRow); r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 42))
        setScreen(r)
    }

    fun showDevices() { deviceList?.removeAllViews(); try { adapter?.bondedDevices?.forEach { d -> deviceList?.addView(btn(this, d.name ?: d.address) { connectDev(d) }, params(this, 40)) } } catch (_: Exception) {} }
    fun startListen() = thread {
        try {
            serverSocket = adapter?.listenUsingRfcommWithServiceRecord("NotHING", uuid)
            runOnUiThread { status?.text = "WAITING FOR BLUETOOTH…" }
            val s = serverSocket!!.accept()
            btSocket = s
            try {
                prefs.edit().putString("last_bt_address", s.remoteDevice.address)
                    .putString("last_bt_name", s.remoteDevice.name ?: s.remoteDevice.address).apply()
            } catch (_: Exception) {}
            reconnectAttempts = 0
            runOnUiThread { status?.text = "BLUETOOTH CONNECTED" }
            readBt(s)
        } catch (e: Exception) {
            runOnUiThread { status?.text = "CONNECTION ERROR: " + e.message }
        }
    }

    fun connectDev(d: BluetoothDevice) {
        try {
            prefs.edit().putString("last_bt_address", d.address)
                .putString("last_bt_name", d.name ?: d.address).apply()
        } catch (_: Exception) {}
        reconnectHandler.removeCallbacksAndMessages(null)
        reconnectAttempts = 0
        reconnecting = false
        connectAddress(d.address, try { d.name ?: d.address } catch (_: Exception) { d.address }, false)
    }

    private fun reconnectLast() {
        val address = prefs.getString("last_bt_address", null)
        if (address.isNullOrBlank()) {
            status?.text = "NO PREVIOUS DEVICE"
            return
        }
        reconnectHandler.removeCallbacksAndMessages(null)
        reconnectAttempts = 0
        reconnecting = false
        connectAddress(address, prefs.getString("last_bt_name", address) ?: address, true)
    }

    private fun connectAddress(address: String, label: String, automatic: Boolean) = thread {
        try {
            val device = adapter?.getRemoteDevice(address) ?: throw IllegalStateException("BLUETOOTH UNAVAILABLE")
            val socket = device.createRfcommSocketToServiceRecord(uuid)
            socket.connect()
            btSocket = socket
            reconnectAttempts = 0
            reconnecting = false
            runOnUiThread { status?.text = "CONNECTED: " + label }
            readBt(socket)
        } catch (e: Exception) {
            btSocket = null
            runOnUiThread { status?.text = "CONNECT FAILED: " + e.message }
            if (automatic) scheduleAutoReconnect()
        }
    }

    private fun scheduleAutoReconnect() {
        if (reconnecting || prefs.getString("last_bt_address", null).isNullOrBlank()) return
        if (reconnectAttempts >= 3) {
            runOnUiThread { status?.text = "CONNECTION LOST — TAP RECONNECT" }
            return
        }
        reconnecting = true
        val nextAttempt = reconnectAttempts + 1
        reconnectHandler.postDelayed({
            reconnecting = false
            reconnectAttempts = nextAttempt
            val address = prefs.getString("last_bt_address", null)
            if (address != null) connectAddress(address, prefs.getString("last_bt_name", address) ?: address, true)
        }, 1500L * nextAttempt)
    }

    fun readBt(s: BluetoothSocket) = thread {
        try {
            val reader = BufferedReader(s.inputStream.bufferedReader())
            while (s.isConnected) {
                val line = reader.readLine() ?: break
                onLine(line)
            }
        } catch (_: Exception) {
        } finally {
            if (btSocket === s) {
                btSocket = null
                runOnUiThread { status?.text = "BLUETOOTH DISCONNECTED" }
                scheduleAutoReconnect()
            }
        }
    }

    private fun hasActiveTransport(): Boolean = btSocket?.isConnected == true || wifiSocket?.isConnected() == true

    fun sendText(t: String) {
        if (t.isEmpty()) return
        if (!hasActiveTransport()) {
            status?.text = "NOT CONNECTED — MESSAGE NOT SENT"
            Toast.makeText(this, "CONNECT TO A NEARBY DEVICE FIRST", Toast.LENGTH_SHORT).show()
            return
        }
        sendRaw("MSG|$t")
        addBubble(t, true, true)
        input?.setText("")
    }

    fun sendImage(uri: Uri) {
        if (!hasActiveTransport()) {
            status?.text = "NOT CONNECTED — IMAGE NOT SENT"
            Toast.makeText(this, "CONNECT TO A NEARBY DEVICE FIRST", Toast.LENGTH_SHORT).show()
            return
        }
        val b64 = ImageHelper.toBase64(this, uri) ?: run {
            Toast.makeText(this, "IMAGE COULD NOT BE PREPARED", Toast.LENGTH_SHORT).show()
            return
        }
        val payload = "IMG|$b64"
        sendRaw(payload)
        addImgBubble(ImageHelper.toBitmap(b64), true, true, payload)
    }
    fun sendRaw(payload: String) {
        val packet = MeshHelper.wrap(payload, 2)
        val parsed = MeshHelper.parse(packet) ?: return
        // Mark our own packet before sending so an echoed copy is not shown twice.
        MeshHelper.fresh(parsed[1])
        transmitMesh(packet)
    }

    private fun transmitMesh(packet: String) = thread {
        try {
            btSocket?.outputStream?.write((packet + "\n").toByteArray())
            btSocket?.outputStream?.flush()
        } catch (_: Exception) {}
        // WifiSocketHelper handles its own background write.
        wifiSocket?.send(packet)
    }

    private fun relayMesh(packet: Array<String>) {
        val forwarded = MeshHelper.forward(packet) ?: return
        transmitMesh(forwarded)
    }

    fun onLine(raw: String) = runOnUiThread {
        val packet = MeshHelper.parse(raw)
        if (packet == null) {
            handlePayload(raw, false)
            return@runOnUiThread
        }

        // The same packet can arrive through Bluetooth and Wi-Fi. Process it once.
        if (!MeshHelper.fresh(packet[1])) return@runOnUiThread

        if (packet[4] == "ALL" || packet[4] == "me") {
            handlePayload(packet[5], false)
        }

        // Relay without changing the packet ID; TTL and the replay cache stop loops.
        relayMesh(packet)
    }

    fun handlePayload(body: String, isMe: Boolean) {
        when {
            body.startsWith("MSG|") -> addBubble(body.removePrefix("MSG|"), isMe, !isMe)
            body.startsWith("IMG|") -> addImgBubble(ImageHelper.toBitmap(body.removePrefix("IMG|")), isMe, !isMe, body)
        }
    }

    fun addBubble(t: String, me: Boolean, save: Boolean) {
        val b = TextView(this).apply {
            text = t; textSize = 14f; setTextColor(if (me) ThemeHelper.dark else Color.WHITE); setPadding(dp(this@MainActivity, 10), dp(this@MainActivity, 7), dp(this@MainActivity, 10), dp(this@MainActivity, 7))
            background = GradientDrawable().apply { setColor(if (me) ThemeHelper.mint else ThemeHelper.panel); cornerRadius = dp(this@MainActivity, 12).toFloat() }
            maxWidth = dp(this@MainActivity, 240)
        }
        messages?.addView(LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = if (me) Gravity.END else Gravity.START; addView(b) })
        if (save) { history.add(Pair(me, t)); ChatStorage.save(this, history); sound.send() } else sound.recv()
        msgScroll?.post { msgScroll?.fullScroll(View.FOCUS_DOWN) }
    }

    fun addImgBubble(bmp: android.graphics.Bitmap?, me: Boolean, save: Boolean, payload: String) {
        if (bmp == null) return
        val iv = ImageView(this).apply { setImageBitmap(bmp); adjustViewBounds = true }
        messages?.addView(LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = if (me) Gravity.END else Gravity.START; addView(iv, LinearLayout.LayoutParams(dp(this@MainActivity, 160), dp(this@MainActivity, 160))) })
        if (save) { history.add(Pair(me, payload)); ChatStorage.save(this, history); sound.send() } else sound.recv()
        msgScroll?.post { msgScroll?.fullScroll(View.FOCUS_DOWN) }
    }

    fun showRadar() {
        currentScreen = "radar"; val r = root(this); r.addView(text(this, "Radar Scan", 24f, ThemeHelper.mint))
        radarStatus = text(this, "Tap Start", 13f, ThemeHelper.gray); r.addView(radarStatus)
        radarList = LinearLayout(this); r.addView(ScrollView(this).apply { addView(radarList) }, LinearLayout.LayoutParams(-1, 0, 1f))
        r.addView(btn(this, "Start Scan") { withFeaturePermission("radar") { radar.start(adapter) } }, params(this, 44))
        r.addView(btn(this, "Stop Scan") { radar.stop(adapter) }, params(this, 44))
        r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 44)); setScreen(r)
    }
    fun addRadar(n: String, a: String, t: String) { radarList?.addView(text(this, "$n ($t)\n$a", 12f)) }

    fun showWifi() {
        currentScreen = "wifi"; val r = root(this); r.addView(text(this, getString(R.string.wifi_title), 24f, ThemeHelper.mint))
        val st = text(this, "Wi-Fi Direct", 13f, ThemeHelper.gray); r.addView(st)
        val list = LinearLayout(this); r.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        r.addView(btn(this, "Discover") {
            withFeaturePermission("wifi") {
                wifiHelper.discover { m -> runOnUiThread { st.text = m } }
                wifiHelper.peers { ps -> runOnUiThread { list.removeAllViews(); ps.forEach { p -> list.addView(btn(this, "${p.deviceName}") { wifiHelper.connect(p) { m -> runOnUiThread { st.text = m } } }, params(this, 40)) } } }
            }
        }, params(this, 44))
        r.addView(btn(this, "Host Socket") { wifiSocket?.close(); wifiSocket = WifiSocketHelper({ onLine(it) }, { m -> runOnUiThread { st.text = m } }); wifiSocket?.host() }, params(this, 44))
        r.addView(btn(this, "Client Socket") { wifiHelper.info { i -> val ip = i?.groupOwnerAddress?.hostAddress; runOnUiThread { if (ip != null) { wifiSocket?.close(); wifiSocket = WifiSocketHelper({ onLine(it) }, { m -> runOnUiThread { st.text = m } }); wifiSocket?.client(ip) } else st.text = "No IP" } } }, params(this, 44))
        r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 44)); setScreen(r)
    }

    fun showMesh() { currentScreen = "mesh"; val r = root(this); r.addView(text(this, "Mesh", 24f, ThemeHelper.mint)); r.addView(text(this, "2-Hop Relay | TTL=2\nLoop Guard: ON", 15f, ThemeHelper.gray)); r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 46)); setScreen(r) }
    fun showContacts() {
        currentScreen = "contacts"
        val r = root(this)
        r.addView(text(this, getString(R.string.contacts_title), 23f, ThemeHelper.mint).apply { typeface = Typeface.DEFAULT_BOLD })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        r.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        fun refresh() {
            list.removeAllViews()
            val names = prefs.getStringSet("contacts", emptySet())?.toMutableSet() ?: mutableSetOf()
            if (names.isEmpty()) list.addView(text(this, getString(R.string.contacts_empty), 14f, ThemeHelper.gray))
            names.sorted().forEach { name ->
                val item = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(this@MainActivity, 8), dp(this@MainActivity, 6), dp(this@MainActivity, 8), dp(this@MainActivity, 6))
                    background = GradientDrawable().apply { setColor(ThemeHelper.panel); cornerRadius = dp(this@MainActivity, 12).toFloat() }
                }
                item.addView(text(this, name, 14f, Color.WHITE).apply { gravity = Gravity.CENTER_VERTICAL },
                    LinearLayout.LayoutParams(0, dp(this, 44), 1f))
                item.addView(btn(this, "EDIT") {
                    val edit = EditText(this).apply { setTextColor(Color.WHITE); setText(name) }
                    AlertDialog.Builder(this).setTitle("EDIT BUDDY").setView(edit)
                        .setPositiveButton("SAVE") { _, _ ->
                            val updated = edit.text.toString().trim()
                            if (updated.isNotEmpty()) {
                                val latest = prefs.getStringSet("contacts", emptySet())?.toMutableSet() ?: mutableSetOf()
                                latest.remove(name); latest.add(updated)
                                prefs.edit().putStringSet("contacts", latest).apply(); refresh()
                            }
                        }.setNegativeButton("CANCEL", null).show()
                }, LinearLayout.LayoutParams(dp(this, 72), dp(this, 40)).apply { marginEnd = dp(this@MainActivity, 4) })
                item.addView(btn(this, "DELETE") {
                    AlertDialog.Builder(this).setTitle("DELETE BUDDY?")
                        .setMessage("Remove " + name + " from your buddy list?")
                        .setNegativeButton("CANCEL", null)
                        .setPositiveButton("DELETE") { _, _ ->
                            val latest = prefs.getStringSet("contacts", emptySet())?.toMutableSet() ?: mutableSetOf()
                            latest.remove(name); prefs.edit().putStringSet("contacts", latest).apply(); refresh()
                        }.show()
                }, LinearLayout.LayoutParams(dp(this, 82), dp(this, 40)))
                list.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(this@MainActivity, 6) })
            }
        }
        r.addView(btn(this, "ADD BUDDY") {
            val edit = EditText(this).apply { setTextColor(Color.WHITE); hint = "Buddy name" }
            AlertDialog.Builder(this).setTitle("ADD BUDDY").setView(edit)
                .setPositiveButton("SAVE") { _, _ ->
                    val name = edit.text.toString().trim()
                    if (name.isNotEmpty()) {
                        val latest = prefs.getStringSet("contacts", emptySet())?.toMutableSet() ?: mutableSetOf()
                        latest.add(name); prefs.edit().putStringSet("contacts", latest).apply(); refresh()
                    }
                }.setNegativeButton("CANCEL", null).show()
        }, params(this, 46))
        r.addView(btn(this, "ADD BY ID") { showAddBuddyByIdDialog() }, params(this, 46))
        r.addView(btn(this, "SCAN BUDDY QR") { launchBuddyScanner() }, params(this, 46))
        r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 44))
        refresh(); setScreen(r)
    }

    private fun localUserId(): String {
        val existing = prefs.getString("profile_user_id", null)
        if (!existing.isNullOrBlank()) return existing
        val created = "ot-" + UUID.randomUUID().toString().replace("-", "").take(12).uppercase()
        prefs.edit().putString("profile_user_id", created).apply()
        return created
    }

    private fun showProfile() {
        currentScreen = "profile"
        val r = root(this)
        val name = prefs.getString("profile_name", getString(R.string.profile_default_name)) ?: getString(R.string.profile_default_name)
        val id = localUserId()
        r.addView(text(this, getString(R.string.profile_title), 24f, ThemeHelper.mint))
        r.addView(text(this, name, 20f, Color.WHITE))
        r.addView(text(this, id, 15f, ThemeHelper.gray))
        val qr = try {
            val matrix = MultiFormatWriter().encode(id, BarcodeFormat.QR_CODE, 560, 560)
            android.graphics.Bitmap.createBitmap(560, 560, android.graphics.Bitmap.Config.ARGB_8888).apply {
                for (x in 0 until 560) for (y in 0 until 560) setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
            }
        } catch (_: Exception) { null }
        if (qr != null) r.addView(ImageView(this).apply { setImageBitmap(qr) },
            LinearLayout.LayoutParams(dp(this, 220), dp(this, 220)))
        r.addView(text(this, getString(R.string.profile_description), 12f, ThemeHelper.gray))
        r.addView(btn(this, getString(R.string.profile_edit_name)) {
            val edit = EditText(this).apply { setTextColor(Color.WHITE); setText(name); hint = getString(R.string.profile_name_hint) }
            AlertDialog.Builder(this).setTitle("EDIT PROFILE").setView(edit)
                .setPositiveButton("SAVE") { _, _ ->
                    val updated = edit.text.toString().trim().take(40)
                    if (updated.isNotEmpty()) { prefs.edit().putString("profile_name", updated).apply(); showProfile() }
                }.setNegativeButton("CANCEL", null).show()
        }, params(this, 44))
        r.addView(btn(this, getString(R.string.profile_copy_id)) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("NotHING User ID", id))
            Toast.makeText(this, "USER ID COPIED", Toast.LENGTH_SHORT).show()
        }, params(this, 44))
        r.addView(btn(this, getString(R.string.profile_share_id)) {
            val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_TEXT, "NotHING MeshLink USER ID: $id")
            }
            startActivity(android.content.Intent.createChooser(share, getString(R.string.profile_share_id)))
        }, params(this, 44))
        r.addView(btn(this, getString(R.string.profile_add_buddy)) { showAddBuddyByIdDialog() }, params(this, 44))
        r.addView(btn(this, getString(R.string.profile_scan_qr)) { launchBuddyScanner() }, params(this, 44))
        r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 44))
        setScreen(r)
    }

    private fun launchBuddyScanner() {
        withFeaturePermission("camera") {
            qrScanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(getString(R.string.profile_qr_prompt)).setBeepEnabled(false).setOrientationLocked(false))
        }
    }

    private fun showAddBuddyByIdDialog() {
        val edit = EditText(this).apply { setTextColor(Color.WHITE); hint = getString(R.string.profile_id_hint) }
        AlertDialog.Builder(this).setTitle("ADD BUDDY BY ID").setView(edit)
            .setPositiveButton("ADD") { _, _ -> addBuddyById(edit.text.toString().trim()) }
            .setNegativeButton("CANCEL", null).show()
    }

    private fun addBuddyById(rawId: String) {
        val id = rawId.trim().uppercase().replaceFirst("OT-", "ot-")
        if (!Regex("^ot-[A-F0-9]{12}$").matches(id) || id == localUserId()) {
            Toast.makeText(this, getString(R.string.profile_invalid_id), Toast.LENGTH_SHORT).show()
            return
        }
        val ids = prefs.getStringSet("buddy_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
        if (!ids.add(id)) {
            Toast.makeText(this, getString(R.string.profile_duplicate_id), Toast.LENGTH_SHORT).show()
            return
        }
        prefs.edit().putStringSet("buddy_ids", ids).apply()
        val names = prefs.getStringSet("contacts", emptySet())?.toMutableSet() ?: mutableSetOf()
        names.add("Buddy ${id.takeLast(4)}")
        prefs.edit().putStringSet("contacts", names).apply()
        Toast.makeText(this, getString(R.string.profile_saved_id), Toast.LENGTH_LONG).show()
        if (currentScreen == "contacts") showContacts() else showProfile()
    }

    fun showSettings() {
        currentScreen = "settings"
        val r = root(this)
        r.addView(text(this, "SeTTINGS", 24f, ThemeHelper.mint))
        r.addView(btn(this, "ENGLISH") { setLang("en-US") }, params(this, 46))
        r.addView(btn(this, "မြန်မာ") { setLang("my") }, params(this, 46))
        r.addView(btn(this, "SOUND: ${if (sound.enabled) "ON" else "OFF"}") {
            sound.enabled = !sound.enabled
            prefs.edit().putBoolean("sound_enabled", sound.enabled).apply()
            showSettings()
        }, params(this, 46))
        r.addView(btn(this, "DATA MANAGEMENT") { showDataManagement() }, params(this, 46))
        r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 46))
        setScreen(r)
    }

    private fun exportBackup(uri: Uri) {
        try {
            val payload = AppBackup.encode(this, history)
            contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                ?: throw IllegalStateException("Unable to open backup destination")
            Toast.makeText(this, "BACKUP EXPORTED", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "BACKUP FAILED: ${e.message ?: "UNKNOWN ERROR"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun importBackup(uri: Uri) {
        try {
            val raw = contentResolver.openInputStream(uri)?.use { stream ->
                val bytes = stream.readBytes()
                if (bytes.size > 12 * 1024 * 1024) throw IllegalArgumentException("BACKUP FILE TOO LARGE")
                String(bytes, Charsets.UTF_8)
            } ?: throw IllegalStateException("Unable to read backup file")
            val restored = AppBackup.decode(raw)
            if (restored == null) {
                Toast.makeText(this, "INVALID OR UNSUPPORTED BACKUP", Toast.LENGTH_LONG).show()
                return
            }
            AlertDialog.Builder(this)
                .setTitle("RESTORE BACKUP?")
                .setMessage("This replaces the current buddy list and chat history with the selected backup.")
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("RESTORE") { _, _ ->
                    prefs.edit().putStringSet("contacts", restored.buddies)
                        .putBoolean("sound_enabled", restored.soundEnabled).apply()
                    history.clear()
                    history.addAll(restored.history)
                    ChatStorage.save(this, history)
                    sound.enabled = restored.soundEnabled
                    Toast.makeText(this, "BACKUP RESTORED", Toast.LENGTH_SHORT).show()
                    showDataManagement()
                }.show()
        } catch (e: Exception) {
            Toast.makeText(this, "RESTORE FAILED: ${e.message ?: "UNKNOWN ERROR"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showDataManagement() {
        currentScreen = "data"
        val r = root(this)
        r.addView(text(this, "DATA MANAGEMENT", 23f, ThemeHelper.mint))
        r.addView(text(this, "Export or restore your buddies, latest 60 chat messages, and sound preference. BACKUP JSON FILES ARE NOT ENCRYPTED — KEEP THEM PRIVATE.", 13f, ThemeHelper.gray))
        r.addView(btn(this, "BACK UP DATA") {
            backupLauncher.launch("NotHING-MeshLink-Backup.json")
        }, params(this, 48))
        r.addView(btn(this, "RESTORE DATA") {
            restoreLauncher.launch(arrayOf("application/json", "text/json", "*/*"))
        }, params(this, 48))
        r.addView(btn(this, "CLEAR CHAT HISTORY") {
            AlertDialog.Builder(this).setTitle("CLEAR CHAT HISTORY?")
                .setMessage("This permanently removes saved chat messages from this device.")
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("CLEAR") { _, _ ->
                    history.clear()
                    ChatStorage.clear(this)
                    Toast.makeText(this, "CHAT HISTORY CLEARED", Toast.LENGTH_SHORT).show()
                    showDataManagement()
                }.show()
        }, params(this, 48))
        r.addView(btn(this, "CLEAR ALL BUDDIES & CHAT") {
            AlertDialog.Builder(this).setTitle("CLEAR ALL LOCAL DATA?")
                .setMessage("This removes all saved buddies and chat history from this device.")
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("CLEAR ALL") { _, _ ->
                    prefs.edit().remove("contacts").apply()
                    history.clear()
                    ChatStorage.clear(this)
                    Toast.makeText(this, "LOCAL DATA CLEARED", Toast.LENGTH_SHORT).show()
                    showDataManagement()
                }.show()
        }, params(this, 48))
        r.addView(btn(this, "BACK TO SeTTINGS") { showSettings() }, params(this, 44))
        setScreen(r)
    }
    fun showAbout() {
        currentScreen = "about"
        val r = root(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(this@MainActivity, 8), dp(this@MainActivity, 12), dp(this@MainActivity, 8), dp(this@MainActivity, 12))
        }
        content.addView(ImageView(this).apply {
            setImageResource(R.drawable.meshlink_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(this, 92), dp(this, 92)))
        content.addView(text(this, "NotHING MeshLink", 23f, ThemeHelper.mint).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(this@MainActivity, 8), 0, dp(this@MainActivity, 2))
        })
        content.addView(text(this, getString(R.string.tagline), 13f, ThemeHelper.gray))
        fun section(title: String, body: String) {
            content.addView(text(this, title, 13f, ThemeHelper.mint).apply {
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.START
                setPadding(0, dp(this@MainActivity, 18), 0, dp(this@MainActivity, 6))
            }, LinearLayout.LayoutParams(-1, -2))
            content.addView(text(this, body, 14f, ThemeHelper.gray).apply {
                gravity = Gravity.START
                setLineSpacing(dp(this@MainActivity, 3).toFloat(), 1f)
            }, LinearLayout.LayoutParams(-1, -2))
        }
        section(getString(R.string.about_purpose_title), getString(R.string.about_purpose))
        section(getString(R.string.about_app_title), getString(R.string.about_app_body))
        section(getString(R.string.about_developer_title), getString(R.string.about_developer))
        section(getString(R.string.about_copyright_title), getString(R.string.about_copyright))
        content.addView(text(this, "JUST NotHING", 13f, ThemeHelper.mint).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(this@MainActivity, 22), 0, dp(this@MainActivity, 12))
        })
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(content) }
        r.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 46))
        setScreen(r)
    }
    private class WelcomeNetworkOverlay(context: Context) : View(context) {
        private val mint = Color.rgb(63, 231, 196)
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mint; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
        }
        private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 5200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { progress = it.animatedValue as Float; invalidate() }
        }
        private var progress = 0f
        private fun dpF(value: Float): Float = value * resources.displayMetrics.density
        private val nodes = 3

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            animator.start()
        }

        override fun onDetachedFromWindow() {
            animator.cancel()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height * 0.53f
            val radius = minOf(width, height) * 0.31f
            glow.strokeWidth = dpF(1.2f).toFloat()
            glow.alpha = 105
            canvas.drawCircle(cx, cy, radius, glow)
            glow.alpha = 55
            canvas.drawCircle(cx, cy, radius * 1.13f, glow)

            val points = ArrayList<Pair<Float, Float>>()
            for (i in 0 until nodes) {
                val angle = (Math.PI * 2.0 * i / nodes) - Math.PI / 2.0 + progress * Math.PI * 2.0
                val x = cx + kotlin.math.cos(angle).toFloat() * radius
                val y = cy + kotlin.math.sin(angle).toFloat() * radius * 0.72f
                points.add(Pair(x, y))
            }

            glow.alpha = 135
            glow.strokeWidth = dpF(1.5f).toFloat()
            points.forEach { (x, y) ->
                val path = Path().apply {
                    moveTo(cx, cy)
                    quadTo((cx + x) / 2f, (cy + y) / 2f - dpF(10f), x, y)
                }
                canvas.drawPath(path, glow)
            }

            points.forEachIndexed { index, point ->
                val (x, y) = point
                val pulse = 0.75f + 0.25f * kotlin.math.sin((progress * Math.PI * 2.0 + index).toFloat())
                glow.style = Paint.Style.FILL
                glow.alpha = (150 * pulse).toInt()
                canvas.drawCircle(x, y, dpF(3f).toFloat(), glow)
                glow.style = Paint.Style.STROKE
                glow.alpha = 220
                canvas.drawCircle(x, y, dpF(4f).toFloat(), glow)
                glow.alpha = 80
                canvas.drawCircle(x, y, dpF(9f).toFloat(), glow)
            }

            val packetPhase = (progress * 3f) % 1f
            val px = cx + (points[0].first - cx) * packetPhase
            val py = cy + (points[0].second - cy) * packetPhase
            glow.style = Paint.Style.FILL
            glow.alpha = 245
            canvas.drawCircle(px, py, dpF(3.2f).toFloat(), glow)
            glow.style = Paint.Style.STROKE
        }
    }

}
