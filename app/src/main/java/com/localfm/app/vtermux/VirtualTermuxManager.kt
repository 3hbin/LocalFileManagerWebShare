package com.localfm.app.vtermux

import android.content.Context
import android.os.Build
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object VirtualTermuxManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val sessions = linkedMapOf<String, TerminalSession>()
    private var envOverrides = mutableMapOf<String, String>()

    fun rootDir(ctx: Context): File =
        File(ctx.filesDir, "virtual_termux").also { it.mkdirs() }

    fun homeDir(ctx: Context): File =
        File(rootDir(ctx), "home").also { it.mkdirs() }

    fun binDir(ctx: Context): File =
        File(rootDir(ctx), "bin").also { it.mkdirs() }

    fun prootRootfs(ctx: Context): File =
        File(rootDir(ctx), "rootfs")

    /** Prefer available shells on device. */
    /**
     * Command argv to start an interactive shell.
     * Uses PRoot + Alpine rootfs when both are available; otherwise Android sh.
     */
    fun shellArgv(ctx: Context): List<String> {
        val proot = File(binDir(ctx), "proot")
        val rootfs = prootRootfs(ctx)
        if (proot.isFile && proot.canExecute() && RootfsBootstrap.rootfsReady(ctx)) {
            File(rootDir(ctx), "tmp").mkdirs()
            try { AlpineExec.ensureDns(ctx) } catch (_: Exception) {}
            return listOf(
                proot.absolutePath,
                "--link2symlink",
                "-0",
                "-r", rootfs.absolutePath,
                "-b", "/dev",
                "-b", "/proc",
                "-b", "/sys",
                "-b", File(rootDir(ctx), "tmp").absolutePath + ":/tmp",
                "-w", "/root",
                "/bin/sh", "-l"
            )
        }
        return listOf(resolveShell())
    }

    fun resolveShell(): String {
        val candidates = listOf(
            "/system/bin/sh",
            "/system/xbin/bash",
            "/system/bin/bash",
            "sh"
        )
        return candidates.firstOrNull { p ->
            if (p == "sh") true else File(p).canExecute()
        } ?: "sh"
    }

    fun baseEnv(ctx: Context): Map<String, String> {
        val home = homeDir(ctx).absolutePath
        val path = listOf(
            binDir(ctx).absolutePath,
            File(prootRootfs(ctx), "usr/bin").absolutePath,
            File(prootRootfs(ctx), "bin").absolutePath,
            "/system/bin",
            "/system/xbin",
            "/product/bin"
        ).joinToString(":")
        val map = mutableMapOf(
            "HOME" to home,
            "TMPDIR" to File(rootDir(ctx), "tmp").also { it.mkdirs() }.absolutePath,
            "PREFIX" to rootDir(ctx).absolutePath,
            "PATH" to path,
            "LANG" to "C.UTF-8",
            "VT_ANDROID_API" to Build.VERSION.SDK_INT.toString(),
            "VT_RUNTIME" to runtimeKind(ctx),
            "PROOT_TMP_DIR" to File(rootDir(ctx), "tmp").also { it.mkdirs() }.absolutePath
        )
        map.putAll(envOverrides)
        return map
    }

    fun runtimeKind(ctx: Context): String {
        return when {
            RootfsBootstrap.canEnterLinuxUserspace(ctx) -> "proot-alpine"
            RootfsBootstrap.rootfsReady(ctx) -> "alpine-rootfs-files-only"
            else -> "android-bionic-shell"
        }
    }

    fun listEnv(ctx: Context): Map<String, String> = baseEnv(ctx)

    fun setEnvVar(key: String, value: String) {
        if (key.isBlank()) return
        envOverrides[key] = value
    }

    fun removeEnvVar(key: String) {
        envOverrides.remove(key)
    }

    fun resetEnvOverrides() {
        envOverrides.clear()
    }

    suspend fun createSession(ctx: Context, title: String? = null): TerminalSession = mutex.withLock {
        if (sessions.size >= 6) error("Too many sessions (max 6)")
        val home = homeDir(ctx)
        val session = TerminalSession(
            title = title ?: "term-${sessions.size + 1}",
            home = home,
            cwd = home,
            env = baseEnv(ctx),
            command = shellArgv(ctx),
            scope = scope
        )
        session.start()
        sessions[session.id] = session
        session
    }

    fun sessions(): List<TerminalSession> = sessions.values.toList()

    fun get(id: String): TerminalSession? = sessions[id]

    suspend fun closeSession(id: String) = mutex.withLock {
        sessions.remove(id)?.close()
    }

    suspend fun closeAll() = mutex.withLock {
        sessions.values.forEach { it.destroyForcibly() }
        sessions.clear()
    }

    /** Which common tools exist on current PATH/shell environment. */
    fun probeTools(ctx: Context): Map<String, String> {
        fun canRun(vararg paths: String): String {
            val bin = paths.map { File(it) }.firstOrNull { it.isFile && it.canExecute() } ?: return "missing"
            return try {
                val p = ProcessBuilder(bin.absolutePath, "--version")
                    .redirectErrorStream(true)
                    .start()
                val out = p.inputStream.bufferedReader().readText().take(80).trim()
                val code = p.waitFor()
                if (code == 0 || out.isNotBlank()) "ok:${out.lineSequence().firstOrNull() ?: "exit=$code"}" else "fail:$code"
            } catch (e: Exception) {
                "fail:${e.message}"
            }
        }
        val homeBin = binDir(ctx)
        val rf = prootRootfs(ctx)
        return mapOf(
            "sh" to canRun("/system/bin/sh"),
            "toybox" to canRun("/system/bin/toybox"),
            "proot" to canRun(File(homeBin, "proot").path),
            "python3" to canRun(File(homeBin, "python3").path, File(rf, "usr/bin/python3").path),
            "node" to canRun(File(homeBin, "node").path, File(rf, "usr/bin/node").path),
            "git" to canRun(File(homeBin, "git").path, File(rf, "usr/bin/git").path),
            "rootfs" to if (RootfsBootstrap.rootfsReady(ctx)) "ready" else "missing",
            "linux_userspace" to if (RootfsBootstrap.canEnterLinuxUserspace(ctx)) "proot+rootfs" else "android-shell-fallback"
        )
    }
}
