package com.localfm.app.apktoolkit

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/**
 * Reads resources.arsc package headers (ResTable).
 * Not a full resource value editor — reports package name, type/key counts.
 * AOSP ResTable_header / ResTable_package.
 */
object ArscHeaderReader {
    data class PackageInfo(val id: Int, val name: String, val typeStrings: Int, val keyStrings: Int)
    data class Result(
        val packageCount: Int,
        val packages: List<PackageInfo>,
        val fileSize: Int,
        val ok: Boolean,
        val error: String?
    )

    fun read(apk: File): Result {
        ZipFile(apk).use { z ->
            val e = z.getEntry("resources.arsc")
                ?: return Result(0, emptyList(), 0, false, "No resources.arsc")
            val data = z.getInputStream(e).use { it.readBytes() }
            return parse(data)
        }
    }

    fun parse(data: ByteArray): Result {
        if (data.size < 12) return Result(0, emptyList(), data.size, false, "too small")
        val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val type = bb.short.toInt() and 0xffff // RES_TABLE_TYPE = 0x0002
        val headerSize = bb.short.toInt() and 0xffff
        val total = bb.int
        val pkgCount = bb.int
        if (type != 0x0002) {
            return Result(pkgCount, emptyList(), data.size, false, "Not RES_TABLE (0x${type.toString(16)})")
        }
        val packages = mutableListOf<PackageInfo>()
        var pos = headerSize
        var scanned = 0
        while (pos + 8 <= data.size && scanned < pkgCount.coerceAtMost(20)) {
            bb.position(pos)
            val ctype = bb.short.toInt() and 0xffff
            val ch = bb.short.toInt() and 0xffff
            val csize = bb.int
            if (csize < 8 || pos + csize > data.size) break
            if (ctype == 0x0200) { // RES_TABLE_PACKAGE_TYPE
                bb.position(pos + 8)
                val id = bb.int
                val nameBytes = ByteArray(256)
                bb.get(nameBytes)
                val name = String(nameBytes, Charsets.UTF_16LE).trim { it == '\u0000' || it.isWhitespace() }
                val typeStrings = bb.int
                val lastPublicType = bb.int
                val keyStrings = bb.int
                packages.add(PackageInfo(id, name, typeStrings, keyStrings))
                scanned++
            }
            pos += csize
        }
        return Result(pkgCount, packages, data.size, true, null)
    }
}
