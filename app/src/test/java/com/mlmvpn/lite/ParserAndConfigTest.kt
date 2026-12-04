package com.mlmvpn.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the config parser + Xray JSON builder — the exact code the VPN
 * engine runs on the device. Verifies the wiring shape (tun inbound, outbounds,
 * routing rules) that the mlmvpn project's generator also emits.
 */
class ParserAndConfigTest {

    @Test
    fun `vless reality ws parses and builds full config`() {
        val link = "vless://01234567-89ab-cdef-0123-456789abcdef@example.com:443?" +
            "type=ws&security=reality&pbk=PUBL1CKEY&sni=www.example.net&sid=ab12" +
            "&fp=chrome&path=%2Fws&host=cdn.example.com#Test%20Reality"
        val p = ConfigParser.parse(link)
        assertNotNull(p)
        assertEquals("vless", p!!.kind)
        assertEquals("example.com", p.host)
        assertEquals(443, p.port)
        assertEquals("Test Reality", p.name)

        val json = JSONObject(XrayConfig.build(p, includeTun = true))

        // inbounds: tun + mixed socks + http probe (the mlmvpn shape)
        val inbounds = json.getJSONArray("inbounds")
        assertEquals(3, inbounds.length())
        val tun = inbounds.getJSONObject(0)
        assertEquals("tun", tun.getString("protocol"))
        assertEquals("tun2socks", tun.getString("tag"))
        val tunSettings = tun.getJSONObject("settings")
        assertEquals(XrayConfig.MTU, tunSettings.getInt("mtu"))
        // Official Xray tun schema: only mtu/name live in settings, and "port": 0 exists.
        assertEquals("npv0", tunSettings.getString("name"))
        assertEquals(0, tun.getInt("port"))
        assertTrue(!tunSettings.has("autoRoute"))
        assertTrue(!tunSettings.has("stack"))
        assertTrue(!tunSettings.has("endpoint"))

        val socks = inbounds.getJSONObject(1)
        assertEquals("mixed", socks.getString("protocol"))
        assertEquals(XrayConfig.SOCKS_PORT, socks.getInt("port"))
        assertEquals(true, socks.getJSONObject("settings").getBoolean("udp"))

        // outbounds: proxy + direct + blocked + dns-out
        val outbounds = json.getJSONArray("outbounds")
        assertEquals(4, outbounds.length())
        val proxy = outbounds.getJSONObject(0)
        assertEquals("vless", proxy.getString("protocol"))
        assertEquals("proxy", proxy.getString("tag"))
        val vnext = proxy.getJSONObject("settings").getJSONArray("vnext").getJSONObject(0)
        assertEquals("example.com", vnext.getString("address"))
        assertEquals(443, vnext.getInt("port"))
        val user = vnext.getJSONArray("users").getJSONObject(0)
        assertEquals("01234567-89ab-cdef-0123-456789abcdef", user.getString("id"))
        assertEquals("none", user.getString("encryption"))

        val stream = proxy.getJSONObject("streamSettings")
        assertEquals("ws", stream.getString("network"))
        assertEquals("reality", stream.getString("security"))
        val reality = stream.getJSONObject("realitySettings")
        assertEquals("PUBL1CKEY", reality.getString("publicKey"))
        assertEquals("www.example.net", reality.getString("serverName"))
        assertEquals("ab12", reality.getString("shortId"))
        val ws = stream.getJSONObject("wsSettings")
        assertEquals("/ws", ws.getString("path"))
        assertEquals("cdn.example.com", ws.getJSONObject("headers").getString("Host"))

        // routing: dns-out first, direct 53, iran hijack blocked, iran direct
        val rules = json.getJSONObject("routing").getJSONArray("rules")
        assertEquals("dns-out", rules.getJSONObject(0).getString("outboundTag"))
        assertTrue(!rules.getJSONObject(1).has("inboundTag")) // resolver's own queries, no inbound filter
        val iranDirect = rules.getJSONObject(3)
        assertTrue(iranDirect.getJSONArray("domain").getString(0).startsWith("geosite:"))
        val ipDirect = rules.getJSONObject(4)
        assertTrue(ipDirect.getJSONArray("ip").getString(0) == "geoip:ir")
    }

    @Test
    fun `vmess base64 parses`() {
        val vm = JSONObject()
            .put("v", "2").put("ps", "سرور تست")
            .put("add", "1.2.3.4").put("port", "8443")
            .put("id", "uuid-1").put("aid", "0")
            .put("net", "ws").put("host", "h.example.com").put("path", "/vh")
            .put("tls", "tls").put("sni", "sni.example.com")
        val link = "vmess://" + B64.encodeToString(vm.toString().toByteArray())
        val p = ConfigParser.parse(link)
        assertNotNull(p)
        assertEquals("vmess", p!!.kind)
        assertEquals("1.2.3.4", p.host)
        assertEquals(8443, p.port)
        assertEquals("سرور تست", p.name)

        val json = JSONObject(XrayConfig.build(p, includeTun = true))
        val proxy = json.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("vmess", proxy.getString("protocol"))
        val stream = proxy.getJSONObject("streamSettings")
        assertEquals("tls", stream.getString("security"))
        assertEquals("/vh", stream.getJSONObject("wsSettings").getString("path"))
        assertEquals("sni.example.com", stream.getJSONObject("tlsSettings").getString("serverName"))
    }

    @Test
    fun `trojan parses`() {
        val link = "trojan://passw0rd@t.example.org:443?sni=t.example.org&type=tcp&security=tls#Troj"
        val p = ConfigParser.parse(link)
        assertNotNull(p)
        assertEquals("trojan", p!!.kind)
        val json = JSONObject(XrayConfig.build(p, includeTun = true))
        val proxy = json.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("trojan", proxy.getString("protocol"))
        val server = proxy.getJSONObject("settings").getJSONArray("servers").getJSONObject(0)
        assertEquals("passw0rd", server.getString("password"))
        assertEquals("tls", proxy.getJSONObject("streamSettings").getString("security"))
    }

    @Test
    fun `ss legacy base64 parses`() {
        val inner = "aes-256-gcm:mypassword@5.6.7.8:9443"
        val link = "ss://" + java.util.Base64.getEncoder().encodeToString(inner.toByteArray()) + "#SSNode"
        val p = ConfigParser.parse(link)
        assertNotNull(p)
        assertEquals("ss", p!!.kind)
        assertEquals("5.6.7.8", p.host)
        assertEquals(9443, p.port)
        val json = JSONObject(XrayConfig.build(p, includeTun = true))
        val proxy = json.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("shadowsocks", proxy.getString("protocol"))
        val server = proxy.getJSONObject("settings").getJSONArray("servers").getJSONObject(0)
        assertEquals("aes-256-gcm", server.getString("method"))
        assertEquals("mypassword", server.getString("password"))
    }

    @Test
    fun `proxy-only test config has no tun inbound and uses test ports`() {
        val p = ConfigParser.parse("vless://id@h:1?type=tcp#x")!!
        val json = JSONObject(XrayConfig.build(p, includeTun = false))
        assertEquals(2, json.getJSONArray("inbounds").length())
        // The measurement core must never collide with the tunnel's ports while connected.
        assertEquals(XrayConfig.TEST_SOCKS_PORT, json.getJSONArray("inbounds").getJSONObject(0).getInt("port"))
        assertEquals(XrayConfig.TEST_HTTP_PORT, json.getJSONArray("inbounds").getJSONObject(1).getInt("port"))
    }
}
