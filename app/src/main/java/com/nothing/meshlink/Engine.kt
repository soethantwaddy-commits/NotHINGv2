package com.nothing.meshlink

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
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
    // A bounded replay cache prevents duplicate delivery across Bluetooth and Wi-Fi.
    private val seen = LinkedHashSet<String>()

    fun wrap(body: String, ttl: Int = 2): String =
        "MESH|${UUID.randomUUID()}|$ttl|me|ALL|$body"

    fun parse(raw: String): Array<String>? {
        val p = raw.split("|", limit = 6)
        return if (p.size == 6 && p[0] == "MESH") p.toTypedArray() else null
    }

    @Synchronized
    fun fresh(id: String): Boolean {
        if (!seen.add(id)) return false
        while (seen.size > 512) {
            val oldest = seen.iterator()
            if (oldest.hasNext()) {
                oldest.next()
                oldest.remove()
            }
        }
        return true
    }

    // Preserve the original ID and payload while decrementing the hop limit.
    fun forward(packet: Array<String>): String? {
        val ttl = packet[2].toIntOrNull() ?: return null
        if (ttl <= 1) return null
        return packet.toMutableList().also { it[2] = (ttl - 1).toString() }.joinToString("|")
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
    fun isConnected(): Boolean = socket?.isConnected == true && socket?.isClosed == false
    fun close() { try { socket?.close() } catch (_: Exception) {}; try { server?.close() } catch (_: Exception) {}; socket = null; server = null }
}

class WifiDirectHelper(private val ctx: Context) {
    private val mgr = ctx.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var ch: WifiP2pManager.Channel? = null
    fun init() { ch = mgr?.initialize(ctx, Looper.getMainLooper()) {} }
    @SuppressLint("MissingPermission")
    fun discover(cb: (String) -> Unit) = mgr?.discoverPeers(ch, object : WifiP2pManager.ActionListener {
        override fun onSuccess() = cb("Discovering…"); override fun onFailure(r: Int) = cb("Fail: $r")
    })
    @SuppressLint("MissingPermission")
    fun connect(d: WifiP2pDevice, cb: (String) -> Unit) {
        val cfg = WifiP2pConfig().apply { deviceAddress = d.deviceAddress }
        mgr?.connect(ch, cfg, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = cb("Connecting…"); override fun onFailure(r: Int) = cb("Conn err: $r")
        })
    }
    fun peers(cb: (List<WifiP2pDevice>) -> Unit) { try { mgr?.requestPeers(ch) { p -> cb(p?.deviceList?.toList() ?: emptyList()) } } catch (_: Exception) {} }
    fun info(cb: (WifiP2pInfo?) -> Unit) { try { mgr?.requestConnectionInfo(ch) { i -> cb(i) } } catch (_: Exception) {} }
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


object AppBackup {
    data class RestoredData(
        val buddies: Set<String>,
        val history: List<Pair<Boolean, String>>,
        val soundEnabled: Boolean
    )

    fun encode(ctx: Context, history: List<Pair<Boolean, String>>): String {
        val prefs = ctx.getSharedPreferences("nothing_prefs", 0)
        val buddies = JSONArray()
        (prefs.getStringSet("contacts", emptySet()) ?: emptySet()).sorted().forEach { buddies.put(it) }
        val messages = JSONArray()
        history.takeLast(60).forEach { (mine, body) ->
            messages.put(JSONObject().apply { put("mine", mine); put("body", body) })
        }
        return JSONObject().apply {
            put("format", "NotHING-MeshLink-Backup")
            put("version", 1)
            put("createdAt", System.currentTimeMillis())
            put("buddies", buddies)
            put("history", messages)
            put("soundEnabled", prefs.getBoolean("sound_enabled", true))
        }.toString(2)
    }

    fun decode(raw: String): RestoredData? {
        return try {
            if (raw.length > 12 * 1024 * 1024) {
                null
            } else {
                val root = JSONObject(raw)
                if (root.optString("format") != "NotHING-MeshLink-Backup" || root.optInt("version") != 1) {
                    null
                } else {
                    val buddiesJson = root.optJSONArray("buddies") ?: return null
                    val historyJson = root.optJSONArray("history") ?: return null
                    if (buddiesJson.length() > 200 || historyJson.length() > 60) {
                        null
                    } else {
                        val buddies = linkedSetOf<String>()
                        for (i in 0 until buddiesJson.length()) {
                            val name = buddiesJson.optString(i).trim()
                            if (name.isNotEmpty() && name.length <= 80) buddies.add(name)
                        }
                        val history = mutableListOf<Pair<Boolean, String>>()
                        for (i in 0 until historyJson.length()) {
                            val item = historyJson.optJSONObject(i) ?: continue
                            val body = item.optString("body")
                            if (body.length <= 250_000) history.add(Pair(item.optBoolean("mine"), body))
                        }
                        RestoredData(buddies, history, root.optBoolean("soundEnabled", true))
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }}
