package com.localfm.app.vtermux

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun VirtualTermuxHub(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf("term") }
    var sessions by remember { mutableStateOf(VirtualTermuxManager.sessions()) }
    var activeId by remember { mutableStateOf(sessions.lastOrNull()?.id) }
    var input by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var fontSp by remember { mutableFloatStateOf(12f) }
    var status by remember { mutableStateOf("") }
    var envText by remember { mutableStateOf("") }
    var allowExec by remember { mutableStateOf(TermuxMcpBridge.perm().execute) }
    var allowCmd by remember { mutableStateOf(TermuxMcpBridge.allowlist().joinToString(",")) }
    var confirmApk by remember { mutableStateOf<String?>(null) }

    fun refreshSessions() {
        sessions = VirtualTermuxManager.sessions()
        if (activeId == null || sessions.none { it.id == activeId }) {
            activeId = sessions.lastOrNull()?.id
        }
    }

    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

    // stream active session
    DisposableEffect(activeId) {
        val s = activeId?.let { VirtualTermuxManager.get(it) }
        if (s == null) {
            onDispose { }
        } else {
            val listener: (String) -> Unit = { chunk ->
                // Compose state update must be on main; launch
                scope.launch {
                    output = s.snapshot()
                }
            }
            output = s.snapshot()
            s.addListener(listener)
            onDispose { s.removeListener(listener) }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Virtual Termux") },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 540.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.labelSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        "term" to "Terminal",
                        "boot" to "Rootfs",
                        "env" to "ENV",
                        "tools" to "Tools",
                        "mcp" to "Local MCP",
                        "about" to "About"
                    ).forEach { (id, label) ->
                        FilterChip(selected = tab == id, onClick = { tab = id }, label = { Text(label) })
                    }
                }
                when (tab) {
                    "term" -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = {
                                scope.launch {
                                    try {
                                        val s = VirtualTermuxManager.createSession(ctx)
                                        refreshSessions()
                                        activeId = s.id
                                        status = "Opened ${s.title}"
                                    } catch (e: Exception) {
                                        toast(e.message ?: "error")
                                    }
                                }
                            }) { Text("+ Tab") }
                            TextButton(onClick = {
                                scope.launch {
                                    activeId?.let { VirtualTermuxManager.closeSession(it) }
                                    refreshSessions()
                                    output = ""
                                }
                            }) { Text("Đóng tab") }
                            TextButton(onClick = {
                                activeId?.let { VirtualTermuxManager.get(it)?.interrupt() }
                            }) { Text("Ctrl+C") }
                            TextButton(onClick = {
                                scope.launch { VirtualTermuxManager.closeAll(); refreshSessions(); output = "" }
                            }) { Text("Stop all") }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            sessions.forEach { s ->
                                FilterChip(
                                    selected = s.id == activeId,
                                    onClick = { activeId = s.id; output = s.snapshot() },
                                    label = { Text(s.title + if (s.running) "●" else "○") }
                                )
                            }
                        }
                        SelectionContainer {
                            Text(
                                output.ifBlank { "(no output — open a tab)\nRuntime: ${VirtualTermuxManager.runtimeKind(ctx)}" },
                                fontFamily = FontFamily.Monospace,
                                fontSize = fontSp.sp,
                                color = Color(0xFFA5D6A7),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(220.dp)
                                    .background(Color(0xFF1B1B1B))
                                    .padding(8.dp)
                                    .verticalScroll(rememberScrollState())
                            )
                        }
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            label = { Text("Command / stdin") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Row {
                            TextButton(onClick = {
                                val s = activeId?.let { VirtualTermuxManager.get(it) }
                                if (s == null) toast("No session")
                                else {
                                    s.write(input)
                                    input = ""
                                }
                            }) { Text("Run") }
                            TextButton(onClick = { fontSp = (fontSp + 1f).coerceAtMost(20f) }) { Text("A+") }
                            TextButton(onClick = { fontSp = (fontSp - 1f).coerceAtLeast(9f) }) { Text("A-") }
                        }
                    }
                    "boot" -> {
                        Text(RootfsBootstrap.statusLine(ctx), style = MaterialTheme.typography.bodySmall)
                        val spec = RootfsBootstrap.alpineSpecOrNull()
                        Text(
                            if (spec != null) "Alpine ${spec.version} (${spec.arch}) — official CDN + SHA-256"
                            else "ABI ${RootfsBootstrap.deviceArch()} chưa có minirootfs Alpine chính thức trong app",
                            style = MaterialTheme.typography.labelSmall
                        )
                        var prog by remember { mutableStateOf(RootfsBootstrap.Progress("idle")) }
                        TextButton(onClick = {
                            scope.launch {
                                status = "Downloading…"
                                val r = RootfsBootstrap.downloadAndInstall(ctx) { prog = it }
                                r.onSuccess {
                                    status = "Installed: rootfs ${it.absolutePath}"
                                    toast("Rootfs installed")
                                }.onFailure { e ->
                                    status = "Failed: ${e.message}"
                                    toast(status)
                                }
                            }
                        }, enabled = spec != null) { Text("Tải Alpine + verify SHA-256") }
                        TextButton(onClick = {
                            scope.launch {
                                status = "Downloading PRoot…"
                                val r = ProotInstaller.install(ctx) { prog = it }
                                r.onSuccess {
                                    val ver = ProotInstaller.versionOrNull(ctx)
                                    if (ver.isNullOrBlank()) {
                                        status = "Failed: proot installed but --version empty"
                                        toast(status)
                                    } else {
                                        status = "Installed: $ver"
                                        toast(status)
                                    }
                                }.onFailure { e ->
                                    status = "Failed: ${e.message}"
                                    toast(status)
                                }
                            }
                        }) { Text("Tải PRoot Android + SHA-256") }
                        TextButton(onClick = {
                            scope.launch {
                                status = "Self-test…"
                                status = AlpineExec.selfTest(ctx)
                            }
                        }) { Text("Self-test Alpine (cat/uname/id/pwd/apk)") }
                        TextButton(onClick = {
                            scope.launch {
                                status = "Probe runtimes…"
                                val list = RuntimeProbe.probeCommon(ctx)
                                status = list.joinToString("\n") { "${it.name}: ${if (it.ok) "OK" else "NO"} ${it.detail}" }
                            }
                        }) { Text("Probe python/node/npm/git/ssh (thực tế)") }
                        TextButton(onClick = {
                            scope.launch {
                                try {
                                    val (c, o) = AlpineExec.run(ctx, listOf("/sbin/apk", "update"), 180_000)
                                    status = "apk update exit=$c\n" + o.take(1500)
                                } catch (e: Exception) { status = e.message ?: "err" }
                            }
                        }) { Text("apk update (cần mạng)") }
                        var pkg by remember { mutableStateOf("python3") }
                        OutlinedTextField(pkg, { pkg = it }, label = { Text("Gói Alpine") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        TextButton(onClick = {
                            val name = pkg.trim()
                            if (!name.matches(Regex("^[a-zA-Z0-9._+-]+$"))) {
                                toast("Tên gói không hợp lệ")
                            } else {
                                confirmApk = name
                            }
                        }) { Text("apk add (cần xác nhận)") }
                        TextButton(onClick = {
                            scope.launch {
                                try {
                                    val (c, o) = AlpineExec.run(ctx, listOf("/usr/bin/python3", "--version"), 60_000)
                                    status = "python3 --version exit=$c\n" + o
                                } catch (e: Exception) { status = e.message ?: "err" }
                            }
                        }) { Text("python3 --version") }

                        TextButton(onClick = { RootfsBootstrap.paused = !RootfsBootstrap.paused }) {
                            Text(if (RootfsBootstrap.paused) "Tiếp tục tải" else "Tạm dừng")
                        }
                        TextButton(onClick = { RootfsBootstrap.cancelRequested = true }) { Text("Hủy tải") }
                        Text("${prog.phase} ${(prog.percent * 100).toInt()}% ${prog.message}", style = MaterialTheme.typography.labelSmall)
                        TextButton(onClick = {
                            RootfsBootstrap.wipeRootfs(ctx)
                            toast("Đã xóa rootfs")
                        }) { Text("Xóa môi trường rootfs") }
                        Text(
                            "PRoot: đặt binary Android `proot` vào:\n${VirtualTermuxManager.binDir(ctx).absolutePath}/proot\n" +
                                "Không có proot → chỉ dùng Android shell; rootfs vẫn xem được trên đĩa.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    "env" -> {
                        LaunchedEffect(Unit) {
                            envText = VirtualTermuxManager.listEnv(ctx).entries.joinToString("\n") { "${it.key}=${it.value}" }
                        }
                        Text(envText, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        var k by remember { mutableStateOf("") }
                        var v by remember { mutableStateOf("") }
                        OutlinedTextField(k, { k = it }, label = { Text("KEY") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(v, { v = it }, label = { Text("VALUE") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        TextButton(onClick = {
                            VirtualTermuxManager.setEnvVar(k, v)
                            envText = VirtualTermuxManager.listEnv(ctx).entries.joinToString("\n") { "${it.key}=${it.value}" }
                        }) { Text("Set (sessions mới)") }
                        TextButton(onClick = {
                            VirtualTermuxManager.resetEnvOverrides()
                            envText = VirtualTermuxManager.listEnv(ctx).entries.joinToString("\n") { "${it.key}=${it.value}" }
                        }) { Text("Reset overrides") }
                    }
                    "tools" -> {
                        val probe = VirtualTermuxManager.probeTools(ctx)
                        Text("Runtime: ${VirtualTermuxManager.runtimeKind(ctx)}")
                        Text(RootfsBootstrap.statusLine(ctx), style = MaterialTheme.typography.labelSmall)
                        probe.forEach { (name, st) ->
                            Text("$name: $st", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            "Chỉ báo ok: khi chạy thử được. missing/fail = chưa thực thi được.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("Home: ${VirtualTermuxManager.homeDir(ctx).absolutePath}", style = MaterialTheme.typography.labelSmall)
                    }
                    "mcp" -> {
                        Text("Local Termux MCP (on Android) — khác Computer MCP (trên PC)")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Cho phép AI/local execute", Modifier.weight(1f))
                            Switch(checked = allowExec, onCheckedChange = {
                                allowExec = it
                                TermuxMcpBridge.setPerm(TermuxMcpBridge.LocalPerm(execute = it, readFiles = true, writeFiles = false))
                            })
                        }
                        OutlinedTextField(
                            allowCmd, { allowCmd = it },
                            label = { Text("Allowlist (comma)") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(onClick = {
                            TermuxMcpBridge.setAllowlist(allowCmd.split(',').map { it.trim() })
                            toast("Allowlist updated")
                        }) { Text("Lưu allowlist") }
                        TextButton(onClick = {
                            scope.launch {
                                try {
                                    val r = TermuxMcpBridge.terminalGetEnvironment(ctx)
                                    status = r.toString()
                                } catch (e: Exception) {
                                    toast(e.message ?: "err")
                                }
                            }
                        }) { Text("terminal_get_environment") }
                    }
                    "about" -> {
                        Text(
                            "Virtual Termux module runs real OS processes via ProcessBuilder.\n" +
                                "Default: Android Bionic shell (no root).\n" +
                                "Full Debian/Alpine PRoot + apt/apk + system Python/Node requires downloading a trusted rootfs (not auto-installed here).\n" +
                                "Does not claim Termux-parity until rootfs is present.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch { VirtualTermuxManager.closeAll() }
                onDismiss()
            }) { Text("Đóng") }
        }
    )

    val apkName = confirmApk
    if (apkName != null) {
        AlertDialog(
            onDismissRequest = { confirmApk = null },
            title = { Text("Xác nhận apk add") },
            text = { Text("Cài gói Alpine: $apkName ?\n(argv: /sbin/apk add $apkName — không shell)") },
            confirmButton = {
                TextButton(onClick = {
                    confirmApk = null
                    scope.launch {
                        try {
                            val argv = listOf("/sbin/apk", "add", apkName)
                            val (c, o) = AlpineExec.run(ctx, argv, 300_000)
                            status = "apk add exit=$c\n${o.take(1500)}"
                        } catch (e: Exception) {
                            status = "Failed: ${e.message}"
                        }
                    }
                }) { Text("Cài") }
            },
            dismissButton = {
                TextButton(onClick = { confirmApk = null }) { Text("Hủy") }
            }
        )
    }
}
