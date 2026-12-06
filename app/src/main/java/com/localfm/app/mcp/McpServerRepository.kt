package com.localfm.app.mcp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object McpServerRepository {
    private const val P = "mcp_servers_v1"
    private const val KEY = "servers"
    private const val PERM = "perms"
    private const val TOKEN_P = "mcp_tokens_v1"

    fun list(ctx: Context): List<McpServerConfig> {
        val raw = ctx.getSharedPreferences(P, 0).getString(KEY, "[]") ?: "[]"
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { McpServerConfig.fromJson(arr.getJSONObject(it)) }
    }

    fun saveAll(ctx: Context, list: List<McpServerConfig>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        ctx.getSharedPreferences(P, 0).edit().putString(KEY, arr.toString()).apply()
    }

    fun upsert(ctx: Context, cfg: McpServerConfig) {
        val list = list(ctx).toMutableList()
        val i = list.indexOfFirst { it.id == cfg.id }
        if (i >= 0) list[i] = cfg else list.add(cfg)
        saveAll(ctx, list)
    }

    fun delete(ctx: Context, id: String) {
        saveAll(ctx, list(ctx).filter { it.id != id })
        ctx.getSharedPreferences(TOKEN_P, 0).edit().remove(id).apply()
        val perms = loadAllPerms(ctx)
        perms.remove(id)
        saveAllPerms(ctx, perms)
    }

    fun newId() = UUID.randomUUID().toString()

    /** Token stored in private prefs (not logged). Not hardware-backed encryption but not plaintext in server JSON list. */
    fun setToken(ctx: Context, serverId: String, token: String?) {
        val e = ctx.getSharedPreferences(TOKEN_P, 0).edit()
        if (token.isNullOrBlank()) e.remove(serverId) else e.putString(serverId, token)
        e.apply()
    }

    fun getToken(ctx: Context, serverId: String): String? =
        ctx.getSharedPreferences(TOKEN_P, 0).getString(serverId, null)

    fun perms(ctx: Context, serverId: String): McpPermissionSet =
        loadAllPerms(ctx)[serverId] ?: McpPermissionSet()

    fun setPerms(ctx: Context, serverId: String, set: McpPermissionSet) {
        val m = loadAllPerms(ctx)
        m[serverId] = set
        saveAllPerms(ctx, m)
    }

    private fun loadAllPerms(ctx: Context): MutableMap<String, McpPermissionSet> {
        val raw = ctx.getSharedPreferences(P, 0).getString(PERM, "{}") ?: "{}"
        val o = JSONObject(raw)
        val m = mutableMapOf<String, McpPermissionSet>()
        o.keys().forEach { k -> m[k] = McpPermissionSet.fromJson(o.getJSONObject(k)) }
        return m
    }

    private fun saveAllPerms(ctx: Context, m: Map<String, McpPermissionSet>) {
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k, v.toJson()) }
        ctx.getSharedPreferences(P, 0).edit().putString(PERM, o.toString()).apply()
    }
}
