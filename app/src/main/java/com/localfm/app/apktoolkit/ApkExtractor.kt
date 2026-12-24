package com.localfm.app.apktoolkit

import java.io.File
import java.util.zip.ZipFile

object ApkExtractor {
    /**
     * Extract APK (zip) to destDir. Returns number of files written.
     * Does not rebuild or resign.
     */
    fun extract(apk: File, destDir: File, cancel: () -> Boolean = { false }): Int {
        require(apk.isFile) { "APK not found" }
        destDir.mkdirs()
        var n = 0
        ZipFile(apk).use { z ->
            val en = z.entries()
            while (en.hasMoreElements()) {
                if (cancel()) break
                val e = en.nextElement()
                // path traversal guard
                val out = File(destDir, e.name).canonicalFile
                if (!out.path.startsWith(destDir.canonicalPath + File.separator) &&
                    out.path != destDir.canonicalPath
                ) {
                    throw SecurityException("Zip entry escapes dest: ${e.name}")
                }
                if (e.isDirectory) {
                    out.mkdirs()
                    continue
                }
                out.parentFile?.mkdirs()
                z.getInputStream(e).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                n++
            }
        }
        return n
    }
}
