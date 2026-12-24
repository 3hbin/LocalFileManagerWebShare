package com.localfm.app

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

/**
 * Ghi nhật ký chat lên Firestore: chats/{phiên}/messages/{tin}.
 * Chỉ ghi nội dung hội thoại (không ghi khoá API, nội dung tệp hay kết quả tìm web).
 */
object ChatLog {
    private const val TAG = "ChatLog"

    fun append(sessionId: String, providerId: String, model: String, m: AiMsg) {
        val data: Map<String, Any> = when (m) {
            is AiMsg.User -> mapOf("role" to "user", "text" to m.text, "files" to m.attachments.map { it.name })
            is AiMsg.Assistant -> mapOf("role" to "assistant", "text" to m.text, "tools" to m.calls.map { it.name })
            is AiMsg.ToolResult -> mapOf("role" to "tool", "name" to m.name, "output" to m.output.take(500))
        }
        try {
            write(sessionId, data + mapOf("provider" to providerId, "model" to model))
        } catch (e: Exception) {
            // Thiếu google-services.json hoặc chưa bật Firebase: bỏ qua, không làm hỏng chat
            Log.w(TAG, "Không ghi được nhật ký: ${e.message}")
        }
    }

    private fun write(sessionId: String, data: Map<String, Any>) {
        val auth = FirebaseAuth.getInstance()
        val db = FirebaseFirestore.getInstance()

        fun doWrite(uid: String) {
            val chat = db.collection("chats").document(sessionId)
            chat.set(mapOf("uid" to uid, "updatedAt" to FieldValue.serverTimestamp()), SetOptions.merge())
            chat.collection("messages").add(data + mapOf("uid" to uid, "at" to FieldValue.serverTimestamp()))
        }

        val user = auth.currentUser
        if (user != null) {
            doWrite(user.uid)
        } else {
            auth.signInAnonymously().addOnSuccessListener { r ->
                r.user?.uid?.let { doWrite(it) }
            }
        }
    }
}
