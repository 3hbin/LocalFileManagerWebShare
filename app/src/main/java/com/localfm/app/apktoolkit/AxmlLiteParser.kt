package com.localfm.app.apktoolkit

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/**
 * Lightweight binary AndroidManifest.xml scanner.
 * Extracts printable UTF-16LE / UTF-8 strings from AXML blob — NOT a full
 * structured AXML tree editor. Useful for package name / activity name search.
 */
object AxmlLiteParser {
    data class Result(
        val strings: List<String>,
        val sizeBytes: Int,
        val note: String
    )

    fun readManifestStrings(apk: File, maxStrings: Int = 200): Result {
        ZipFile(apk).use { z ->
            val e = z.getEntry("AndroidManifest.xml")
                ?: return Result(emptyList(), 0, "No AndroidManifest.xml")
            z.getInputStream(e).use { ins ->
                val data = ins.readBytes()
                val strings = extractPrintable(data, maxStrings)
                return Result(
                    strings = strings,
                    sizeBytes = data.size,
                    note = "Lite scan only — not a full AXML DOM. Editing requires a dedicated AXML library."
                )
            }
        }
    }

    private fun extractPrintable(data: ByteArray, max: Int): List<String> {
        val out = linkedSetOf<String>()
        // UTF-16LE runs
        var i = 0
        while (i + 3 < data.size && out.size < max) {
            if (data[i + 1].toInt() == 0 && data[i].toInt() in 32..126) {
                val sb = StringBuilder()
                var j = i
                while (j + 1 < data.size && data[j + 1].toInt() == 0) {
                    val c = data[j].toInt() and 0xff
                    if (c in 32..126) sb.append(c.toChar()) else break
                    j += 2
                }
                if (sb.length >= 3) out.add(sb.toString())
                i = j
            } else i++
        }
        return out.toList()
    }

    /** Hex dump first bytes of binary manifest for inspection. */
    fun manifestHeaderHex(apk: File, n: Int = 32): String {
        ZipFile(apk).use { z ->
            val e = z.getEntry("AndroidManifest.xml") ?: return ""
            z.getInputStream(e).use { ins ->
                val buf = ByteArray(n)
                val r = ins.read(buf)
                return buf.take(r.coerceAtLeast(0)).joinToString(" ") { "%02x".format(it) }
            }
        }
    }
}
