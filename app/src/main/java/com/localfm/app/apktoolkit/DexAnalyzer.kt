package com.localfm.app.apktoolkit

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/**
 * DEX analyzer using public Dalvik Executable format:
 * header + string_ids → string data.
 * Lists class descriptors from type/class defs when offsets valid.
 * Does not decompile bytecode to smali.
 */
object DexAnalyzer {
    data class DexSummary(
        val name: String,
        val fileSize: Long,
        val magic: String,
        val checksum: Int,
        val stringCount: Int,
        val typeCount: Int,
        val protoCount: Int,
        val fieldCount: Int,
        val methodCount: Int,
        val classCount: Int,
        val sampleStrings: List<String>,
        val sampleClasses: List<String>,
        val ok: Boolean,
        val error: String?
    )

    fun analyzeApk(apk: File, maxSamples: Int = 40): List<DexSummary> {
        val out = mutableListOf<DexSummary>()
        ZipFile(apk).use { z ->
            val en = z.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (!e.name.startsWith("classes") || !e.name.endsWith(".dex")) continue
                val data = z.getInputStream(e).use { it.readBytes() }
                out.add(analyze(e.name, data, maxSamples))
            }
        }
        return out
    }

    fun analyze(name: String, data: ByteArray, maxSamples: Int = 40): DexSummary {
        if (data.size < 0x70) {
            return DexSummary(name, data.size.toLong(), "", 0, 0, 0, 0, 0, 0, 0, emptyList(), emptyList(), false, "header too small")
        }
        val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val magicBytes = data.copyOfRange(0, 8)
        val magic = magicBytes.map { b ->
            val c = b.toInt() and 0xff
            if (c in 32..126) c.toChar() else '.'
        }.joinToString("")
        if (!magic.startsWith("dex")) {
            return DexSummary(name, data.size.toLong(), magic, 0, 0, 0, 0, 0, 0, 0, emptyList(), emptyList(), false, "bad magic")
        }
        bb.position(8)
        val checksum = bb.int
        bb.position(0x38)
        val stringIdsSize = bb.int
        val stringIdsOff = bb.int
        val typeIdsSize = bb.int
        val typeIdsOff = bb.int
        val protoIdsSize = bb.int
        bb.int // proto off
        val fieldIdsSize = bb.int
        bb.int
        val methodIdsSize = bb.int
        bb.int
        val classDefsSize = bb.int
        val classDefsOff = bb.int

        val strings = mutableListOf<String>()
        try {
            for (i in 0 until stringIdsSize.coerceAtMost(50_000)) {
                val offPos = stringIdsOff + i * 4
                if (offPos + 4 > data.size) break
                bb.position(offPos)
                val strDataOff = bb.int
                if (strDataOff <= 0 || strDataOff >= data.size) continue
                strings.add(readMutf8(data, strDataOff))
            }
        } catch (_: Exception) {}

        val classes = mutableListOf<String>()
        try {
            for (i in 0 until classDefsSize.coerceAtMost(20_000)) {
                val p = classDefsOff + i * 32
                if (p + 4 > data.size) break
                bb.position(p)
                val classIdx = bb.int
                if (classIdx in 0 until typeIdsSize) {
                    val typePos = typeIdsOff + classIdx * 4
                    if (typePos + 4 <= data.size) {
                        bb.position(typePos)
                        val descIdx = bb.int
                        if (descIdx in strings.indices) classes.add(strings[descIdx])
                    }
                }
            }
        } catch (_: Exception) {}

        return DexSummary(
            name = name,
            fileSize = data.size.toLong(),
            magic = magic.trim(),
            checksum = checksum,
            stringCount = stringIdsSize,
            typeCount = typeIdsSize,
            protoCount = protoIdsSize,
            fieldCount = fieldIdsSize,
            methodCount = methodIdsSize,
            classCount = classDefsSize,
            sampleStrings = strings.filter { it.isNotBlank() && it.length in 2..80 }.distinct().take(maxSamples),
            sampleClasses = classes.distinct().take(maxSamples),
            ok = true,
            error = null
        )
    }

    /** MUTF-8 as used in DEX string data (ULEB128 length + bytes). */
    private fun readMutf8(data: ByteArray, offset: Int): String {
        var o = offset
        // uleb128 length
        var len = 0
        var shift = 0
        while (o < data.size) {
            val b = data[o].toInt() and 0xff
            o++
            len = len or ((b and 0x7f) shl shift)
            if (b and 0x80 == 0) break
            shift += 7
            if (shift > 21) break
        }
        val end = (o + len).coerceAtMost(data.size)
        // stop at 0
        var e = o
        while (e < end && data[e].toInt() != 0) e++
        return try {
            String(data, o, e - o, Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }
}
