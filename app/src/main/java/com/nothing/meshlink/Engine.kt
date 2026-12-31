package com.nothing.meshlink

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import kotlin.math.ceil
import java.util.concurrent.ConcurrentHashMap
import java.io.RandomAccessFile
import java.io.FileOutputStream
import java.io.File
import android.provider.OpenableColumns
import android.database.Cursor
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
import javax.crypto.spec.SecretKeySpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.SecretKeyFactory
import javax.crypto.SecretKey
import javax.crypto.KeyGenerator
import javax.crypto.Cipher
import java.security.SecureRandom
import java.security.KeyStore
import android.security.keystore.KeyProperties
import android.security.keystore.KeyGenParameterSpec
import android.view.Gravity
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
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
    fun release() { try { pool.release() } catch (_: Exception) {} }
    private fun play(id: Int) {
        if (id != 0) pool.play(id, 1f, 1f, 1, 0, 1f) else try {
            RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.play()
        } catch (_: Exception) {}
    }
}

object LocalVault {
    private const val ALIAS = "NotHING.MeshLink.LocalVault.v1"

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    fun encrypt(plainText: String): String? = try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = cipher.iv + encrypted
        "vault1:" + Base64.encodeToString(combined, Base64.NO_WRAP)
    } catch (_: Exception) { null }

    fun decrypt(value: String?): String? {
        if (value == null) return null
        if (!value.startsWith("vault1:")) return value
        return try {
            val bytes = Base64.decode(value.removePrefix("vault1:"), Base64.DEFAULT)
            if (bytes.size <= 12) return null
            val iv = bytes.copyOfRange(0, 12)
            val encrypted = bytes.copyOfRange(12, bytes.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (_: Exception) { null }
    }
}

object MessageCrypto {
    private const val KEY_PREF = "mesh_shared_key"

    fun setSharedKey(ctx: Context, passphrase: String): Boolean {
        if (passphrase.length < 12) return false
        val encrypted = LocalVault.encrypt(passphrase) ?: return false
        ctx.getSharedPreferences("nothing_prefs", Context.MODE_PRIVATE)
            .edit().putString(KEY_PREF, encrypted).apply()
        return true
    }

    fun clearSharedKey(ctx: Context) {
        ctx.getSharedPreferences("nothing_prefs", Context.MODE_PRIVATE)
            .edit().remove(KEY_PREF).apply()
    }

    fun isEnabled(ctx: Context): Boolean =
        !sharedPassphrase(ctx).isNullOrBlank()

    private fun sharedPassphrase(ctx: Context): String? {
        val stored = ctx.getSharedPreferences("nothing_prefs", Context.MODE_PRIVATE)
            .getString(KEY_PREF, null) ?: return null
        return LocalVault.decrypt(stored)
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, 150_000, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }

    fun encrypt(ctx: Context, plainText: String): String? {
        val passphrase = sharedPassphrase(ctx) ?: return null
        return try {
            val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt))
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            "ENC1|" + Base64.encodeToString(salt + cipher.iv + encrypted, Base64.NO_WRAP)
        } catch (_: Exception) { null }
    }

    fun decrypt(ctx: Context, payload: String): String? {
        if (!payload.startsWith("ENC1|")) return payload
        val passphrase = sharedPassphrase(ctx) ?: return null
        return try {
            val bytes = Base64.decode(payload.removePrefix("ENC1|"), Base64.DEFAULT)
            if (bytes.size <= 28) return null
            val salt = bytes.copyOfRange(0, 16)
            val iv = bytes.copyOfRange(16, 28)
            val encrypted = bytes.copyOfRange(28, bytes.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (_: Exception) { null }
    }
}

object ChatStorage {
    private const val KEY = "chat_history_v2"
    fun save(ctx: Context, list: List<Pair<Boolean, String>>) {
        val arr = JSONArray()
        list.takeLast(60).forEach { (m, t) -> arr.put(JSONObject().apply { put("m", m); put("t", t) }) }
        val encrypted = LocalVault.encrypt(arr.toString()) ?: return
        ctx.getSharedPreferences("nothing_prefs", 0).edit().putString(KEY, encrypted).apply()
    }
    fun load(ctx: Context): MutableList<Pair<Boolean, String>> {
        val out = mutableListOf<Pair<Boolean, String>>()
        val raw = ctx.getSharedPreferences("nothing_prefs", 0).getString(KEY, null) ?: return out
        try {
            val decoded = LocalVault.decrypt(raw) ?: return out
            val arr = JSONArray(decoded)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i); out.add(Pair(o.optBoolean("m"), o.optString("t")))
            }
        } catch (_: Exception) {}
        if (!raw.startsWith("vault1:") && out.isNotEmpty()) save(ctx, out)
        return out
    }
    fun clear(ctx: Context) { ctx.getSharedPreferences("nothing_prefs", 0).edit().remove(KEY).apply() }
}

object MessagePayload {
    fun encodeText(text: String): String =
        "MSG64|" + Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    fun decodeText(payload: String): String? {
        if (!payload.startsWith("MSG64|")) return null
        return try {
            String(Base64.decode(payload.removePrefix("MSG64|"), Base64.DEFAULT), Charsets.UTF_8)
        } catch (_: Exception) { null }
    }
}

object MeshOutbox {
    private const val PREFS = "nothing_prefs"
    private const val KEY = "mesh_pending_packets"
    private const val LIMIT = 100

    @Synchronized
    fun enqueue(ctx: Context, packet: String) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val list = read(LocalVault.decrypt(prefs.getString(KEY, null)))
        val id = MeshHelper.parse(packet)?.get(1) ?: return
        if (list.none { MeshHelper.parse(it)?.get(1) == id }) list.add(packet)
        while (list.size > LIMIT) list.removeAt(0)
        val encrypted = LocalVault.encrypt(JSONArray(list).toString()) ?: return
        prefs.edit().putString(KEY, encrypted).apply()
    }

    @Synchronized
    fun acknowledge(ctx: Context, messageId: String) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val list = read(LocalVault.decrypt(prefs.getString(KEY, null)))
        list.removeAll { MeshHelper.parse(it)?.get(1) == messageId }
        LocalVault.encrypt(JSONArray(list).toString())?.let { encrypted -> prefs.edit().putString(KEY, encrypted).apply() }
    }

    @Synchronized
    fun pending(ctx: Context): List<String> {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return read(LocalVault.decrypt(prefs.getString(KEY, null)))
    }

    private fun read(raw: String?): MutableList<String> {
        val result = mutableListOf<String>()
        if (raw.isNullOrBlank()) return result
        return try {
            val array = JSONArray(raw)
            for (index in 0 until array.length()) {
                val packet = array.optString(index)
                if (MeshHelper.parse(packet) != null) result.add(packet)
            }
            result
        } catch (_: Exception) { result }
    }
}


object MeshReceipts {
    private const val PREFS = "nothing_prefs"
    private const val KEY = "mesh_unread_receipts"
    private const val LIMIT = 200

    @Synchronized
    fun recordIncoming(ctx: Context, messageId: String, senderId: String) {
        if (messageId.isBlank() || senderId.isBlank()) return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val items = read(LocalVault.decrypt(prefs.getString(KEY, null)))
        if (items.any { it.first == messageId }) return
        items.add(messageId to senderId)
        while (items.size > LIMIT) items.removeAt(0)
        save(prefs, items)
    }

    @Synchronized
    fun unread(ctx: Context): List<Pair<String, String>> {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return read(LocalVault.decrypt(prefs.getString(KEY, null))).toList()
    }

    @Synchronized
    fun markRead(ctx: Context, messageId: String) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val items = read(LocalVault.decrypt(prefs.getString(KEY, null)))
        if (items.removeAll { it.first == messageId }) save(prefs, items)
    }

    private fun save(prefs: android.content.SharedPreferences, items: List<Pair<String, String>>) {
        val array = JSONArray()
        items.forEach { (id, sender) ->
            array.put(org.json.JSONObject().put("id", id).put("sender", sender))
        }
        LocalVault.encrypt(array.toString())?.let { encrypted ->
            prefs.edit().putString(KEY, encrypted).apply()
        }
    }

    private fun read(raw: String?): MutableList<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        if (raw.isNullOrBlank()) return result
        return try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("id")
                val sender = item.optString("sender")
                if (id.isNotBlank() && sender.isNotBlank()) result.add(id to sender)
            }
            result
        } catch (_: Exception) {
            result
        }
    }
}

object ImageHelper {
    fun toBase64(ctx: Context, uri: Uri, maxKb: Int = 100): String? {
        return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = ctx.contentResolver.openInputStream(uri) ?: return null
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        val largestSide = maxOf(bounds.outWidth, bounds.outHeight)
        while (largestSide / sampleSize > 1280) sampleSize *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return null

        try {
            val output = ByteArrayOutputStream()
            var quality = 78
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)
            while (output.size() > maxKb * 1024 && quality > 24) {
                output.reset()
                quality -= 8
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)
            }
            Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
        } finally {
            bitmap.recycle()
        }
        } catch (_: Exception) { null }
    }

    fun toBitmap(b64: String): Bitmap? = try {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (_: Exception) { null }
}

object MeshHelper {
    private val seen = LinkedHashSet<String>()
    private const val ID_KEY = "mesh_node_id"

    fun nodeId(ctx: Context): String {
        val prefs = ctx.getSharedPreferences("nothing_prefs", Context.MODE_PRIVATE)
        val saved = prefs.getString(ID_KEY, null)
        if (!saved.isNullOrBlank()) return saved
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(ID_KEY, created).apply()
        return created
    }

    fun wrap(body: String, ttl: Int = 4, origin: String = "node", destination: String = "ALL"): String {
        val safeTtl = ttl.coerceIn(0, 12)
        return "MESH|${UUID.randomUUID()}|$safeTtl|$origin|$destination|$body"
    }

    fun parse(raw: String): Array<String>? {
        val parts = raw.split("|", limit = 6)
        return if (parts.size == 6 && parts[0] == "MESH") parts.toTypedArray() else null
    }

    @Synchronized
    fun fresh(id: String): Boolean {
        if (id.isBlank() || seen.contains(id)) return false
        seen.add(id)
        while (seen.size > 1000) {
            val oldest = seen.iterator()
            if (oldest.hasNext()) { oldest.next(); oldest.remove() } else break
        }
        return true
    }

    fun relay(packet: Array<String>): String? {
        val ttl = packet[2].toIntOrNull() ?: return null
        if (ttl <= 1) return null
        return listOf(packet[0], packet[1], (ttl - 1).toString(), packet[3], packet[4], packet[5])
            .joinToString("|")
    }
}

class WifiSocketHelper(private val onLine: (String) -> Unit, private val onSt: (String) -> Unit) {
    private val peers = CopyOnWriteArrayList<Socket>()
    private val sendExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var server: ServerSocket? = null

    fun host(port: Int = 8988) = thread(name = "mesh-wifi-host") {
        try {
            val listener = ServerSocket(port)
            server = listener
            onSt("Wi-Fi host listening on $port")
            while (!listener.isClosed) {
                val client = listener.accept()
                client.tcpNoDelay = true
                client.keepAlive = true
                peers.add(client)
                onSt("Wi-Fi peer connected (${peers.size})")
                readLoop(client)
            }
        } catch (e: Exception) {
            if (server?.isClosed != true) onSt("Wi-Fi host error: ${e.message ?: "unknown"}")
        }
    }

    fun client(ip: String, port: Int = 8988) = thread(name = "mesh-wifi-client") {
        try {
            val connection = Socket()
            connection.tcpNoDelay = true
            connection.keepAlive = true
            connection.connect(java.net.InetSocketAddress(ip, port), 12000)
            peers.add(connection)
            onSt("Connected to Wi-Fi host")
            readLoop(connection)
        } catch (e: Exception) {
            onSt("Wi-Fi connection error: ${e.message ?: "unknown"}")
        }
    }

    fun send(line: String, waitForWrite: Boolean = false): Boolean {
        return try {
            val task = sendExecutor.submit<Boolean> {
                var sent = false
                val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
                peers.toList().forEach { peer ->
                    try {
                        synchronized(peer) {
                            peer.getOutputStream().write(bytes)
                            peer.getOutputStream().flush()
                        }
                        sent = true
                    } catch (_: Exception) {
                        peers.remove(peer)
                        try { peer.close() } catch (_: Exception) {}
                    }
                }
                sent
            }
            if (waitForWrite) task.get() else true
        } catch (_: Exception) { false }
    }

    private fun readLoop(peer: Socket) = thread(name = "mesh-wifi-reader") {
        try {
            val reader = BufferedReader(peer.getInputStream().bufferedReader(Charsets.UTF_8))
            while (!peer.isClosed) {
                val line = reader.readLine() ?: break
                onLine(line)
            }
        } catch (_: Exception) {
        } finally {
            peers.remove(peer)
            try { peer.close() } catch (_: Exception) {}
            onSt("Wi-Fi peer disconnected (${peers.size} remaining)")
        }
    }

    fun close() {
        try { server?.close() } catch (_: Exception) {}
        server = null
        peers.toList().forEach { peer -> try { peer.close() } catch (_: Exception) {} }
        peers.clear()
        sendExecutor.shutdown()
    }

    fun peerCount(): Int = peers.size
}

class FileTransferManager(
    private val ctx: Context,
    private val onStatus: (String) -> Unit,
    private val onReceived: (File) -> Unit
) {
    companion object {
        const val MAX_FILE_BYTES = 100L * 1024L * 1024L
        const val CHUNK_BYTES = 12 * 1024
    }

    private data class Incoming(
        val file: File,
        val size: Long,
        val chunks: Int,
        val chunkSize: Int,
        val name: String,
        val received: java.util.BitSet = java.util.BitSet()
    )

    private val incoming = ConcurrentHashMap<String, Incoming>()

    fun send(uri: Uri, sendPacket: (String) -> Boolean) = thread(name = "mesh-file-send") {
        var temporaryCopy: File? = null
        try {
            val name = displayName(uri).ifBlank { "shared_file" }
            var sourceUri = uri
            var size = fileSize(uri)
            if (size < 0) {
                temporaryCopy = copyToCache(uri)
                if (temporaryCopy == null) {
                    onStatus("Unable to read the selected file")
                    return@thread
                }
                sourceUri = Uri.fromFile(temporaryCopy)
                size = temporaryCopy.length()
            }
            if (size > MAX_FILE_BYTES) {
                onStatus("File must be smaller than 100 MB")
                return@thread
            }
            val transferId = UUID.randomUUID().toString()
            val chunkCount = ceil(size.toDouble() / CHUNK_BYTES).toInt()
            val encodedName = Base64.encodeToString(name.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            if (!sendPacket("FILE_BEGIN|$transferId|$encodedName|$size|$chunkCount|$CHUNK_BYTES")) {
                onStatus("Connect to a peer before sending a file")
                return@thread
            }
            ctx.contentResolver.openInputStream(sourceUri)?.use { input ->
                val buffer = ByteArray(CHUNK_BYTES)
                var index = 0
                while (index < chunkCount) {
                    var count = 0
                    while (count < buffer.size) {
                        val read = input.read(buffer, count, buffer.size - count)
                        if (read < 0) break
                        count += read
                    }
                    if (count == 0) break
                    val encoded = Base64.encodeToString(buffer.copyOf(count), Base64.NO_WRAP)
                    if (!sendPacket("FILE_PART|$transferId|$index|$encoded")) {
                        onStatus("Connection lost • file transfer stopped at chunk $index")
                        return@thread
                    }
                    index++
                    if (index % 32 == 0 || index == chunkCount) {
                        onStatus("Sending $name • $index/$chunkCount")
                    }
                }
                if (index == chunkCount) {
                    if (sendPacket("FILE_END|$transferId")) onStatus("File sent: $name")
                    else onStatus("Connection lost before file completion")
                } else {
                    onStatus("File send stopped before completion")
                }
            } ?: onStatus("Unable to open selected file")
        } catch (e: Exception) {
            onStatus("File transfer failed: ${e.message ?: "unknown"}")
        } finally {
            temporaryCopy?.delete()
        }
    }

    private fun copyToCache(uri: Uri): File? {
        val temp = File(ctx.cacheDir, "mesh_upload_${UUID.randomUUID()}.tmp")
        return try {
            val input = ctx.contentResolver.openInputStream(uri) ?: return null
            input.use { source ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_FILE_BYTES) {
                            temp.delete()
                            return null
                        }
                        output.write(buffer, 0, count)
                    }
                }
            }
            temp
        } catch (_: Exception) {
            temp.delete()
            null
        }
    }

    fun receive(payload: String) {
        val parts = payload.split("|", limit = 6)
        when (parts.firstOrNull()) {
            "FILE_BEGIN" -> {
                if (parts.size < 6) return
                try {
                    val id = parts[1]
                    val name = String(Base64.decode(parts[2], Base64.DEFAULT), Charsets.UTF_8)
                    val size = parts[3].toLong()
                    val chunks = parts[4].toInt()
                    val chunkSize = parts[5].toInt()
                    val expectedChunks = if (chunkSize > 0)
                        ceil(size.toDouble() / chunkSize).toInt() else -1
                    if (size < 0 || size > MAX_FILE_BYTES || chunks < 0 ||
                        chunkSize !in 1024..CHUNK_BYTES || chunks != expectedChunks) {
                        onStatus("Rejected invalid file transfer")
                        return
                    }
                    val folder = File(ctx.cacheDir, "mesh_incoming").apply { mkdirs() }
                    val file = File(folder, "${id}.part")
                    RandomAccessFile(file, "rw").use { it.setLength(size) }
                    incoming[id] = Incoming(file, size, chunks, chunkSize, File(name).name.ifBlank { "shared_file" })
                    onStatus("Receiving $name • 0/$chunks")
                } catch (_: Exception) {
                    onStatus("Invalid file transfer header")
                }
            }
            "FILE_PART" -> {
                if (parts.size < 4) return
                val transfer = incoming[parts[1]] ?: return
                try {
                    val index = parts[2].toInt()
                    if (index !in 0 until transfer.chunks || transfer.received.get(index)) return
                    val bytes = Base64.decode(parts[3], Base64.DEFAULT)
                    val offset = index.toLong() * transfer.chunkSize
                    val expectedBytes = minOf(transfer.chunkSize.toLong(), transfer.size - offset).toInt()
                    if (offset + bytes.size > transfer.size || bytes.size != expectedBytes) return
                    RandomAccessFile(transfer.file, "rw").use {
                        it.seek(offset)
                        it.write(bytes)
                    }
                    transfer.received.set(index)
                    onStatus("Receiving file • ${transfer.received.cardinality()}/${transfer.chunks}")
                    if (transfer.received.cardinality() == transfer.chunks) finish(parts[1], transfer)
                } catch (_: Exception) {
                    onStatus("A file chunk could not be saved")
                }
            }
            "FILE_END" -> {
                val transfer = incoming[parts.getOrNull(1)] ?: return
                if (transfer.received.cardinality() == transfer.chunks) finish(parts[1], transfer)
                else onStatus("File incomplete • ${transfer.received.cardinality()}/${transfer.chunks} chunks")
            }
        }
    }

    private fun finish(id: String, transfer: Incoming) {
        if (incoming.remove(id) == null) return
        try {
            val outputDir = File(
                ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir,
                "NotHING_Received"
            ).apply { mkdirs() }
            val output = File(outputDir, "${System.currentTimeMillis()}_${transfer.name}")
            if (!transfer.file.renameTo(output)) {
                transfer.file.copyTo(output, overwrite = true)
                transfer.file.delete()
            }
            onStatus("File received: ${output.name}")
            onReceived(output)
        } catch (e: Exception) {
            onStatus("Could not save received file: ${e.message ?: "unknown"}")
        }
    }

    private fun displayName(uri: Uri): String {
        if (uri.scheme == "file") return uri.path?.let { File(it).name } ?: "shared_file"
        var result = ""
        var cursor: Cursor? = null
        try {
            cursor = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor?.moveToFirst() == true) {
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0) result = cursor.getString(column) ?: ""
            }
        } catch (_: Exception) {
        } finally { cursor?.close() }
        return result
    }

    private fun fileSize(uri: Uri): Long {
        if (uri.scheme == "file") return uri.path?.let { File(it).length() } ?: -1L
        return try {
            ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
                ?: -1L
        } catch (_: Exception) { -1L }
    }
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
