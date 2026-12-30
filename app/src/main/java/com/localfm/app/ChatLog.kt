package com.localfm.app

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Ghi nhật ký chat lên Firestore: chats/{phiên}/messages/{tin}.
 * Chỉ ghi nội dung hội thoại (không ghi khoá API, nội dung tệp hay kết quả tìm web).
 * Kết quả ghi (thành công/lỗi) được lưu trong bộ nhớ để xem trong app.
 */
object ChatLog {
    private const val TAG = "ChatLog"
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val lines = ArrayList<String>()

    @Synchronized
    private fun record(s: String) {
        lines.add(0, "${timeFmt.format(Date())}  $s")
        while (lines.size > 100) lines.removeAt(lines.size - 1)
        Log.i(TAG, s)
    }

    @Synchronized
    fun recent(): List<String> = lines.toList()

    @Synchronized
    fun clearLog() = lines.clear()

    fun append(sessionId: String, providerId: String, model: String, m: AiMsg) {
        val data: Map<String, Any> = when (m) {
            is AiMsg.User -> mapOf("role" to "user", "text" to m.text, "files" to m.attachments.map { it.name })
            is AiMsg.Assistant -> mapOf("role" to "assistant", "text" to m.text, "tools" to m.calls.map { it.name })
            is AiMsg.ToolResult -> mapOf("role" to "tool", "name" to m.name, "output" to m.output.take(500))
        }
        try {
            write(sessionId, data + mapOf("provider" to providerId, "model" to model))
        } catch (e: Exception) {
            record("LỖI khởi tạo Firebase: ${e.message}")
        }
    }

    /** Gửi thử một tin nhắn để kiểm tra kết nối Firebase (không phụ thuộc công tắc). */
    fun test() {
        append(UUID.randomUUID().toString(), "test", "test", AiMsg.User("Tin thử nghiệm từ Local FM"))
        record("Đã gửi tin thử, chờ kết quả…")
    }

    /** Đã đăng nhập Firebase bằng tài khoản Google (không tính ẩn danh). */
    fun isGoogleSignedIn(): Boolean =
        FirebaseAuth.getInstance().currentUser?.providerData?.any { it.providerId == "google.com" } == true

    /** Xoá toàn bộ nhật ký (chats và tin nhắn) của tài khoản Google đang đăng nhập. */
    fun deleteMyLogs(onDone: (String) -> Unit) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null || !isGoogleSignedIn()) {
            onDone("Chưa đăng nhập Google")
            return
        }
        val db = FirebaseFirestore.getInstance()
        db.collection("chats").whereEqualTo("uid", user.uid).get()
            .addOnSuccessListener { chats ->
                if (chats.isEmpty) {
                    onDone("Không có nhật ký nào")
                    return@addOnSuccessListener
                }
                var left = chats.size()
                var ok = 0
                var fail = 0
                fun finish() {
                    left--
                    if (left == 0) onDone("Đã xoá $ok cuộc trò chuyện" + if (fail > 0) ", lỗi $fail" else "")
                }
                chats.documents.forEach { chat ->
                    // Phải có điều kiện uid thì quy tắc Firestore mới cho phép đọc danh sách
                    chat.reference.collection("messages").whereEqualTo("uid", user.uid).get()
                        .addOnSuccessListener { msgs ->
                            val batch = db.batch()
                            msgs.documents.forEach { batch.delete(it.reference) }
                            batch.delete(chat.reference)
                            batch.commit()
                                .addOnSuccessListener { ok++; finish() }
                                .addOnFailureListener { fail++; finish() }
                        }
                        .addOnFailureListener { fail++; finish() }
                }
            }
            .addOnFailureListener { onDone("Lỗi: ${it.message?.take(120)}") }
    }

    /** Danh sách cuộc trò chuyện đã ghi (id, thời gian cập nhật), mới nhất trước. */
    fun listChats(onResult: (List<Pair<String, Long>>) -> Unit, onError: (String) -> Unit) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null || !isGoogleSignedIn()) {
            onError("Chưa đăng nhập Google")
            return
        }
        FirebaseFirestore.getInstance().collection("chats").whereEqualTo("uid", user.uid).get()
            .addOnSuccessListener { snap ->
                val list = snap.documents
                    .map { d -> d.id to (d.getTimestamp("updatedAt")?.toDate()?.time ?: 0L) }
                    .sortedByDescending { it.second }
                    .take(30)
                onResult(list)
            }
            .addOnFailureListener { onError("Lỗi: ${it.message?.take(120)}") }
    }

    /** Tin nhắn user/assistant của một cuộc trò chuyện, theo thứ tự thời gian (role, text). */
    fun loadChat(chatId: String, onResult: (List<Pair<String, String>>) -> Unit, onError: (String) -> Unit) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null || !isGoogleSignedIn()) {
            onError("Chưa đăng nhập Google")
            return
        }
        FirebaseFirestore.getInstance().collection("chats").document(chatId)
            .collection("messages").whereEqualTo("uid", user.uid).get()
            .addOnSuccessListener { snap ->
                val rows = snap.documents
                    .map { d -> Triple(d.getTimestamp("at")?.toDate()?.time ?: 0L, d.getString("role") ?: "", d.getString("text") ?: "") }
                    .sortedBy { it.first }
                    .filter { (it.second == "user" || it.second == "assistant") && it.third.isNotBlank() }
                    .map { it.second to it.third }
                onResult(rows)
            }
            .addOnFailureListener { onError("Lỗi: ${it.message?.take(120)}") }
    }

    private fun write(sessionId: String, data: Map<String, Any>) {
        val auth = FirebaseAuth.getInstance()
        val db = FirebaseFirestore.getInstance()
        val user = auth.currentUser
        if (user == null || !isGoogleSignedIn()) {
            record("Chưa đăng nhập Google, không ghi được nhật ký")
            return
        }

        fun doWrite(uid: String) {
            val chat = db.collection("chats").document(sessionId)
            chat.set(mapOf("uid" to uid, "updatedAt" to FieldValue.serverTimestamp()), SetOptions.merge())
                .addOnFailureListener { record("Ghi phiên lỗi: ${it.message}") }
            chat.collection("messages")
                .add(data + mapOf("uid" to uid, "at" to FieldValue.serverTimestamp()))
                .addOnSuccessListener { record("Đã ghi tin (${data["role"]})") }
                .addOnFailureListener { record("Ghi tin lỗi: ${it.message}") }
        }

        doWrite(user.uid)
    }
}
