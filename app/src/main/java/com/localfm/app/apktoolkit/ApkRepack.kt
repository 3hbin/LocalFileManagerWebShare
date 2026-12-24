package com.localfm.app.apktoolkit

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Repack extracted directory into a new APK (zip). Does NOT sign.
 * Result is typically NOT installable until signed with apksigner (external).
 */
object ApkRepack {
    data class Result(val outFile: File, val entries: Int, val note: String)

    fun packDir(srcDir: File, outApk: File): Result {
        require(srcDir.isDirectory) { "src not directory" }
        outApk.parentFile?.mkdirs()
        var n = 0
        ZipOutputStream(outApk.outputStream()).use { zos ->
            srcDir.walkTopDown().forEach { f ->
                if (f.isDirectory) return@forEach
                val rel = f.relativeTo(srcDir).path.replace('\\', '/')
                if (rel.startsWith("META-INF/")) return@forEach // drop old signatures
                zos.putNextEntry(ZipEntry(rel))
                f.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
                n++
            }
        }
        return Result(
            outApk, n,
            "Repacked unsigned APK ($n entries). Install requires apksigner/jarsigner with your keystore — not performed here."
        )
    }

    fun copyReplace(apk: File, replacements: Map<String, ByteArray>, outApk: File): Result {
        var n = 0
        ZipOutputStream(outApk.outputStream()).use { zos ->
            ZipFile(apk).use { z ->
                val en = z.entries()
                val replaced = replacements.keys.toMutableSet()
                while (en.hasMoreElements()) {
                    val e = en.nextElement()
                    if (e.name.startsWith("META-INF/")) continue
                    zos.putNextEntry(ZipEntry(e.name))
                    if (e.name in replacements) {
                        zos.write(replacements.getValue(e.name))
                        replaced.remove(e.name)
                    } else {
                        z.getInputStream(e).use { it.copyTo(zos) }
                    }
                    zos.closeEntry()
                    n++
                }
                for (name in replaced) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(replacements.getValue(name))
                    zos.closeEntry()
                    n++
                }
            }
        }
        return Result(outApk, n, "Unsigned replace-pack. Sign externally before install.")
    }
}
