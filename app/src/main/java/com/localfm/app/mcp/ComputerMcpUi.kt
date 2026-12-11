package com.localfm.app.mcp

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun ComputerMcpHub(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf("dash") }
    var servers by remember { mutableStateOf(McpServerRepository.list(ctx)) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var tools by remember { mutableStateOf<List<McpToolInfo>>(emptyList()) }
    var logs by remember { mutableStateOf(McpActivityLogger.all(ctx)) }
    var nameIn by remember { mutableStateOf("PC") }
    var urlIn by remember { mutableStateOf("http://192.168.1.1:8765") }
    var tokenIn by remember { mutableStateOf("") }
    var useToken by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf(McpConnectionManager.activeServerId()) }
    var perm by remember { mutableStateOf(McpPermissionSet()) }
    var pathIn by remember { mutableStateOf("") }
    var toolResult by remember { mutableStateOf("") }
    var confirmTool by remember { mutableStateOf<Pair<String, JSONObject>?>(null) }

    fun refresh() {
        servers = McpServerRepository.list(ctx)
        logs = McpActivityLogger.all(ctx)
        selectedId = McpConnectionManager.activeServerId()
        selectedId?.let { perm = McpServerRepository.perms(ctx, it) }
    }

    // Tự kết nối lại server đã lưu khi mở màn MCP (PC vẫn phải chạy server).
    LaunchedEffect(Unit) {
        status = "Đang kết nối lại..."
        val ok = McpConnectionManager.reconnectLast(ctx)
        status = if (ok) "Đã kết nối lại" else "Chưa kết nối (bật server PC rồi bấm Kết nối)"
        refresh()
        selectedId = McpConnectionManager.activeServerId()
    }

    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                status = "Lỗi: ${e.message}"
                toast(status)
            } finally {
                busy = false
                refresh()
            }
        }
    }

    fun callTool(name: String, args: JSONObject, needsConfirm: Boolean) {
        if (needsConfirm) {
            confirmTool = name to args
            return
        }
        run {
            val id = McpConnectionManager.activeServerId() ?: error("Chưa kết nối")
            val p = McpServerRepository.perms(ctx, id)
            if (!p.allowsTool(name)) error("Không có quyền tool: $name")
            val client = McpConnectionManager.withClient()
            val r = client.callTool(name, args)
            toolResult = r.toString(2)
            McpActivityLogger.add(
                ctx,
                McpLogEntry(System.currentTimeMillis(), id, name, args.toString().take(120), true, confirmed = false)
            )
            status = "OK $name"
            tab = "tools"
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Computer MCP") },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    listOf(
                        "dash" to "Dashboard",
                        "srv" to "Servers",
                        "tools" to "Tools",
                        "perm" to "Quyền",
                        "log" to "Log"
                    ).forEach { (id, label) ->
                        FilterChip(selected = tab == id, onClick = { tab = id; refresh() }, label = { Text(label) })
                    }
                }
                when (tab) {
                    "dash" -> {
                        val active = selectedId
                        Text(
                            if (active != null) "Đã kết nối: $active"
                            else "Chưa kết nối MCP Server",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            "Client JSON-RPC → POST /mcp. Server: computer-mcp-server/server.py trên PC.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = {
                            run {
                                status = "Đang quét LAN…"
                                val found = ComputerMcpClient.scanLan()
                                if (found.isEmpty()) {
                                    status = "Không thấy server (UDP 39200). Chạy server.py trên PC."
                                } else {
                                    found.forEach { disc ->
                                        // require user confirmation before save as trusted — still save as untrusted config
                                        val existing = McpServerRepository.list(ctx).any { it.baseUrl == disc.baseUrl }
                                        if (!existing) {
                                            McpServerRepository.upsert(ctx, disc.copy(id = McpServerRepository.newId()))
                                        }
                                    }
                                    status = "Phát hiện ${found.size} server — xác nhận rồi mới Connect"
                                    tab = "srv"
                                }
                            }
                        }) { Text("Quét LAN UDP (không tự kết nối)") }
                        TextButton(onClick = {
                            run {
                                status = "Đang quét DNS-SD…"
                                val found = McpNsdDiscovery.discover(ctx)
                                if (found.isEmpty()) {
                                    status = "Không thấy _lfm-mcp._tcp (NSD). Server cần publish DNS-SD."
                                } else {
                                    found.forEach { disc ->
                                        val existing = McpServerRepository.list(ctx).any { it.baseUrl == disc.baseUrl }
                                        if (!existing) McpServerRepository.upsert(ctx, disc)
                                    }
                                    status = "NSD: ${found.size} server (chưa kết nối)"
                                }
                            }
                        }) { Text("Quét DNS-SD (_lfm-mcp._tcp)") }
                        TextButton(onClick = {
                            run {
                                McpConnectionManager.disconnect(ctx)
                                tools = emptyList()
                                status = "Đã ngắt"
                            }
                        }) { Text("Ngắt kết nối") }
                    }
                    "srv" -> {
                        OutlinedTextField(nameIn, { nameIn = it }, label = { Text("Tên") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(urlIn, { urlIn = it }, label = { Text("URL (http://IP:8765)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Dùng token", Modifier.weight(1f))
                            Switch(checked = useToken, onCheckedChange = { useToken = it })
                        }
                        if (useToken) {
                            OutlinedTextField(
                                tokenIn, { tokenIn = it },
                                label = { Text("Token (không ghi log)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        TextButton(onClick = {
                            val id = McpServerRepository.newId()
                            val cfg = McpServerConfig(
                                id = id,
                                name = nameIn.ifBlank { "PC" },
                                baseUrl = urlIn.trim(),
                                useToken = useToken,
                                tokenStored = useToken && tokenIn.isNotBlank(),
                                kind = if (urlIn.contains("127.") || urlIn.contains("192.168.") || urlIn.contains("10.")) "lan" else "internet"
                            )
                            McpServerRepository.upsert(ctx, cfg)
                            if (useToken) McpServerRepository.setToken(ctx, id, tokenIn)
                            // default safe perms already
                            refresh()
                            status = "Đã lưu cấu hình"
                        }) { Text("Thêm server") }
                        servers.forEach { s ->
                            Column(Modifier.fillMaxWidth()) {
                                Text("${s.name} · ${s.baseUrl}", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "latency=${s.lastLatencyMs}ms online=${s.online} ${s.lastError ?: ""}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                                Row {
                                    TextButton(onClick = {
                                        run {
                                            McpConnectionManager.connect(ctx, s)
                                            tools = McpConnectionManager.withClient().listTools()
                                            status = "Connected · tools=${tools.size} · ${s.lastLatencyMs}ms"
                                            selectedId = s.id
                                            perm = McpServerRepository.perms(ctx, s.id)
                                        }
                                    }) { Text("Kết nối") }
                                    TextButton(onClick = {
                                        run {
                                            val c = ComputerMcpClient(
                                                s.baseUrl,
                                                if (s.useToken) McpServerRepository.getToken(ctx, s.id) else null
                                            )
                                            val (ok, ms) = c.health()
                                            McpServerRepository.upsert(
                                                ctx,
                                                s.copy(online = ok, lastLatencyMs = ms, lastOkAt = System.currentTimeMillis(), lastError = if (ok) null else "offline")
                                            )
                                            status = if (ok) "Ping OK ${ms}ms" else "Ping FAIL ${ms}ms"
                                        }
                                    }) { Text("Ping") }
                                    TextButton(onClick = {
                                        McpServerRepository.delete(ctx, s.id)
                                        refresh()
                                    }) { Text("Xóa") }
                                }
                            }
                        }
                    }
                    "tools" -> {
                        if (selectedId == null && McpConnectionManager.activeServerId() == null) {
                            Text(
                                "Chưa kết nối server.\nVào tab Servers → Kết nối, rồi quay lại Tools.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        OutlinedTextField(pathIn, { pathIn = it }, label = { Text("Path trên PC (allowed root)") }, modifier = Modifier.fillMaxWidth())
                        TextButton(onClick = {
                            callTool("server_info", JSONObject(), false)
                        }) { Text("server_info") }
                        TextButton(onClick = {
                            callTool("fs_list", JSONObject().put("path", pathIn.ifBlank { "." }), false)
                        }) { Text("fs_list") }
                        TextButton(onClick = {
                            callTool("fs_stat", JSONObject().put("path", pathIn), false)
                        }) { Text("fs_stat") }
                        TextButton(onClick = {
                            callTool("fs_read", JSONObject().put("path", pathIn).put("length", 8000), false)
                        }) { Text("fs_read (chunk)") }
                        TextButton(onClick = {
                            callTool("fs_delete", JSONObject().put("path", pathIn).put("confirm", true), true)
                        }) { Text("fs_delete (xác nhận)") }
                        TextButton(onClick = {
                            callTool(
                                "terminal_run",
                                JSONObject()
                                    .put("argv", org.json.JSONArray(listOf("echo", "hello-mcp")))
                                    .put("confirm", true),
                                true
                            )
                        }) { Text("terminal_run echo (xác nhận + allowlist)") }
                        Text("Tools từ server: ${tools.joinToString { it.name }}", style = MaterialTheme.typography.labelSmall)
                        if (toolResult.isNotBlank()) {
                            Text(toolResult, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    "perm" -> {
                        val id = selectedId
                        if (id == null) Text("Kết nối server trước")
                        else {
                            Text("Quyền cho server $id (mặc định an toàn)", style = MaterialTheme.typography.titleSmall)
                            McpPermRow("File Read", perm.fileRead) {
                                val p = perm.copy(fileRead = it)
                                perm = p
                                McpServerRepository.setPerms(ctx, id, p)
                            }
                            McpPermRow("File Search", perm.fileSearch) {
                                val p = perm.copy(fileSearch = it)
                                perm = p
                                McpServerRepository.setPerms(ctx, id, p)
                            }
                            McpPermRow("File Create", perm.fileCreate) {
                                val p = perm.copy(fileCreate = it)
                                perm = p
                                McpServerRepository.setPerms(ctx, id, p)
                            }
                            McpPermRow("File Edit", perm.fileEdit) {
                                val p = perm.copy(fileEdit = it)
                                perm = p
                                McpServerRepository.setPerms(ctx, id, p)
                            }
                            McpPermRow("File Delete", perm.fileDelete) {
                                val p = perm.copy(fileDelete = it)
                                perm = p
                                McpServerRepository.setPerms(ctx, id, p)
                            }
                            McpPermRow("Terminal", perm.terminal) {
                                val p = perm.copy(terminal = it)
                                perm = p
                                McpServerRepository.setPerms(ctx, id, p)
                            }
                            McpPermRow("Screenshot/Control", perm.screenshot) {
                                val p = perm.copy(screenshot = it)
                                perm = p
                                McpServerRepository.setPerms(ctx, id, p)
                            }
                        }
                    }
                    "log" -> {
                        TextButton(onClick = { McpActivityLogger.clear(ctx); refresh() }) { Text("Xóa log") }
                        logs.take(50).forEach { e ->
                            Text(
                                "${java.text.SimpleDateFormat("HH:mm:ss").format(java.util.Date(e.time))} " +
                                    "${e.tool} ok=${e.ok} conf=${e.confirmed} ${e.detail}",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (!busy) onDismiss() }) { Text("Đóng") }
        }
    )

    val pending = confirmTool
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { confirmTool = null },
            title = { Text("Xác nhận thao tác MCP") },
            text = {
                Text("Tool: ${pending.first}\nArgs: ${pending.second}")
            },
            confirmButton = {
                TextButton(onClick = {
                    val (n, a) = pending
                    confirmTool = null
                    run {
                        val id = McpConnectionManager.activeServerId() ?: error("Chưa kết nối")
                        val p = McpServerRepository.perms(ctx, id)
                        if (!p.allowsTool(n)) error("Không có quyền: $n")
                        val r = McpConnectionManager.withClient().callTool(n, a)
                        toolResult = r.toString(2)
                        McpActivityLogger.add(
                            ctx,
                            McpLogEntry(System.currentTimeMillis(), id, n, a.toString().take(120), true, confirmed = true)
                        )
                        status = "Confirmed OK $n"
                        tab = "tools"
                    }
                }) { Text("Xác nhận") }
            },
            dismissButton = {
                TextButton(onClick = { confirmTool = null }) { Text("Hủy") }
            }
        )
    }
}

@Composable
private fun McpPermRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
