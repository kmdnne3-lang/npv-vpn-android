package com.mlmvpn.lite.engines

import android.content.Context
import android.util.Log
import java.io.File

/**
 * The REAL Aether engine (the «اتر» project's own core, vendored at native/aether and
 * cross-compiled to libaether.so in CI), wired exactly the way the Aether app itself runs it:
 *
 *   libaether.so is packaged in jniLibs, so Android extracts it to nativeLibraryDir with the
 *   exec bit set. We spawn it as a child process with `--bind 127.0.0.1:1819`; it provisions
 *   its own WARP identity (aether.toml in its working dir, persistent across runs), scans
 *   for a working gateway (WireGuard / MASQUE) and then ANSWERS on that SOCKS5 listener.
 *   The tunnel traffic reaches it through the Xray core's socks outbound — the same shape
 *   the Aether app uses with its hev-socks5-tunnel, minus a second tunnel core.
 *
 *   phone apps → TUN → Xray core → socks 127.0.0.1:1819 → Aether engine → WARP → Internet
 *
 * Readiness mirrors AetherProcess.kt: the engine BINDS the port as soon as it starts and
 * only starts ANSWERING once a tunnel is up ("[+] socks5 server listening on …"). So we
 * wait for that log line, not for an open port.
 */
object AetherEngine {

    private const val TAG = "AetherEngine"
    const val SOCKS_HOST = "127.0.0.1"
    const val SOCKS_PORT = 1819

    /** The engine's own word that it is serving. */
    const val SERVING_MARKER = "[+] socks5 server listening on"

    private var process: Process? = null

    @Volatile
    var servingAtMs: Long = 0L
        private set

    @Volatile
    var fatalLine: String? = null
        private set

    val isServing: Boolean get() = servingAtMs > 0L

    private val logLines = ArrayDeque<String>()
    private val logLock = Any()

    private fun log(line: String) {
        synchronized(logLock) {
            logLines.addLast(line.take(300))
            while (logLines.size > 300) logLines.removeFirst()
        }
        if (line.contains(SERVING_MARKER) && servingAtMs == 0L) {
            servingAtMs = System.currentTimeMillis()
            log("READY: $line")
        }
        val t = line.trimStart()
        if (t.startsWith("Error:")) fatalLine = t.take(400)
    }

    fun snapshotLog(): List<String> = synchronized(logLock) { logLines.toList() }

    /**
     * Start the engine. Returns false when the binary is missing (an APK split without
     * this ABI) or the process could not be spawned. Engine identity persists in the
     * app-private "aether" dir, so WARP is provisioned once, not on every connect.
     */
    fun start(context: Context): Boolean {
        stop()
        val bin = File(context.applicationInfo.nativeLibraryDir, "libaether.so")
        if (!bin.exists()) {
            log("engine binary missing: ${bin.absolutePath}")
            return false
        }
        val workDir = context.getDir("aether", Context.MODE_PRIVATE)
        workDir.mkdirs()
        servingAtMs = 0L
        fatalLine = null
        synchronized(logLock) { logLines.clear() }
        return try {
            val builder = ProcessBuilder(bin.absolutePath, "--bind", "$SOCKS_HOST:$SOCKS_PORT")
                .directory(workDir)
                .redirectErrorStream(true)
            builder.environment().apply {
                put("HOME", workDir.absolutePath)
                put("TMPDIR", workDir.absolutePath)
                // The engine links BoringSSL via the NDK's shared C++ runtime; an
                // EXECUTABLE only searches system paths + LD_LIBRARY_PATH for it.
                put("LD_LIBRARY_PATH", context.applicationInfo.nativeLibraryDir)
            }
            val proc = builder.start()
            process = proc
            log("spawned libaether.so --bind $SOCKS_HOST:$SOCKS_PORT (dir ${workDir.name})")
            Thread {
                try {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { log(it) }
                    }
                } catch (_: Throwable) {}
                val code = runCatching { proc.waitFor() }.getOrDefault(-1)
                log("engine exited (code=$code)")
                if (code != 0 && servingAtMs == 0L) {
                    Log.w(TAG, "engine died before serving: $fatalLine")
                }
            }.also { it.isDaemon = true }.start()
            true
        } catch (t: Throwable) {
            log("spawn FAILED: ${t.message}")
            false
        }
    }

    /** True once the engine answered it serves SOCKS5, within [timeoutMs]. */
    fun awaitServing(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isServing) return true
            if (process?.isAlive == false) return false
            try { Thread.sleep(250) } catch (_: InterruptedException) { return isServing }
        }
        return isServing
    }

    fun stop() {
        val p = process
        process = null
        if (p != null) {
            try { p.destroy() } catch (_: Throwable) {}
            Thread {
                try {
                    if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) {
                        p.destroyForcibly()
                    }
                } catch (_: Throwable) {}
            }.also { it.isDaemon = true }.start()
        }
        servingAtMs = 0L
    }

    fun isRunning(): Boolean = process?.isAlive == true
}
