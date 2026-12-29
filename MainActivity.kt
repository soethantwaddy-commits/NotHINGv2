package com.nothing.meshlink

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val adapter: BluetoothAdapter? by lazy { BluetoothAdapter.getDefaultAdapter() }
    private val io = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())
    private val serviceId = UUID.fromString("c7b9c7a1-6d31-4e73-9a7a-6b6d65736831")
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var output: DataOutputStream? = null
    private lateinit var status: TextView
    private lateinit var messages: LinearLayout
    private lateinit var input: EditText
    private lateinit var deviceList: LinearLayout
    private var recorder: MediaRecorder? = null
    private var voiceFile: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        requestNeededPermissions()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(18, 18, 18, 12); setBackgroundColor(0xFFF7F8FC.toInt()) }
        val title = TextView(this).apply { text = "NotHING"; textSize = 27f; setTextColor(0xFF172033.toInt()); setTypeface(null, 1) }
        status = TextView(this).apply { text = "Offline • Bluetooth ready"; textSize = 13f; setTextColor(0xFF64748B.toInt()); setPadding(0, 4, 0, 14) }
        root.addView(title); root.addView(status)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(button("Find devices") { discoverPaired() }, weight())
        actions.addView(button("Listen") { startServer() }, weight())
        root.addView(actions)
        val deviceTitle = label("DEVICES")
        root.addView(deviceTitle)
        deviceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val deviceScroll = ScrollView(this).apply { addView(deviceList) }
        root.addView(deviceScroll, LinearLayout.LayoutParams(-1, 120))
        root.addView(label("MESSAGES"))
        val scroll = ScrollView(this)
        messages = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(4, 4, 4, 4) }
        scroll.addView(messages)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val compose = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        input = EditText(this).apply { hint = "Write a message…"; singleLine = true; textSize = 15f }
        compose.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        compose.addView(button("Send") { sendText() })
        root.addView(compose)
        val files = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        files.addView(button("Send file") { pickFile() }, weight())
        files.addView(button("Voice note") { toggleRecording() }, weight())
        root.addView(files)
        setContentView(root)
    }

    private fun weight() = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(3, 3, 3, 3) }
    private fun label(s: String) = TextView(this).apply { text = s; textSize = 11f; setTextColor(0xFF7B8799.toInt()); setPadding(0, 12, 0, 5); setTypeface(null, 1) }
    private fun button(s: String, action: () -> Unit) = Button(this).apply { text = s; textSize = 12f; isAllCaps = false; setOnClickListener { action() } }
    private fun say(s: String) { main.post { messages.addView(TextView(this).apply { text = s; textSize = 15f; setTextColor(0xFF1F2937.toInt()); setPadding(8, 7, 8, 7) }) } }
    private fun setStatus(s: String) { main.post { status.text = s } }

    private fun requestNeededPermissions() {
        val needed = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.RECORD_AUDIO) else arrayOf(Manifest.permission.RECORD_AUDIO)
        val missing = needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 10)
    }

    @Suppress("MissingPermission")
    private fun discoverPaired() {
        if (!hasBtPermission()) { requestNeededPermissions(); return }
        val bt = adapter
        if (bt == null) { setStatus("This phone has no Bluetooth adapter"); return }
        if (!bt.isEnabled) { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); return }
        deviceList.removeAllViews()
        val paired = bt.bondedDevices
        if (paired.isEmpty()) deviceList.addView(label("No paired devices. Pair phones in Android Bluetooth settings first."))
        paired.forEach { d -> deviceList.addView(button("${d.name ?: "Unknown device"}  •  ${d.address}") { connect(d) }) }
        setStatus("${paired.size} paired device(s) • Tap a device to connect")
    }

    private fun hasBtPermission(): Boolean = Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @Suppress("MissingPermission")
    private fun connect(device: BluetoothDevice) {
        setStatus("Connecting to ${device.name ?: "device"}…")
        io.execute {
            try {
                adapter?.cancelDiscovery()
                val s = device.createRfcommSocketToServiceRecord(serviceId)
                s.connect(); attach(s)
            } catch (e: Exception) { setStatus("Connect failed: ${e.message ?: "check pairing and try again"}") }
        }
    }

    @Suppress("MissingPermission")
    private fun startServer() {
        if (!hasBtPermission()) { requestNeededPermissions(); return }
        io.execute {
            try {
                val server: BluetoothServerSocket = adapter!!.listenUsingRfcommWithServiceRecord("NotHING", serviceId)
                setStatus("Listening for a paired phone…")
                val s = server.accept(); server.close(); attach(s)
            } catch (e: Exception) { setStatus("Listen failed: ${e.message}") }
        }
    }

    private fun attach(s: BluetoothSocket) {
        socket = s
        output = DataOutputStream(s.outputStream)
        setStatus("Connected • ${s.remoteDevice.name ?: s.remoteDevice.address}")
        io.execute {
            try {
                val data = DataInputStream(s.inputStream)
                while (s.isConnected) {
                    val type = data.readUTF()
                    when (type) {
                        "TEXT" -> say("Peer: ${data.readUTF()}")
                        "FILE", "VOICE" -> {
                            val name = data.readUTF().replace(Regex("[^A-Za-z0-9._-]"), "_")
                            val size = data.readLong()
                            if (size < 0 || size > 100L * 1024 * 1024) throw IllegalStateException("File too large or invalid")
                            val target = File(getExternalFilesDir(null), name)
                            FileOutputStream(target).use { out ->
                                val buf = ByteArray(8192); var left = size
                                while (left > 0) { val n = data.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) throw IllegalStateException("Transfer interrupted"); out.write(buf, 0, n); left -= n }
                            }
                            say("Received ${if (type == "VOICE") "voice note" else "file"}: ${target.name}")
                        }
                        else -> throw IllegalStateException("Unknown message")
                    }
                }
            } catch (_: Exception) { setStatus("Disconnected") }
        }
    }

    private fun sendText() {
        val text = input.text.toString().trim(); if (text.isEmpty()) return
        sendPacket { writeUTF("TEXT"); writeUTF(text) }
        say("Me: $text"); input.setText("")
    }

    private fun sendPacket(block: DataOutputStream.() -> Unit) {
        val out = output
        if (out == null) { setStatus("Connect to a device first"); return }
        io.execute { try { synchronized(out) { out.block(); out.flush() } } catch (e: Exception) { setStatus("Send failed: ${e.message}") } }
    }

    private fun pickFile() { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("*/*"), 20) }
    @Deprecated("Legacy activity result for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 20 && resultCode == RESULT_OK) data?.data?.let { sendUri(it, "FILE") }
    }

    private fun sendUri(uri: Uri, kind: String) {
        io.execute {
            try {
                val name = queryName(uri) ?: "shared_file"
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalStateException("Cannot read file")
                if (bytes.size > 100 * 1024 * 1024) throw IllegalStateException("Maximum file size is 100 MB")
                val out = output ?: throw IllegalStateException("Connect first")
                synchronized(out) { out.writeUTF(kind); out.writeUTF(name); out.writeLong(bytes.size.toLong()); out.write(bytes); out.flush() }
                say("Sent: $name")
            } catch (e: Exception) { setStatus("File send failed: ${e.message}") }
        }
    }

    private fun queryName(uri: Uri): String? = contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (i >= 0 && c.moveToFirst()) c.getString(i) else null
    }

    private fun toggleRecording() {
        if (recorder != null) {
            try { recorder?.stop(); recorder?.release() } catch (_: Exception) { }
            recorder = null
            voiceFile?.let { sendUri(Uri.fromFile(it), "VOICE") }
            setStatus("Voice note recorded; sending…")
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestNeededPermissions(); return }
        try {
            val file = File(cacheDir, "voice_${System.currentTimeMillis()}.m4a")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC); r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC); r.setOutputFile(file.absolutePath); r.prepare(); r.start()
            recorder = r; voiceFile = file; setStatus("Recording… tap Voice note again to stop and send")
        } catch (e: Exception) { setStatus("Recording failed: ${e.message}") }
    }

    override fun onDestroy() { try { recorder?.release() } catch (_: Exception) { }; try { socket?.close() } catch (_: Exception) { }; io.shutdownNow(); super.onDestroy() }
}
