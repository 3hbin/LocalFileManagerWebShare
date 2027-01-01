package com.localfm.app.apktoolkit

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/**
 * Binary Android XML (AXML) reader based on public ResChunk format:
 * - RES_XML_TYPE = 0x0003
 * - RES_STRING_POOL_TYPE = 0x0001
 * Parses string pool + node type events. Does not rewrite AXML.
 *
 * Reference: AOSP frameworks/base/libs/androidfw/include/androidfw/ResourceTypes.h
 */
object AxmlBinaryParser {
    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_TYPE = 0x0003
    private const val RES_XML_START_ELEMENT = 0x0102
    private const val RES_XML_END_ELEMENT = 0x0103
    private const val RES_XML_START_NAMESPACE = 0x0100
    private const val RES_XML_END_NAMESPACE = 0x0101
    private const val RES_XML_CDATA = 0x0104

    data class NodeEvent(
        val type: String,
        val name: String?,
        val namespace: String?,
        val line: Int
    )

    data class ParseResult(
        val strings: List<String>,
        val events: List<NodeEvent>,
        val headerMagic: Int,
        val ok: Boolean,
        val error: String?
    )

    fun parseManifest(apk: File, maxEvents: Int = 500): ParseResult {
        ZipFile(apk).use { z ->
            val entry = z.getEntry("AndroidManifest.xml")
                ?: return ParseResult(emptyList(), emptyList(), 0, false, "No AndroidManifest.xml")
            val data = z.getInputStream(entry).use { it.readBytes() }
            return parse(data, maxEvents)
        }
    }

    fun parse(data: ByteArray, maxEvents: Int = 500): ParseResult {
        if (data.size < 8) return ParseResult(emptyList(), emptyList(), 0, false, "too small")
        val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val type = bb.short.toInt() and 0xffff
        val headerSize = bb.short.toInt() and 0xffff
        val fileSize = bb.int
        if (type != RES_XML_TYPE && type != RES_STRING_POOL_TYPE) {
            // Some tools still store binary XML with XML type
            if (type != RES_XML_TYPE) {
                return ParseResult(emptyList(), emptyList(), type, false, "Unexpected chunk type 0x${type.toString(16)}")
            }
        }
        var strings = emptyList<String>()
        val events = mutableListOf<NodeEvent>()
        var pos = headerSize
        try {
            while (pos + 8 <= data.size && events.size < maxEvents) {
                bb.position(pos)
                val ctype = bb.short.toInt() and 0xffff
                val cheader = bb.short.toInt() and 0xffff
                val csize = bb.int
                if (csize < 8 || pos + csize > data.size) break
                when (ctype) {
                    RES_STRING_POOL_TYPE -> {
                        strings = parseStringPool(data, pos, csize)
                    }
                    RES_XML_START_ELEMENT -> {
                        val line = if (cheader >= 16) {
                            bb.position(pos + 8); bb.int
                        } else 0
                        // after header: ns, name indices at typical offsets
                        val nameIdx = if (csize >= 20) {
                            bb.position(pos + 16); bb.int
                        } else -1
                        val nsIdx = if (csize >= 20) {
                            bb.position(pos + 12); bb.int
                        } else -1
                        events.add(
                            NodeEvent(
                                "START",
                                strings.getOrNull(nameIdx),
                                strings.getOrNull(nsIdx),
                                line
                            )
                        )
                    }
                    RES_XML_END_ELEMENT -> {
                        val line = if (cheader >= 16) {
                            bb.position(pos + 8); bb.int
                        } else 0
                        val nameIdx = if (csize >= 20) {
                            bb.position(pos + 16); bb.int
                        } else -1
                        events.add(NodeEvent("END", strings.getOrNull(nameIdx), null, line))
                    }
                    RES_XML_START_NAMESPACE -> events.add(NodeEvent("NS_START", null, null, 0))
                    RES_XML_END_NAMESPACE -> events.add(NodeEvent("NS_END", null, null, 0))
                    RES_XML_CDATA -> events.add(NodeEvent("CDATA", null, null, 0))
                }
                pos += csize
            }
            return ParseResult(strings, events, type, true, null)
        } catch (e: Exception) {
            return ParseResult(strings, events, type, false, e.message)
        }
    }

    /** ResStringPool_header after chunk header. */
    private fun parseStringPool(data: ByteArray, offset: Int, size: Int): List<String> {
        val bb = ByteBuffer.wrap(data, offset, size).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(offset + 8) // skip type, headerSize, size
        val stringCount = bb.int
        val styleCount = bb.int
        val flags = bb.int
        val stringsStart = bb.int
        val stylesStart = bb.int
        val isUtf8 = (flags and (1 shl 8)) != 0
        val offsets = IntArray(stringCount.coerceAtMost(10_000))
        for (i in offsets.indices) {
            if (bb.remaining() < 4) break
            offsets[i] = bb.int
        }
        val base = offset + stringsStart
        val out = ArrayList<String>(offsets.size)
        for (off in offsets) {
            val abs = base + off
            if (abs < 0 || abs >= data.size) {
                out.add("")
                continue
            }
            out.add(
                if (isUtf8) readUtf8(data, abs) else readUtf16(data, abs)
            )
        }
        return out
    }

    private fun readUtf16(data: ByteArray, offset: Int): String {
        var o = offset
        if (o + 2 > data.size) return ""
        var len = (data[o].toInt() and 0xff) or ((data[o + 1].toInt() and 0xff) shl 8)
        o += 2
        if (len and 0x8000 != 0) {
            if (o + 2 > data.size) return ""
            len = ((len and 0x7fff) shl 16) or ((data[o].toInt() and 0xff) or ((data[o + 1].toInt() and 0xff) shl 8))
            o += 2
        }
        val end = (o + len * 2).coerceAtMost(data.size)
        val chars = CharArray(((end - o) / 2).coerceAtLeast(0))
        var i = 0
        var p = o
        while (p + 1 < end && i < chars.size) {
            val c = (data[p].toInt() and 0xff) or ((data[p + 1].toInt() and 0xff) shl 8)
            chars[i++] = c.toChar()
            p += 2
        }
        return String(chars, 0, i)
    }

    private fun readUtf8(data: ByteArray, offset: Int): String {
        var o = offset
        if (o >= data.size) return ""
        // UTF-8 string: u16 charLen, u16 byteLen (simplified)
        var charLen = data[o].toInt() and 0xff
        o++
        if (charLen and 0x80 != 0) {
            if (o >= data.size) return ""
            charLen = ((charLen and 0x7f) shl 8) or (data[o].toInt() and 0xff)
            o++
        }
        var byteLen = data[o].toInt() and 0xff
        o++
        if (byteLen and 0x80 != 0) {
            if (o >= data.size) return ""
            byteLen = ((byteLen and 0x7f) shl 8) or (data[o].toInt() and 0xff)
            o++
        }
        val end = (o + byteLen).coerceAtMost(data.size)
        return String(data, o, end - o, Charsets.UTF_8)
    }
}
