package com.mlmvpn.lite

import org.json.JSONArray
import org.json.JSONObject

/**
 * Builds the Xray JSON config for a profile, following the same shape the mlmvpn
 * project generates and ships as its Iran default:
 *
 *   inbounds:  "tun" (protocol "tun", takes the VPN fd) + "mixed" socks + probe http
 *   outbounds: the profile's proxy outbound, freedom (direct), blackhole (blocked), dns-out
 *   routing:   user DNS -> internal resolver; resolver's own queries -> direct;
 *              Iran domains/IPs -> direct; Iran hijack ranges -> blocked; rest -> proxy
 *
 * DNS works like the shipped mlmvpn configs do: plaintext resolution goes out direct
 * (an Iranian ISP resolver still answers), the traffic itself goes through the tunnel.
 */
object XrayConfig {

    const val MTU = 1420
    /** The tunnel's own local ports (the tunnel and in-app browsing through it). */
    const val SOCKS_PORT = 10808
    const val HTTP_PORT = 20808
    /** Ports for throwaway measurement cores: MUST differ from the tunnel's, so a test
     *  never collides with the tunnel's core that holds 10808/20808 while it is connected. */
    const val TEST_SOCKS_PORT = 10818
    const val TEST_HTTP_PORT = 20818

    /** Build the full config. [includeTun] false -> proxy-only core (latency tests, unique ports). */
    fun build(profile: Profile, includeTun: Boolean): String {
        val json = JSONObject()

        val log = JSONObject()
        log.put("loglevel", "warning")
        json.put("log", log)

        // ---- DNS ------------------------------------------------------------
        val dns = JSONObject()
        dns.put("queryStrategy", "UseSystem")
        val dnsServers = JSONArray()
        dnsServers.put(JSONObject().apply {
            put("address", "78.157.42.100") // Shekan: answers Iran domains, unreachable abroad
            put("domains", JSONArray().put("geosite:category-ir").put("domain:ir"))
            put("skipFallback", true)
        })
        dnsServers.put(JSONObject().apply { put("address", "1.1.1.1") })
        dnsServers.put(JSONObject().apply { put("address", "8.8.8.8") })
        dns.put("servers", dnsServers)
        json.put("dns", dns)

        // ---- inbounds ---------------------------------------------------------
        // The tun inbound follows the official Xray-core schema (proxy/tun/README.md):
        //   port 0  — the tun inbound never listens, but the field must exist;
        //   settings only carries what Xray knows (mtu, name). sing-box fields like
        //   autoRoute / strictRoute / endpoint / stack DO NOT exist in Xray and are
        //   dropped here. On Android the core picks the VpnService fd up from the
        //   "xray.tun.fd" env var, which startLoop sets for us.
        val inbounds = JSONArray()
        if (includeTun) {
            val tun = JSONObject()
            tun.put("protocol", "tun")
            tun.put("tag", "tun2socks")
            tun.put("port", 0)
            tun.put("settings", JSONObject().apply {
                put("name", "npv0")
                put("mtu", MTU)
            })
            tun.put("sniffing", JSONObject().apply {
                put("enabled", true)
                put("destOverride", JSONArray().put("http").put("tls").put("quic"))
                put("routeOnly", false)
            })
            inbounds.put(tun)
        }
        val socks = JSONObject()
        socks.put("port", if (includeTun) SOCKS_PORT else TEST_SOCKS_PORT)
        socks.put("listen", "127.0.0.1")
        socks.put("protocol", "mixed")
        socks.put("tag", "socks")
        socks.put("settings", JSONObject().apply {
            put("auth", "noauth")
            put("udp", true)
        })
        socks.put("sniffing", JSONObject().apply {
            put("enabled", true)
            put("destOverride", JSONArray().put("http").put("tls").put("quic"))
        })
        inbounds.put(socks)
        val http = JSONObject()
        http.put("port", if (includeTun) HTTP_PORT else TEST_HTTP_PORT)
        http.put("listen", "127.0.0.1")
        http.put("protocol", "http")
        http.put("tag", "http")
        inbounds.put(http)
        json.put("inbounds", inbounds)

        // ---- outbounds ---------------------------------------------------------
        val outbounds = JSONArray()
        outbounds.put(proxyOutbound(profile))
        outbounds.put(JSONObject().apply {
            put("protocol", "freedom")
            put("tag", "direct")
            put("settings", JSONObject().apply { put("domainStrategy", "UseIP") })
        })
        outbounds.put(JSONObject().apply {
            put("protocol", "blackhole")
            put("tag", "blocked")
            put("settings", JSONObject().apply { put("response", JSONObject().put("type", "http")) })
        })
        outbounds.put(JSONObject().apply {
            put("protocol", "dns")
            put("tag", "dns-out")
            put("settings", JSONObject())
        })
        json.put("outbounds", outbounds)

        // ---- routing -----------------------------------------------------------
        val routing = JSONObject()
        routing.put("domainStrategy", "AsIs")
        val rules = JSONArray()

        // User DNS queries (from the tun or the local socks) -> internal resolver
        rules.put(JSONObject().apply {
            put("type", "field")
            val tags = JSONArray()
            if (includeTun) tags.put("tun2socks")
            tags.put("socks")
            put("inboundTag", tags)
            put("port", 53)
            put("outboundTag", "dns-out")
        })
        // The resolver's own upstream queries -> direct (ISP resolvers still answer)
        rules.put(JSONObject().apply {
            put("type", "field")
            put("port", 53)
            put("outboundTag", "direct")
        })
        // Iran's censorship block-page ranges: fail fast instead of paying proxy latency
        rules.put(JSONObject().apply {
            put("type", "field")
            put("ip", JSONArray().put("10.10.34.0/24").put("2001:4188:2:600::/64"))
            put("outboundTag", "blocked")
        })
        // Iranian sites stay direct
        rules.put(JSONObject().apply {
            put("type", "field")
            put("domain", JSONArray().put("geosite:category-ir").put("domain:ir"))
            put("outboundTag", "direct")
        })
        rules.put(JSONObject().apply {
            put("type", "field")
            put("ip", JSONArray().put("geoip:ir").put("geoip:private"))
            put("outboundTag", "direct")
        })
        if (profile.kind == "aether") {
            rules.put(JSONObject().apply {
                put("type", "field")
                put("network", "udp")
                put("port", "443")
                put("outboundTag", "blocked")
            })
        }
        routing.put("rules", rules)
        json.put("routing", routing)

        return json.toString()
    }

    // ------------------------------------------------------------------ proxy

    private fun proxyOutbound(profile: Profile): JSONObject = when (profile.kind) {
        "vless" -> vlessOutbound(profile.uri)
        "vmess" -> vmessOutbound(profile.uri)
        "trojan" -> trojanOutbound(profile.uri)
        "ss" -> ssOutbound(profile.uri)
        "warp" -> warpOutbound(profile.uri)
        "aether" -> aetherOutbound()
        else -> throw IllegalArgumentException("unknown kind ${profile.kind}")
    }

    /**
     * The WARP engine's outbound: exactly the wireguard shape XrayJsonGenerator builds for
     * mlmvpn (same peer key, same endpoint, reserved from client_id) on the WARP account the
     * engine registered. The link's base64 payload carries the account.
     */
    private fun warpOutbound(link: String): JSONObject {
        val payload = com.mlmvpn.lite.engines.WarpEngine.decodePayload(link)
            ?: throw IllegalArgumentException("bad warp link")
        val res = payload.optJSONArray("res") ?: org.json.JSONArray()
        val reserved = JSONArray()
        for (i in 0 until res.length()) reserved.put(res.optInt(i))
        val v4 = payload.optString("v4").ifBlank { "172.16.0.2/32" }
        val v6 = payload.optString("v6").ifBlank { "2606:4700:110:8888::1/128" }
        val outbound = JSONObject()
        outbound.put("protocol", "wireguard")
        outbound.put("tag", "proxy")
        outbound.put("settings", JSONObject().apply {
            put("secretKey", payload.getString("priv"))
            put("address", JSONArray().put(v4).put(v6))
            put("mtu", 1280)
            put("reserved", reserved)
            put("peers", JSONArray().put(JSONObject().apply {
                put("publicKey", com.mlmvpn.lite.engines.WarpEngine.publicKeyOf(payload))
                put("endpoint", "${com.mlmvpn.lite.engines.WarpEngine.WG_HOST}:${com.mlmvpn.lite.engines.WarpEngine.WG_PORT}")
                put("allowedIPs", JSONArray().put("0.0.0.0/0").put("::/0"))
            }))
        })
        return outbound
    }

    /**
     * The Aether engine's outbound: the engine (libaether.so, spawned by LiteVpnService
     * before the core starts) opens its own local SOCKS5 on 127.0.0.1:1819 and tunnels it
     * into Cloudflare WARP itself. All traffic the Xray core accepts goes out through that
     * listener. QUIC is blocked so browsers fall back to TCP: a SOCKS outbound cannot carry
     * UDP, and a broken QUIC path would look like "connected but pages don't load".
     */
    private fun aetherOutbound(): JSONObject = JSONObject().apply {
        put("protocol", "socks")
        put("tag", "proxy")
        put("settings", JSONObject().apply {
            put("servers", JSONArray().put(JSONObject().apply {
                put("address", com.mlmvpn.lite.engines.AetherEngine.SOCKS_HOST)
                put("port", com.mlmvpn.lite.engines.AetherEngine.SOCKS_PORT)
            }))
        })
    }

    private fun vlessOutbound(link: String): JSONObject {
        val p = LinkUri.parse(link) ?: throw IllegalArgumentException("bad vless link")
        val q = p.query
        val outbound = JSONObject()
        outbound.put("protocol", "vless")
        outbound.put("tag", "proxy")
        val users = JSONObject()
        users.put("id", p.userInfo ?: "")
        users.put("encryption", "none")
        users.put("flow", q["flow"] ?: "")
        users.put("level", 8)
        outbound.put("settings", JSONObject().apply {
            put("vnext", JSONArray().put(JSONObject().apply {
                put("address", p.host)
                put("port", p.port)
                put("users", JSONArray().put(users))
            }))
        })
        outbound.put("streamSettings", streamSettings(q, q["security"] ?: "none", q["type"] ?: "tcp"))
        val mux = JSONObject()
        mux.put("enabled", false)
        mux.put("concurrency", -1)
        outbound.put("mux", mux)
        return outbound
    }

    private fun vmessOutbound(link: String): JSONObject {
        val raw = link.substring("vmess://".length)
        val decoded = String(B64.decode(raw) ?: throw IllegalArgumentException("bad vmess base64"))
        val j = JSONObject(decoded)
        val outbound = JSONObject()
        outbound.put("protocol", "vmess")
        outbound.put("tag", "proxy")
        val users = JSONObject()
        users.put("id", j.optString("id"))
        users.put("alterId", j.optInt("aid", 0))
        users.put("security", j.optString("scy").ifBlank { "auto" })
        users.put("level", 8)
        outbound.put("settings", JSONObject().apply {
            put("vnext", JSONArray().put(JSONObject().apply {
                put("address", j.optString("add"))
                put("port", (j.opt("port") as? String)?.toIntOrNull() ?: j.optInt("port", 0))
                put("users", JSONArray().put(users))
            }))
        })
        val q = HashMap<String, String>()
        j.optString("net").takeIf { it.isNotBlank() }?.let { q["type"] = it }
        j.optString("tls").takeIf { it.isNotBlank() && it != "none" }?.let { q["security"] = it }
        j.optString("sni").takeIf { it.isNotBlank() }?.let { q["sni"] = it }
        j.optString("host").takeIf { it.isNotBlank() }?.let { q["host"] = it }
        j.optString("path").takeIf { it.isNotBlank() }?.let { q["path"] = it }
        j.optString("serviceName").takeIf { it.isNotBlank() }?.let { q["serviceName"] = it }
        j.optString("alpn").takeIf { it.isNotBlank() }?.let { q["alpn"] = it }
        j.optString("fp").takeIf { it.isNotBlank() }?.let { q["fp"] = it }
        val net = q["type"] ?: "tcp"
        val security = q["security"] ?: "none"
        outbound.put("streamSettings", streamSettings(q, security, net))
        val mux = JSONObject()
        mux.put("enabled", false)
        mux.put("concurrency", -1)
        outbound.put("mux", mux)
        return outbound
    }

    private fun trojanOutbound(link: String): JSONObject {
        val p = LinkUri.parse(link) ?: throw IllegalArgumentException("bad trojan link")
        val q = p.query
        val outbound = JSONObject()
        outbound.put("protocol", "trojan")
        outbound.put("tag", "proxy")
        val server = JSONObject()
        server.put("address", p.host)
        server.put("port", p.port)
        server.put("password", p.userInfo ?: "")
        server.put("level", 8)
        outbound.put("settings", JSONObject().apply {
            put("servers", JSONArray().put(server))
        })
        val security = q["security"]?.takeIf { it != "none" } ?: "tls"
        outbound.put("streamSettings", streamSettings(q, security, q["type"] ?: "tcp"))
        val mux = JSONObject()
        mux.put("enabled", false)
        mux.put("concurrency", -1)
        outbound.put("mux", mux)
        return outbound
    }

    private fun ssOutbound(link: String): JSONObject {
        // canonical link built by ConfigParser: ss://base64(method:pass)@host:port#name
        val body = link.substring("ss://".length)
        val hashIdx = body.indexOf('#')
        val main = if (hashIdx >= 0) body.substring(0, hashIdx) else body
        val qIdx = main.indexOf('?')
        val base = if (qIdx >= 0) main.substring(0, qIdx) else main
        val at = base.lastIndexOf('@')
        if (at <= 0) throw IllegalArgumentException("bad ss link")
        val decoded = String(B64.decode(base.substring(0, at)) ?: throw IllegalArgumentException("bad ss userinfo"))
        val idx = decoded.indexOf(':')
        if (idx <= 0) throw IllegalArgumentException("bad ss userinfo")
        val method = decoded.substring(0, idx)
        val pass = decoded.substring(idx + 1)
        val hostPort = base.substring(at + 1)
        val colon = hostPort.lastIndexOf(':')
        if (colon <= 0) throw IllegalArgumentException("bad ss hostport")
        val host = hostPort.substring(0, colon).removeSurrounding("[", "]")
        val port = hostPort.substring(colon + 1).toIntOrNull() ?: throw IllegalArgumentException("bad ss port")

        val outbound = JSONObject()
        outbound.put("protocol", "shadowsocks")
        outbound.put("tag", "proxy")
        val server = JSONObject()
        server.put("address", host)
        server.put("port", port)
        server.put("method", method)
        server.put("password", pass)
        server.put("level", 8)
        outbound.put("settings", JSONObject().apply {
            put("servers", JSONArray().put(server))
        })
        return outbound
    }

    // ------------------------------------------------------- stream settings

    private fun streamSettings(q: Map<String, String>, security: String, networkIn: String): JSONObject {
        val ss = JSONObject()
        var network = networkIn
        if (network == "splithttp") network = "xhttp"
        ss.put("network", network)

        when (security) {
            "tls" -> {
                val tls = JSONObject()
                tls.put("serverName", q["sni"] ?: q["host"] ?: "")
                tls.put("allowInsecure", q["allowInsecure"] == "1" || q["insecure"] == "1")
                q["alpn"]?.takeIf { it.isNotBlank() }?.let {
                    tls.put("alpn", JSONArray().apply { it.split(',').forEach { a -> put(a.trim()) } })
                }
                tls.put("fingerprint", q["fp"]?.takeIf { it.isNotBlank() } ?: "chrome")
                ss.put("security", "tls")
                ss.put("tlsSettings", tls)
            }
            "reality" -> {
                val reality = JSONObject()
                reality.put("show", false)
                reality.put("fingerprint", q["fp"]?.takeIf { it.isNotBlank() } ?: "chrome")
                reality.put("serverName", q["sni"] ?: "")
                reality.put("publicKey", q["pbk"] ?: "")
                reality.put("shortId", q["sid"] ?: "")
                reality.put("spiderX", q["spx"]?.takeIf { it.isNotBlank() } ?: "/")
                ss.put("security", "reality")
                ss.put("realitySettings", reality)
            }
            else -> ss.put("security", "none")
        }

        when (network) {
            "ws" -> {
                val ws = JSONObject()
                ws.put("path", q["path"]?.takeIf { it.isNotBlank() } ?: "/")
                q["host"]?.takeIf { it.isNotBlank() }?.let { ws.put("headers", JSONObject().put("Host", it)) }
                ss.put("wsSettings", ws)
            }
            "grpc" -> {
                val grpc = JSONObject()
                grpc.put("serviceName", q["serviceName"] ?: "")
                grpc.put("multiMode", q["mode"] == "multi")
                ss.put("grpcSettings", grpc)
            }
            "httpupgrade" -> {
                val hu = JSONObject()
                hu.put("path", q["path"]?.takeIf { it.isNotBlank() } ?: "/")
                q["host"]?.takeIf { it.isNotBlank() }?.let { hu.put("host", it) }
                ss.put("httpupgradeSettings", hu)
            }
            "xhttp" -> {
                val xh = JSONObject()
                xh.put("path", q["path"]?.takeIf { it.isNotBlank() } ?: "/")
                q["host"]?.takeIf { it.isNotBlank() }?.let { xh.put("host", it) }
                xh.put("mode", q["mode"]?.takeIf { it.isNotBlank() } ?: "auto")
                ss.put("xhttpSettings", xh)
            }
            "tcp" -> {
                if (q["headerType"] == "http") {
                    val tcp = JSONObject()
                    val req = JSONObject()
                    req.put("version", "1.1")
                    val headers = JSONObject()
                    val hostHeader = q["host"]?.takeIf { it.isNotBlank() } ?: ""
                    if (hostHeader.isNotBlank()) headers.put("Host", hostHeader)
                    req.put("headers", headers)
                    tcp.put("request", req)
                    tcp.put("type", "http")
                    ss.put("tcpSettings", tcp)
                }
                // plain tcp: nothing extra
            }
        }
        return ss
    }
}
