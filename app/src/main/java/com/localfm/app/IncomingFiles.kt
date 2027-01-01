package com.localfm.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File

object IncomingFiles {
    fun fromIntent(ctx: Context, intent: Intent?): File? {
        if (intent == null) return null
        if (intent.action != Intent.ACTION_VIEW && intent.action != Intent.ACTION_EDIT && intent.action != Intent.ACTION_SEND) return null
        val uri = intent.data ?: intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri ?: return null
        return toFile(ctx, uri, intent.type)
    }

    fun toFile(ctx: Context, uri: Uri, mime: String?): File? {
        if (uri.scheme == "file") {
            val p = uri.path ?: return null
            val f = File(p)
            return if (f.exists()) f else null
        }
        return try {
            val name = guessName(uri, mime)
            // Mỗi file nhận nằm trong thư mục open_<thời gian>/ để giữ đúng tên gốc
            val folder = File(ctx.cacheDir, "open_${System.currentTimeMillis()}").apply { mkdirs() }
            val dest = File(folder, name)
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { input.copyTo(it) }
            } ?: return null
            // Ghi nhớ nguồn gốc để có thể "Lưu về nguồn"
            File(dest.parentFile, dest.name + ".src").writeText(uri.toString())
            dest
        } catch (_: Exception) {
            null
        }
    }

    /** URI gốc của bản sao (null nếu file không được sao từ app khác). */
    fun sourceUri(ctx: Context, copy: File): Uri? {
        val src = File(copy.parentFile, copy.name + ".src")
        if (!src.exists()) return null
        return try { Uri.parse(src.readText()) } catch (_: Exception) { null }
    }

    private fun guessName(uri: Uri, mime: String?): String {
        val last = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        if (last.contains('.')) return last.take(80)
        val ext = when {
            mime?.contains("zip") == true -> "zip"
            mime?.contains("rar") == true -> "rar"
            mime?.contains("7z") == true -> "7z"
            mime == "application/vnd.android.package-archive" -> "apk"
            mime == "text/plain" -> "txt"
            else -> mime?.let { android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: "bin"
        }
        return "incoming.$ext"
    }

    fun isPicker(intent: Intent?): Boolean {
        val a = intent?.action ?: return false
        return a == Intent.ACTION_GET_CONTENT || a == Intent.ACTION_PICK || a == Intent.ACTION_OPEN_DOCUMENT
    }

    fun returnPicked(ctx: Context, file: File): Boolean {
        val act = ctx as? android.app.Activity ?: return false
        return try {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                act, act.packageName + ".fileprovider", file
            )
            val data = Intent().apply {
                setDataAndType(uri, act.contentResolver.getType(uri) ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = android.content.ClipData.newUri(act.contentResolver, file.name, uri)
            }
            act.setResult(android.app.Activity.RESULT_OK, data)
            act.finish()
            true
        } catch (_: Exception) {
            false
        }
    }
}
