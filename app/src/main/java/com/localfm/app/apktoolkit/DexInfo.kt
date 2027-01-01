package com.localfm.app.apktoolkit

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

data class DexFileInfo(
    val name: String,
    val size: Long,
    val magic: String,
    val version: String?,
    val headerValid: Boolean
)

/**
 * Lists DEX entries and reads magic/version. Does not decompile smali.
 */
object DexInfo {
    fun listDex(apk: File): List<DexFileInfo> {
        val out = mutableListOf<DexFileInfo>()
        ZipFile(apk).use { z ->
            val en = z.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (!e.name.startsWith("classes") || !e.name.endsWith(".dex")) continue
                val header = ByteArray(112)
                z.getInputStream(e).use { it.read(header) }
                val magic = header.take(8).map { it.toInt() and 0xff }.joinToString("") {
                    if (it in 32..126) it.toChar().toString() else "."
                }
                val ver = if (header.size >= 8) String(header, 4, 4).trim { it <= ' ' || it == 0.toChar() } else null
                val valid = header.size >= 8 && header[0] == 'd'.code.toByte() && header[1] == 'e'.code.toByte()
                out.add(DexFileInfo(e.name, e.size, magic, ver, valid))
            }
        }
        return out
    }
}
