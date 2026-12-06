package com.localfm.app.vtermux

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One interactive shell session backed by a real OS process (not a fake terminal).
 * On stock Android this is typically /system/bin/sh (mksh/toybox) — not full glibc Linux
 * unless the user bootstraps PRoot userspace separately.
 */
class TerminalSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    private val home: File,
    private val cwd: File,
    private val env: Map<String, String>,
    private val command: List<String>,
    private val scope: CoroutineScope,
    private val maxOutputChars: Int = 120_000
) {
    private var process: Process? = null
    private var writer: OutputStreamWriter? = null
    private val closed = AtomicBoolean(false)
    private val jobs = mutableListOf<Job>()
    private val outputLock = Any()
    private val buffer = StringBuilder()
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()
    @Volatile var lastExitCode: Int? = null
        private set
    @Volatile var running: Boolean = false
        private set

    fun snapshot(): String = synchronized(outputLock) { buffer.toString() }

    fun addListener(l: (String) -> Unit) {
        listeners.add(l)
        l(snapshot())
    }

    fun removeListener(l: (String) -> Unit) {
        listeners.remove(l)
    }

    private fun append(chunk: String) {
        synchronized(outputLock) {
            buffer.append(chunk)
            if (buffer.length > maxOutputChars) {
                buffer.delete(0, buffer.length - maxOutputChars)
            }
        }
        listeners.forEach { it(chunk) }
    }

    suspend fun start() = withContext(Dispatchers.IO) {
        if (closed.get()) error("Session closed")
        home.mkdirs()
        cwd.mkdirs()
        val pb = ProcessBuilder(command)
            .directory(cwd)
            .redirectErrorStream(true)
        val envMap = pb.environment()
        envMap.clear()
        env.forEach { (k, v) -> envMap[k] = v }
        envMap["HOME"] = home.absolutePath
        envMap["PWD"] = cwd.absolutePath
        envMap["TERM"] = "xterm-256color"
        if (!envMap.containsKey("PATH")) {
            envMap["PATH"] = "/system/bin:/system/xbin:/product/bin:${home.absolutePath}/bin"
        }
        process = pb.start()
        writer = OutputStreamWriter(process!!.outputStream, Charsets.UTF_8)
        running = true
        append("[session $title started · cmd=${command.joinToString(" ")} · cwd=${cwd.absolutePath}]\n")
        val job = scope.launch(Dispatchers.IO) {
            try {
                BufferedReader(InputStreamReader(process!!.inputStream, Charsets.UTF_8)).use { br ->
                    val buf = CharArray(2048)
                    while (true) {
                        val n = br.read(buf)
                        if (n < 0) break
                        append(String(buf, 0, n))
                    }
                }
            } catch (_: Exception) {
            } finally {
                val code = try {
                    process?.waitFor() ?: -1
                } catch (_: Exception) {
                    -1
                }
                lastExitCode = code
                running = false
                append("\n[process exited: $code]\n")
            }
        }
        jobs.add(job)
    }

    fun write(line: String) {
        if (closed.get()) return
        try {
            writer?.write(line)
            if (!line.endsWith("\n")) writer?.write("\n")
            writer?.flush()
            // echo locally so user sees input
            append(if (line.endsWith("\n")) line else "$line\n")
        } catch (e: Exception) {
            append("[write error: ${e.message}]\n")
        }
    }

    fun interrupt() {
        try {
            process?.destroy()
        } catch (_: Exception) {
        }
    }

    fun destroyForcibly() {
        try {
            process?.destroyForcibly()
        } catch (_: Exception) {
        }
        close()
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            writer?.close()
        } catch (_: Exception) {
        }
        try {
            process?.destroy()
        } catch (_: Exception) {
        }
        jobs.forEach { it.cancel() }
        jobs.clear()
        running = false
    }
}
