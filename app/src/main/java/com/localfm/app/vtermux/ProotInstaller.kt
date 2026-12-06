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
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Installs PRoot for Android from open-source NDK builds:
 * https://github.com/ahmed-alnassif/proot (GPL-compatible PRoot lineage, checksums on release).
 * License: same as upstream proot (GPL-2.0-or-later typically) — binary downloaded at runtime, not redistributed in APK by default.
 */
object ProotInstaller {
    private const val RELEASE = "v26.10.08-a179d3e"
    private const val BASE =
        "https://github.com/ahmed-alnassif/proot/releases/download/$RELEASE"

    data class Spec(val archKey: String, val zipName: String, val sha256: String)

    fun specForDevice(): Spec? = when (RootfsBootstrap.deviceArch()) {
        "aarch64" -> Spec(
            "aarch64",
            "proot-aarch64.zip",
            "d621d71fb68bf07accbada37ffc4208cf4a963eed70916ee68f848cbd9555cc3"
        )
        "armv7" -> Spec(
            "arm",
            "proot-arm.zip",
            "0c382c0512c3d536dc0685f3f6264b326073c071ebdd961e3346799aae8dd5b3"
        )
        "x86_64" -> Spec(
            "x86_64",
            "proot-x86_64.zip",
            "ef06aeb47f5bb9c96bb9019fe8efa320ed199151020428b2335af6035c05f166"
        )
        "x86" -> Spec(
            "x86",
            "proot-x86.zip",
            "640da6a26dec3e86d3bdf4f3b9d8f6dd0466ba7be0de36b1ca6e508229610f36"
        )
        else -> null
    }

    fun isInstalled(ctx: Context): Boolean {
        val proot = File(VirtualTermuxManager.binDir(ctx), "proot")
        return proot.isFile && proot.canExecute() && proot.length() > 10_000
    }

    suspend fun install(
        ctx: Context,
        onProgress: (RootfsBootstrap.Progress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val spec = specForDevice() ?: error("Unsupported ABI: ${RootfsBootstrap.deviceArch()}")
            val cache = File(VirtualTermuxManager.rootDir(ctx), "cache").also { it.mkdirs() }
            val zip = File(cache, spec.zipName)
            onProgress(RootfsBootstrap.Progress("proot-download", 0, 0, spec.zipName))
            download(BASE + "/" + spec.zipName, zip) { r, t ->
                onProgress(RootfsBootstrap.Progress("proot-download", r, t, spec.zipName))
            }
            onProgress(RootfsBootstrap.Progress("proot-verify", 0, 1, "SHA-256"))
            val actual = sha256(zip)
            if (!actual.equals(spec.sha256, ignoreCase = true)) {
                zip.delete()
                error("proot SHA-256 mismatch expected=${spec.sha256} actual=$actual")
            }
            val bin = VirtualTermuxManager.binDir(ctx)
            // clean old
            File(bin, "proot").delete()
            File(bin, "loader").deleteRecursively()
            onProgress(RootfsBootstrap.Progress("proot-extract", 0, 1, "unzip"))
            unzipSafe(zip, bin)
            val proot = File(bin, "proot")
            if (!proot.isFile) {
                // some zips nest folder
                bin.walkTopDown().firstOrNull { it.name == "proot" && it.isFile }?.let { src ->
                    src.copyTo(proot, overwrite = true)
                }
            }
            if (!proot.isFile) error("proot binary missing after extract")
            proot.setExecutable(true, false)
            File(bin, "loader").listFiles()?.forEach { it.setExecutable(true, false) }
            File(VirtualTermuxManager.rootDir(ctx), "tmp").mkdirs()
            onProgress(RootfsBootstrap.Progress("Verifying", 0, 1, "proot --version"))
            val ver = try {
                val proc = ProcessBuilder(proot.absolutePath, "--version").redirectErrorStream(true).start()
                val o = proc.inputStream.bufferedReader().readText().trim()
                val c = proc.waitFor()
                if (c != 0 && o.isBlank()) error("proot --version failed code=$c")
                o.ifBlank { "proot (no version text, exit=$c)" }
            } catch (e: Exception) {
                proot.delete()
                error("proot binary not runnable: ${e.message}")
            }
            onProgress(RootfsBootstrap.Progress("Installed", 1, 1, "proot OK: $ver"))
            proot
        }
    }

    fun versionOrNull(ctx: Context): String? {
        val p = File(VirtualTermuxManager.binDir(ctx), "proot")
        if (!p.isFile) return null
        return try {
            val proc = ProcessBuilder(p.absolutePath, "--version")
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText().trim().take(120)
            proc.waitFor()
            out.ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    private fun download(url: String, dest: File, onBytes: (Long, Long) -> Unit) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 30_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", "LocalFileManagerWebShare")
        }
        conn.connect()
        if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
        val total = conn.contentLengthLong.coerceAtLeast(0)
        BufferedInputStream(conn.inputStream).use { input ->
            FileOutputStream(dest).use { out ->
                val buf = ByteArray(64 * 1024)
                var read = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    read += n
                    onBytes(read, total)
                }
            }
        }
        conn.disconnect()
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

    private fun unzipSafe(zip: File, dest: File) {
        dest.mkdirs()
        ZipInputStream(BufferedInputStream(FileInputStream(zip))).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                val name = e.name.replace('\\', '/')
                if (name.contains("..") || name.startsWith("/")) {
                    zis.closeEntry(); e = zis.nextEntry; continue
                }
                val out = File(dest, name).canonicalFile
                if (!out.path.startsWith(dest.canonicalPath)) {
                    zis.closeEntry(); e = zis.nextEntry; continue
                }
                if (e.isDirectory) out.mkdirs()
                else {
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { zis.copyTo(it) }
                }
                zis.closeEntry()
                e = zis.nextEntry
            }
        }
    }
}
