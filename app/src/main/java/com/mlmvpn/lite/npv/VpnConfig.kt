package com.mlmvpn.lite.npv

import com.mlmvpn.lite.B64
import com.mlmvpn.lite.LinkUri
import org.json.JSONObject

/**
 * One parsed share link, with the fields «NPV» needs to tell two configs apart ([keyOf] in
 * [NpvEngine]), to knock on a server's port ([address], [port]), and to pin a server name onto its
 * real address ([pinned]) the way a connect dials it.
 *
 * The app's own engine runs the link itself through [com.mlmvpn.lite.ConfigParser]; this class only
 * reads it, so the schemes here are the ones the engine takes: vless, vmess, trojan, ss.
 */
data class VpnConfig(
    val protocol: String,
    val address: String,
    val port: Int,
    /** uuid for vless/vmess, password for trojan, method:password for ss. */
    val uuid: String,
    val password: String,
    /** ss cipher. */
    val method: String,
    /** ws / grpc / xhttp / tcp-http. */
    val network: String,
    val wsHost: String,
    val wsPath: String,
    val xhttpHost: String,
    val xhttpPath: String,
    val serviceName: String,
    val sni: String,
    val publicKey: String,
    /** The uri this was parsed from, kept so [pinned] can rebuild it. */
    val source: String = "",
) {
    companion object {

        private val SCHEMES = listOf("vless://", "vmess://", "trojan://", "ss://", "warp://", "aether://")

        /** Parse a share link, or null when it is not one the engine can run. */
        fun parseUri(uri: String): VpnConfig? {
            val u = uri.trim()
            val proto = SCHEMES.firstOrNull { u.startsWith(it) } ?: return null
            return try {
                when (proto) {
                    "vmess://" -> parseVmess(u)
                    "ss://" -> parseSs(u)
                    "warp://" -> parseWarp(u)
                    "aether://" -> parseAether(u)
                    else -> parseLinkUri(u, proto.removeSuffix("://"))
                }
            } catch (_: Exception) { null }
        }

        /**
         * warp://base64(json)#name — the payload WarpEngine packs (private key, addresses,
         * reserved bytes, peer key). The address is the endpoint IP literal, so the dial
         * needs no name lookup and no pinning.
         */
        private fun parseWarp(u: String): VpnConfig? {
            val json = com.mlmvpn.lite.engines.WarpEngine.decodePayload(u) ?: return null
            if (json.optString("priv").isBlank()) return null
            return VpnConfig(
                protocol = "warp",
                address = com.mlmvpn.lite.engines.WarpEngine.WG_IP,
                port = com.mlmvpn.lite.engines.WarpEngine.WG_PORT,
                uuid = "",
                password = json.optString("priv"),
                method = "",
                network = "",
                wsHost = "", wsPath = "", xhttpHost = "", xhttpPath = "", serviceName = "",
                sni = "",
                publicKey = json.optString("pk"),
                source = u,
            )
        }

        /**
         * aether://warp#name — the Aether engine's profile selector. The engine dials WARP
         * itself; the "address" here is its local SOCKS5 listener, which is also what [keyOf]
         * and the port-knock read.
         */
        private fun parseAether(u: String): VpnConfig? {
            return VpnConfig(
                protocol = "aether",
                address = com.mlmvpn.lite.engines.AetherEngine.SOCKS_HOST,
                port = com.mlmvpn.lite.engines.AetherEngine.SOCKS_PORT,
                uuid = "",
                password = "",
                method = "",
                network = "",
                wsHost = "", wsPath = "", xhttpHost = "", xhttpPath = "", serviceName = "",
                sni = "",
                publicKey = "",
                source = u,
            )
        }

        private fun parseLinkUri(u: String, proto: String): VpnConfig? {
            val p = LinkUri.parse(u) ?: return null
            val q = p.query
            return VpnConfig(
                protocol = proto,
                address = p.host,
                port = p.port,
                uuid = p.userInfo ?: "",
                password = "",
                method = "",
                network = (q["type"] ?: "tcp").ifBlank { "tcp" },
                wsHost = q["host"] ?: "",
                wsPath = q["path"] ?: "",
                xhttpHost = q["host"] ?: "",
                xhttpPath = q["path"] ?: "",
                serviceName = q["serviceName"] ?: "",
                sni = q["sni"] ?: "",
                publicKey = q["pbk"] ?: "",
                source = u,
            )
        }

        private fun parseVmess(u: String): VpnConfig? {
            val raw = u.substring("vmess://".length)
            val json = JSONObject(String(B64.decode(raw) ?: return null))
            val add = json.optString("add")
            if (add.isBlank()) return null
            val port = (json.opt("port") as? String)?.toIntOrNull() ?: json.optInt("port", 0)
            if (port <= 0) return null
            return VpnConfig(
                protocol = "vmess",
                address = add,
                port = port,
                uuid = json.optString("id"),
                password = "",
                method = "",
                network = json.optString("net").ifBlank { "tcp" },
                wsHost = json.optString("host"),
                wsPath = json.optString("path"),
                xhttpHost = json.optString("host"),
                xhttpPath = json.optString("path"),
                serviceName = json.optString("serviceName"),
                sni = json.optString("sni"),
                publicKey = "",
                source = u,
            )
        }

        private fun parseSs(u: String): VpnConfig? {
            val body = u.substring("ss://".length)
            val hashIdx = body.indexOf('#')
            val main = if (hashIdx >= 0) body.substring(0, hashIdx) else body
            val qIdx = main.indexOf('?')
            val base = if (qIdx >= 0) main.substring(0, qIdx) else main
            if (base.contains('@')) {
                val at = base.lastIndexOf('@')
                val decoded = String(B64.decode(base.substring(0, at)) ?: base.substring(0, at).toByteArray())
                val idx = decoded.indexOf(':')
                if (idx <= 0) return null
                val hostPort = base.substring(at + 1)
                val colon = hostPort.lastIndexOf(':')
                if (colon <= 0) return null
                val host = hostPort.substring(0, colon).removeSurrounding("[", "]")
                val port = hostPort.substring(colon + 1).trim('/').toIntOrNull() ?: return null
                if (port <= 0) return null
                return VpnConfig("ss", host, port, "", decoded.substring(idx + 1), decoded.substring(0, idx),
                    "tcp", "", "", "", "", "", "", "", u)
            }
            val decoded = String(B64.decode(base) ?: return null)
            val idx = decoded.indexOf(':')
            if (idx <= 0) return null
            val rest = decoded.substring(idx + 1)
            val at = rest.lastIndexOf('@')
            if (at <= 0) return null
            val hostPort = rest.substring(at + 1)
            val colon = hostPort.lastIndexOf(':')
            if (colon <= 0) return null
            val host = hostPort.substring(0, colon).removeSurrounding("[", "]")
            val port = hostPort.substring(colon + 1).toIntOrNull() ?: return null
            if (port <= 0) return null
            return VpnConfig("ss", host, port, "", rest.substring(0, at), decoded.substring(0, idx),
                "tcp", "", "", "", "", "", "", "", u)
        }
    }

    private fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8")

    /**
     * The same config with its address pinned onto [ip]: the server name keeps its job as the TLS
     * name and the Host header, but the dial goes to the IP, so the line's own resolver cannot
     * answer it with the filter's address. Null when the link cannot be rebuilt.
     */
    fun pinned(ip: String): String? {
        val u = source
        if (u.isBlank()) return null
        val host = address.trim('[', ']')
        if (ip.isBlank() || ip == host) return u
        return try {
            when (protocol) {
                "vmess" -> {
                    val json = JSONObject(String(B64.decode(u.substring("vmess://".length)) ?: return null))
                    json.put("add", ip)
                    "vmess://" + B64.encodeToString(json.toString().toByteArray())
                }
                "ss" -> {
                    val body = u.substring("ss://".length)
                    val hashIdx = body.indexOf('#')
                    val frag = if (hashIdx >= 0) body.substring(hashIdx) else ""
                    val main = if (hashIdx >= 0) body.substring(0, hashIdx) else body
                    val qIdx = main.indexOf('?')
                    val base = if (qIdx >= 0) main.substring(0, qIdx) else main
                    val at = base.lastIndexOf('@')
                    if (at <= 0) return null
                    val hostPort = base.substring(at + 1)
                    val colon = hostPort.lastIndexOf(':')
                    if (colon <= 0) return null
                    val v6 = ip.contains(':')
                    "ss://" + base.substring(0, at) + "@" + (if (v6) "[$ip]" else ip) + ":" +
                        hostPort.substring(colon + 1).trim('/') + frag
                }
                else -> {
                    val p = LinkUri.parse(u) ?: return null
                    val q = p.query.entries.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }
                    val v6 = ip.contains(':')
                    "${p.scheme}://" + (p.userInfo?.let { "$it@" } ?: "") + (if (v6) "[$ip]" else ip) +
                        ":" + p.port + (if (q.isNotBlank()) "?$q" else "") +
                        (p.fragment?.let { "#" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
                }
            }
        } catch (_: Exception) { null }
    }
}
