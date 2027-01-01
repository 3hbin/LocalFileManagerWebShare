package com.localfm.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Chia sẻ ảnh QR qua các app khác (Zalo, Gmail, Messenger…). */
fun shareQrBitmap(ctx: Context, bmp: Bitmap, title: String) {
    val f = File(ctx.cacheDir, "qr_share.png")
    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, title)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(intent, "Chia sẻ mã QR"))
}

/** Chuỗi Wi-Fi chuẩn: WIFI:T:WPA;S:tên;P:mật khẩu;; (có escape các ký tự đặc biệt). */
fun wifiPayload(ssid: String, pass: String, security: String): String {
    fun esc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,")
        .replace(":", "\\:").replace("\"", "\\\"")
    return if (security == "nopass") "WIFI:T:nopass;S:${esc(ssid)};;"
    else "WIFI:T:$security;S:${esc(ssid)};P:${esc(pass)};;"
}

/** Đọc nội dung QR từ ảnh. Trả null nếu không tìm thấy mã. */
fun decodeQr(bmp: Bitmap): String? {
    return try {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val binary = BinaryBitmap(HybridBinarizer(source))
        MultiFormatReader().decode(binary, mapOf(DecodeHintType.TRY_HARDER to true)).text
    } catch (_: NotFoundException) {
        null
    } catch (_: Exception) {
        null
    }
}

/** Lịch sử link tạm đã tạo (tối đa 30 mục), lưu trong bộ nhớ riêng của app. */
object QrHistory {
    private const val PREF = "local_fm_prefs"
    private const val KEY = "qr_history"
    private val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())

    data class Item(val name: String, val url: String, val time: Long)

    fun add(ctx: Context, name: String, url: String) {
        val arr = JSONArray(load(ctx))
        val o = JSONObject().put("n", name).put("u", url).put("t", System.currentTimeMillis())
        val out = JSONArray().put(o)
        for (i in 0 until minOf(arr.length(), 29)) out.put(arr.getJSONObject(i))
        ctx.getSharedPreferences(PREF, 0).edit().putString(KEY, out.toString()).apply()
    }

    fun list(ctx: Context): List<Item> {
        val arr = JSONArray(load(ctx))
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Item(o.optString("n"), o.optString("u"), o.optLong("t"))
        }
    }

    fun clear(ctx: Context) = ctx.getSharedPreferences(PREF, 0).edit().remove(KEY).apply()

    fun timeText(t: Long): String = fmt.format(Date(t))

    private fun load(ctx: Context): String =
        try { ctx.getSharedPreferences(PREF, 0).getString(KEY, "[]") ?: "[]" } catch (_: Exception) { "[]" }
}

/** Tạo mã QR Wi-Fi: người quét chỉ cần chạm để kết nối. */
@Composable
fun WifiQrDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var ssid by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var open by remember { mutableStateOf(false) }
    var big by remember { mutableStateOf(false) }
    val payload = if (ssid.isBlank()) null else wifiPayload(ssid, pass, if (open) "nopass" else "WPA")
    val bmp = remember(payload) { payload?.let { QrCodeUtils.makeBitmap(it) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("QR Wi-Fi") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = ssid, onValueChange = { ssid = it },
                    label = { Text("Tên Wi-Fi (SSID)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pass, onValueChange = { pass = it },
                    label = { Text("Mật khẩu") }, singleLine = true,
                    enabled = !open,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    ExpressiveSwitch(checked = open, onCheckedChange = { open = it })
                    Text("Không có mật khẩu", modifier = Modifier.padding(start = 8.dp))
                }
                Row {
                    TextButton(onClick = { big = false }, enabled = big) { Text("Nhỏ") }
                    TextButton(onClick = { big = true }, enabled = !big) { Text("Lớn") }
                }
                bmp?.let {
                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = "Mã QR Wi-Fi",
                        modifier = Modifier.size(if (big) 300.dp else 180.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { bmp?.let { shareQrBitmap(ctx, it, "QR Wi-Fi $ssid") } }, enabled = bmp != null) {
                Text("Chia sẻ")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } }
    )
}

/** Chọn ảnh có mã QR trong máy để đọc nội dung. */
@Composable
fun ReadQrDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Chọn ảnh có mã QR…") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) { onDismiss(); return@rememberLauncherForActivityResult }
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                try {
                    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                        ?.let { decodeQr(it) }
                } catch (_: Exception) { null }
            }
            result = text
            status = if (text == null) "Không tìm thấy mã QR trong ảnh" else "Nội dung mã QR:"
        }
    }
    LaunchedEffect(Unit) { pick.launch("image/*") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Đọc QR từ ảnh") },
        text = {
            Column {
                Text(status)
                result?.let { text ->
                    Spacer(Modifier.height(8.dp))
                    Text(text, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            val text = result
            if (text != null) {
                TextButton(onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("qr", text))
                    android.widget.Toast.makeText(ctx, "Đã sao chép", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("Sao chép") }
            } else {
                TextButton(onClick = { pick.launch("image/*") }) { Text("Chọn ảnh khác") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } }
    )
}

/** Danh sách link tạm đã tạo gần đây. */
@Composable
fun QrHistoryDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val items = remember { QrHistory.list(ctx) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Lịch sử link QR") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                if (items.isEmpty()) Text("Chưa có link nào.")
                items.forEach { it ->
                    Text(it.name, style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
                    Text(QrHistory.timeText(it.time), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("link", it.url))
                        android.widget.Toast.makeText(ctx, "Đã sao chép link", android.widget.Toast.LENGTH_SHORT).show()
                    }) { Text("Sao chép link") }
                    Spacer(Modifier.height(4.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { QrHistory.clear(ctx); onDismiss() }) { Text("Xoá lịch sử") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } }
    )
}


/* ---------- Màu mã QR (mục 7) ---------- */

val QR_COLORS = listOf(
    Color(0xFF152033), Color(0xFF000000), Color(0xFF1565C0),
    Color(0xFF2E7D32), Color(0xFF6A1B9A), Color(0xFFC62828)
)

@Composable
fun QrColorPicker(selected: Color, onSelect: (Color) -> Unit) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        QR_COLORS.forEach { c ->
            Box(
                modifier = Modifier.padding(4.dp).size(26.dp).clip(CircleShape)
                    .background(c).clickable { onSelect(c) },
                contentAlignment = androidx.compose.ui.Alignment.Center
            ) {
                if (c == selected) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White))
                }
            }
        }
    }
}

/* ---------- Xuất PDF A4 (mục 16) ---------- */

/** Tạo PDF A4 gồm mã QR, link và hướng dẫn. Lưu vào thư mục Download, trả về đường dẫn hoặc null. */
fun exportQrPdf(title: String, link: String, qr: Bitmap, hasPassword: Boolean): File? {
    return try {
        val doc = android.graphics.pdf.PdfDocument()
        val page = doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val c = page.canvas
        c.drawColor(android.graphics.Color.WHITE)
        val titlePaint = android.graphics.Paint().apply { textSize = 24f; isFakeBoldText = true; isAntiAlias = true }
        val textPaint = android.graphics.Paint().apply { textSize = 14f; isAntiAlias = true }
        val small = android.graphics.Paint().apply { textSize = 11f; isAntiAlias = true; color = android.graphics.Color.DKGRAY }
        c.drawText(title.take(60), 48f, 80f, titlePaint)
        val qrSize = 360
        c.drawBitmap(Bitmap.createScaledBitmap(qr, qrSize, qrSize, true), (595 - qrSize) / 2f, 130f, null)
        var y = 130f + qrSize + 40f
        link.chunked(60).forEach { line ->
            c.drawText(line, 48f, y, textPaint)
            y += 20f
        }
        y += 16f
        c.drawText("Quét mã bằng camera để mở liên kết.", 48f, y, textPaint)
        y += 20f
        if (hasPassword) c.drawText("Liên kết có mật khẩu, hỏi người gửi trước khi mở.", 48f, y, textPaint)
        y += 20f
        c.drawText("Liên kết chỉ hoạt động khi Web Share đang bật và cùng mạng Wi-Fi.", 48f, y, small)
        doc.finishPage(page)
        val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
        dir.mkdirs()
        val out = File(dir, "qr_${System.currentTimeMillis()}.pdf")
        out.outputStream().use { doc.writeTo(it) }
        doc.close()
        out
    } catch (_: Exception) {
        null
    }
}

/* ---------- Ghi link vào thẻ NFC (mục 13) ---------- */

object NfcWriter {
    /** Nội dung đang chờ ghi. Chỉ có giá trị khi người dùng vừa bấm "Ghi vào thẻ NFC". */
    @Volatile var payload: String? = null

    fun write(tag: android.nfc.Tag): String {
        val url = payload ?: return "Chưa có nội dung để ghi"
        val msg = android.nfc.NdefMessage(arrayOf(android.nfc.NdefRecord.createUri(url)))
        return try {
            val ndef = android.nfc.tech.Ndef.get(tag)
            if (ndef != null) {
                ndef.connect()
                try {
                    when {
                        !ndef.isWritable -> return "Thẻ chỉ đọc, không ghi được"
                        msg.byteArrayLength > ndef.maxSize -> return "Thẻ quá nhỏ cho liên kết này"
                        else -> ndef.writeNdefMessage(msg)
                    }
                } finally {
                    ndef.close()
                }
            } else {
                val fmt = android.nfc.tech.NdefFormatable.get(tag) ?: return "Thẻ không hỗ trợ NDEF"
                fmt.connect()
                try { fmt.format(msg) } finally { fmt.close() }
            }
            payload = null
            "Đã ghi liên kết vào thẻ NFC"
        } catch (e: Exception) {
            "Ghi thẻ lỗi: ${e.message?.take(80)}"
        }
    }
}
