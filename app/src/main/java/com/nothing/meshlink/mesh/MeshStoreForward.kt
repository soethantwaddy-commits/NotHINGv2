package com.nothing.meshlink.mesh

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

object MeshStoreForward {
    private const val PREFS = "nothing_mesh_queue"
    private const val KEY = "pending"

    fun enqueue(ctx: Context, p: MeshPacket) {
        val list = load(ctx)
        if (list.none { it.msgId == p.msgId }) list.add(p)
        save(ctx, list.takeLast(50))
    }

    fun load(ctx: Context): MutableList<MeshPacket> {
        val out = mutableListOf<MeshPacket>()
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(MeshPacket(
                    msgId = o.getLong("id"),
                    srcId = o.getLong("src"),
                    dstId = o.getLong("dst"),
                    ttl = o.optInt("ttl", 4),
                    type = o.optInt("type", MeshType.TEXT),
                    iv = Base64.decode(o.optString("iv"), Base64.NO_WRAP),
                    payload = Base64.decode(o.optString("pay"), Base64.NO_WRAP)
                ))
            }
        } catch (_: Exception) {}
        return out
    }

    fun remove(ctx: Context, msgId: Long) {
        val list = load(ctx); list.removeAll { it.msgId == msgId }; save(ctx, list)
    }

    private fun save(ctx: Context, list: List<MeshPacket>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.msgId); put("src", p.srcId); put("dst", p.dstId)
                put("ttl", p.ttl); put("type", p.type)
                put("iv", Base64.encodeToString(p.iv, Base64.NO_WRAP))
                put("pay", Base64.encodeToString(p.payload, Base64.NO_WRAP))
            })
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}
