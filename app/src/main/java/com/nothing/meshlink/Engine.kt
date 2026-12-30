package com.nothing.meshlink

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.media.SoundPool
import android.net.Uri
import android.net.wifi.p2p.*
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlin.concurrent.thread

object ThemeHelper {
    val mint = Color.rgb(0, 230, 190)
    val dark = Color.rgb(10, 15, 19)
    val panel = Color.rgb(22, 31, 36)
    val gray = Color.rgb(170, 180, 185)
    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()
    fun root(c: Context) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10)); setBackgroundColor(dark)
    }
    fun text(c: Context, s: String, sz: Float, col: Int = Color.WHITE) = TextView(c).apply {
        text = s; textSize = sz; setTextColor(col); gravity = Gravity.CENTER
    }
    fun btn(c: Context, t: String, a: () -> Unit) = Button(c).apply {
        text = t; textSize = 14f; isAllCaps = false; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply { setColor(panel); cornerRadius = dp(c, 14).toFloat(); setStroke(dp(c, 1), mint) }
        setOnClickListener { a() }
    }
    fun params(c: Context, h: Int = 48) = LinearLayout.LayoutParams(-1, dp(c, h)).apply { bottomMargin = dp(c, 6) }
}

class SoundManager(private val ctx: Context) {
    private val pool = SoundPool.Builder().setMaxStreams(3)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
    var enabled = true
    private val cId = load("click"); private val sId = load("send"); private val rId = load("receive")
    private fun load(n: String): Int {
        val id = ctx.resources.getIdentifier(n, "raw", ctx.packageName)
        return if (id != 0) pool.load(ctx, id, 1) else 0
    }
    fun click() { if (enabled) play(cId) }
    fun send() { if (enabled) play(sId) }
    fun recv() { if (enabled) play(rId) }
    private fun play(id: Int) {
        if (id != 0) pool.play(id, 1f, 1f, 1, 0, 1f) else try {
            RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.play()
        } catch (_: Exception) {}
    }
}

object ChatStorage {
    private const val KEY = "chat_history_v2"
    fun save(ctx: Context, list: List<Pair<Boolean, String>>) {
        val arr = JSONArray()
        list.takeLast(60).forEach { (m, t) -> arr.put(JSONObject().apply { put("m", m); put("t", t) }) }
        ctx.getSharedPreferences("nothing_prefs", 0).edit().putString(KEY, arr.toString()).apply()
    }
    fun load(ctx: Context): MutableList<Pair<Boolean, String>> {
        val out = mutableListOf<Pair<Boolean, String>>()
        val raw = ctx.getSharedPreferences("nothing_prefs", 0).getString(KEY, null) ?: return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i); out.add(Pair(o.optBoolean("m"), o.optString("t")))
            }
        } catch (_: Exception) {}
        return out
    }
    fun clear(ctx: Context) { ctx.getSharedPreferences("nothing_prefs", 0).edit().remove(KEY).apply() }
}

object ImageHelper {
    fun toBase64(ctx: Context, uri: Uri, maxKb: Int = 100): String? = try {
        val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
        val baos = ByteArrayOutputStream(); var q = 75
        bmp.compress(Bitmap.CompressFormat.JPEG, q, baos)
        while (baos.size() > maxKb * 1024 && q > 20) { baos.reset(); q -= 10; bmp.compress(Bitmap.CompressFormat.JPEG, q, baos) }
        Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    } catch (_: Exception) { null }
    fun toBitmap(b64: String): Bitmap? = try {
        val b = Base64.decode(b64, Base64.DEFAULT); BitmapFactory.decodeByteArray(b, 0, b.size)
    } catch (_: Exception) { null }
}

object MeshHelper {
    private val seen = mutableSetOf<String>()
    fun wrap(body: String, ttl: Int = 2) = "MESH|${UUID.randomUUID().toString().take(8)}|$ttl|me|ALL|$body"
    fun parse(raw: String): Array<String>? {
        val p = raw.split("|", limit = 6)
        return if (p.size == 6 && p[0] == "MESH") p.toTypedArray() else null
    }
    fun fresh(id: String): Boolean {
        if (seen.contains(id)) return false
        seen.add(id); if (seen.size > 200) seen.clear(); return true
    }
}

class WifiSocketHelper(private val onLine: (String) -> Unit, private val onSt: (String) -> Unit) {
    private var server: ServerSocket? = null
    private var socket: Socket? = null
    fun host(port: Int = 8988) = thread {
        try {
            server = ServerSocket(port); onSt("Host listening :$port")
            val s = server!!.accept(); socket = s; onSt("Client connected"); loop(s)
        } catch (e: Exception) { onSt("Host err: ${e.message}") }
    }
    fun client(ip: String, port: Int = 8988) = thread {
        try { val s = Socket(ip, port); socket = s; onSt("Connected $ip"); loop(s) } catch (e: Exception) { onSt("Client err: ${e.message}") }
    }
    fun send(line: String) = thread {
        try { socket?.outputStream?.write((line + "\n").toByteArray()); socket?.outputStream?.flush() } catch (_: Exception) {}
    }
    private fun loop(s: Socket) = thread {
        try {
            val r = BufferedReader(s.inputStream.bufferedReader())
            while (s.isConnected) { val l = r.readLine() ?: break; onLine(l) }
        } catch (_: Exception) {}
        onSt("Wi-Fi closed")
    }
    fun close() { try { socket?.close() } catch (_: Exception) {}; try { server?.close() } catch (_: Exception) {}; socket = null; server = null }
}

class WifiDirectHelper(private val ctx: Context) {
    private val manager = ctx.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null

    var onPeersChanged: ((List<WifiP2pDevice>) -> Unit)? = null
    var onConnectionChanged: ((WifiP2pInfo?) -> Unit)? = null
    var onStateChanged: ((Boolean) -> Unit)? = null

    fun init() {
        if (channel != null) return
        channel = manager?.initialize(ctx, Looper.getMainLooper()) {
            channel = null
        }
    }

    fun register() {
        if (receiver != null) return
        init()
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        }
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                        val enabled = intent.getIntExtra(
                            WifiP2pManager.EXTRA_WIFI_STATE,
                            WifiP2pManager.WIFI_P2P_STATE_DISABLED
                        ) == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                        onStateChanged?.invoke(enabled)
                    }
                    WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> peers {
                        onPeersChanged?.invoke(it)
                    }
                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> info {
                        onConnectionChanged?.invoke(it)
                    }
                }
            }
        }
        receiver = r
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                ctx.registerReceiver(r, filter)
            }
        } catch (e: Exception) {
            receiver = null
        }
    }

    fun unregister() {
        val r = receiver ?: return
        try { ctx.unregisterReceiver(r) } catch (_: Exception) {}
        receiver = null
    }

    @SuppressLint("MissingPermission")
    fun discover(cb: (String) -> Unit) {
        init()
        val m = manager
        val c = channel
        if (m == null || c == null) { cb("Wi-Fi Direct unavailable"); return }
        try {
            m.discoverPeers(c, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = cb("Searching for nearby devices…")
                override fun onFailure(reason: Int) = cb("Discovery failed ($reason)")
            })
        } catch (e: SecurityException) {
            cb("Permission required for Wi-Fi discovery")
        } catch (e: Exception) {
            cb("Discovery error: ${e.message ?: "unknown"}")
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(device: WifiP2pDevice, cb: (String) -> Unit) {
        init()
        val m = manager
        val c = channel
        if (m == null || c == null) { cb("Wi-Fi Direct unavailable"); return }
        val config = WifiP2pConfig().apply {
            deviceAddress = device.deviceAddress
            groupOwnerIntent = 0
        }
        try {
            m.connect(c, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = cb("Connection request sent")
                override fun onFailure(reason: Int) = cb("Connection failed ($reason)")
            })
        } catch (e: SecurityException) {
            cb("Permission required to connect")
        } catch (e: Exception) {
            cb("Connection error: ${e.message ?: "unknown"}")
        }
    }

    @SuppressLint("MissingPermission")
    fun peers(cb: (List<WifiP2pDevice>) -> Unit) {
        val m = manager
        val c = channel
        if (m == null || c == null) { cb(emptyList()); return }
        try { m.requestPeers(c) { result -> cb(result?.deviceList?.toList() ?: emptyList()) } }
        catch (_: Exception) { cb(emptyList()) }
    }

    @SuppressLint("MissingPermission")
    fun info(cb: (WifiP2pInfo?) -> Unit) {
        val m = manager
        val c = channel
        if (m == null || c == null) { cb(null); return }
        try { m.requestConnectionInfo(c) { result -> cb(result) } }
        catch (_: Exception) { cb(null) }
    }

    @SuppressLint("MissingPermission")
    fun disconnect(cb: (String) -> Unit = {}) {
        val m = manager
        val c = channel
        if (m == null || c == null) { cb("Wi-Fi Direct unavailable"); return }
        try {
            m.removeGroup(c, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = cb("Disconnected")
                override fun onFailure(reason: Int) = cb("Disconnect failed ($reason)")
            })
        } catch (e: Exception) { cb("Disconnect error: ${e.message ?: "unknown"}") }
    }
}

class RadarScan(private val ctx: Context, private val onFound: (String, String, String) -> Unit, private val onSt: (String) -> Unit) {
    private val h = Handler(Looper.getMainLooper()); private var scanning = false
    private val cb = object : ScanCallback() {
        override fun onScanResult(t: Int, r: ScanResult?) {
            val d = r?.device ?: return
            val n = try { d.name ?: d.address } catch (_: SecurityException) { d.address }
            h.post { onFound(n, d.address, "BLE") }
        }
    }
    fun start(bt: BluetoothAdapter?) {
        if (scanning) return; scanning = true; onSt("Scanning…")
        try { bt?.bondedDevices?.forEach { d -> onFound(try { d.name ?: d.address } catch (_: Exception) { d.address }, d.address, "BT") } } catch (_: Exception) {}
        try { bt?.bluetoothLeScanner?.startScan(cb) } catch (_: Exception) {}
        try {
            val m = ctx.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
            val ch = m.initialize(ctx, Looper.getMainLooper()) {}
            m.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() { onSt("Wi-Fi scanning…") }; override fun onFailure(r: Int) { onSt("Wi-Fi err: $r") }
            })
        } catch (_: Exception) {}
        h.postDelayed({ stop(bt) }, 10000)
    }
    fun stop(bt: BluetoothAdapter?) {
        if (!scanning) return; scanning = false
        try { bt?.bluetoothLeScanner?.stopScan(cb) } catch (_: Exception) {}; onSt("Stopped")
    }
}
