package com.localfm.app.mcp

import org.json.JSONArray
import org.json.JSONObject

data class McpServerConfig(
    val id: String,
    val name: String,
    val baseUrl: String, // e.g. http://192.168.1.10:8765
    val useToken: Boolean = false,
    val tokenStored: Boolean = false, // token kept separately in secure prefs
    val kind: String = "lan", // lan | internet
    val lastOkAt: Long = 0L,
    val lastLatencyMs: Long = -1L,
    val lastError: String? = null,
    val online: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("baseUrl", baseUrl)
        .put("useToken", useToken)
        .put("tokenStored", tokenStored)
        .put("kind", kind)
        .put("lastOkAt", lastOkAt)
        .put("lastLatencyMs", lastLatencyMs)
        .put("lastError", lastError)
        .put("online", online)

    companion object {
        fun fromJson(o: JSONObject) = McpServerConfig(
            id = o.getString("id"),
            name = o.optString("name"),
            baseUrl = o.getString("baseUrl"),
            useToken = o.optBoolean("useToken"),
            tokenStored = o.optBoolean("tokenStored"),
            kind = o.optString("kind", "lan"),
            lastOkAt = o.optLong("lastOkAt"),
            lastLatencyMs = o.optLong("lastLatencyMs", -1),
            lastError = o.optString("lastError", null),
            online = o.optBoolean("online")
        )
    }
}

data class McpToolInfo(val name: String, val description: String)

data class McpLogEntry(
    val time: Long,
    val serverId: String,
    val tool: String,
    val detail: String,
    val ok: Boolean,
    val confirmed: Boolean
)

/** Per-server tool permissions — default safest. */
data class McpPermissionSet(
    val fileRead: Boolean = true,
    val fileSearch: Boolean = true,
    val fileCreate: Boolean = false,
    val fileEdit: Boolean = false,
    val fileDelete: Boolean = false,
    val projectAccess: Boolean = false,
    val terminal: Boolean = false,
    val screenshot: Boolean = false,
    val inputControl: Boolean = false
) {
    fun allowsTool(tool: String): Boolean = when (tool) {
        "fs_list", "fs_stat", "fs_read", "server_info" -> fileRead
        "fs_search" -> fileSearch
        "fs_mkdir" -> fileCreate
        "fs_write", "fs_rename", "fs_copy" -> fileEdit || fileCreate
        "fs_delete" -> fileDelete
        "terminal_run" -> terminal
        "screen_info" -> screenshot
        else -> false
    }

    fun toJson(): JSONObject = JSONObject()
        .put("fileRead", fileRead).put("fileSearch", fileSearch)
        .put("fileCreate", fileCreate).put("fileEdit", fileEdit)
        .put("fileDelete", fileDelete).put("projectAccess", projectAccess)
        .put("terminal", terminal).put("screenshot", screenshot)
        .put("inputControl", inputControl)

    companion object {
        fun fromJson(o: JSONObject?) = if (o == null) McpPermissionSet() else McpPermissionSet(
            fileRead = o.optBoolean("fileRead", true),
            fileSearch = o.optBoolean("fileSearch", true),
            fileCreate = o.optBoolean("fileCreate", false),
            fileEdit = o.optBoolean("fileEdit", false),
            fileDelete = o.optBoolean("fileDelete", false),
            projectAccess = o.optBoolean("projectAccess", false),
            terminal = o.optBoolean("terminal", false),
            screenshot = o.optBoolean("screenshot", false),
            inputControl = o.optBoolean("inputControl", false)
        )
    }
}
