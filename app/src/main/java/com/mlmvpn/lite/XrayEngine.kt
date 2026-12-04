package com.mlmvpn.lite

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom

/**
 * The VPN engine, wired exactly like the mlmvpn project does it:
 *
 *   libv2ray.Libv2ray.initCoreEnv(filesDir, xudpKey)
 *   libv2ray.Libv2ray.newCoreController(handler)
 *   controller.startLoop(configJson, fd)      // fd = VpnService TUN, 0 = proxy-only test
 *   controller.stopLoop()
 *
 * The same libv2ray.aar (Xray core, gomobile) the mlmvpn app ships, and the same
 * "tun" protocol inbound inside the config that takes the TUN file descriptor,
 * so the engine connects out of the box with no extra native pieces.
 */
object XrayEngine {

    private var controller: libv2ray.CoreController? = null

    /** Rolling engine log for the in-app diagnostics panel. */
    val logLines = ArrayDeque<String>()
    private val logLock = Any()

    private fun log(line: String) {
        synchronized(logLock) {
            logLines.addLast(line)
            while (logLines.size > 400) logLines.removeFirst()
        }
    }

    fun snapshotLog(): List<String> = synchronized(logLock) { logLines.toList() }

    /** geosite.dat / geoip.dat must live in filesDir before the core starts. */
    private fun ensureGeoFiles(context: Context) {
        for (name in listOf("geosite.dat", "geoip.dat")) {
            try {
                val dest = File(context.filesDir, name)
                if (dest.exists() && dest.length() >= 1000) continue
                val tmp = File(context.filesDir, "$name.part")
                context.assets.open(name).use { input ->
                    java.io.FileOutputStream(tmp).use { output -> input.copyTo(output) }
                }
                if (!tmp.renameTo(dest)) tmp.delete()
                log("copied $name into filesDir")
            } catch (e: Exception) {
                log("geofile $name failed: ${e.message}")
            }
        }
    }

    private fun randomXudpKey(): String {
        val key = ByteArray(32)
        SecureRandom().nextBytes(key)
        return Base64.encodeToString(key, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    /**
     * Start the core. [fd] is the protected TUN file descriptor of the established VPN
     * interface, or 0 for a proxy-only throwaway core (latency tests).
     */
    fun start(context: Context, configJson: String, fd: Int): Boolean = try {
        stop()
        ensureGeoFiles(context)
        libv2ray.Libv2ray.touch()
        log("starting xray core (fd=$fd, config ${configJson.length} chars)")
        libv2ray.Libv2ray.initCoreEnv(context.filesDir.absolutePath, randomXudpKey())
        val handler = object : libv2ray.CoreCallbackHandler {
            override fun onEmitStatus(status: Long, msg: String): Long {
                if (msg.isNotBlank()) log("status=$status $msg")
                return 0
            }

            override fun shutdown(): Long = 0
            override fun startup(): Long = 0
        }
        val c = libv2ray.Libv2ray.newCoreController(handler)
        c.startLoop(configJson, fd)
        controller = c
        log("xray core started OK")
        true
    } catch (t: Throwable) {
        log("xray core FAILED: ${t.message}")
        try { controller?.stopLoop() } catch (_: Throwable) {}
        controller = null
        false
    }

    fun stop() {
        try { controller?.stopLoop() } catch (_: Throwable) {}
        controller = null
    }

    fun isRunning(): Boolean = try { controller?.isRunning ?: false } catch (_: Throwable) { false }

    /** Bytes the tunnel moved since the last call, split by direction. */
    data class TrafficDelta(val up: Long, val down: Long) {
        val total: Long get() = up + down
        companion object { val ZERO = TrafficDelta(0L, 0L) }
    }

    /** org.json parses numbers as Int/Long/Double; count every shape the core may emit. */
    private fun jsonNum(v: Any?): Long = when (v) {
        is Long -> v
        is Int -> v.toLong()
        is Double -> v.toLong()
        is Number -> v.toLong()
        else -> 0L
    }

    /**
     * Bytes moved since the last call, split into uplink and downlink over every outbound
     * (the core resets its counters on read, exactly like mlmvpn's tunnelStats does).
     */
    fun pullTrafficStats(): TrafficDelta {
        val c = controller ?: return TrafficDelta.ZERO
        return try {
            val root = JSONObject(c.queryAllOutboundTrafficStats())
            var up = 0L
            var down = 0L
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                when (val v = root.opt(key)) {
                    // {"tag": {"uplink": n, "downlink": n}} — the core's real shape
                    is JSONObject -> { up += jsonNum(v.opt("uplink")); down += jsonNum(v.opt("downlink")) }
                    // a flat number under a direction key ("up:tag"/"down:tag") or a total
                    else -> if (key.startsWith("up") || key.startsWith("u:")) up += jsonNum(v) else down += jsonNum(v)
                }
            }
            TrafficDelta(up, down)
        } catch (_: Throwable) { TrafficDelta.ZERO }
    }

    /** Legacy single-number view for callers that only want the total. */
    fun pullTrafficDelta(): Long = pullTrafficStats().total

    /** Real connection test of a config without a VPN: measureOutboundDelay runs a throwaway core internally. */
    fun measureDelay(context: Context, configJson: String, testUrl: String): Long? {
        return try {
            ensureGeoFiles(context)
            libv2ray.Libv2ray.touch()
            libv2ray.Libv2ray.initCoreEnv(context.filesDir.absolutePath, randomXudpKey())
            val ms = libv2ray.Libv2ray.measureOutboundDelay(configJson, testUrl)
            if (ms < 0) null else ms
        } catch (_: Throwable) { null }
    }
}
