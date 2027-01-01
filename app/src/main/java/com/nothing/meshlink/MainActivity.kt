package com.nothing.meshlink

import android.Manifest
import android.bluetooth.*
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.nothing.meshlink.ThemeHelper.btn
import com.nothing.meshlink.ThemeHelper.dp
import com.nothing.meshlink.ThemeHelper.params
import com.nothing.meshlink.ThemeHelper.root
import com.nothing.meshlink.ThemeHelper.text
import com.nothing.meshlink.mesh.MeshCrypto
import com.nothing.meshlink.mesh.MeshEngine
import com.nothing.meshlink.mesh.MeshPacket
import com.nothing.meshlink.mesh.MeshProtocol
import com.nothing.meshlink.mesh.MeshStoreForward
import com.nothing.meshlink.mesh.MeshType
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {
    val adapter: BluetoothAdapter? by lazy { (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter }
    val uuid = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")
    var btSocket: BluetoothSocket? = null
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
    val meshNodeId: Long by lazy {
        prefs.getLong("mesh_node_id", 0L).takeIf { it > 0L } ?: MeshEngine.nodeId().also {
            prefs.edit().putLong("mesh_node_id", it).apply()
        }
    }
    val radar by lazy { RadarScan(this, { n, a, t -> runOnUiThread { addRadar(n, a, t) } }, { m -> runOnUiThread { radarStatus?.text = m } }) }
    val pickImg = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? -> if (uri != null) sendImage(uri) }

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
            if (Build.VERSION.SDK_INT >= 30) window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars()); it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } catch (_: Exception) {}
    }

    fun setScreen(v: View) { setContentView(v); hideSys() }
    fun setLang(l: String) { prefs.edit().putString("app_lang", l).apply(); AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(l)); recreate() }
    fun checkPerms() {
        val ps = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) { ps.add(Manifest.permission.BLUETOOTH_CONNECT); ps.add(Manifest.permission.BLUETOOTH_SCAN) }
        val miss = ps.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (miss.isNotEmpty()) requestPermissions(miss.toTypedArray(), 100)
    }
    fun exitDialog() {
        AlertDialog.Builder(this).setTitle("Exit").setMessage("Exit app?").setPositiveButton("Yes") { _, _ -> finish() }.setNegativeButton("No", null).show()
    }

    fun showWelcome() {
        currentScreen = "welcome"
        val r = FrameLayout(this).apply { setBackgroundColor(ThemeHelper.dark) }
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(this@MainActivity, 24), dp(this@MainActivity, 24), dp(this@MainActivity, 24), dp(this@MainActivity, 20)) }
        c.addView(ImageView(this).apply { setImageResource(R.drawable.meshlink_logo) }, LinearLayout.LayoutParams(dp(this, 120), dp(this, 120)))
        c.addView(text(this, getString(R.string.app_brand), 30f, ThemeHelper.mint).apply { typeface = Typeface.DEFAULT_BOLD })
        c.addView(text(this, getString(R.string.welcome_subtitle), 15f, ThemeHelper.gray))
        c.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        c.addView(text(this, getString(R.string.welcome_stay), 19f))
        val b = Button(this).apply {
            text = getString(R.string.get_started); textSize = 18f; isAllCaps = false; setTextColor(ThemeHelper.dark)
            background = GradientDrawable().apply { setColor(ThemeHelper.mint); cornerRadius = dp(this@MainActivity, 18).toFloat() }
            setOnClickListener { sound.click(); showMainMenu() }
        }
        c.addView(b, LinearLayout.LayoutParams(-1, dp(this, 56)).apply { topMargin = dp(this@MainActivity, 18) })
        c.addView(text(this, getString(R.string.just_nothing), 13f, ThemeHelper.mint).apply { setPadding(0, dp(this@MainActivity, 20), 0, 0) })
        r.addView(c, FrameLayout.LayoutParams(-1, -1)); setScreen(r)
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
        Triple("Home", R.drawable.ic_nav_home) { showMainMenu() },
        Triple(getString(R.string.menu_chat), R.drawable.ic_nav_chat) { showChat() },
        Triple("Radar", R.drawable.ic_nav_radar) { showRadar() },
        Triple(getString(R.string.menu_settings), R.drawable.ic_nav_settings) { showSettings() },
        Triple(getString(R.string.menu_contacts), R.drawable.ic_nav_contacts) { showContacts() },
        Triple(getString(R.string.menu_wifi), R.drawable.ic_nav_wifi) { showWifi() },
        Triple(getString(R.string.menu_mesh), R.drawable.ic_nav_mesh) { showMesh() },
        Triple(getString(R.string.menu_about), R.drawable.ic_nav_about) { showAbout() }
    )

    val cardH = (resources.displayMetrics.heightPixels * 0.135).toInt()
    var row: LinearLayout? = null
    items.forEachIndexed { idx, item ->
        if (idx % 4 == 0) {
            row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                weightSum = 4f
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
            setOnClickListener { sound.click(); item.third.invoke() }
        }
        card.addView(ImageView(this).apply {
            setImageResource(item.second)
            setColorFilter(ThemeHelper.mint)
        }, LinearLayout.LayoutParams(dp(this, 26), dp(this, 26)))
        card.addView(text(this, item.first, 10f).apply {
            setPadding(0, dp(this@MainActivity, 4), 0, 0)
            maxLines = 2
        })
        row?.addView(card, LinearLayout.LayoutParams(0, cardH, 1f).apply {
            marginEnd = if (idx % 4 == 3) 0 else dp(this@MainActivity, 6)
        })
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
        status = text(this, "Not connected", 13f, ThemeHelper.gray); r.addView(status)
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(btn(this, "Listen BT") { startListen() }, LinearLayout.LayoutParams(0, dp(this@MainActivity, 44), 1f).apply { rightMargin = dp(this@MainActivity, 4) })
        row1.addView(btn(this, "Paired BT") { showDevices() }, LinearLayout.LayoutParams(0, dp(this@MainActivity, 44), 1f).apply { leftMargin = dp(this@MainActivity, 4) })
        r.addView(row1)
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
        aRow.addView(btn(this, "Clear") { messages?.removeAllViews(); history.clear(); ChatStorage.clear(this) }, LinearLayout.LayoutParams(0, dp(this@MainActivity, 42), 1f).apply { leftMargin = dp(this@MainActivity, 4) })
        r.addView(aRow); r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 42))
        setScreen(r); checkPerms()
    }

    fun showDevices() { deviceList?.removeAllViews(); try { adapter?.bondedDevices?.forEach { d -> deviceList?.addView(btn(this, d.name ?: d.address) { connectDev(d) }, params(this, 40)) } } catch (_: Exception) {} }
    fun startListen() = thread { try { serverSocket = adapter?.listenUsingRfcommWithServiceRecord("NotHING", uuid); runOnUiThread { status?.text = "Waiting BT…" }; val s = serverSocket!!.accept(); btSocket = s; runOnUiThread { status?.text = "BT Connected!" }; readBt(s) } catch (e: Exception) { runOnUiThread { status?.text = "Err: ${e.message}" } } }
    fun connectDev(d: BluetoothDevice) = thread { try { val s = d.createRfcommSocketToServiceRecord(uuid); s.connect(); btSocket = s; runOnUiThread { status?.text = "BT: ${d.name}" }; readBt(s) } catch (e: Exception) { runOnUiThread { status?.text = "Fail: ${e.message}" } } }
    fun readBt(s: BluetoothSocket) = thread {
        try {
            while (s.isConnected) {
                val packet = MeshProtocol.readPacket(s.inputStream) ?: break
                val plain = MeshEngine.onReceived(this, packet, meshNodeId, s.outputStream) ?: continue
                val body = plain.toString(Charsets.UTF_8)
                runOnUiThread { handlePayload(body, false) }
            }
        } catch (_: Exception) {
            runOnUiThread { status?.text = "BT disconnected" }
        }
    }

    fun sendText(t: String) { if (t.isEmpty()) return; sendRaw("MSG|$t"); addBubble(t, true, true); input?.setText("") }
    fun sendImage(uri: Uri) { val b64 = ImageHelper.toBase64(this, uri) ?: return; val p = "IMG|$b64"; sendRaw(p); addImgBubble(ImageHelper.toBitmap(b64), true, true, p) }
    fun sendRaw(p: String) = thread {
        val type = if (p.startsWith("IMG|")) MeshType.IMAGE else MeshType.TEXT
        val packet = MeshEngine.buildOutgoing(this, meshNodeId, 0L, type, p.toByteArray(Charsets.UTF_8), ttl = 4)
        val out = try { btSocket?.takeIf { it.isConnected }?.outputStream } catch (_: Exception) { null }
        MeshEngine.sendOrQueue(this, out, packet)
        // Wi-Fi Direct currently uses the existing line-based socket helper in Engine.kt.
        // Keep that transport compatible while Bluetooth uses the binary Mesh protocol.
        wifiSocket?.send(MeshHelper.wrap(p, 2))
    }

    fun onLine(raw: String) = runOnUiThread {
        val p = MeshHelper.parse(raw)
        if (p != null) {
            if (!MeshHelper.fresh(p[1])) return@runOnUiThread
            if (p[4] != "ALL" && p[4] != "me") { if ((p[2].toIntOrNull() ?: 1) > 1) sendRaw(p[5]); return@runOnUiThread }
            handlePayload(p[5], false)
        } else handlePayload(raw, false)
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
        r.addView(btn(this, "Start Scan") { radar.start(adapter) }, params(this, 44))
        r.addView(btn(this, "Stop Scan") { radar.stop(adapter) }, params(this, 44))
        r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 44)); setScreen(r)
    }
    fun addRadar(n: String, a: String, t: String) { radarList?.addView(text(this, "$n ($t)\n$a", 12f)) }

    fun showWifi() {
        currentScreen = "wifi"; val r = root(this); r.addView(text(this, getString(R.string.wifi_title), 24f, ThemeHelper.mint))
        val st = text(this, "Wi-Fi Direct", 13f, ThemeHelper.gray); r.addView(st)
        val list = LinearLayout(this); r.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        r.addView(btn(this, "Discover") {
            wifiHelper.discover { m -> runOnUiThread { st.text = m } }
            wifiHelper.peers { ps -> runOnUiThread { list.removeAllViews(); ps.forEach { p -> list.addView(btn(this, "${p.deviceName}") { wifiHelper.connect(p) { m -> runOnUiThread { st.text = m } } }, params(this, 40)) } } }
        }, params(this, 44))
        r.addView(btn(this, "Host Socket") { wifiSocket?.close(); wifiSocket = WifiSocketHelper({ onLine(it) }, { m -> runOnUiThread { st.text = m } }); wifiSocket?.host() }, params(this, 44))
        r.addView(btn(this, "Client Socket") { wifiHelper.info { i -> val ip = i?.groupOwnerAddress?.hostAddress; runOnUiThread { if (ip != null) { wifiSocket?.close(); wifiSocket = WifiSocketHelper({ onLine(it) }, { m -> runOnUiThread { st.text = m } }); wifiSocket?.client(ip) } else st.text = "No IP" } } }, params(this, 44))
        r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 44)); setScreen(r)
    }

    fun showMesh() {
        currentScreen = "mesh"
        val r = root(this)
        r.addView(text(this, "Mesh Network", 24f, ThemeHelper.mint))
        val node = text(this, "Node ID: $meshNodeId", 13f, ThemeHelper.gray)
        val pending = text(this, "Pending: ${MeshStoreForward.load(this).size}", 14f, ThemeHelper.gray)
        val encryption = text(this, "Encryption: ${if (MeshCrypto.isEnabled(this)) "ON" else "OFF"}", 14f, ThemeHelper.gray)
        r.addView(node, params(this, 38))
        r.addView(pending, params(this, 34))
        r.addView(encryption, params(this, 34))
        r.addView(text(this, "Binary Mesh Protocol | AES-256-GCM | TTL=4 | Loop Guard: ON", 12f, ThemeHelper.gray), params(this, 42))
        r.addView(btn(this, "Set key") {
            val field = EditText(this).apply {
                hint = "Enter shared passphrase"
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                setTextColor(Color.WHITE)
            }
            AlertDialog.Builder(this).setTitle("Set Mesh encryption key").setView(field)
                .setPositiveButton("Save") { _, _ ->
                    val passphrase = field.text.toString()
                    if (passphrase.isNotBlank()) {
                        try {
                            MeshCrypto.setPassphrase(this, passphrase)
                            encryption.text = "Encryption: ON"
                            Toast.makeText(this, "Encryption enabled", Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) {
                            Toast.makeText(this, "Key error: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }.setNegativeButton("Cancel", null).show()
        }, params(this, 44))
        r.addView(btn(this, "Disable encryption") {
            MeshCrypto.clearKey(this)
            encryption.text = "Encryption: OFF"
            Toast.makeText(this, "Encryption disabled", Toast.LENGTH_SHORT).show()
        }, params(this, 44))
        r.addView(btn(this, "Retry pending") {
            val socket = try { btSocket?.takeIf { it.isConnected } } catch (_: Exception) { null }
            if (socket == null) {
                Toast.makeText(this, "Connect Bluetooth first", Toast.LENGTH_SHORT).show()
            } else {
                thread {
                    var sent = 0
                    val out = socket.outputStream
                    MeshStoreForward.load(this).forEach { packet ->
                        try {
                            MeshProtocol.writePacket(out, packet)
                            MeshStoreForward.remove(this, packet.msgId)
                            sent++
                        } catch (_: Exception) { return@forEach }
                    }
                    runOnUiThread {
                        pending.text = "Pending: ${MeshStoreForward.load(this).size}"
                        Toast.makeText(this, "Retried $sent packet(s)", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }, params(this, 44))
        r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 46))
        setScreen(r)
    }
    fun showContacts() { currentScreen = "contacts"; val r = root(this); r.addView(text(this, "Contacts", 24f, ThemeHelper.mint)); val saved = prefs.getStringSet("contacts", emptySet())?.toList() ?: emptyList(); r.addView(text(this, if (saved.isEmpty()) "No contacts" else saved.joinToString("\n• ", prefix = "• "), 15f)); r.addView(btn(this, "Add") { val e = EditText(this); e.setTextColor(Color.WHITE); AlertDialog.Builder(this).setTitle("Add").setView(e).setPositiveButton("OK") { _, _ -> val s = prefs.getStringSet("contacts", emptySet())?.toMutableSet() ?: mutableSetOf(); s.add(e.text.toString()); prefs.edit().putStringSet("contacts", s).apply(); showContacts() }.show() }, params(this, 44)); r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 44)); setScreen(r) }
    fun showSettings() { currentScreen = "settings"; val r = root(this); r.addView(text(this, "Settings", 24f, ThemeHelper.mint)); r.addView(btn(this, "English") { setLang("en-US") }, params(this, 46)); r.addView(btn(this, "မြန်မာ") { setLang("my") }, params(this, 46)); r.addView(btn(this, "Sound: ${if (sound.enabled) "ON" else "OFF"}") { sound.enabled = !sound.enabled; prefs.edit().putBoolean("sound_enabled", sound.enabled).apply(); showSettings() }, params(this, 46)); r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 46)); setScreen(r) }
    fun showAbout() { currentScreen = "about"; val r = root(this); r.addView(text(this, "About", 24f, ThemeHelper.mint)); r.addView(text(this, getString(R.string.about_desc) + "\n\n© 2026 JUST NotHING", 15f, ThemeHelper.gray)); r.addView(btn(this, getString(R.string.back_menu)) { showMainMenu() }, params(this, 46)); setScreen(r) }
}
