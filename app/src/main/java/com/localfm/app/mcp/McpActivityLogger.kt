package com.localfm.app.mcp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object McpActivityLogger {
    private const val P = "mcp_activity_log"
    private const val KEY = "entries"
    private const val MAX = 300

    fun add(ctx: Context, e: McpLogEntry) {
        val list = all(ctx).toMutableList()
        list.add(0, e)
        while (list.size > MAX) list.removeAt(list.lastIndex)
        save(ctx, list)
    }

    fun all(ctx: Context): List<McpLogEntry> {
        val raw = ctx.getSharedPreferences(P, 0).getString(KEY, "[]") ?: "[]"
        val arr = JSONArray(raw)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            McpLogEntry(
                time = o.getLong("time"),
                serverId = o.optString("serverId"),
                tool = o.optString("tool"),
                detail = o.optString("detail"),
                ok = o.optBoolean("ok"),
                confirmed = o.optBoolean("confirmed")
            )
        }
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(P, 0).edit().putString(KEY, "[]").apply()
    }

    private fun save(ctx: Context, list: List<McpLogEntry>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("time", it.time)
                    .put("serverId", it.serverId)
                    .put("tool", it.tool)
                    .put("detail", it.detail.take(200))
                    .put("ok", it.ok)
                    .put("confirmed", it.confirmed)
            )
        }
        ctx.getSharedPreferences(P, 0).edit().putString(KEY, arr.toString()).apply()
    }
}
