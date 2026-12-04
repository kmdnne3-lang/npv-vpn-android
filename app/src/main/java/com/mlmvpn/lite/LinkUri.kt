package com.mlmvpn.lite

/**
 * Pure-Kotlin helpers with zero Android dependencies, so the parser and the Xray
 * config builder run identically on the JVM (unit tests) and on the device.
 */
object B64 {
    private const val ALPHA = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val DECODE = IntArray(128) { -1 }.also { arr ->
        ALPHA.forEachIndexed { i, c -> arr[c.code] = i }
        arr['-'.code] = 62 // url-safe alphabet
        arr['_'.code] = 63
    }

    fun encodeToString(data: ByteArray): String {
        val out = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i + 3 <= data.size) {
            val n = ((data[i].toInt() and 0xFF) shl 16) or
                ((data[i + 1].toInt() and 0xFF) shl 8) or
                (data[i + 2].toInt() and 0xFF)
            out.append(ALPHA[(n shr 18) and 63]).append(ALPHA[(n shr 12) and 63])
                .append(ALPHA[(n shr 6) and 63]).append(ALPHA[n and 63])
            i += 3
        }
        val rem = data.size - i
        if (rem == 1) {
            val n = (data[i].toInt() and 0xFF) shl 16
            out.append(ALPHA[(n shr 18) and 63]).append(ALPHA[(n shr 12) and 63]).append("==")
        } else if (rem == 2) {
            val n = ((data[i].toInt() and 0xFF) shl 16) or ((data[i + 1].toInt() and 0xFF) shl 8)
            out.append(ALPHA[(n shr 18) and 63]).append(ALPHA[(n shr 12) and 63])
                .append(ALPHA[(n shr 6) and 63]).append('=')
        }
        return out.toString()
    }

    /** Tolerant decode: skips whitespace, accepts standard and url-safe alphabets. */
    fun decode(s: String): ByteArray? {
        val out = java.io.ByteArrayOutputStream(s.length / 4 * 3 + 3)
        var acc = 0
        var bits = 0
        for (ch in s) {
            if (ch == '=' || ch == '\n' || ch == '\r' || ch == ' ' || ch == '\t') continue
            val v = if (ch.code < 128) DECODE[ch.code] else -1
            if (v < 0) return null // a real base64 payload never carries other chars
            acc = (acc shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((acc shr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    /** Strict enough check: only base64 characters (whitespace allowed, padded). */
    fun looksLikeBase64(s: String): Boolean {
        val cleaned = s.replace("\n", "").replace("\r", "").replace(" ", "").replace("\t", "")
        if (cleaned.isEmpty() || cleaned.length % 4 != 0) return false
        val body = cleaned.trimEnd('=')
        if (cleaned.length - body.length > 2) return false
        return body.all { it.code < 128 && (DECODE[it.code] >= 0 || it == '=') }
    }
}

/** Minimal link-URI parser: scheme://userinfo@host:port?query#fragment */
data class ParsedLink(
    val scheme: String,
    val userInfo: String?,
    val host: String,
    val port: Int,
    val query: Map<String, String>,
    val fragment: String?,
)

object LinkUri {

    /** Percent-decode, UTF-8. */
    fun decodePercent(s: String): String {
        if (!s.contains('%')) return s
        val bytes = ArrayList<Byte>(s.length)
        var i = 0
        val src = s.toByteArray(Charsets.UTF_8)
        while (i < src.size) {
            if (src[i].toInt() == 37 && i + 2 < src.size) { // '%' needs two hex digits after it
                val hex = String(byteArrayOf(src[i + 1], src[i + 2]), Charsets.US_ASCII)
                val v = hex.toIntOrNull(16)
                if (v != null) {
                    bytes.add(v.toByte())
                    i += 3
                    continue
                }
            }
            bytes.add(src[i]); i++
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    fun parseQuery(q: String?): Map<String, String> {
        val out = HashMap<String, String>()
        if (q.isNullOrBlank()) return out
        for (pair in q.split('&')) {
            if (pair.isBlank()) continue
            val i = pair.indexOf('=')
            if (i > 0) {
                out[decodePercent(pair.substring(0, i))] = decodePercent(pair.substring(i + 1))
            } else {
                out[decodePercent(pair)] = ""
            }
        }
        return out
    }

    /**
     * Parse vless:// / trojan:// style links. Not for vmess (base64 body) or
     * ss:// (custom formats).
     */
    fun parse(link: String): ParsedLink? {
        return try {
            val schemeEnd = link.indexOf("://")
            if (schemeEnd <= 0) return null
            val scheme = link.substring(0, schemeEnd)
            var rest = link.substring(schemeEnd + 3)

            var fragment: String? = null
            val hash = rest.indexOf('#')
            if (hash >= 0) {
                fragment = decodePercent(rest.substring(hash + 1))
                rest = rest.substring(0, hash)
            }

            var queryPart: String? = null
            val qmark = rest.indexOf('?')
            if (qmark >= 0) {
                queryPart = rest.substring(qmark + 1)
                rest = rest.substring(0, qmark)
            }

            // authority = [userinfo@]host[:port]
            var userInfo: String? = null
            val at = rest.lastIndexOf('@')
            var hostPort: String
            if (at > 0) {
                userInfo = rest.substring(0, at)
                hostPort = rest.substring(at + 1)
            } else {
                hostPort = rest
            }
            hostPort = hostPort.trimEnd('/')

            var host: String
            var port: Int
            if (hostPort.startsWith("[")) {
                // [v6]:port
                val close = hostPort.indexOf(']')
                if (close < 0) return null
                host = hostPort.substring(1, close)
                val after = hostPort.substring(close + 1)
                port = if (after.startsWith(":")) after.substring(1).toIntOrNull() ?: -1 else -1
            } else {
                val colon = hostPort.lastIndexOf(':')
                if (colon > 0) {
                    host = hostPort.substring(0, colon)
                    port = hostPort.substring(colon + 1).toIntOrNull() ?: -1
                } else {
                    host = hostPort
                    port = -1
                }
            }
            if (host.isBlank() || port <= 0 || port > 65535) return null
            if (userInfo?.isBlank() == true) return null
            ParsedLink(scheme, userInfo, host, port, parseQuery(queryPart), fragment)
        } catch (_: Exception) { null }
    }
}
