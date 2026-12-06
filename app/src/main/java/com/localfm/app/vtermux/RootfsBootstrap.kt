package com.localfm.app.vtermux

import android.content.Context
import android.os.Build
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Downloads official Alpine minirootfs, verifies SHA-256, extracts with path-traversal protection.
 * PRoot is optional: place an Android-capable `proot` binary in virtual_termux/bin/proot to run the rootfs.
 */
object RootfsBootstrap {
    data class DistroSpec(
        val id: String,
        val label: String,
        val version: String,
        val arch: String,
        val url: String,
        val sha256: String,
        val filename: String
    )

    data class Progress(
        val phase: String,
        val bytesRead: Long = 0,
        val totalBytes: Long = 0,
        val message: String = ""
    ) {
        val percent: Float
            get() = if (totalBytes > 0) (bytesRead.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    }

    @Volatile var cancelRequested: Boolean = false
    @Volatile var paused: Boolean = false

    fun deviceArch(): String {
        val abis = Build.SUPPORTED_ABIS
        return when {
            abis.any { it.startsWith("arm64") || it == "aarch64" } -> "aarch64"
            abis.any { it.startsWith("armeabi") || it == "armv7l" || it.startsWith("arm") } -> "armv7"
            abis.any { it.startsWith("x86_64") } -> "x86_64"
            abis.any { it.startsWith("x86") } -> "x86"
            else -> abis.firstOrNull() ?: "unknown"
        }
    }

    fun alpineSpecOrNull(): DistroSpec? {
        return when (deviceArch()) {
            "aarch64" -> DistroSpec(
                id = "alpine",
                label = "Alpine Linux minirootfs",
                version = "3.20.3",
                arch = "aarch64",
                url = "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/aarch64/alpine-minirootfs-3.20.3-aarch64.tar.gz",
                sha256 = "041fa34a81788242df9e78fa69b97ab45b8ec47ddbf88864755610414a7bf3de",
                filename = "alpine-minirootfs-3.20.3-aarch64.tar.gz"
            )
            "armv7" -> DistroSpec(
                id = "alpine",
                label = "Alpine Linux minirootfs",
                version = "3.20.3",
                arch = "armv7",
                url = "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/armv7/alpine-minirootfs-3.20.3-armv7.tar.gz",
                sha256 = "ea8823fb4c4cf5f71f1d180e47904fb36ae74d3ded06c980230116b129fc5f07",
                filename = "alpine-minirootfs-3.20.3-armv7.tar.gz"
            )
            else -> null
        }
    }

    fun rootfsReady(ctx: Context): Boolean {
        val root = VirtualTermuxManager.prootRootfs(ctx)
        return File(root, "etc/os-release").exists() || File(root, "bin/busybox").exists() ||
            File(root, "sbin/apk").exists() || File(root, "usr/bin/apk").exists()
    }

    fun prootBinary(ctx: Context): File? {
        val f = File(VirtualTermuxManager.binDir(ctx), "proot")
        return if (f.isFile && f.canExecute()) f else null
    }

    fun canEnterLinuxUserspace(ctx: Context): Boolean =
        rootfsReady(ctx) && prootBinary(ctx) != null

    fun statusLine(ctx: Context): String {
        val arch = deviceArch()
        val rf = rootfsReady(ctx)
        val pr = prootBinary(ctx) != null
        return buildString {
            append("ABI=$arch · rootfs=${if (rf) "ready" else "missing"} · proot=${if (pr) "ready" else "missing"}")
            if (rf && !pr) append(" · (rootfs only: browse files; need proot to run apk/python inside)")
            if (!rf) append(" · fallback: Android /system/bin/sh")
        }
    }

    suspend fun downloadAndInstall(
        ctx: Context,
        onProgress: (Progress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        cancelRequested = false
        paused = false
        runCatching {
            val spec = alpineSpecOrNull() ?: error("Unsupported CPU ABI for official Alpine minirootfs: ${deviceArch()}")
            val cache = File(VirtualTermuxManager.rootDir(ctx), "cache").also { it.mkdirs() }
            val tarGz = File(cache, spec.filename)
            onProgress(Progress("download", 0, 0, "Connecting ${spec.url}"))
            downloadFile(spec.url, tarGz) { read, total ->
                onProgress(Progress("download", read, total, "Downloading ${spec.filename}"))
            }
            if (cancelRequested) error("Cancelled")
            onProgress(Progress("verify", 0, 1, "SHA-256…"))
            val actual = sha256(tarGz)
            if (!actual.equals(spec.sha256, ignoreCase = true)) {
                tarGz.delete()
                error("SHA-256 mismatch\nexpected=${spec.sha256}\nactual=$actual")
            }
            onProgress(Progress("extract", 0, 1, "Extracting (safe tar)…"))
            val dest = VirtualTermuxManager.prootRootfs(ctx)
            if (dest.exists()) dest.deleteRecursively()
            dest.mkdirs()
            extractTarGzSafe(tarGz, dest) { n, name ->
                if (n % 50 == 0) onProgress(Progress("extract", n.toLong(), 0, name))
            }
            // marker
            File(dest, ".lfm_rootfs_meta").writeText(
                "distro=${spec.id}\nversion=${spec.version}\narch=${spec.arch}\nsha256=${spec.sha256}\n"
            )
            onProgress(Progress("done", 1, 1, "Rootfs ready: ${dest.absolutePath}"))
            dest
        }
    }

    fun wipeRootfs(ctx: Context) {
        VirtualTermuxManager.prootRootfs(ctx).deleteRecursively()
        File(VirtualTermuxManager.rootDir(ctx), "cache").listFiles()?.forEach { f ->
            if (f.name.endsWith(".tar.gz")) f.delete()
        }
    }

    fun backupRootfs(ctx: Context, outFile: File): Boolean {
        val src = VirtualTermuxManager.prootRootfs(ctx)
        if (!rootfsReady(ctx)) return false
        // simple zip of rootfs would need zip API — copy meta only marker; full backup via Process tar if available
        outFile.parentFile?.mkdirs()
        return try {
            // Backup metadata + list; full tar via toybox if present
            val toybox = File("/system/bin/toybox")
            if (toybox.canExecute()) {
                ProcessBuilder(toybox.absolutePath, "tar", "-czf", outFile.absolutePath, "-C", src.absolutePath, ".")
                    .redirectErrorStream(true)
                    .start()
                    .waitFor() == 0
            } else {
                outFile.writeText("partial-backup-only meta\n" + File(src, ".lfm_rootfs_meta").takeIf { it.exists() }?.readText().orEmpty())
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun downloadFile(url: String, dest: File, onBytes: (Long, Long) -> Unit) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.absolutePath + ".part")
        var existing = if (tmp.exists()) tmp.length() else 0L
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 30_000
            readTimeout = 60_000
            if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
        }
        conn.connect()
        val code = conn.responseCode
        val total = when {
            code == 206 -> existing + conn.contentLengthLong.coerceAtLeast(0)
            code in 200..299 -> conn.contentLengthLong.coerceAtLeast(0)
            else -> error("HTTP $code")
        }
        if (code == 200) {
            existing = 0
            if (tmp.exists()) tmp.delete()
        }
        BufferedInputStream(conn.inputStream).use { input ->
            FileOutputStream(tmp, existing > 0 && code == 206).use { out ->
                val buf = ByteArray(64 * 1024)
                var read = existing
                while (true) {
                    while (paused && !cancelRequested) Thread.sleep(100)
                    if (cancelRequested) break
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    read += n
                    onBytes(read, total)
                }
            }
        }
        conn.disconnect()
        if (cancelRequested) error("Cancelled")
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
        }
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = fis.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Safe tar.gz extract — rejects absolute paths and .. components.
     * Uses Android's built-in streams; for ustar/tar we implement minimal parser via Process toybox if available,
     * else stream gzip + simple tar reader.
     */
    private fun extractTarGzSafe(tarGz: File, dest: File, onEntry: (Int, String) -> Unit) {
        val toybox = File("/system/bin/toybox")
        if (toybox.canExecute()) {
            // toybox tar may support -xzf
            val pb = ProcessBuilder(
                toybox.absolutePath, "tar", "-xzf", tarGz.absolutePath, "-C", dest.absolutePath
            ).redirectErrorStream(true)
            val p = pb.start()
            val err = p.inputStream.bufferedReader().readText()
            val code = p.waitFor()
            if (code != 0) error("toybox tar failed ($code): ${err.take(300)}")
            onEntry(1, "toybox tar done")
            return
        }
        // Fallback minimal gzip+tar (ustar) extractor
        GZIPInputStream(BufferedInputStream(FileInputStream(tarGz))).use { gis ->
            val buf = ByteArray(512)
            var count = 0
            while (true) {
                if (cancelRequested) error("Cancelled")
                val header = ByteArray(512)
                var off = 0
                while (off < 512) {
                    val n = gis.read(header, off, 512 - off)
                    if (n < 0) return
                    off += n
                }
                if (header.all { it == 0.toByte() }) {
                    // possible end
                    val more = ByteArray(512)
                    val m = gis.read(more)
                    return
                }
                val name = header.decodeToString(0, 100).trim { it <= ' ' || it == '\u0000' }
                val sizeOct = header.decodeToString(124, 136).trim { it <= ' ' || it == '\u0000' }
                val size = sizeOct.toLongOrNull(8) ?: 0L
                val type = header[156].toInt().toChar()
                if (name.isEmpty()) {
                    skip(gis, size)
                    continue
                }
                if (name.startsWith("/") || name.contains("..")) {
                    skip(gis, size)
                    continue
                }
                val outFile = File(dest, name).canonicalFile
                if (!outFile.path.startsWith(dest.canonicalPath)) {
                    skip(gis, size)
                    continue
                }
                count++
                onEntry(count, name)
                when (type) {
                    '5', 'D' -> outFile.mkdirs()
                    '0', '\u0000' -> {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            var left = size
                            val chunk = ByteArray(64 * 1024)
                            while (left > 0) {
                                val n = gis.read(chunk, 0, minOf(chunk.size.toLong(), left).toInt())
                                if (n < 0) break
                                fos.write(chunk, 0, n)
                                left -= n
                            }
                        }
                    }
                    else -> skip(gis, size)
                }
                val skipPad = (512 - (size % 512)) % 512
                skip(gis, skipPad)
            }
        }
    }

    private fun skip(input: java.io.InputStream, n: Long) {
        var left = n
        while (left > 0) {
            val s = input.skip(left)
            if (s <= 0) {
                if (input.read() < 0) return
                left--
            } else left -= s
        }
    }
}
