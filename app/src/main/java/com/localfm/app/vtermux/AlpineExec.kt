package com.localfm.app.vtermux

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object AlpineExec {
    fun ensureDns(ctx: Context) {
        val resolv = File(VirtualTermuxManager.prootRootfs(ctx), "etc/resolv.conf")
        if (!RootfsBootstrap.rootfsReady(ctx)) return
        resolv.parentFile?.mkdirs()
        if (!resolv.exists() || resolv.length() < 8) {
            resolv.writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        }
    }

    fun prootPrefix(ctx: Context): List<String> {
        val proot = ProotInstaller.isInstalled(ctx).let {
            File(VirtualTermuxManager.binDir(ctx), "proot")
        }
        if (!proot.isFile) error("proot not installed")
        if (!RootfsBootstrap.rootfsReady(ctx)) error("Alpine rootfs not ready")
        ensureDns(ctx)
        val tmp = File(VirtualTermuxManager.rootDir(ctx), "tmp").also { it.mkdirs() }
        val loaderDir = File(VirtualTermuxManager.binDir(ctx), "loader")
        val envProot = mutableListOf(
            proot.absolutePath,
            "--link2symlink",
            "-0",
            "-r", VirtualTermuxManager.prootRootfs(ctx).absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "${tmp.absolutePath}:/tmp",
            "-w", "/root"
        )
        return envProot
    }

    suspend fun run(
        ctx: Context,
        argv: List<String>,
        timeoutMs: Long = 120_000
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val cmd = prootPrefix(ctx) + argv
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        val env = pb.environment()
        env["PROOT_TMP_DIR"] = File(VirtualTermuxManager.rootDir(ctx), "tmp").absolutePath
        val loader = File(VirtualTermuxManager.binDir(ctx), "loader")
        if (loader.isDirectory) {
            // some builds need PROOT_LOADER
            loader.listFiles()?.firstOrNull()?.let { env["PROOT_LOADER"] = it.absolutePath }
        }
        val p = pb.start()
        val outThread = Thread {
            // drain handled below
        }
        val out = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        val buf = ByteArray(4096)
        while (true) {
            if (System.currentTimeMillis() > deadline) {
                p.destroyForcibly()
                return@withContext -1 to out.toString() + "\n[timeout]"
            }
            val n = try {
                p.inputStream.read(buf)
            } catch (_: Exception) {
                -1
            }
            if (n < 0) break
            if (n > 0) {
                out.append(String(buf, 0, n))
                if (out.length > 200_000) out.delete(0, out.length - 150_000)
            }
            if (!p.isAlive && p.inputStream.available() == 0) break
        }
        val code = try {
            p.waitFor()
        } catch (_: Exception) {
            -1
        }
        code to out.toString()
    }

    suspend fun selfTest(ctx: Context): String = withContext(Dispatchers.IO) {
        if (!ProotInstaller.isInstalled(ctx)) return@withContext "FAIL: proot missing"
        if (!RootfsBootstrap.rootfsReady(ctx)) return@withContext "FAIL: rootfs missing"
        val tests = listOf(
            listOf("/bin/cat", "/etc/alpine-release"),
            listOf("/bin/uname", "-m"),
            listOf("/usr/bin/id"),
            listOf("/bin/pwd"),
            listOf("/sbin/apk", "--version")
        )
        buildString {
            val ver = ProotInstaller.versionOrNull(ctx)
            appendLine("proot --version: ${ver ?: "(no output)"}")
            tests.forEach { args ->
                val (code, out) = run(ctx, args, 60_000)
                appendLine("$args => exit=$code")
                appendLine(out.trim().take(200))
                appendLine("---")
            }
        }
    }
}
