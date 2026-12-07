package com.localfm.app.apktoolkit

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

data class ApkDiff(
    val onlyInA: List<String>,
    val onlyInB: List<String>,
    val changed: List<String>,
    val same: Int,
    val sha256A: String,
    val sha256B: String
)

object ApkCompare {
    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = ins.read(buf)
                if (r <= 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun entryDigests(apk: File): Map<String, String> {
        val out = linkedMapOf<String, String>()
        ZipFile(apk).use { z ->
            val en = z.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (e.isDirectory) continue
                val md = MessageDigest.getInstance("SHA-256")
                z.getInputStream(e).use { ins ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val r = ins.read(buf)
                        if (r <= 0) break
                        md.update(buf, 0, r)
                    }
                }
                out[e.name] = md.digest().joinToString("") { "%02x".format(it) }
            }
        }
        return out
    }

    fun compare(a: File, b: File): ApkDiff {
        val da = entryDigests(a)
        val db = entryDigests(b)
        val onlyA = da.keys.filter { it !in db }.sorted()
        val onlyB = db.keys.filter { it !in da }.sorted()
        val changed = da.keys.filter { it in db && da[it] != db[it] }.sorted()
        val same = da.keys.count { it in db && da[it] == db[it] }
        return ApkDiff(onlyA, onlyB, changed, same, sha256(a), sha256(b))
    }
}
