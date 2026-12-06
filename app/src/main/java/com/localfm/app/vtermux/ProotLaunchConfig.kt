package com.localfm.app.vtermux

import android.content.Context
import java.io.File

/**
 * Single source of truth for PRoot argv + environment.
 * Used by interactive TerminalSession and AlpineExec one-shot runs.
 */
object ProotLaunchConfig {
    data class Launch(
        val argv: List<String>,
        val env: Map<String, String>,
        val isAlpine: Boolean,
        val reasonIfNotAlpine: String?
    )

    fun tmpDir(ctx: Context): File =
        File(VirtualTermuxManager.rootDir(ctx), "tmp").also { it.mkdirs() }

    fun loaderPath(ctx: Context): String? {
        val dir = File(VirtualTermuxManager.binDir(ctx), "loader")
        if (!dir.isDirectory) return null
        return dir.listFiles()?.firstOrNull { it.isFile }?.absolutePath
    }

    fun prootBinary(ctx: Context): File? {
        val f = File(VirtualTermuxManager.binDir(ctx), "proot")
        return if (f.isFile && f.canExecute() && f.length() > 10_000) f else null
    }

    /**
     * Base proot argv up to (but not including) the guest command.
     * Guest command should be appended by caller.
     */
    fun alpineBaseArgv(ctx: Context): List<String>? {
        val proot = prootBinary(ctx) ?: return null
        if (!RootfsBootstrap.rootfsReady(ctx)) return null
        AlpineExec.ensureDns(ctx)
        val root = VirtualTermuxManager.prootRootfs(ctx).absolutePath
        val tmp = tmpDir(ctx).absolutePath
        return listOf(
            proot.absolutePath,
            "--link2symlink",
            "-0",
            "-r", root,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "$tmp:/tmp",
            "-w", "/root"
        )
    }

    fun forInteractiveShell(ctx: Context): Launch {
        val base = alpineBaseArgv(ctx)
        if (base == null) {
            val shell = VirtualTermuxManager.resolveShell()
            return Launch(
                argv = listOf(shell),
                env = VirtualTermuxManager.baseEnv(ctx),
                isAlpine = false,
                reasonIfNotAlpine = when {
                    prootBinary(ctx) == null -> "proot binary missing or not executable"
                    !RootfsBootstrap.rootfsReady(ctx) -> "Alpine rootfs not installed"
                    else -> "cannot build proot argv"
                }
            )
        }
        val env = VirtualTermuxManager.baseEnv(ctx).toMutableMap()
        env["PROOT_TMP_DIR"] = tmpDir(ctx).absolutePath
        loaderPath(ctx)?.let { env["PROOT_LOADER"] = it }
        env["VT_SHELL_KIND"] = "alpine"
        return Launch(
            argv = base + listOf("/bin/sh", "-l"),
            env = env,
            isAlpine = true,
            reasonIfNotAlpine = null
        )
    }

    fun forGuestCommand(ctx: Context, guestArgv: List<String>): Launch {
        require(guestArgv.isNotEmpty()) { "empty guest command" }
        val base = alpineBaseArgv(ctx)
            ?: error(
                when {
                    prootBinary(ctx) == null -> "proot not installed"
                    !RootfsBootstrap.rootfsReady(ctx) -> "rootfs not ready"
                    else -> "cannot launch alpine"
                }
            )
        val env = VirtualTermuxManager.baseEnv(ctx).toMutableMap()
        env["PROOT_TMP_DIR"] = tmpDir(ctx).absolutePath
        loaderPath(ctx)?.let { env["PROOT_LOADER"] = it }
        env["VT_SHELL_KIND"] = "alpine"
        return Launch(base + guestArgv, env, isAlpine = true, reasonIfNotAlpine = null)
    }
}
