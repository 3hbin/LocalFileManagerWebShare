package com.localfm.app.vtermux

import android.content.Context

/**
 * Probe tools inside Alpine/PRoot if available. Reports actual command results —
 * never claims Node/Git/SSH installed without a successful version check.
 */
object RuntimeProbe {
    data class ToolStatus(val name: String, val path: String, val ok: Boolean, val detail: String)

    suspend fun probeCommon(ctx: Context): List<ToolStatus> {
        val tools = listOf(
            "python3" to listOf("/usr/bin/python3", "--version"),
            "node" to listOf("/usr/bin/node", "--version"),
            "npm" to listOf("/usr/bin/npm", "--version"),
            "git" to listOf("/usr/bin/git", "--version"),
            "ssh" to listOf("/usr/bin/ssh", "-V")
        )
        return tools.map { (name, argv) ->
            try {
                val (code, out) = AlpineExec.run(ctx, argv, 30_000)
                ToolStatus(name, argv[0], code == 0, out.take(200).ifBlank { "exit=$code" })
            } catch (e: Exception) {
                ToolStatus(name, argv[0], false, e.message ?: "not available")
            }
        }
    }
}
