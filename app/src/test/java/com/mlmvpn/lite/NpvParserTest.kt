package com.mlmvpn.lite

import com.mlmvpn.lite.npv.NpvEngine
import com.mlmvpn.lite.npv.VpnConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for «NPV»'s own link reading: the dedup key, the DoH-pinning rebuild, and what the
 * parser accepts and rejects. The measure path and the refresh dedup run on exactly this code.
 */
class NpvParserTest {

    @Test
    fun `vless parses with its stream fields`() {
        val link = "vless://uuid-1234@188.114.97.6:443?path=%2Fws&security=tls&type=ws&host=cdn.example.com&sni=cdn.example.com&fp=chrome#Name"
        val c = VpnConfig.parseUri(link)
        assertNotNull(c)
        assertEquals("vless", c!!.protocol)
        assertEquals("188.114.97.6", c.address)
        assertEquals(443, c.port)
        assertEquals("uuid-1234", c.uuid)
        assertEquals("ws", c.network)
        assertEquals("cdn.example.com", c.wsHost)
        assertEquals("/ws", c.wsPath)
        assertEquals("cdn.example.com", c.sni)
    }

    @Test
    fun `vmess parses out of its base64 json`() {
        val json = JSONObject()
            .put("add", "2001:bc8:32d7:1a9::2")
            .put("port", "18901")
            .put("id", "3a966d20-7b9d-48cc-ba2c-8d38161b6d3a")
            .put("net", "ws")
            .put("path", "/github")
            .put("host", "cdn.example.com")
            .put("tls", "tls")
            .put("sni", "cdn.example.com")
        val link = "vmess://" + B64.encodeToString(json.toString().toByteArray())
        val c = VpnConfig.parseUri(link)
        assertNotNull(c)
        assertEquals("vmess", c!!.protocol)
        assertEquals("2001:bc8:32d7:1a9::2", c.address)
        assertEquals(18901, c.port)
        assertEquals("ws", c.network)
    }

    @Test
    fun `ss parses in sip002 and legacy shapes`() {
        val sip = "ss://" + B64.encodeToString("aes-256-gcm:passw0rd".toByteArray()) + "@20.223.172.81:443#Name"
        val a = VpnConfig.parseUri(sip)
        assertNotNull(a)
        assertEquals("ss", a!!.protocol)
        assertEquals("aes-256-gcm", a.method)
        assertEquals("passw0rd", a.password)
        assertEquals("20.223.172.81", a.address)
        assertEquals(443, a.port)

        val legacy = "ss://" + B64.encodeToString("chacha20-ietf-poly1305:secret@10.0.0.1:8388".toByteArray())
        val b = VpnConfig.parseUri(legacy)
        assertNotNull(b)
        assertEquals("10.0.0.1", b!!.address)
        assertEquals(8388, b.port)
        assertEquals("chacha20-ietf-poly1305", b.method)
    }

    @Test
    fun `unsupported or broken links are refused`() {
        assertNull(VpnConfig.parseUri("socks5://127.0.0.1:1080"))
        assertNull(VpnConfig.parseUri("hysteria2://x@example.com:443"))
        assertNull(VpnConfig.parseUri("vless://uuid@example.com:0"))
        assertNull(VpnConfig.parseUri("not a link"))
    }

    @Test
    fun `dedup key ignores the name and nothing else`() {
        val a = "vless://uuid-1234@188.114.97.6:443?path=%2Fws&security=tls&type=ws&host=cdn.example.com&sni=cdn.example.com#A"
        val b = "vless://uuid-1234@188.114.97.6:443?path=%2Fws&security=tls&type=ws&host=cdn.example.com&sni=cdn.example.com#B%20other%20name"
        assertEquals(NpvEngine.keyOf(a), NpvEngine.keyOf(b))
        // a different port is a different server
        val c = "vless://uuid-1234@188.114.97.6:8443?path=%2Fws&security=tls&type=ws&host=cdn.example.com&sni=cdn.example.com#A"
        assertTrue(NpvEngine.keyOf(a) != NpvEngine.keyOf(c))
    }

    @Test
    fun `pinning swaps the address and keeps the tls name`() {
        val link = "vless://uuid-1234@cdn.example.com:443?path=%2Fws&security=tls&type=ws&host=cdn.example.com&sni=cdn.example.com#Name"
        val pinned = VpnConfig.parseUri(link)!!.pinned("104.16.132.229")
        assertNotNull(pinned)
        val after = VpnConfig.parseUri(pinned!!)!!
        assertEquals("104.16.132.229", after.address)
        // the name keeps its job as the TLS name and the Host header
        assertEquals("cdn.example.com", after.sni)
        assertEquals("cdn.example.com", after.wsHost)
        assertEquals(443, after.port)
        assertEquals("uuid-1234", after.uuid)
    }

    @Test
    fun `pinning an ipv6 address keeps the brackets`() {
        val link = "vless://uuid-1234@cdn.example.com:443?security=tls&type=ws&sni=cdn.example.com#Name"
        val pinned = VpnConfig.parseUri(link)!!.pinned("2606:4700:1300::950")
        val after = VpnConfig.parseUri(pinned!!)
        assertEquals("2606:4700:1300::950", after!!.address)
    }

    @Test
    fun `vmess pinning rewrites only add`() {
        val json = JSONObject()
            .put("add", "cdn.example.com")
            .put("port", 443)
            .put("id", "3a966d20-7b9d-48cc-ba2c-8d38161b6d3a")
            .put("net", "ws")
            .put("tls", "tls")
            .put("sni", "cdn.example.com")
        val link = "vmess://" + B64.encodeToString(json.toString().toByteArray())
        val pinned = VpnConfig.parseUri(link)!!.pinned("104.16.132.229")
        val after = VpnConfig.parseUri(pinned!!)
        assertEquals("104.16.132.229", after!!.address)
        assertEquals("cdn.example.com", after.sni)
    }
}
