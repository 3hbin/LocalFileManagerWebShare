package com.localfm.app.vtermux

import android.content.Context
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local (on-device) terminal tools for AI/MCP-style callers.
 * Distinct from Computer MCP tools that run on a PC server.
 */
object TermuxMcpBridge {
    data class LocalPerm(
        val execute: Boolean = false,
        val readFiles: Boolean = true,
        val writeFiles: Boolean = false
    )

    private var perm = LocalPerm()
    private val allow = ConcurrentHashMap.newKeySet<String>().apply {
        addAll(listOf("echo", "pwd", "ls", "date", "uname", "id", "whoami", "cat", "clear"))
    }

    fun setPerm(p: LocalPerm) {
        perm = p
    }

    fun perm(): LocalPerm = perm

    fun setAllowlist(commands: Collection<String>) {
        allow.clear()
        allow.addAll(commands.map { it.trim() }.filter { it.isNotEmpty() })
    }

    fun allowlist(): Set<String> = allow.toSet()

    suspend fun terminalListSessions(): JSONArray = withContext(Dispatchers.Default) {
        val arr = JSONArray()
        VirtualTermuxManager.sessions().forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("running", s.running)
                    .put("lastExit", s.lastExitCode)
            )
        }
        arr
    }

    suspend fun terminalCreateSession(ctx: Context, title: String?): JSONObject {
        if (!perm.execute) error("Local terminal execute permission denied")
        val s = VirtualTermuxManager.createSession(ctx, title)
        return JSONObject().put("id", s.id).put("title", s.title)
    }

    suspend fun terminalCloseSession(id: String): JSONObject {
        VirtualTermuxManager.closeSession(id)
        return JSONObject().put("ok", true)
    }

    suspend fun terminalReadOutput(id: String): JSONObject {
        val s = VirtualTermuxManager.get(id) ?: error("No session")
        return JSONObject().put("id", id).put("output", s.snapshot().takeLast(50_000))
    }

    suspend fun terminalCancel(id: String): JSONObject {
        VirtualTermuxManager.get(id)?.interrupt()
        return JSONObject().put("ok", true)
    }

    suspend fun terminalExecute(ctx: Context, sessionId: String?, commandLine: String, confirmed: Boolean): JSONObject {
        if (!perm.execute) error("Local terminal execute permission denied")
        val cmd = commandLine.trim()
        if (cmd.isEmpty()) error("Empty command")
        val head = cmd.split(Regex("\\s+")).firstOrNull().orEmpty()
        if (head !in allow) error("Command not in local allowlist: $head")
        // destructive-ish verbs need confirm
        val sensitive = listOf("rm", "mv", "chmod", "dd", "mkfs", "reboot", "su")
        if (sensitive.any { cmd.startsWith(it) } && !confirmed) error("confirm required")
        val session = if (sessionId != null) {
            VirtualTermuxManager.get(sessionId) ?: error("No session")
        } else {
            VirtualTermuxManager.sessions().lastOrNull()
                ?: VirtualTermuxManager.createSession(ctx, "mcp")
        }
        session.write(cmd)
        return JSONObject().put("sessionId", session.id).put("accepted", true)
    }

    fun terminalGetEnvironment(ctx: Context): JSONObject {
        val o = JSONObject()
        VirtualTermuxManager.listEnv(ctx).forEach { (k, v) -> o.put(k, v) }
        o.put("runtime", VirtualTermuxManager.runtimeKind(ctx))
        o.put("tools", JSONObject(VirtualTermuxManager.probeTools(ctx)))
        return o
    }
}
