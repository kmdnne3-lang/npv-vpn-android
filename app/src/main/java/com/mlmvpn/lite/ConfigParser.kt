package com.mlmvpn.lite

import org.json.JSONObject

/**
 * One connectable server. [uri] keeps the (canonical) share link; the rest is
 * what the parser extracted so the list can show name/host/port without re-parsing.
 */
data class Profile(
    val id: String,
    val name: String,
    val kind: String,          // vless | vmess | trojan | ss | warp | aether
    val host: String,
    val port: Int,
    val uri: String,
)

object ConfigParser {

    /** Parse a share link into a Profile, or null when it is not one we support. */
    fun parse(link: String): Profile? {
        val l = link.trim()
        if (l.isEmpty()) return null
        return when {
            l.startsWith("vless://") -> parseVless(l)
            l.startsWith("vmess://") -> parseVmess(l)
            l.startsWith("trojan://") -> parseTrojan(l)
            l.startsWith("ss://") -> parseSs(l)
            l.startsWith("warp://") -> parseWarp(l)
            l.startsWith("aether://") -> parseAether(l)
            else -> null
        }
    }

    /** warp://base64(payload)#name — the WARP engine's account link (VpnConfig parsed the rest). */
    private fun parseWarp(link: String): Profile? {
        val v = com.mlmvpn.lite.npv.VpnConfig.parseUri(link) ?: return null
        return Profile(newId(), "WARP · Cloudflare", "warp", v.address, v.port, link)
    }

    /**
     * aether://warp#name — the Aether engine's own profile. The engine keeps its WARP identity
     * in its app-private dir and dials Cloudflare itself (WireGuard / MASQUE with gateway
     * scanning); the link just selects this engine as the outbound.
     */
    private fun parseAether(link: String): Profile? {
        val name = link.substringAfter("#", "").ifBlank { "Aether" }
        val shown = if (name.isBlank()) "Aether" else name
        return Profile(newId(), "اتر · Aether", "aether",
            com.mlmvpn.lite.engines.AetherEngine.SOCKS_HOST,
            com.mlmvpn.lite.engines.AetherEngine.SOCKS_PORT, link)
    }

    private fun newId(): String = "p" + System.nanoTime().toString(36)

    // ---- vless://uuid@host:port?params#name -------------------------------
    private fun parseVless(link: String): Profile? {
        val p = LinkUri.parse(link) ?: return null
        // reality needs a public key, tls/ws need nothing special; validate the essentials
        if (p.query["security"] == "reality" && p.query["pbk"].isNullOrBlank()) return null
        val name = p.fragment?.takeIf { it.isNotBlank() } ?: "VLESS ${p.host}"
        return Profile(newId(), name, "vless", p.host, p.port, link)
    }

    // ---- vmess://base64(json) ---------------------------------------------
    private fun parseVmess(link: String): Profile? {
        return try {
            val raw = link.substring("vmess://".length)
            val json = JSONObject(String(B64.decode(raw) ?: return null))
            val host = json.optString("add").ifBlank { return null }
            val port = (json.opt("port") as? String)?.toIntOrNull()
                ?: json.optInt("port", 0)
            if (port <= 0) return null
            if (json.optString("id").isBlank()) return null
            val name = json.optString("ps").ifBlank { "VMess $host" }
            Profile(newId(), name, "vmess", host, port, link)
        } catch (_: Exception) { null }
    }

    // ---- trojan://password@host:port?params#name ---------------------------
    private fun parseTrojan(link: String): Profile? {
        val p = LinkUri.parse(link) ?: return null
        val name = p.fragment?.takeIf { it.isNotBlank() } ?: "Trojan ${p.host}"
        return Profile(newId(), name, "trojan", p.host, p.port, link)
    }

    // ---- ss://  (SIP002 + legacy base64) -----------------------------------
    private fun parseSs(link: String): Profile? {
        return try {
            val body = link.substring("ss://".length)
            val hashIdx = body.indexOf('#')
            val frag = if (hashIdx >= 0) body.substring(hashIdx + 1) else ""
            val name = LinkUri.decodePercent(frag).ifBlank { "Shadowsocks" }
            val main = if (hashIdx >= 0) body.substring(0, hashIdx) else body
            val qIdx = main.indexOf('?')
            val base = if (qIdx >= 0) main.substring(0, qIdx) else main

            if (base.contains('@')) {
                // SIP002: ss://base64(method:pass)@host:port
                val at = base.lastIndexOf('@')
                val decoded = String(B64.decode(base.substring(0, at)) ?: base.substring(0, at).toByteArray())
                val idx = decoded.indexOf(':')
                if (idx <= 0) return null
                val method = decoded.substring(0, idx)
                val pass = decoded.substring(idx + 1)
                val hostPort = base.substring(at + 1)
                val colon = hostPort.lastIndexOf(':')
                if (colon <= 0) return null
                val host = hostPort.substring(0, colon).removeSurrounding("[", "]")
                val port = hostPort.substring(colon + 1).trim('/').toIntOrNull() ?: return null
                if (port <= 0 || !methodAead(method)) return null
                val canonical = "ss://" + B64.encodeToString("$method:$pass".toByteArray()) + "@$host:$port" +
                    (if (frag.isNotBlank()) "#$frag" else "")
                Profile(newId(), name, "ss", host, port, canonical)
            } else {
                // legacy: ss://base64(method:pass@host:port)
                val decoded = String(B64.decode(base) ?: return null)
                val idx = decoded.indexOf(':')
                if (idx <= 0) return null
                val method = decoded.substring(0, idx)
                val rest = decoded.substring(idx + 1)
                val at = rest.lastIndexOf('@')
                if (at <= 0) return null
                val pass = rest.substring(0, at)
                val hostPort = rest.substring(at + 1)
                val colon = hostPort.lastIndexOf(':')
                if (colon <= 0) return null
                val host = hostPort.substring(0, colon).removeSurrounding("[", "]")
                val port = hostPort.substring(colon + 1).toIntOrNull() ?: return null
                if (port <= 0 || !methodAead(method)) return null
                val canonical = "ss://" + B64.encodeToString("$method:$pass".toByteArray()) + "@$host:$port" +
                    (if (frag.isNotBlank()) "#$frag" else "")
                Profile(newId(), name, "ss", host, port, canonical)
            }
        } catch (_: Exception) { null }
    }

    // AEAD ciphers only — the ones xray-core carries for shadowsocks.
    private fun methodAead(m: String): Boolean = m in setOf(
        "aes-128-gcm", "aes-256-gcm", "chacha20-poly1305", "chacha20-ietf-poly1305",
        "xchacha20-poly1305", "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm",
        "2022-blake3-chacha20-poly1305", "none"
    )

    /** Parse a whole text blob (one link per line) into profiles. */
    fun parseMany(text: String): List<Profile> =
        text.split('\n', '\r').mapNotNull { parse(it) }.distinctBy { it.uri }
}
