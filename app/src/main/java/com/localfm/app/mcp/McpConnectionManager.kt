package com.localfm.app.mcp

import android.content.Context
import com.localfm.app.NetworkUtils
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object McpConnectionManager {
    private val mutex = Mutex()
    @Volatile private var activeId: String? = null
    @Volatile private var client: ComputerMcpClient? = null

    fun activeServerId(): String? = activeId

    suspend fun connect(ctx: Context, cfg: McpServerConfig): ComputerMcpClient = mutex.withLock {
        val token = if (cfg.useToken) McpServerRepository.getToken(ctx, cfg.id) else null
        val privateLan = NetworkUtils.isPrivateHttpUrl(cfg.baseUrl)
        val tok = token?.trim().orEmpty()
        if (!privateLan && tok.length < 16) {
            error("Non-LAN URL requires a strong token (min 16 characters)")
        }
        val c = ComputerMcpClient(cfg.baseUrl, token)
        val (ok, ms) = c.health()
        if (!ok) error("Server offline or unreachable (${ms}ms)")
        c.initialize()
        activeId = cfg.id
        client = c
        McpServerRepository.upsert(
            ctx,
            cfg.copy(online = true, lastOkAt = System.currentTimeMillis(), lastLatencyMs = ms, lastError = null)
        )
        c
    }

    suspend fun disconnect(ctx: Context) = mutex.withLock {
        val id = activeId
        activeId = null
        client = null
        if (id != null) {
            val cfg = McpServerRepository.list(ctx).find { it.id == id }
            if (cfg != null) McpServerRepository.upsert(ctx, cfg.copy(online = false))
        }
    }

    fun clientOrNull(): ComputerMcpClient? = client

    suspend fun withClient(): ComputerMcpClient =
        client ?: error("Not connected")
}
