package com.localfm.app.apktoolkit

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/**
 * DEX header + id tables (strings, types, methods). Not a smali decompiler.
 */
object DexStructureParser {
    data class DexSummary(
        val name: String,
        val fileSize: Long,
        val magic: String,
        val version: String,
        val stringCount: Int,
        val typeCount: Int,
        val methodCount: Int,
        val fieldCount: Int,
        val classDefs: Int,
        val sampleStrings: List<String>,
        val sampleTypes: List<String>,
        val sampleMethods: List<String>,
        val valid: Boolean,
        val error: String? = null
    )

    fun parseAll(apk: File, maxSamples: Int = 30): List<DexSummary> {
        val out = mutableListOf<DexSummary>()
        ZipFile(apk).use { z ->
            val en = z.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (!e.name.startsWith("classes") || !e.name.endsWith(".dex")) continue
                val data = z.getInputStream(e).readBytes()
                out.add(parse(e.name, data, maxSamples))
            }
        }
        return out
    }

    fun parse(name: String, data: ByteArray, maxSamples: Int = 30): DexSummary {
        if (data.size < 0x70) {
            return DexSummary(name, data.size.toLong(), "", "", 0, 0, 0, 0, 0, emptyList(), emptyList(), emptyList(), false, "too small")
        }
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val magicBytes = data.copyOfRange(0, 8)
        val magic = magicBytes.joinToString("") { c -> if (c in 32..126) c.toInt().toChar().toString() else "." }
        if (!magic.startsWith("dex")) {
            return DexSummary(name, data.size.toLong(), magic, "", 0, 0, 0, 0, 0, emptyList(), emptyList(), emptyList(), false, "bad magic")
        }
        val version = String(data, 4, 3)
        b.position(56)
        val stringIdsSize = b.int
        val stringIdsOff = b.int
        val typeIdsSize = b.int
        val typeIdsOff = b.int
        b.position(80)
        val fieldIdsSize = b.int
        b.int // field off
        val methodIdsSize = b.int
        val methodIdsOff = b.int
        val classDefsSize = b.int

        val strings = readStrings(data, stringIdsOff, stringIdsSize, maxSamples * 3)
        val types = mutableListOf<String>()
        if (typeIdsOff + typeIdsSize * 4 <= data.size) {
            for (i in 0 until typeIdsSize.coerceAtMost(maxSamples)) {
                val idx = ByteBuffer.wrap(data, typeIdsOff + i * 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                types.add(strings.getOrNull(idx) ?: "type_$idx")
            }
        }
        val methods = mutableListOf<String>()
        // method_id_item: class_idx u2, proto_idx u2, name_idx u4
        if (methodIdsOff + methodIdsSize * 8 <= data.size) {
            for (i in 0 until methodIdsSize.coerceAtMost(maxSamples)) {
                val mb = ByteBuffer.wrap(data, methodIdsOff + i * 8, 8).order(ByteOrder.LITTLE_ENDIAN)
                val classIdx = mb.short.toInt() and 0xffff
                mb.short
                val nameIdx = mb.int
                val cname = types.getOrNull(classIdx) ?: "L?;"
                val mname = strings.getOrNull(nameIdx) ?: "?"
                methods.add("$cname->$mname")
            }
        }
        return DexSummary(
            name, data.size.toLong(), magic, version,
            stringIdsSize, typeIdsSize, methodIdsSize, fieldIdsSize, classDefsSize,
            strings.take(maxSamples), types.take(maxSamples), methods,
            true, null
        )
    }

    private fun readStrings(data: ByteArray, off: Int, count: Int, limit: Int): List<String> {
        if (off <= 0 || count <= 0) return emptyList()
        val out = ArrayList<String>(limit)
        for (i in 0 until count.coerceAtMost(limit)) {
            val item = off + i * 4
            if (item + 4 > data.size) break
            val sOff = ByteBuffer.wrap(data, item, 4).order(ByteOrder.LITTLE_ENDIAN).int
            out.add(readMutf8(data, sOff))
        }
        return out
    }

    private fun readMutf8(data: ByteArray, offset: Int): String {
        if (offset < 0 || offset >= data.size) return ""
        var pos = offset
        var len = 0
        var shift = 0
        while (pos < data.size) {
            val b = data[pos].toInt() and 0xff
            pos++
            len = len or ((b and 0x7f) shl shift)
            if (b and 0x80 == 0) break
            shift += 7
        }
        val end = (pos + len).coerceAtMost(data.size)
        return try {
            String(data, pos, end - pos, Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }
}
