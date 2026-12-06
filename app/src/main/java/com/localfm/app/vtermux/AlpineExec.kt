package com.localfm.app.vtermux

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object AlpineExec {
    data class TestCase(val name: String, val argv: List<String>, val mustContain: String? = null)

    data class TestResult(val name: String, val pass: Boolean, val exitCode: Int, val output: String, val detail: String)

    fun ensureDns(ctx: Context) {
        val resolv = File(VirtualTermuxManager.prootRootfs(ctx), "etc/resolv.conf")
        if (!RootfsBootstrap.rootfsReady(ctx)) return
        resolv.parentFile?.mkdirs()
        if (!resolv.exists() || resolv.length() < 8) {
            resolv.writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        }
    }

    suspend fun run(
        ctx: Context,
        argv: List<String>,
        timeoutMs: Long = 120_000
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val launch = ProotLaunchConfig.forGuestCommand(ctx, argv)
        val pb = ProcessBuilder(launch.argv).redirectErrorStream(true)
        pb.environment().clear()
        launch.env.forEach { (k, v) -> pb.environment()[k] = v }
        val p = pb.start()
        val out = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        val buf = ByteArray(4096)
        while (true) {
            if (System.currentTimeMillis() > deadline) {
                p.destroyForcibly()
                return@withContext -1 to out.toString() + "\n[timeout]"
            }
            val avail = try {
                p.inputStream.available()
            } catch (_: Exception) {
                0
            }
            if (avail > 0 || p.isAlive) {
                val n = try {
                    p.inputStream.read(buf)
                } catch (_: Exception) {
                    -1
                }
                if (n > 0) {
                    out.append(String(buf, 0, n))
                    if (out.length > 200_000) out.delete(0, out.length - 150_000)
                } else if (n < 0 && !p.isAlive) break
                else if (!p.isAlive && avail == 0) break
                else Thread.sleep(10)
            } else if (!p.isAlive) break
            else Thread.sleep(20)
        }
        val code = try {
            p.waitFor()
        } catch (_: Exception) {
            -1
        }
        code to out.toString()
    }

    /**
     * PASS only if every critical check succeeds and output is consistent with Alpine, not Android shell.
     */
    suspend fun selfTest(ctx: Context): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        if (!ProotInstaller.isInstalled(ctx)) {
            return@withContext "OVERALL: FAIL\nreason: proot not installed"
        }
        if (!RootfsBootstrap.rootfsReady(ctx)) {
            return@withContext "OVERALL: FAIL\nreason: Alpine rootfs not ready"
        }
        val prootVer = ProotInstaller.versionOrNull(ctx)
        sb.appendLine("proot --version: ${prootVer ?: "FAIL (no output)"}")
        if (prootVer.isNullOrBlank()) {
            return@withContext sb.appendLine("OVERALL: FAIL").toString()
        }

        val cases = listOf(
            TestCase("alpine-release", listOf("/bin/cat", "/etc/alpine-release")),
            TestCase("uname", listOf("/bin/uname", "-m")),
            TestCase("id", listOf("/usr/bin/id")),
            TestCase("pwd", listOf("/bin/pwd")),
            TestCase("apk", listOf("/sbin/apk", "--version"), mustContain = "apk")
        )
        // Prefer /sbin/apk then /usr/bin/apk
        val results = mutableListOf<TestResult>()
        for (c in cases) {
            val argv = if (c.name == "apk") {
                when {
                    File(VirtualTermuxManager.prootRootfs(ctx), "sbin/apk").exists() ->
                        listOf("/sbin/apk", "--version")
                    File(VirtualTermuxManager.prootRootfs(ctx), "usr/bin/apk").exists() ->
                        listOf("/usr/bin/apk", "--version")
                    else -> c.argv
                }
            } else c.argv
            val (code, out) = try {
                run(ctx, argv, 60_000)
            } catch (e: Exception) {
                -1 to (e.message ?: "exception")
            }
            val trimmed = out.trim()
            val looksAndroid =
                trimmed.contains("/system/") ||
                    trimmed.contains("toybox") ||
                    (c.name == "pwd" && trimmed == "/") // weak
            val pass = when (c.name) {
                "alpine-release" -> code == 0 && trimmed.isNotEmpty() && !trimmed.contains("No such file")
                "uname" -> code == 0 && trimmed.matches(Regex("(?i)(aarch64|armv7l|armv8l|x86_64|i686|arm).*"))
                "id" -> code == 0 && (trimmed.contains("uid=") || trimmed.contains("root"))
                "pwd" -> code == 0 && trimmed.isNotEmpty()
                "apk" -> code == 0 && (c.mustContain == null || trimmed.contains(c.mustContain!!, ignoreCase = true))
                else -> code == 0
            } && !looksAndroid
            val detail = when {
                code != 0 -> "exit=$code"
                looksAndroid -> "output looks like Android host, not Alpine guest"
                !pass -> "unexpected output"
                else -> "ok"
            }
            results.add(TestResult(c.name, pass, code, trimmed.take(200), detail))
            sb.appendLine("${if (pass) "PASS" else "FAIL"} ${c.name}: exit=$code detail=$detail")
            sb.appendLine("  out: ${trimmed.take(120)}")
        }
        val overall = results.all { it.pass }
        sb.appendLine("OVERALL: ${if (overall) "PASS" else "FAIL"}")
        if (!overall) {
            sb.appendLine("Alpine is NOT marked working. Fix FAIL lines above.")
        }
        sb.toString()
    }
}
