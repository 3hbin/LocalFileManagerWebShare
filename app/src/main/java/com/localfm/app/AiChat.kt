package com.localfm.app

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.item
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// ---------------- Nhà cung cấp ----------------

data class AiProvider(val id: String, val name: String, val baseUrl: String, val anthropic: Boolean)

val AI_PROVIDERS = listOf(
    AiProvider("openai", "OpenAI", "https://api.openai.com/v1", false),
    AiProvider("anthropic", "Claude (Anthropic)", "https://api.anthropic.com/v1", true),
    AiProvider("gemini", "Gemini (Google)", "https://generativelanguage.googleapis.com/v1beta/openai", false),
    AiProvider("deepseek", "DeepSeek", "https://api.deepseek.com/v1", false),
    AiProvider("grok", "Grok (xAI)", "https://api.x.ai/v1", false)
)

fun providerById(id: String): AiProvider = AI_PROVIDERS.firstOrNull { it.id == id } ?: AI_PROVIDERS[0]

// ---------------- Lưu cấu hình (API key mã hoá) ----------------

object AiPrefs {
    private fun prefs(ctx: Context) = run {
        val master = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            ctx, "ai_secure", master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun key(ctx: Context, providerId: String): String = prefs(ctx).getString("key_$providerId", "") ?: ""
    fun setKey(ctx: Context, providerId: String, value: String) =
        prefs(ctx).edit().putString("key_$providerId", value.trim()).apply()

    fun model(ctx: Context, providerId: String): String = prefs(ctx).getString("model_$providerId", "") ?: ""
    fun setModel(ctx: Context, providerId: String, value: String) =
        prefs(ctx).edit().putString("model_$providerId", value.trim()).apply()

    fun provider(ctx: Context): String = prefs(ctx).getString("provider", "openai") ?: "openai"
    fun setProvider(ctx: Context, providerId: String) =
        prefs(ctx).edit().putString("provider", providerId).apply()
}

// ---------------- Tin nhắn & công cụ ----------------

data class ToolCall(val id: String, val name: String, val args: JSONObject)

sealed class AiMsg {
    data class User(val text: String) : AiMsg()
    data class Assistant(val text: String, val calls: List<ToolCall>) : AiMsg()
    data class ToolResult(val callId: String, val name: String, val output: String) : AiMsg()
}

class ToolSpec(
    val name: String,
    val description: String,
    val props: Map<String, String>,
    val required: List<String>
)

// ---------------- Gọi HTTP ----------------

private object AiHttp {
    fun call(method: String, url: String, headers: Map<String, String>, body: String?): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 30_000
            readTimeout = 120_000
            setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) {
                doOutput = true
                outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
        }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw IllegalStateException("HTTP $code: ${text.take(300)}")
        return text
    }
}

object AiApi {
    class Turn(val text: String, val calls: List<ToolCall>)

    private fun headers(p: AiProvider, key: String): Map<String, String> =
        if (p.anthropic) mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01")
        else mapOf("Authorization" to "Bearer $key")

    /** Danh sách mô hình hiện có, lấy trực tiếp từ nhà cung cấp (không dùng danh sách cứng). */
    fun listModels(p: AiProvider, key: String): List<String> {
        val json = JSONObject(AiHttp.call("GET", "${p.baseUrl}/models", headers(p, key), null))
        val arr = json.optJSONArray("data") ?: return emptyList()
        return (0 until arr.length())
            .map { arr.getJSONObject(it).getString("id").removePrefix("models/") }
            .distinct().sorted()
    }

    fun chat(p: AiProvider, key: String, model: String, system: String, msgs: List<AiMsg>, tools: List<ToolSpec>): Turn =
        if (p.anthropic) chatAnthropic(p, key, model, system, msgs, tools)
        else chatOpenAi(p, key, model, system, msgs, tools)

    private fun schema(t: ToolSpec): JSONObject {
        val props = JSONObject()
        t.props.forEach { (k, v) -> props.put(k, JSONObject().put("type", "string").put("description", v)) }
        return JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(t.required))
    }

    private fun parseArgs(s: String): JSONObject = try { JSONObject(s) } catch (_: Exception) { JSONObject() }

    private fun chatOpenAi(p: AiProvider, key: String, model: String, system: String, msgs: List<AiMsg>, tools: List<ToolSpec>): Turn {
        val arr = JSONArray()
        arr.put(JSONObject().put("role", "system").put("content", system))
        for (m in msgs) {
            when (m) {
                is AiMsg.User -> arr.put(JSONObject().put("role", "user").put("content", m.text))
                is AiMsg.Assistant -> {
                    val o = JSONObject().put("role", "assistant")
                        .put("content", if (m.text.isBlank()) JSONObject.NULL else m.text)
                    if (m.calls.isNotEmpty()) {
                        val tc = JSONArray()
                        m.calls.forEach { c ->
                            tc.put(JSONObject().put("id", c.id).put("type", "function").put(
                                "function", JSONObject().put("name", c.name).put("arguments", c.args.toString())
                            ))
                        }
                        o.put("tool_calls", tc)
                    }
                    arr.put(o)
                }
                is AiMsg.ToolResult -> arr.put(
                    JSONObject().put("role", "tool").put("tool_call_id", m.callId).put("content", m.output)
                )
            }
        }
        val body = JSONObject().put("model", model).put("messages", arr)
        if (tools.isNotEmpty()) {
            val ts = JSONArray()
            tools.forEach { t ->
                ts.put(JSONObject().put("type", "function").put("function",
                    JSONObject().put("name", t.name).put("description", t.description).put("parameters", schema(t))))
            }
            body.put("tools", ts)
        }
        val json = JSONObject(AiHttp.call("POST", "${p.baseUrl}/chat/completions", headers(p, key), body.toString()))
        val msg = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        val text = if (msg.isNull("content")) "" else msg.optString("content", "")
        val calls = mutableListOf<ToolCall>()
        msg.optJSONArray("tool_calls")?.let { tc ->
            for (i in 0 until tc.length()) {
                val item = tc.getJSONObject(i)
                val f = item.getJSONObject("function")
                calls += ToolCall(item.getString("id"), f.getString("name"), parseArgs(f.optString("arguments", "{}")))
            }
        }
        return Turn(text, calls)
    }

    private fun chatAnthropic(p: AiProvider, key: String, model: String, system: String, msgs: List<AiMsg>, tools: List<ToolSpec>): Turn {
        val arr = JSONArray()
        var i = 0
        while (i < msgs.size) {
            when (val m = msgs[i]) {
                is AiMsg.User -> {
                    arr.put(JSONObject().put("role", "user").put("content", m.text))
                    i++
                }
                is AiMsg.Assistant -> {
                    val content = JSONArray()
                    if (m.text.isNotBlank()) content.put(JSONObject().put("type", "text").put("text", m.text))
                    m.calls.forEach { c ->
                        content.put(JSONObject().put("type", "tool_use").put("id", c.id).put("name", c.name).put("input", c.args))
                    }
                    if (content.length() == 0) content.put(JSONObject().put("type", "text").put("text", "..."))
                    arr.put(JSONObject().put("role", "assistant").put("content", content))
                    i++
                }
                is AiMsg.ToolResult -> {
                    // Các kết quả công cụ liên tiếp được gom vào một tin nhắn user
                    val content = JSONArray()
                    while (i < msgs.size && msgs[i] is AiMsg.ToolResult) {
                        val r = msgs[i] as AiMsg.ToolResult
                        content.put(JSONObject().put("type", "tool_result").put("tool_use_id", r.callId).put("content", r.output))
                        i++
                    }
                    arr.put(JSONObject().put("role", "user").put("content", content))
                }
            }
        }
        val body = JSONObject().put("model", model).put("max_tokens", 4096)
            .put("system", system).put("messages", arr)
        if (tools.isNotEmpty()) {
            val ts = JSONArray()
            tools.forEach { t ->
                ts.put(JSONObject().put("name", t.name).put("description", t.description).put("input_schema", schema(t)))
            }
            body.put("tools", ts)
        }
        val json = JSONObject(AiHttp.call("POST", "${p.baseUrl}/messages", headers(p, key), body.toString()))
        val content = json.getJSONArray("content")
        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        for (i2 in 0 until content.length()) {
            val b = content.getJSONObject(i2)
            when (b.optString("type")) {
                "text" -> text.append(b.optString("text"))
                "tool_use" -> calls += ToolCall(b.getString("id"), b.getString("name"), b.optJSONObject("input") ?: JSONObject())
            }
        }
        return Turn(text.toString(), calls)
    }
}

// ---------------- Công cụ thao tác file (trong thư mục đang mở) ----------------

object AiTools {
    class Outcome(val text: String, val changed: Boolean)

    val specs = listOf(
        ToolSpec("list_files",
            "Liệt kê file và thư mục trong một thư mục. Đường dẫn tương đối; để trống là thư mục làm việc.",
            mapOf("path" to "Đường dẫn tương đối (có thể để trống)"), emptyList()),
        ToolSpec("read_file",
            "Đọc nội dung một file văn bản.",
            mapOf("path" to "Đường dẫn tương đối tới file"), listOf("path")),
        ToolSpec("create_file",
            "Tạo file mới với nội dung. Hỗ trợ mọi đuôi (.txt, .html, .py, .json, ...). Không ghi đè file đã có.",
            mapOf("path" to "Đường dẫn tương đối của file mới", "content" to "Nội dung file"), listOf("path", "content")),
        ToolSpec("edit_file",
            "Ghi đè toàn bộ nội dung một file đã có. CẦN NGƯỜI DÙNG XÁC NHẬN.",
            mapOf("path" to "Đường dẫn tương đối tới file", "content" to "Nội dung mới đầy đủ"), listOf("path", "content")),
        ToolSpec("delete_file",
            "Xoá một file hoặc thư mục. CẦN NGƯỜI DÙNG XÁC NHẬN.",
            mapOf("path" to "Đường dẫn tương đối tới file hoặc thư mục"), listOf("path")),
        ToolSpec("make_folder",
            "Tạo một thư mục mới.",
            mapOf("path" to "Đường dẫn tương đối của thư mục"), listOf("path"))
    )

    fun resolve(root: File, rel: String): File {
        val base = root.canonicalFile
        val f = (if (rel.isBlank()) base else File(base, rel)).canonicalFile
        require(f.path == base.path || f.path.startsWith(base.path + File.separator)) {
            "đường dẫn nằm ngoài thư mục làm việc"
        }
        return f
    }

    suspend fun execute(c: ToolCall, root: File, confirm: suspend (String, String) -> Boolean): Outcome {
        return try {
            val rel = c.args.optString("path", "")
            when (c.name) {
                "list_files" -> {
                    val dir = resolve(root, rel)
                    val items = dir.listFiles()?.sortedBy { it.name.lowercase() }.orEmpty()
                    val text = if (items.isEmpty()) "(trống)" else items.joinToString("\n") {
                        if (it.isDirectory) "[DIR] ${it.name}" else "${it.name} (${it.length()} B)"
                    }
                    Outcome(text, false)
                }
                "read_file" -> {
                    val f = resolve(root, rel)
                    if (!f.isFile) Outcome("Lỗi: không phải file", false)
                    else Outcome(f.readText().take(20_000), false)
                }
                "create_file" -> {
                    val f = resolve(root, rel)
                    if (f.exists()) Outcome("Lỗi: file đã tồn tại, hãy dùng edit_file (cần xác nhận)", false)
                    else {
                        f.parentFile?.mkdirs()
                        f.writeText(c.args.optString("content", ""))
                        Outcome("Đã tạo $rel", true)
                    }
                }
                "edit_file" -> {
                    val f = resolve(root, rel)
                    if (!f.isFile) Outcome("Lỗi: không phải file", false)
                    else if (!confirm("Chỉnh sửa file", "AI muốn ghi đè nội dung: $rel")) {
                        Outcome("Người dùng từ chối chỉnh sửa $rel", false)
                    } else {
                        f.writeText(c.args.optString("content", ""))
                        Outcome("Đã sửa $rel", true)
                    }
                }
                "delete_file" -> {
                    val f = resolve(root, rel)
                    if (f == root.canonicalFile) Outcome("Lỗi: không xoá thư mục làm việc", false)
                    else if (!f.exists()) Outcome("Lỗi: không tồn tại", false)
                    else if (!confirm("Xoá", "AI muốn xoá: $rel")) {
                        Outcome("Người dùng từ chối xoá $rel", false)
                    } else {
                        if (f.isDirectory) f.deleteRecursively() else f.delete()
                        Outcome("Đã xoá $rel", true)
                    }
                }
                "make_folder" -> {
                    resolve(root, rel).mkdirs()
                    Outcome("Đã tạo thư mục $rel", true)
                }
                else -> Outcome("Lỗi: công cụ không tồn tại", false)
            }
        } catch (e: Exception) {
            Outcome("Lỗi: ${e.message}", false)
        }
    }
}

// ---------------- Phiên chat & vòng lặp công cụ ----------------

class AiSession(private val root: File, private val onChanged: () -> Unit) {
    class Pending(val title: String, val detail: String, val answer: CompletableDeferred<Boolean>)

    val msgs = mutableStateListOf<AiMsg>()
    var busy by mutableStateOf(false)
    var pending by mutableStateOf<Pending?>(null)
    private val history = ArrayList<AiMsg>()

    private suspend fun add(m: AiMsg) {
        history += m
        withContext(Dispatchers.Main) { msgs += m }
    }

    private suspend fun confirm(title: String, detail: String): Boolean {
        val d = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main) { pending = Pending(title, detail, d) }
        return d.await()
    }

    fun clear() {
        history.clear()
        msgs.clear()
    }

    private fun system(): String =
        "Bạn là trợ lý quản lý file trong ứng dụng Local FM. Thư mục làm việc: ${root.absolutePath}. " +
        "Dùng công cụ để thao tác file (chỉ trong thư mục này). Với mọi chỉnh sửa hoặc xoá, người dùng sẽ được hỏi xác nhận. " +
        "Khi tạo code, hãy tạo file với đúng đuôi. Trả lời bằng tiếng Việt, ngắn gọn."

    suspend fun send(text: String, p: AiProvider, key: String, model: String) {
        busy = true
        try {
            withContext(Dispatchers.IO) {
                add(AiMsg.User(text))
                for (step in 0 until 8) {
                    val turn = AiApi.chat(p, key, model, system(), history.toList(), AiTools.specs)
                    add(AiMsg.Assistant(turn.text, turn.calls))
                    if (turn.calls.isEmpty()) return@withContext
                    for (c in turn.calls) {
                        val out = AiTools.execute(c, root) { title, detail -> confirm(title, detail) }
                        if (out.changed) withContext(Dispatchers.Main) { onChanged() }
                        add(AiMsg.ToolResult(c.id, c.name, out.text))
                    }
                }
                add(AiMsg.Assistant("Đã dừng: vượt quá số bước công cụ cho phép.", emptyList()))
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) { msgs += AiMsg.Assistant("Lỗi: ${e.message}", emptyList()) }
        } finally {
            busy = false
        }
    }
}

// ---------------- Giao diện ----------------

@Composable
fun AiChatDialog(root: File, onChanged: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember(root.absolutePath) { AiSession(root, onChanged) }
    val listState = rememberLazyListState()

    var provider by remember { mutableStateOf(providerById(AiPrefs.provider(ctx))) }
    var model by remember { mutableStateOf(AiPrefs.model(ctx, provider.id)) }
    var input by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }

    LaunchedEffect(session.msgs.size) {
        if (session.msgs.isNotEmpty()) listState.animateScrollToItem(session.msgs.size - 1)
    }

    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!said.isNullOrBlank()) input = if (input.isBlank()) said else "$input $said"
    }

    fun send() {
        val key = AiPrefs.key(ctx, provider.id)
        val t = input.trim()
        when {
            t.isEmpty() || session.busy -> Unit
            key.isBlank() -> { Toast.makeText(ctx, "Nhập API key trong Cài đặt AI", Toast.LENGTH_SHORT).show(); showSettings = true }
            model.isBlank() -> { Toast.makeText(ctx, "Chọn mô hình trước", Toast.LENGTH_SHORT).show(); showSettings = true }
            else -> {
                input = ""
                scope.launch { session.send(t, provider, key, model) }
            }
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Trợ lý AI", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 8.dp))
                    TextButton(onClick = { showSettings = true }) {
                        Text("${provider.name} · ${model.ifBlank { "chọn mô hình" }}", maxLines = 1)
                    }
                    IconButton(onClick = { session.clear() }) { Text("🗑") }
                    IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Đóng") }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(session.msgs) { m -> AiBubble(m) }
                    if (session.busy) {
                        item { CircularProgressIndicator(modifier = Modifier.padding(8.dp).width(24.dp)) }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("Nhắn cho AI…") },
                        modifier = Modifier.weight(1f),
                        maxLines = 4
                    )
                    IconButton(onClick = {
                        try {
                            speech.launch(
                                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
                            )
                        } catch (_: Exception) {
                            Toast.makeText(ctx, "Thiết bị chưa có nhận dạng giọng nói", Toast.LENGTH_SHORT).show()
                        }
                    }) { Icon(Icons.Outlined.Mic, contentDescription = "Nói") }
                    IconButton(onClick = { send() }, enabled = !session.busy && input.isNotBlank()) {
                        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Gửi")
                    }
                }
            }
        }
    }

    // Hỏi xác nhận khi AI muốn sửa hoặc xoá
    session.pending?.let { p ->
        AlertDialog(
            onDismissRequest = { p.answer.complete(false); session.pending = null },
            title = { Text(p.title) },
            text = { Text(p.detail) },
            confirmButton = { TextButton(onClick = { p.answer.complete(true); session.pending = null }) { Text("Đồng ý") } },
            dismissButton = { TextButton(onClick = { p.answer.complete(false); session.pending = null }) { Text("Từ chối") } }
        )
    }

    if (showSettings) {
        AiSettingsDialog(
            initialProvider = provider,
            onDismiss = { showSettings = false },
            onSaved = { p, m ->
                provider = p
                model = m
                showSettings = false
            }
        )
    }
}

@Composable
private fun AiBubble(m: AiMsg) {
    val isUser = m is AiMsg.User
    val text = when (m) {
        is AiMsg.User -> m.text
        is AiMsg.Assistant -> buildString {
            if (m.text.isNotBlank()) append(m.text)
            m.calls.forEach { append("\n🔧 ${it.name}(${it.args.toString().take(160)})") }
        }.trim()
        is AiMsg.ToolResult -> "↳ ${m.name}: ${m.output.take(300)}"
    }
    val color = when (m) {
        is AiMsg.User -> MaterialTheme.colorScheme.primaryContainer
        is AiMsg.ToolResult -> MaterialTheme.colorScheme.surfaceVariant
        is AiMsg.Assistant -> MaterialTheme.colorScheme.secondaryContainer
    }
    if (text.isBlank()) return
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(shape = RoundedCornerShape(16.dp), color = color) {
            Text(text, modifier = Modifier.padding(12.dp).heightIn(min = 0.dp))
        }
    }
}

@Composable
private fun AiSettingsDialog(initialProvider: AiProvider, onDismiss: () -> Unit, onSaved: (AiProvider, String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf(initialProvider) }
    var keyText by remember(provider.id) { mutableStateOf(AiPrefs.key(ctx, provider.id)) }
    var modelText by remember(provider.id) { mutableStateOf(AiPrefs.model(ctx, provider.id)) }
    var models by remember(provider.id) { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cài đặt AI") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text("Nhà cung cấp")
                AI_PROVIDERS.forEach { p ->
                    TextButton(onClick = { provider = p }) {
                        Text(if (p.id == provider.id) "● ${p.name}" else p.name)
                    }
                }
                OutlinedTextField(
                    value = keyText,
                    onValueChange = { keyText = it },
                    label = { Text("API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        loading = true
                        scope.launch {
                            try {
                                val list = withContext(Dispatchers.IO) { AiApi.listModels(provider, keyText.trim()) }
                                models = list
                                if (list.isEmpty()) Toast.makeText(ctx, "Không có mô hình nào", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(ctx, "Không tải được: ${e.message?.take(120)}", Toast.LENGTH_LONG).show()
                            } finally {
                                loading = false
                            }
                        }
                    },
                    enabled = keyText.isNotBlank() && !loading,
                    modifier = Modifier.padding(top = 8.dp)
                ) { Text(if (loading) "Đang tải…" else "Tải danh sách mô hình") }
                if (models.isNotEmpty()) {
                    Column(modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                        models.forEach { id ->
                            TextButton(onClick = { modelText = id }) {
                                Text(if (id == modelText) "● $id" else id)
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = modelText,
                    onValueChange = { modelText = it },
                    label = { Text("Tên mô hình") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                AiPrefs.setProvider(ctx, provider.id)
                AiPrefs.setKey(ctx, provider.id, keyText)
                AiPrefs.setModel(ctx, provider.id, modelText)
                onSaved(provider, modelText.trim())
            }) { Text("Lưu") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Huỷ") } }
    )
}
