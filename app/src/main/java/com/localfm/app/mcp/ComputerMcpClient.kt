package com.localfm.app.mcp

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * MCP-compatible JSON-RPC 2.0 client over HTTP POST /mcp
 * Matches computer-mcp-server/server.py
 */
/** JSON-RPC error with optional structured data (e.g. confirm_token). */
class McpRpcException(
    message: String,
    val code: Int = -32000,
    val data: JSONObject? = null
) : Exception(message) {
    fun confirmToken(): String? = data?.optString("confirm_token")?.takeIf { it.isNotBlank() }
    fun ttl(): Int = data?.optInt("ttl", 90) ?: 90
}

class ComputerMcpClient(
    private val baseUrl: String,
    private val token: String? = null,
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 30_000
) {
    private val nextId = AtomicInteger(1)

    private fun endpoint(): String {
        val b = baseUrl.trim().trimEnd('/')
        return if (b.endsWith("/mcp")) b else "$b/mcp"
    }

    suspend fun health(): Pair<Boolean, Long> = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val healthUrl = baseUrl.trim().trimEnd('/').removeSuffix("/mcp") + "/health"
        try {
            val c = (URL(healthUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                requestMethod = "GET"
            }
            val code = c.responseCode
            c.disconnect()
            (code in 200..299) to (System.currentTimeMillis() - t0)
        } catch (_: Exception) {
            false to (System.currentTimeMillis() - t0)
        }
    }

    suspend fun initialize(): JSONObject = rpc("initialize", JSONObject()
        .put("protocolVersion", "2024-11-05")
        .put("capabilities", JSONObject())
        .put("clientInfo", JSONObject().put("name", "LocalFileManagerWebShare").put("version", "1.0"))
    )

    suspend fun listTools(): List<McpToolInfo> {
        val r = rpc("tools/list", JSONObject())
        val tools = r.optJSONArray("tools") ?: JSONArray()
        return (0 until tools.length()).map {
            val o = tools.getJSONObject(it)
            McpToolInfo(o.optString("name"), o.optString("description"))
        }
    }

    suspend fun callTool(name: String, arguments: JSONObject): JSONObject {
        val r = rpc(
            "tools/call",
            JSONObject().put("name", name).put("arguments", arguments)
        )
        // unwrap text content if present
        val content = r.optJSONArray("content")
        if (content != null && content.length() > 0) {
            val text = content.getJSONObject(0).optString("text")
            if (text.isNotBlank()) {
                return try {
                    JSONObject(text)
                } catch (_: Exception) {
                    JSONObject().put("text", text)
                }
            }
        }
        return r
    }

    private suspend fun rpc(method: String, params: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val id = nextId.getAndIncrement()
        val body = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", method)
            .put("params", params)
            .toString()
        val c = (URL(endpoint()).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val tok = token?.trim().orEmpty()
            if (tok.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $tok")
                setRequestProperty("X-MCP-Token", tok)
            }
        }
        try {
            OutputStreamWriter(c.outputStream, StandardCharsets.UTF_8).use { it.write(body) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.let { BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).readText() }.orEmpty()
            if (code == 401) error("Unauthorized (token)")
            if (code !in 200..299) error("HTTP $code: ${text.take(200)}")
            val resp = JSONObject(text)
            if (resp.has("error")) {
                val err = resp.getJSONObject("error")
                val data = err.optJSONObject("data")
                throw McpRpcException(
                    err.optString("message", "RPC error"),
                    err.optInt("code", -32000),
                    data
                )
            }
            resp.optJSONObject("result") ?: JSONObject()
        } finally {
            c.disconnect()
        }
    }

    companion object {
        /**
         * LAN discovery: UDP broadcast probe. Server replies on DISCOVERY_PORT.
         * Does NOT auto-connect; caller must confirm.
         */
        suspend fun scanLan(timeoutMs: Int = 2500, maxResults: Int = 20): List<McpServerConfig> =
            withContext(Dispatchers.IO) {
                val found = linkedMapOf<String, McpServerConfig>()
                val sock = DatagramSocket()
                try {
                    sock.broadcast = true
                    sock.soTimeout = timeoutMs
                    val probe = "LFM_MCP_PROBE".toByteArray(StandardCharsets.UTF_8)
                    val packet = DatagramPacket(
                        probe, probe.size,
                        InetAddress.getByName("255.255.255.255"), 39200
                    )
                    sock.send(packet)
                    val buf = ByteArray(512)
                    val deadline = System.currentTimeMillis() + timeoutMs
                    while (System.currentTimeMillis() < deadline && found.size < maxResults) {
                        try {
                            val resp = DatagramPacket(buf, buf.size)
                            sock.receive(resp)
                            val text = String(resp.data, 0, resp.length, StandardCharsets.UTF_8)
                            val o = JSONObject(text)
                            if (!o.optBoolean("mcp", false)) continue
                            val ip = resp.address.hostAddress ?: continue
                            val port = o.optInt("port", 8765)
                            val name = o.optString("name", ip)
                            val id = "scan-$ip-$port"
                            found[id] = McpServerConfig(
                                id = id,
                                name = name,
                                baseUrl = "http://$ip:$port",
                                kind = "lan",
                                online = true
                            )
                        } catch (_: Exception) {
                            break
                        }
                    }
                } finally {
                    sock.close()
                }
                found.values.toList()
            }
    }
}
