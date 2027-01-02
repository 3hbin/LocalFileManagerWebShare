package com.localfm.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.delay
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.Color
import androidx.activity.compose.rememberLauncherForActivityResult as rememberLauncher
import androidx.core.content.FileProvider
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// ---------------- Nhà cung cấp ----------------

data class AiProvider(val id: String, val name: String, val baseUrl: String, val anthropic: Boolean, val iconRes: Int)

val AI_PROVIDERS = listOf(
    AiProvider("openai", "OpenAI", "https://api.openai.com/v1", false, R.drawable.ic_provider_openai),
    AiProvider("anthropic", "Claude", "https://api.anthropic.com/v1", true, R.drawable.ic_provider_claude),
    AiProvider("gemini", "Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", false, R.drawable.ic_provider_gemini),
    AiProvider("deepseek", "DeepSeek", "https://api.deepseek.com/v1", false, R.drawable.ic_provider_deepseek),
    AiProvider("grok", "Grok", "https://api.x.ai/v1", false, R.drawable.ic_provider_grok)
)

/** Có kết nối Internet không (dùng để báo "Không có mạng" ngay khi bấm gửi). */
fun isOnline(ctx: Context): Boolean {
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val net = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(net) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

/** Dừng trả lời: ngắt kết nối và huỷ các xác nhận đang chờ. */
fun stopAi(session: AiSession) {
    AiCancel.cancel()
    session.pending?.answer?.complete(false)
    session.pending = null
}

fun copyText(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    cm.setPrimaryClip(android.content.ClipData.newPlainText("AI", text))
    Toast.makeText(ctx, "Đã sao chép", Toast.LENGTH_SHORT).show()
}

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

    fun searchKey(ctx: Context): String = prefs(ctx).getString("search_key", "") ?: ""
    fun setSearchKey(ctx: Context, value: String) =
        prefs(ctx).edit().putString("search_key", value.trim()).apply()

    fun logEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean("log_firebase", false)
    fun setLogEnabled(ctx: Context, on: Boolean) =
        prefs(ctx).edit().putBoolean("log_firebase", on).apply()

    fun provider(ctx: Context): String = prefs(ctx).getString("provider", "openai") ?: "openai"
    fun setProvider(ctx: Context, providerId: String) =
        prefs(ctx).edit().putString("provider", providerId).apply()
}

// ---------------- Tin nhắn, tệp đính kèm, công cụ ----------------

/** Tệp đính kèm: ảnh có base64, văn bản có text, file khác chỉ có tên. */
class AiAttachment(val name: String, val mime: String, val text: String?, val base64: String?)

data class ToolCall(val id: String, val name: String, val args: JSONObject, val raw: JSONObject? = null)

sealed class AiMsg {
    data class User(
        val text: String,
        val attachments: List<AiAttachment> = emptyList(),
        val webContext: String? = null,
        val webLabel: String? = null
    ) : AiMsg()
    data class Assistant(
        val text: String,
        val calls: List<ToolCall>,
        val thinking: String? = null,
        val thinkingRaw: String? = null
    ) : AiMsg()
    data class ToolResult(val callId: String, val name: String, val output: String) : AiMsg()
}

class ToolSpec(
    val name: String,
    val description: String,
    val props: Map<String, String>,
    val required: List<String>
)

// ---------------- Gọi HTTP ----------------

/** Cờ dừng: ngắt kết nối HTTP đang chạy khi người dùng bấm Dừng. */
object AiCancel {
    @Volatile var conn: HttpURLConnection? = null
    @Volatile var cancelled = false

    fun reset() {
        cancelled = false
        conn = null
    }

    fun cancel() {
        cancelled = true
        conn?.disconnect()
    }
}

private object AiHttp {
    fun call(method: String, url: String, headers: Map<String, String>, body: String?): String {
        var attempt = 0
        while (true) {
            try {
                return once(method, url, headers, body)
            } catch (e: HttpException) {
                if ((e.code == 500 || e.code == 503) && attempt < 3) {
                    attempt++
                    Thread.sleep(3000L * attempt * attempt)
                } else throw IllegalStateException(e.message)
            }
        }
    }

    private class HttpException(val code: Int, message: String) : Exception(message)

    fun friendly(code: Int): String {
        return when (code) {
            429 -> "HTTP 429: vượt hạn mức (quota) của API key hoặc mô hình này. Kiểm tra gói/thanh toán của nhà cung cấp, hoặc chọn mô hình khác."
            401, 403 -> "API key không hợp lệ hoặc không có quyền dùng mô hình này."
            404 -> "Không tìm thấy mô hình này, hãy chọn mô hình khác."
            500, 502, 503, 504 -> "Máy chủ AI đang bận, thử lại sau."
            else -> "Dịch vụ AI gặp lỗi, thử lại sau."
        }
    }

    private fun once(method: String, url: String, headers: Map<String, String>, body: String?): String {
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
        AiCancel.conn = c
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) {
            Log.w("AiHttp", "HTTP $code: ${text.take(300)}")
            throw HttpException(code, friendly(code))
        }
        return text
    }
}

object AiApi {
    class Turn(val text: String, val calls: List<ToolCall>, val thinking: String? = null, val thinkingRaw: String? = null)

    private fun headers(p: AiProvider, key: String): Map<String, String> =
        if (p.anthropic) mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01")
        else mapOf("Authorization" to "Bearer $key")

    /** Danh sách mô hình thật từ nhà cung cấp. */
    fun listModels(p: AiProvider, key: String): List<String> {
        val json = JSONObject(AiHttp.call("GET", "${p.baseUrl}/models", headers(p, key), null))
        val arr = json.optJSONArray("data") ?: return emptyList()
        return (0 until arr.length())
            .map { arr.getJSONObject(it).getString("id").removePrefix("models/") }
            .distinct().sorted()
    }

    fun chat(
        p: AiProvider, key: String, model: String, system: String,
        msgs: List<AiMsg>, tools: List<ToolSpec>, webSearch: Boolean, effort: String = "low"
    ): Turn =
        if (p.anthropic) chatAnthropic(p, key, model, system, msgs, tools, webSearch, effort)
        else chatOpenAi(p, key, model, system, msgs, tools, effort)

    private fun schema(t: ToolSpec): JSONObject {
        val props = JSONObject()
        t.props.forEach { (k, v) -> props.put(k, JSONObject().put("type", "string").put("description", v)) }
        return JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(t.required))
    }

    private fun parseArgs(s: String): JSONObject = try { JSONObject(s) } catch (_: Exception) { JSONObject() }

    /** Phần văn bản của tin nhắn user, gồm nội dung các tệp văn bản đính kèm. */
    private fun userText(m: AiMsg.User): String = buildString {
        append(m.text)
        m.attachments.filter { it.text != null }.forEach { append("\n\n[Tệp ${it.name}]\n${it.text}") }
        m.webContext?.let { append("\n\n[Kết quả tìm kiếm web - hãy dựa vào đây để trả lời và ghi nguồn bằng [số]]\n$it") }
    }.trim()

    private fun openAiUser(m: AiMsg.User): JSONObject {
        val images = m.attachments.filter { it.base64 != null }
        val text = userText(m)
        if (images.isEmpty()) return JSONObject().put("role", "user").put("content", text)
        val parts = JSONArray()
        parts.put(JSONObject().put("type", "text").put("text", text.ifBlank { "(ảnh)" }))
        images.forEach {
            parts.put(JSONObject().put("type", "image_url").put("image_url",
                JSONObject().put("url", "data:${it.mime};base64,${it.base64}")))
        }
        return JSONObject().put("role", "user").put("content", parts)
    }

    private fun anthropicUser(m: AiMsg.User): JSONObject {
        val content = JSONArray()
        m.attachments.filter { it.base64 != null }.forEach {
            content.put(JSONObject().put("type", "image").put("source",
                JSONObject().put("type", "base64").put("media_type", it.mime).put("data", it.base64)))
        }
        content.put(JSONObject().put("type", "text").put("text", userText(m).ifBlank { "(ảnh)" }))
        return JSONObject().put("role", "user").put("content", content)
    }

    private fun chatOpenAi(p: AiProvider, key: String, model: String, system: String, msgs: List<AiMsg>, tools: List<ToolSpec>, effort: String = "low"): Turn {
        val arr = JSONArray()
        arr.put(JSONObject().put("role", "system").put("content", system))
        for (m in msgs) {
            when (m) {
                is AiMsg.User -> arr.put(openAiUser(m))
                is AiMsg.Assistant -> {
                    val o = JSONObject().put("role", "assistant")
                        .put("content", if (m.text.isBlank()) JSONObject.NULL else m.text)
                    if (m.calls.isNotEmpty()) {
                        val tc = JSONArray()
                        m.calls.forEach { c ->
                            // Dùng lại object gốc để giữ thought_signature (Gemini bắt buộc)
                            tc.put(c.raw ?: JSONObject().put("id", c.id).put("type", "function").put(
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
        // Gemini: bật tóm tắt suy nghĩ (include_thoughts). Nếu bị từ chối thì thử cách cũ, rồi gửi không tham số.
        val json = if (p.id == "gemini") {
            val level = if (effort == "high") "high" else "low"
            val withThoughts = JSONObject(body.toString()).put("extra_body", JSONObject().put("google", JSONObject()
                .put("thinking_config", JSONObject().put("thinking_level", level).put("include_thoughts", true))))
            try {
                JSONObject(AiHttp.call("POST", "${p.baseUrl}/chat/completions", headers(p, key), withThoughts.toString()))
            } catch (e: IllegalStateException) {
                Log.w("AiApi", "Gemini không nhận thinking_config, thử cách khác: ${e.message}")
                try {
                    JSONObject(AiHttp.call("POST", "${p.baseUrl}/chat/completions", headers(p, key),
                        JSONObject(body.toString()).put("reasoning_effort", effort).toString()))
                } catch (e2: IllegalStateException) {
                    Log.w("AiApi", "Gemini không nhận reasoning_effort, gửi bình thường: ${e2.message}")
                    JSONObject(AiHttp.call("POST", "${p.baseUrl}/chat/completions", headers(p, key), body.toString()))
                }
            }
        } else {
            JSONObject(AiHttp.call("POST", "${p.baseUrl}/chat/completions", headers(p, key), body.toString()))
        }
        val msg = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        var text = if (msg.isNull("content")) "" else msg.optString("content", "")
        val calls = mutableListOf<ToolCall>()
        msg.optJSONArray("tool_calls")?.let { tc ->
            for (i in 0 until tc.length()) {
                val item = tc.getJSONObject(i)
                val f = item.getJSONObject("function")
                calls += ToolCall(item.getString("id"), f.getString("name"), parseArgs(f.optString("arguments", "{}")), item)
            }
        }
        // DeepSeek: reasoning_content. Gemini: phần suy nghĩ nằm trong <thought>…</thought>.
        val parts = mutableListOf<String>()
        msg.optString("reasoning_content", "").takeIf { it.isNotBlank() }?.let { parts += it }
        val thoughtRe = Regex("<thought>([\\s\\S]*?)</thought>")
        thoughtRe.findAll(text).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.forEach { parts += it }
        if (thoughtRe.containsMatchIn(text)) text = thoughtRe.replace(text, "").trim()
        val thinking = parts.joinToString("\n\n").ifBlank { null }
        return Turn(text, calls, thinking)
    }

    private fun chatAnthropic(
        p: AiProvider, key: String, model: String, system: String,
        msgs: List<AiMsg>, tools: List<ToolSpec>, webSearch: Boolean, effort: String = "low"
    ): Turn {
        val arr = JSONArray()
        var i = 0
        while (i < msgs.size) {
            when (val m = msgs[i]) {
                is AiMsg.User -> {
                    arr.put(anthropicUser(m))
                    i++
                }
                is AiMsg.Assistant -> {
                    val content = JSONArray()
                    // Claude yêu cầu gửi lại khối suy nghĩ (kèm chữ ký) ở đầu tin nhắn
                    if (!m.thinkingRaw.isNullOrBlank()) {
                        runCatching { JSONArray(m.thinkingRaw) }.getOrNull()?.let { raw ->
                            for (x in 0 until raw.length()) content.put(raw.getJSONObject(x))
                        }
                    }
                    if (m.text.isNotBlank()) content.put(JSONObject().put("type", "text").put("text", m.text))
                    m.calls.forEach { c ->
                        content.put(JSONObject().put("type", "tool_use").put("id", c.id).put("name", c.name).put("input", c.args))
                    }
                    if (content.length() == 0) content.put(JSONObject().put("type", "text").put("text", "..."))
                    arr.put(JSONObject().put("role", "assistant").put("content", content))
                    i++
                }
                is AiMsg.ToolResult -> {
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
        val deep = effort == "high"
        val body = JSONObject().put("model", model).put("max_tokens", if (deep) 8192 else 4096)
            .put("system", system).put("messages", arr)
        if (deep) body.put("thinking", JSONObject().put("type", "enabled").put("budget_tokens", 4096))
        val ts = JSONArray()
        if (webSearch) {
            // Công cụ tìm kiếm web có sẵn của Anthropic (do máy chủ Anthropic thực hiện)
            ts.put(JSONObject().put("type", "web_search_20250305").put("name", "web_search").put("max_uses", 5))
        }
        tools.forEach { t ->
            ts.put(JSONObject().put("name", t.name).put("description", t.description).put("input_schema", schema(t)))
        }
        if (ts.length() > 0) body.put("tools", ts)
        val json = JSONObject(AiHttp.call("POST", "${p.baseUrl}/messages", headers(p, key), body.toString()))
        val content = json.getJSONArray("content")
        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        val think = StringBuilder()
        val rawThink = JSONArray()
        for (k in 0 until content.length()) {
            val b = content.getJSONObject(k)
            when (b.optString("type")) {
                "text" -> text.append(b.optString("text"))
                "tool_use" -> calls += ToolCall(b.getString("id"), b.getString("name"), b.optJSONObject("input") ?: JSONObject())
                "thinking" -> {
                    think.append(b.optString("thinking"))
                    rawThink.put(b)
                }
                "redacted_thinking" -> rawThink.put(b)
            }
        }
        return Turn(
            text.toString(), calls,
            think.toString().ifBlank { null },
            if (rawThink.length() > 0) rawThink.toString() else null
        )
    }
}

// ---------------- Tìm kiếm web (Tavily, dùng cho mọi mô hình) ----------------

object WebSearch {
    class Hit(val title: String, val url: String, val desc: String)

    /** Tìm web bằng Tavily (API key dạng tvly-...). */
    fun search(key: String, query: String): List<Hit> {
        val body = JSONObject()
            .put("query", query.take(300))
            .put("max_results", 5)
            .put("search_depth", "basic")
            .toString()
        val c = (URL("https://api.tavily.com/search").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $key")
            outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) {
            Log.w("WebSearch", "HTTP $code: ${text.take(200)}")
            throw IllegalStateException("Không tìm được kết quả web, thử lại sau.")
        }
        val arr = JSONObject(text).optJSONArray("results") ?: return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Hit(o.optString("title"), o.optString("url"), o.optString("content"))
        }
    }

    fun format(hits: List<Hit>): String =
        hits.mapIndexed { i, h -> "[${i + 1}] ${h.title}\n${h.url}\n${h.desc}" }.joinToString("\n\n")
}

// ---------------- Đọc tệp đính kèm ----------------

object AiAttach {
    private const val MAX_TEXT = 20_000
    private const val MAX_SIDE = 1600

    private fun displayName(ctx: Context, uri: Uri): String {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) return c.getString(i) ?: "tệp"
            }
        }
        return uri.lastPathSegment ?: "tệp"
    }

    /** Đọc một Uri thành tệp đính kèm: ảnh được thu nhỏ rồi mã hoá base64, văn bản lấy nội dung. */
    fun load(ctx: Context, uri: Uri): AiAttachment {
        val name = displayName(ctx, uri)
        val mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return AiAttachment(name, mime, "(không đọc được tệp)", null)
        if (mime.startsWith("image/")) {
            val jpeg = compressImage(bytes)
            if (jpeg != null) return AiAttachment(name, "image/jpeg", null, Base64.encodeToString(jpeg, Base64.NO_WRAP))
            return AiAttachment(name, mime, "(không đọc được ảnh)", null)
        }
        val binary = bytes.take(4096).any { it.toInt() == 0 }
        if (binary) return AiAttachment(name, mime, null, null)
        val text = String(bytes, Charsets.UTF_8).take(MAX_TEXT)
        return AiAttachment(name, mime, text, null)
    }

    private fun compressImage(bytes: ByteArray): ByteArray? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (opts.outWidth / sample > MAX_SIDE || opts.outHeight / sample > MAX_SIDE) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return out.toByteArray()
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

class AiSession(private val root: File, private val onChanged: () -> Unit, private val store: File? = null) {
    class Pending(val title: String, val detail: String, val answer: CompletableDeferred<Boolean>)

    val msgs = mutableStateListOf<AiMsg>()
    var busy by mutableStateOf(false)
    var status by mutableStateOf("")
    /** Các bước AI đã làm trong lượt trả lời hiện tại (xem khi bấm ▼). */
    val steps = mutableStateListOf<String>()
    /** Tin nhắn AI vừa trả lời, dùng cho hiệu ứng gõ chữ. */
    var lastTyped by mutableStateOf<AiMsg?>(null)
    var pending by mutableStateOf<Pending?>(null)
    private val history = ArrayList<AiMsg>()

    // Nhật ký Firebase: mỗi lần mở/xoá cuộc trò chuyện là một phiên mới
    private var sessionId = java.util.UUID.randomUUID().toString()
    private var logOn = false
    private var logProvider = ""
    private var logModel = ""

    init { loadFromStore() }

    private fun loadFromStore() {
        val f = store ?: return
        if (!f.exists()) return
        try {
            val o = JSONObject(f.readText())
            sessionId = o.optString("sid", sessionId)
            val arr = o.optJSONArray("msgs") ?: return
            for (i in 0 until arr.length()) {
                val m = aiMsgFromJson(arr.getJSONObject(i))
                history += m
                msgs += m
            }
        } catch (_: Exception) {
            // File hỏng: bỏ qua, bắt đầu cuộc trò chuyện mới
        }
    }

    private fun saveToStore() {
        val f = store ?: return
        try {
            val arr = JSONArray()
            history.forEach { arr.put(aiMsgToJson(it)) }
            f.writeText(JSONObject().put("sid", sessionId).put("msgs", arr).toString())
        } catch (_: Exception) {
        }
    }

    /** Chỉ gửi N lượt hội thoại gần nhất cho AI để giảm độ trễ và token. Cắt luôn bắt đầu ở tin nhắn của người dùng. */
    private fun recentHistory(maxTurns: Int = 10): List<AiMsg> {
        var count = 0
        var start = 0
        for (i in history.indices.reversed()) {
            if (history[i] is AiMsg.User) {
                count++
                if (count == maxTurns) { start = i; break }
            }
        }
        return history.subList(start, history.size).toList()
    }

    /** Sau khi dừng: bỏ lượt trả lời dở có lời gọi công cụ (tránh lỗi ở lượt sau) và ghi chú đã dừng. */
    private suspend fun handleCancel() {
        withContext(Dispatchers.Main) {
            val idx = history.indexOfLast { it is AiMsg.Assistant && it.calls.isNotEmpty() }
            if (idx >= 0) {
                while (history.size > idx) {
                    history.removeAt(history.lastIndex)
                    msgs.removeAt(msgs.lastIndex)
                }
            }
            msgs += AiMsg.Assistant("⏹ Đã dừng trả lời.", emptyList())
        }
    }

    private suspend fun logStep(s: String) {
        withContext(Dispatchers.Main) { steps += s }
    }

    private suspend fun setStatus(s: String) {
        withContext(Dispatchers.Main) { status = s }
    }

    private fun statusFor(tool: String): String = when (tool) {
        "read_file", "list_files" -> "View file…"
        "create_file", "edit_file", "delete_file", "make_folder" -> "Currently being edited…"
        else -> "Run Command…"
    }

    private suspend fun add(m: AiMsg) {
        history += m
        saveToStore()
        if (logOn) ChatLog.append(sessionId, logProvider, logModel, m)
        withContext(Dispatchers.Main) {
            msgs += m
            if (m is AiMsg.Assistant && m.calls.isEmpty()) lastTyped = m
        }
    }

    private suspend fun confirm(title: String, detail: String): Boolean {
        val d = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main) { pending = Pending(title, detail, d) }
        return d.await()
    }

    /** Nạp lại một cuộc trò chuyện cũ (chỉ văn bản). Các lượt sau được ghi tiếp vào cùng phiên. */
    fun restore(chatId: String, rows: List<Pair<String, String>>) {
        history.clear()
        msgs.clear()
        sessionId = chatId
        rows.forEach { (role, text) ->
            val m: AiMsg = if (role == "user") AiMsg.User(text) else AiMsg.Assistant(text, emptyList())
            history += m
            msgs += m
        }
        saveToStore()
    }

    fun clear() {
        history.clear()
        msgs.clear()
        sessionId = java.util.UUID.randomUUID().toString()
        store?.delete()
    }

    private fun system(): String =
        "Bạn là trợ lý trong ứng dụng Local FM, hỗ trợ quản lý file. Thư mục làm việc: ${root.absolutePath}. " +
        "Dùng công cụ để thao tác file (chỉ trong thư mục này). Với mọi chỉnh sửa hoặc xoá, người dùng sẽ được hỏi xác nhận. " +
        "Khi viết code, hãy tạo file với đúng đuôi. Trả lời bằng tiếng Việt, ngắn gọn."

    suspend fun send(
        text: String, attachments: List<AiAttachment>, p: AiProvider, key: String, model: String,
        webSearch: Boolean, searchKey: String, logEnabled: Boolean, deep: Boolean = false
    ) {
        AiCancel.reset()
        logOn = logEnabled
        logProvider = p.id
        logModel = model
        busy = true
        steps.clear()
        try {
            withContext(Dispatchers.IO) {
                var webCtx: String? = null
                var webLabel: String? = when {
                    webSearch && p.anthropic -> "🌐 Tìm web: Claude"
                    !webSearch -> "⚪ Tìm web: tắt"
                    else -> null
                }
                if (webSearch && !p.anthropic) {
                    val q = text.ifBlank { attachments.joinToString(" ") { it.name } }
                    setStatus("Run Command…")
                    logStep("Tìm web: ${q.take(60)}")
                    val hits = WebSearch.search(searchKey, q)
                    webCtx = if (hits.isEmpty()) "(Không tìm thấy kết quả nào)" else WebSearch.format(hits)
                    webLabel = if (hits.isEmpty()) "🌐 Tìm web: Tavily, không có kết quả"
                               else "🌐 Tìm web: Tavily, ${hits.size} kết quả"
                }
                add(AiMsg.User(text, attachments, webCtx, webLabel))
                for (step in 0 until 8) {
                    // Claude dùng công cụ web gốc; các mô hình khác dùng kết quả Tavily ở trên
                    if (AiCancel.cancelled) break
                    setStatus("Đang suy nghĩ…")
                    logStep("Bước ${step + 1}: suy nghĩ")
                    val turn = AiApi.chat(p, key, model, system(), recentHistory(), AiTools.specs, webSearch && p.anthropic,
                        if (deep) "high" else "low")
                    add(AiMsg.Assistant(turn.text, turn.calls, turn.thinking, turn.thinkingRaw))
                    if (turn.calls.isEmpty()) return@withContext
                    for (c in turn.calls) {
                        setStatus(statusFor(c.name))
                        logStep("${statusFor(c.name)}: ${c.args.optString("path", c.name)}")
                        val out = AiTools.execute(c, root) { title, detail -> confirm(title, detail) }
                        logStep("  → ${out.text.take(120)}")
                        if (out.changed) withContext(Dispatchers.Main) { onChanged() }
                        add(AiMsg.ToolResult(c.id, c.name, out.text))
                    }
                }
                add(AiMsg.Assistant("Đã dừng: vượt quá số bước công cụ cho phép.", emptyList()))
            }
        } catch (e: Exception) {
            if (AiCancel.cancelled) return
            Log.w("AiSession", "Lỗi: $e")
            val text = when (e) {
                is java.net.UnknownHostException, is java.net.SocketTimeoutException,
                is java.net.ConnectException, is java.io.IOException -> "Không có kết nối mạng. Kiểm tra Internet rồi thử lại."
                is IllegalStateException -> e.message ?: "Có lỗi, thử lại sau."
                else -> "Có lỗi khi xử lý, thử lại sau."
            }
            withContext(Dispatchers.Main) { msgs += AiMsg.Assistant(text, emptyList()) }
        } finally {
            if (AiCancel.cancelled) handleCancel()
            busy = false
            withContext(Dispatchers.Main) { status = "" }
        }
    }
}

private fun JSONObject.strOrNull(k: String): String? = if (isNull(k)) null else optString(k)

/** Ảnh không lưu nội dung (chỉ giữ tên), để file lịch sử nhỏ. */
private fun aiMsgToJson(m: AiMsg): JSONObject = when (m) {
    is AiMsg.User -> JSONObject().put("t", "u").put("text", m.text).put("wl", m.webLabel ?: JSONObject.NULL).put("files", JSONArray().apply {
        m.attachments.forEach { a ->
            put(JSONObject().put("name", a.name).put("mime", a.mime)
                .put("text", a.text ?: JSONObject.NULL))
        }
    })
    is AiMsg.Assistant -> JSONObject().put("t", "a").put("text", m.text).put("th", m.thinking ?: JSONObject.NULL).put("tr", m.thinkingRaw ?: JSONObject.NULL).put("calls", JSONArray().apply {
        m.calls.forEach { c ->
            // Giữ nguyên object gốc (có thought_signature của Gemini)
            put(JSONObject().put("id", c.id).put("name", c.name).put("args", c.args.toString())
                .put("raw", c.raw?.toString() ?: JSONObject.NULL))
        }
    })
    is AiMsg.ToolResult -> JSONObject().put("t", "r").put("id", m.callId)
        .put("name", m.name).put("output", m.output)
}

private fun aiMsgFromJson(o: JSONObject): AiMsg = when (o.optString("t")) {
    "u" -> {
        val files = o.optJSONArray("files") ?: JSONArray()
        val atts = (0 until files.length()).map { i ->
            val f = files.getJSONObject(i)
            AiAttachment(f.optString("name"), f.optString("mime"), f.strOrNull("text"), null)
        }
        AiMsg.User(o.optString("text"), atts, null, o.strOrNull("wl"))
    }
    "a" -> {
        val arr = o.optJSONArray("calls") ?: JSONArray()
        val calls = (0 until arr.length()).map { i ->
            val c = arr.getJSONObject(i)
            val args = try { JSONObject(c.optString("args", "{}")) } catch (_: Exception) { JSONObject() }
            val raw = c.strOrNull("raw")?.let { try { JSONObject(it) } catch (_: Exception) { null } }
            ToolCall(c.optString("id"), c.optString("name"), args, raw)
        }
        AiMsg.Assistant(o.optString("text"), calls, o.strOrNull("th"), o.strOrNull("tr"))
    }
    else -> AiMsg.ToolResult(o.optString("id"), o.optString("name"), o.optString("output"))
}

// ---------------- Biểu tượng AI (có hiệu ứng khi đang trả lời) ----------------

@Composable
private fun AiIcon(spinning: Boolean, size: Int = 24, tint: Color = MaterialTheme.colorScheme.primary) {
    val t = rememberInfiniteTransition(label = "ai-spin")
    val spin = t.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "ai-angle"
    ).value
    val angle = if (spinning) spin else 0f
    Icon(
        Icons.Outlined.AutoAwesome,
        contentDescription = "Trợ lý AI",
        tint = tint,
        modifier = Modifier.size(size.dp).rotate(angle)
    )
}

@Composable
private fun ProviderLogo(p: AiProvider, size: Int = 20) {
    Image(
        painter = painterResource(p.iconRes),
        contentDescription = p.name,
        modifier = Modifier.size(size.dp).clip(CircleShape)
    )
}

// ---------------- Giao diện ----------------

@Composable
fun AiChatDialog(root: File, onChanged: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember(root.absolutePath) { AiSession(root, onChanged, File(ctx.filesDir, "ai_chat.json")) }
    val listState = rememberLazyListState()

    var provider by remember { mutableStateOf(providerById(AiPrefs.provider(ctx))) }
    var model by remember { mutableStateOf(AiPrefs.model(ctx, provider.id)) }
    var input by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var showPlus by remember { mutableStateOf(false) }
    var deepThink by remember { mutableStateOf(false) }
    var showSteps by remember { mutableStateOf(false) }
    var chatMenu by remember { mutableStateOf(false) }
    var showOldChats by remember { mutableStateOf(false) }
    var oldChats by remember { mutableStateOf<List<Pair<String, Long>>>(emptyList()) }
    var confirmDeleteLogs by remember { mutableStateOf(false) }
    var webSearch by remember { mutableStateOf(false) }
    val attachments = remember { mutableStateListOf<AiAttachment>() }
    val cameraUri = remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(session.msgs.size) {
        if (session.msgs.isNotEmpty()) listState.animateScrollToItem(session.msgs.size - 1)
    }

    fun addAttachment(uri: Uri) {
        scope.launch {
            val a = withContext(Dispatchers.IO) { AiAttach.load(ctx, uri) }
            attachments += a
        }
    }

    val pickFile = rememberLauncher(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { addAttachment(it) } }
    val pickImage = rememberLauncher(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { addAttachment(it) } }
    val takePhoto = rememberLauncher(ActivityResultContracts.TakePicture()) { ok ->
        val u = cameraUri.value
        if (ok && u != null) addAttachment(u)
    }
    val speech = rememberLauncher(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!said.isNullOrBlank()) input = if (input.isBlank()) said else "$input $said"
    }

    fun send() {
        val key = AiPrefs.key(ctx, provider.id)
        val t = input.trim()
        val files = attachments.toList()
        if ((t.isNotEmpty() || files.isNotEmpty()) && !session.busy && !isOnline(ctx)) {
            Toast.makeText(ctx, "Không có mạng. Kiểm tra Internet rồi thử lại.", Toast.LENGTH_SHORT).show()
            return
        }
        when {
            session.busy || (t.isEmpty() && files.isEmpty()) -> Unit
            webSearch && !provider.anthropic && AiPrefs.searchKey(ctx).isBlank() -> {
                Toast.makeText(ctx, "Nhập khoá Tavily trong Cài đặt AI", Toast.LENGTH_SHORT).show()
                showSettings = true
            }
            key.isBlank() -> { Toast.makeText(ctx, "Nhập API key trong Cài đặt AI", Toast.LENGTH_SHORT).show(); showSettings = true }
            model.isBlank() -> { Toast.makeText(ctx, "Chọn mô hình trước", Toast.LENGTH_SHORT).show(); showSettings = true }
            else -> {
                input = ""
                attachments.clear()
                scope.launch {
                    session.send(t, files, provider, key, model, webSearch, AiPrefs.searchKey(ctx), AiPrefs.logEnabled(ctx), deepThink)
                }
            }
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                // Thanh trên: icon AI (quay khi đang trả lời), tên, mô hình, xoá, đóng
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (session.busy) ExpressiveCircularProgress(modifier = Modifier.size(24.dp)) else AiIcon(spinning = false)
                    Text(
                        "Trợ lý AI",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp).weight(1f, fill = false)
                    )
                    TextButton(onClick = { showSettings = true }) {
                        ProviderLogo(provider)
                        Text(
                            " ${model.ifBlank { "chọn mô hình" }}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 4.dp).widthIn(max = 150.dp)
                        )
                    }
                    Box {
                        IconButton(onClick = { chatMenu = true }) {
                            Icon(Icons.Default.Menu, contentDescription = "Menu chat")
                        }
                        DropdownMenu(expanded = chatMenu, onDismissRequest = { chatMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Chat mới (xoá cuộc này)") },
                                onClick = {
                                    chatMenu = false
                                    session.clear()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Nhật ký cũ") },
                                onClick = {
                                    chatMenu = false
                                    ChatLog.listChats(
                                        onResult = { list ->
                                            oldChats = list
                                            showOldChats = true
                                        },
                                        onError = { msg -> Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() }
                                    )
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Xoá nhật ký Firebase") },
                                onClick = {
                                    chatMenu = false
                                    confirmDeleteLogs = true
                                }
                            )
                        }
                    }
                    IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Đóng") }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(session.msgs) { m ->
                        AiBubble(
                            m,
                            typing = m === session.lastTyped,
                            onTyped = { session.lastTyped = null },
                            onTick = {
                                scope.launch {
                                    val last = listState.layoutInfo.totalItemsCount - 1
                                    if (last >= 0) listState.scrollToItem(last, 100_000)
                                }
                            }
                        )
                    }
                    if (session.busy) {
                        item {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    ExpressiveCircularProgress(modifier = Modifier.size(24.dp))
                                    Text(session.status.ifBlank { "Đang suy nghĩ…" },
                                        modifier = Modifier.padding(start = 8.dp).weight(1f),
                                        style = MaterialTheme.typography.bodySmall)
                                    IconButton(onClick = { showSteps = !showSteps }) {
                                        Icon(
                                            if (showSteps) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                            contentDescription = "Xem các bước"
                                        )
                                    }
                                }
                                if (showSteps) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                                    ) {
                                        Column(Modifier.padding(10.dp)) {
                                            if (session.steps.isEmpty()) {
                                                Text("Chưa có bước nào.", style = MaterialTheme.typography.bodySmall)
                                            }
                                            session.steps.forEach { line ->
                                                Text(line, style = MaterialTheme.typography.bodySmall,
                                                    fontFamily = FontFamily.Monospace)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Tệp đính kèm đang chờ gửi
                if (attachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        attachments.forEachIndexed { idx, a ->
                            FilterChip(
                                selected = true,
                                onClick = { attachments.removeAt(idx) },
                                label = { Text(a.name, maxLines = 1) },
                                leadingIcon = {
                                    Icon(if (a.base64 != null) Icons.Outlined.Image else Icons.Outlined.AttachFile,
                                        contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(selected = !deepThink, onClick = { deepThink = false },
                        label = { Text("Trả lời nhanh") })
                    FilterChip(selected = deepThink, onClick = { deepThink = true },
                        label = { Text("Suy nghĩ kỹ hơn") })
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        IconButton(onClick = { showPlus = true }) {
                            Icon(Icons.Outlined.Add, contentDescription = "Thêm")
                        }
                        DropdownMenu(expanded = showPlus, onDismissRequest = { showPlus = false }) {
                            DropdownMenuItem(
                                text = { Text("Tệp") },
                                leadingIcon = { Icon(Icons.Outlined.AttachFile, contentDescription = null) },
                                onClick = {
                                    showPlus = false
                                    pickFile.launch(arrayOf("*/*"))
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Ảnh") },
                                leadingIcon = { Icon(Icons.Outlined.Image, contentDescription = null) },
                                onClick = {
                                    showPlus = false
                                    pickImage.launch(arrayOf("image/*"))
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Máy ảnh") },
                                leadingIcon = { Icon(Icons.Outlined.CameraAlt, contentDescription = null) },
                                onClick = {
                                    showPlus = false
                                    try {
                                        val f = File(ctx.cacheDir, "camera_${System.currentTimeMillis()}.jpg")
                                        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
                                        cameraUri.value = uri
                                        takePhoto.launch(uri)
                                    } catch (_: Exception) {
                                        Toast.makeText(ctx, "Không mở được máy ảnh", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Tìm kiếm trên web")
                                            Text(
                                                if (provider.anthropic) "Dùng công cụ web của Claude"
                                                else "Tìm bằng Tavily",
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                        ExpressiveSwitch(
                                            checked = webSearch,
                                            onCheckedChange = { webSearch = it }
                                        )
                                    }
                                },
                                onClick = { webSearch = !webSearch }
                            )
                        }
                    }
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
                    if (session.busy) {
                        IconButton(onClick = { stopAi(session) }) {
                            Icon(Icons.Default.Stop, contentDescription = "Dừng")
                        }
                    } else {
                        IconButton(
                            onClick = { send() },
                            enabled = input.isNotBlank() || attachments.isNotEmpty()
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Gửi")
                        }
                    }
                }
            }
        }
    }

    if (showOldChats) {
        val fmt = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())
        AlertDialog(
            onDismissRequest = { showOldChats = false },
            title = { Text("Nhật ký cũ") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    if (oldChats.isEmpty()) Text("Chưa có cuộc trò chuyện nào được ghi.")
                    oldChats.forEach { (id, time) ->
                        TextButton(onClick = {
                            showOldChats = false
                            if (session.busy) {
                                Toast.makeText(ctx, "Đang trả lời, thử lại sau", Toast.LENGTH_SHORT).show()
                            } else {
                                ChatLog.loadChat(
                                    chatId = id,
                                    onResult = { rows ->
                                        session.restore(id, rows)
                                        Toast.makeText(ctx, "Đã nạp ${rows.size} tin nhắn", Toast.LENGTH_SHORT).show()
                                    },
                                    onError = { msg -> Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() }
                                )
                            }
                        }) {
                            Text(if (time > 0) fmt.format(java.util.Date(time)) else "Không rõ thời gian")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showOldChats = false }) { Text("Đóng") } }
        )
    }

    if (confirmDeleteLogs) {
        AlertDialog(
            onDismissRequest = { confirmDeleteLogs = false },
            title = { Text("Xoá nhật ký Firebase?") },
            text = { Text("Toàn bộ nhật ký chat đã ghi lên Firestore của tài khoản này sẽ bị xoá. Không khôi phục được.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteLogs = false
                    ChatLog.deleteMyLogs { msg -> Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() }
                }) { Text("Xoá") }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteLogs = false }) { Text("Huỷ") } }
        )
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

/** Đổi markdown (đậm, nghiêng, code, gạch ngang, link, tiêu đề, danh sách, trích dẫn, khối code) thành chữ có định dạng. */
private fun mdToAnnotated(src: String): AnnotatedString = buildAnnotatedString {
    val headingRe = Regex("^\\s*#{1,6}\\s+(.*)$")
    val bulletRe = Regex("^\\s*[*-]\\s+(.*)$")
    val quoteRe = Regex("^\\s*>\\s?(.*)$")
    val ruleRe = Regex("^\\s*(-{3,}|\\*{3,}|_{3,})\\s*$")
    var inCode = false
    src.lines().forEachIndexed { idx, raw ->
        if (idx > 0) append("\n")
        if (raw.trimStart().startsWith("```")) {
            inCode = !inCode
            return@forEachIndexed
        }
        if (inCode) {
            pushStyle(SpanStyle(fontFamily = FontFamily.Monospace))
            append(raw)
            pop()
            return@forEachIndexed
        }
        if (ruleRe.matches(raw)) {
            append("────────────")
            return@forEachIndexed
        }
        val quote = quoteRe.find(raw)
        if (quote != null) {
            append("│ ")
            appendInlineMd(quote.groupValues[1])
            return@forEachIndexed
        }
        val heading = headingRe.find(raw)
        if (heading != null) {
            pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
            appendInlineMd(heading.groupValues[1])
            pop()
            return@forEachIndexed
        }
        val bullet = bulletRe.find(raw)
        if (bullet != null) {
            append("• ")
            appendInlineMd(bullet.groupValues[1])
        } else {
            appendInlineMd(raw)
        }
    }
}

private val inlineMdRe = Regex(
    "\\*\\*(.+?)\\*\\*" +            // 1: đậm
    "|\\*(?!\\s)(.+?)\\*" +          // 2: nghiêng
    "|`([^`]+)`" +                   // 3: code trong dòng
    "|~~(.+?)~~" +                   // 4: gạch ngang
    "|\\[([^\\]]+)\\]\\(([^)]+)\\)"  // 5,6: link [chữ](url)
)

private fun AnnotatedString.Builder.appendInlineMd(s: String) {
    var last = 0
    for (m in inlineMdRe.findAll(s)) {
        append(s.substring(last, m.range.first))
        when {
            m.groups[1] != null -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold)); append(m.groupValues[1]); pop()
            }
            m.groups[2] != null -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic)); append(m.groupValues[2]); pop()
            }
            m.groups[3] != null -> {
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace)); append(m.groupValues[3]); pop()
            }
            m.groups[4] != null -> {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)); append(m.groupValues[4]); pop()
            }
            m.groups[5] != null -> {
                pushStyle(SpanStyle(color = Color(0xFF1976D2), textDecoration = TextDecoration.Underline))
                append(m.groupValues[5]); pop()
            }
        }
        last = m.range.last + 1
    }
    append(s.substring(last))
}

/** Tách nội dung thành đoạn thường và khối code (```). */
private fun splitCode(text: String): List<Pair<Boolean, String>> {
    val out = mutableListOf<Pair<Boolean, String>>()
    val buf = StringBuilder()
    var inCode = false
    text.lines().forEach { line ->
        if (line.trimStart().startsWith("```")) {
            if (inCode) {
                out += true to buf.toString().trimEnd('\n')
            } else if (buf.isNotBlank()) {
                out += false to buf.toString()
            }
            buf.clear()
            inCode = !inCode
        } else {
            buf.append(line).append('\n')
        }
    }
    if (buf.isNotBlank()) out += inCode to buf.toString()
    return out
}

@Composable
private fun AssistantContent(
    text: String,
    typing: Boolean = false,
    onTyped: () -> Unit = {},
    thinking: String? = null,
    onTick: () -> Unit = {}
) {
    val ctx = LocalContext.current
    // Gõ từng đoạn ngắn, cách ~28 ms: nhẹ, không làm chậm máy
    var shown by remember(text) { mutableIntStateOf(if (typing) 0 else text.length) }
    LaunchedEffect(text) {
        while (shown < text.length) {
            delay(28)
            shown = minOf(text.length, shown + 5)
        }
        if (typing) onTyped()
    }
    val visible = text.take(shown)
    // Mỗi lần chữ hiện thêm thì cuộn xuống cuối để thấy nội dung đang gõ
    LaunchedEffect(shown) { if (typing) onTick() }
    var thinkOpen by remember { mutableStateOf(false) }
    Column(Modifier.padding(12.dp)) {
        if (!thinking.isNullOrBlank()) {
            Row(
                Modifier.fillMaxWidth().clickable { thinkOpen = !thinkOpen }.padding(bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Suy nghĩ", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                Icon(
                    if (thinkOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = "Xem suy nghĩ"
                )
            }
            if (thinkOpen) {
                SelectionContainer {
                    Text(thinking, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        splitCode(visible).forEach { (isCode, part) ->
            if (isCode) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(8.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { copyText(ctx, part) }) { Text("Sao chép") }
                    }
                    SelectionContainer {
                        Text(part, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else if (part.isNotBlank()) {
                SelectionContainer {
                    Text(mdToAnnotated(part))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { copyText(ctx, text) }) {
                Text("Sao chép tất cả", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun AiBubble(m: AiMsg, typing: Boolean = false, onTyped: () -> Unit = {}, onTick: () -> Unit = {}) {
    val isUser = m is AiMsg.User
    val text = when (m) {
        is AiMsg.User -> buildString {
            if (m.text.isNotBlank()) append(m.text)
            m.attachments.forEach { append("\n📎 ${it.name}") }
            m.webLabel?.let { append("\n$it") }
        }.trim()
        is AiMsg.Assistant -> buildString {
            if (m.text.isNotBlank()) append(m.text)
            m.calls.forEach { append("\n🔧 ${it.name}(${it.args.toString().take(160)})") }
        }.trim()
        is AiMsg.ToolResult -> "↳ ${m.name}: ${m.output.take(300)}"
    }
    if (text.isBlank()) return
    val color = when (m) {
        is AiMsg.User -> MaterialTheme.colorScheme.primaryContainer
        is AiMsg.ToolResult -> MaterialTheme.colorScheme.surfaceVariant
        is AiMsg.Assistant -> MaterialTheme.colorScheme.secondaryContainer
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top
    ) {
        if (!isUser && m !is AiMsg.ToolResult) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.padding(end = 6.dp).size(28.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxSize()) {
                    AiIcon(spinning = false, size = 16)
                }
            }
        }
        Surface(shape = RoundedCornerShape(16.dp), color = color) {
            if (m is AiMsg.Assistant) {
                AssistantContent(text, typing, onTyped, (m as? AiMsg.Assistant)?.thinking, onTick)
            } else {
                Text(AnnotatedString(text), modifier = Modifier.padding(12.dp))
            }
        }
    }
}

// ---------------- Cài đặt AI ----------------

private sealed class ModelRow {
    class Header(val title: String) : ModelRow()
    class Model(val id: String) : ModelRow()
}

@Composable
private fun AiSettingsDialog(initialProvider: AiProvider, onDismiss: () -> Unit, onSaved: (AiProvider, String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf(initialProvider) }
    var keyText by remember(provider.id) { mutableStateOf(AiPrefs.key(ctx, provider.id)) }
    var modelText by remember(provider.id) { mutableStateOf(AiPrefs.model(ctx, provider.id)) }
    var liveModels by remember(provider.id) { mutableStateOf<List<String>?>(null) }
    var searchKeyText by remember { mutableStateOf(AiPrefs.searchKey(ctx)) }
    var logOn by remember { mutableStateOf(AiPrefs.logEnabled(ctx)) }
    var showLog by remember { mutableStateOf(false) }
    var logLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }

    // Danh sách hiển thị: danh sách thật nếu đã tải, không thì danh sách gợi ý theo nhóm
    val rows = remember(provider.id, liveModels) {
        val live = liveModels
        if (live != null) live.map { ModelRow.Model(it) }
        else AiModels.groups(provider.id).flatMap { g -> listOf<ModelRow>(ModelRow.Header(g.title)) + g.ids.map { ModelRow.Model(it) } }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cài đặt AI") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AI_PROVIDERS.forEach { p ->
                        FilterChip(
                            selected = p.id == provider.id,
                            onClick = { provider = p; liveModels = null },
                            label = { Text(p.name) },
                            leadingIcon = { ProviderLogo(p, size = 18) }
                        )
                    }
                }
                OutlinedTextField(
                    value = keyText,
                    onValueChange = { keyText = it },
                    label = { Text("API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                )
                Button(
                    onClick = {
                        loading = true
                        scope.launch {
                            try {
                                val list = withContext(Dispatchers.IO) { AiApi.listModels(provider, keyText.trim()) }
                                liveModels = list
                                if (list.isEmpty()) Toast.makeText(ctx, "Không có mô hình nào", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Log.w("AiModels", "Lỗi tải mô hình: $e")
                                Toast.makeText(ctx, "Không tải được danh sách mô hình. Kiểm tra API key và mạng.", Toast.LENGTH_LONG).show()
                            } finally {
                                loading = false
                            }
                        }
                    },
                    enabled = keyText.isNotBlank() && !loading,
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (loading) ExpressiveCircularProgress(modifier = Modifier.size(20.dp).padding(end = 8.dp))
                        Text(if (loading) "Đang tải…" else "Tải danh sách mô hình")
                    }
                }

                Text(
                    if (liveModels != null) "Mô hình từ ${provider.name}" else "Mô hình gợi ý",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
                )
                Column(modifier = Modifier.fillMaxWidth()) {
                    rows.forEach { row ->
                        when (row) {
                            is ModelRow.Header -> Text(
                                row.title,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                            )
                            is ModelRow.Model -> Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = row.id == modelText, onClick = { modelText = row.id })
                                Text(row.id, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                                    modifier = Modifier.padding(start = 4.dp))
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
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Lưu nhật ký chat lên Firebase")
                        Text("Chỉ lưu nội dung hội thoại, không lưu API key hay nội dung tệp",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    ExpressiveSwitch(checked = logOn, onCheckedChange = { logOn = it })
                }
                TextButton(onClick = { logLines = ChatLog.recent(); showLog = true }) { Text("Xem nhật ký ghi Firebase") }
                OutlinedTextField(
                    value = searchKeyText,
                    onValueChange = { searchKeyText = it },
                    label = { Text("Khoá Tavily (tìm web)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                AiPrefs.setProvider(ctx, provider.id)
                AiPrefs.setKey(ctx, provider.id, keyText)
                AiPrefs.setModel(ctx, provider.id, modelText)
                AiPrefs.setSearchKey(ctx, searchKeyText)
                AiPrefs.setLogEnabled(ctx, logOn)
                onSaved(provider, modelText.trim())
            }) { Text("Lưu") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Huỷ") } }
    )

    if (showLog) {
        AlertDialog(
            onDismissRequest = { showLog = false },
            title = { Text("Nhật ký ghi Firebase") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text("Công tắc nhật ký: ${if (logOn) "BẬT" else "TẮT (bật rồi bấm Lưu)"}",
                        style = MaterialTheme.typography.bodySmall)
                    if (logLines.isEmpty()) {
                        Text("Chưa có ghi nhận nào. Bấm \"Gửi thử\" để kiểm tra.",
                            modifier = Modifier.padding(top = 8.dp))
                    }
                    logLines.forEach { line ->
                        Text(line, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    ChatLog.test()
                    scope.launch {
                        kotlinx.coroutines.delay(2500)
                        logLines = ChatLog.recent()
                    }
                }) { Text("Gửi thử") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { logLines = ChatLog.recent() }) { Text("Làm mới") }
                    TextButton(onClick = { ChatLog.clearLog(); logLines = emptyList() }) { Text("Xoá") }
                    TextButton(onClick = { showLog = false }) { Text("Đóng") }
                }
            }
        )
    }
}
