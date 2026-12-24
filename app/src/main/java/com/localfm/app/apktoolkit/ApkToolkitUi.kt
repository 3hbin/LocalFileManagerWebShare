package com.localfm.app.apktoolkit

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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * APK Toolkit UI — only actions backed by real code paths.
 * Not implemented: full AXML edit, resource binary edit, DEX decompile,
 * silent resign/repack success without keystore + apksigner.
 */
@Composable
fun ApkToolkitDialog(apk: File, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf("info") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var info by remember { mutableStateOf<ApkInfo?>(null) }
    var sig by remember { mutableStateOf<ApkSigInfo?>(null) }
    var dex by remember { mutableStateOf<List<DexFileInfo>>(emptyList()) }
    var manifest by remember { mutableStateOf<AxmlLiteParser.Result?>(null) }
    var axml by remember { mutableStateOf<AxmlBinaryParser.ParseResult?>(null) }
    var arsc by remember { mutableStateOf<ArscHeaderReader.Result?>(null) }
    var dexSum by remember { mutableStateOf<List<DexAnalyzer.DexSummary>>(emptyList()) }
    var compareOther by remember { mutableStateOf<String>("") }
    var diff by remember { mutableStateOf<ApkDiff?>(null) }

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                status = "Lỗi: ${e.message}"
                Toast.makeText(ctx, status, Toast.LENGTH_SHORT).show()
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("APK Toolkit") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(apk.name, style = MaterialTheme.typography.titleSmall)
                if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
                RowChips(tab) { tab = it }
                when (tab) {
                    "info" -> {
                        TextButton(onClick = {
                            run {
                                info = withContext(Dispatchers.IO) { ApkInfoReader.read(ctx, apk) }
                                status = if (info?.packageName != null) "Parsed OK" else "Parsed with limits"
                            }
                        }) { Text("Đọc thông tin APK") }
                        info?.let { i ->
                            Text("pkg=${i.packageName}\nver=${i.versionName} (${i.versionCode})\nlabel=${i.label}")
                            Text("minSdk=${i.minSdk} targetSdk=${i.targetSdk} size=${i.sizeBytes}")
                            Text("zip=${i.isValidZip} entries=${i.zipEntries} dex=${i.hasDex} arsc=${i.hasResources} manifest=${i.hasManifest}")
                            i.error?.let { Text("err=$it", color = MaterialTheme.colorScheme.error) }
                            Text("perms: ${i.permissions.take(12).joinToString()}", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    "extract" -> {
                        TextButton(onClick = {
                            run {
                                val dest = File(apk.parentFile, apk.nameWithoutExtension + "_extracted")
                                val n = withContext(Dispatchers.IO) { ApkExtractor.extract(apk, dest) }
                                status = "Extracted $n files → ${dest.absolutePath}"
                            }
                        }) { Text("Giải nén APK (zip)") }
                        Text("Không rebuild. Chỉ giải nén an toàn (chống path traversal).", style = MaterialTheme.typography.labelSmall)
                    }
                    "manifest" -> {
                        TextButton(onClick = {
                            run {
                                axml = withContext(Dispatchers.IO) { AxmlBinaryParser.parseManifest(apk) }
                                status = if (axml?.ok == true) "AXML pool+nodes OK" else "AXML parse issue"
                            }
                        }) { Text("Parse AXML (string pool + nodes)") }
                        TextButton(onClick = {
                            run {
                                arsc = withContext(Dispatchers.IO) { ArscHeaderReader.read(apk) }
                                status = "ARSC header"
                            }
                        }) { Text("Đọc resources.arsc header") }
                        axml?.let { a ->
                            Text("ok=${a.ok} strings=${a.strings.size} events=${a.events.size} err=${a.error}")
                            Text("nodes: " + a.events.take(30).joinToString { "${it.type}:${it.name}" })
                            Text(a.strings.filter { it.length in 2..60 }.take(40).joinToString("\n"), style = MaterialTheme.typography.labelSmall)
                        }
                        arsc?.let { r ->
                            Text("arsc packages=${r.packageCount} size=${r.fileSize} ok=${r.ok} ${r.error ?: ""}")
                            r.packages.forEach { p -> Text("pkg id=${p.id} name=${p.name}") }
                        }
                    }
                    "dex" -> {
                        TextButton(onClick = {
                            run {
                                dexSum = withContext(Dispatchers.IO) { DexAnalyzer.analyzeApk(apk) }
                                status = "${dexSum.size} DEX analyzed"
                            }
                        }) { Text("Phân tích DEX (strings/classes counts)") }
                        dexSum.forEach { d ->
                            Text("${d.name} magic=${d.magic} str=${d.stringCount} type=${d.typeCount} method=${d.methodCount} class=${d.classCount} ok=${d.ok}")
                            Text("classes: " + d.sampleClasses.take(15).joinToString(), style = MaterialTheme.typography.labelSmall)
                        }
                        Text(
                            "Chỉ đếm string/class trong DEX.\n" +
                                "Không mở / không sửa mã smali.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    "sig" -> {
                        TextButton(onClick = {
                            run {
                                sig = withContext(Dispatchers.IO) { ApkSignature.inspect(ctx, apk) }
                                status = "Signature inspect"
                            }
                        }) { Text("Kiểm tra chữ ký (PackageManager)") }
                        sig?.let { s ->
                            Text("has=${s.hasSigningInfo} scheme=${s.schemeSummary}")
                            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            s.certDigests.forEach { Text(it, style = MaterialTheme.typography.labelSmall) }
                        }
                        Text(
                            "Ký lại APK cần keystore + apksigner trên máy build — không có nút 'ký thành công' giả.",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    "compare" -> {
                        Text("So sánh với APK khác (đường dẫn đầy đủ):")
                        androidx.compose.material3.OutlinedTextField(
                            value = compareOther,
                            onValueChange = { compareOther = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(onClick = {
                            run {
                                val other = File(compareOther.trim())
                                require(other.isFile) { "File không tồn tại" }
                                diff = withContext(Dispatchers.IO) { ApkCompare.compare(apk, other) }
                                status = "Compared"
                            }
                        }) { Text("So sánh SHA-256 entry") }
                        diff?.let { d ->
                            Text("shaA=${d.sha256A.take(16)}…\nshaB=${d.sha256B.take(16)}…")
                            Text("same=${d.same} onlyA=${d.onlyInA.size} onlyB=${d.onlyInB.size} changed=${d.changed.size}")
                            if (d.changed.isNotEmpty()) Text("changed: ${d.changed.take(20).joinToString()}")
                        }
                    }
                    "limits" -> {
                        Text(
                            "Chưa hỗ trợ trong bản này:\n" +
                                "• Sửa AXML/resources.arsc có cấu trúc\n" +
                                "• Sửa icon/strings và export APK hợp lệ\n" +
                                "• Repack + zipalign + apksigner\n" +
                                "• Decompile/recompile smali\n\n" +
                                "Các tab khác là thao tác đọc/giải nén/so sánh thật.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (!busy) onDismiss() }) { Text("Đóng") }
        }
    )
}

@Composable
private fun RowChips(tab: String, onSelect: (String) -> Unit) {
    val row1 = listOf("info" to "Info", "extract" to "Extract", "manifest" to "Manifest", "dex" to "DEX")
    val row2 = listOf("sig" to "Sign", "compare" to "Diff", "limits" to "Limits")
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            row1.forEach { (id, label) ->
                FilterChip(selected = tab == id, onClick = { onSelect(id) }, label = { Text(label) })
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            row2.forEach { (id, label) ->
                FilterChip(selected = tab == id, onClick = { onSelect(id) }, label = { Text(label) })
            }
        }
        Text(
            "Vuốt ngang nếu thiếu tab · Tab hiện tại: ${tab.uppercase()}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
