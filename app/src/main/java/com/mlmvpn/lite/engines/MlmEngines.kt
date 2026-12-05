package com.mlmvpn.lite.engines

import android.content.Context
import android.util.Base64
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * The mlmvpn engines, wired for NPV: the same code paths the mlmvpn scanner runs, cut free of
 * its scanner-only dependencies so they work inside this app.
 *
 *  - [WarpEngine] registers a real Cloudflare WARP account (the same /reg call, the same
 *    Curve25519 key pair via TweetNaCl, the same wireguard outbound shape XrayJsonGenerator
 *    builds) and returns a `warp://` link the app's Xray core runs like any other config.
 *  - [FreeConfigEngine] fetches the public free-config lists: the four lists this project has
 *    always aggregated plus the @Raydikalx hourly aggregator and its pools (all / heavy / light).
 */

// --------------------------------------------------------------------- WARP

object WarpEngine {

    private const val TAG = "WarpEngine"

    /** The WireGuard endpoint of every WARP client. */
    const val WG_HOST = "engage.cloudflareclient.com"
    const val WG_PORT = 2408
    const val WG_IP = "162.159.192.1"

    /** Cloudflare's fixed WireGuard peer public key (the same constant XrayJsonGenerator pins). */
    private const val WARP_PUBLIC_KEY = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuMdxHkJfChtBg="

    private const val REG_URL = "https://api.cloudflareclient.com/v0a884/reg"

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    data class WarpAccount(val privateKey: String, val ipv4: String, val ipv6: String, val reserved: IntArray)

    /**
     * Registers a fresh WARP account against Cloudflare's real API, exactly the way the mlmvpn
     * WarpAccountManager does it: a local X25519 pair, a POST to /reg with the app's own
     * User-Agent, then the reserved bytes from client_id. Returns the `warp://` link, or null.
     */
    fun register(): String? = try {
        val kp = TweetNaclFast.Box.keyPair()
        val privKey = Base64.encodeToString(kp.secretKey, Base64.NO_WRAP)
        val pubKey = Base64.encodeToString(kp.publicKey, Base64.NO_WRAP)

        val body = JSONObject()
            .put("key", pubKey)
            .put("install_id", "")
            .put("fcm_token", "")
            .put("tos", "2024-01-01T00:00:00.000Z")
            .put("model", "Android")
            .put("locale", "en_US")
            .toString()
            .toRequestBody("application/json".toMediaType())

        val request = Request.Builder()
            .url(REG_URL)
            .post(body)
            .addHeader("User-Agent", "1.1.1.1/2402101704.1 (Android 14; x86_64)")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .build()

        client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) {
                Log.w(TAG, "WARP /reg answered ${r.code}")
                return null
            }
            val json = JSONObject(r.body?.string() ?: return null)
            val cfg = json.getJSONObject("config")
            val iface = cfg.getJSONObject("interface")
            val addr = iface.getJSONObject("addresses")
            val ipv4 = addr.getString("v4")
            val ipv6 = addr.getString("v6")

            // client_id sits at the root or inside config; its first 3 bytes are the reserved set.
            val clientId = when {
                json.has("client_id") -> json.optString("client_id")
                cfg.has("client_id") -> cfg.optString("client_id")
                else -> null
            }
            val res = IntArray(3)
            if (!clientId.isNullOrBlank()) {
                runCatching {
                    val decoded = Base64.decode(clientId, Base64.DEFAULT)
                    for (i in 0 until minOf(3, decoded.size)) res[i] = decoded[i].toInt() and 0xFF
                }
            }

            val payload = JSONObject()
                .put("priv", privKey)
                .put("v4", ipv4)
                .put("v6", ipv6)
                .put("res", JSONArray(res.toList()))
                .put("pk", WARP_PUBLIC_KEY)
            val name = java.net.URLEncoder.encode("WARP · Cloudflare", "UTF-8")
            "warp://" + Base64.encodeToString(payload.toString().toByteArray(), Base64.NO_WRAP) + "#$name"
        }
    } catch (t: Throwable) {
        Log.w(TAG, "WARP register failed: ${t.message}")
        null
    }

    /** Decodes a `warp://` link's payload (shared with the config builders). */
    fun decodePayload(link: String): JSONObject? = runCatching {
        val body = link.trim().removePrefix("warp://")
        val base = body.substringBefore('#')
        val bytes = Base64.decode(base, Base64.DEFAULT) ?: return null
        JSONObject(String(bytes))
    }.getOrNull()

    fun publicKeyOf(payload: JSONObject): String =
        payload.optString("pk", WARP_PUBLIC_KEY).ifBlank { WARP_PUBLIC_KEY }
}

// ------------------------------------------------------------- FreeConfig

object FreeConfigEngine {

    /** One fetchable pool: an id, a Persian title, a one-line why, and the list URL. */
    data class Pool(
        val id: String,
        val title: String,
        val why: String,
        val url: String,
        val mirror: String = "",
    )

    /** The four public lists the mlmvpn FreeConfigEngine has always aggregated. */
    val LEGACY = listOf(
        Pool("cn-news", "لیست end-gfw", "لیست عمومی همیشه‌روشن، تازه‌ترین نسخهٔ همین ساعت", "https://raw.githubusercontent.com/hello-world-1989/cn-news/main/end-gfw-together"),
        Pool("v2rayroot", "V2RayRoot vless", "فهرست vless تازه‌شدهٔ عمومی", "https://raw.githubusercontent.com/V2RayRoot/V2RayConfig/refs/heads/main/Config/vless.txt"),
        Pool("multi-proxy", "multi-proxy تست‌شده", "فقط کانفیگ‌هایی که منبع خودش تست و قبول کرده", "https://raw.githubusercontent.com/4n0nymou3/multi-proxy-config-fetcher/refs/heads/main/configs/proxy_configs_tested.txt"),
        Pool("kingo", "Kingo VPN", "همان لیستی که Kingo می‌کشد، مستقیم از مخزنش", "https://raw.githubusercontent.com/kingowow/Kingo-vpn/refs/heads/main/server/KingoVpn.txt"),
    )

    private const val INDEX_URL = "https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/main/index.json"
    private const val INDEX_MIRROR = "https://cdn.jsdelivr.net/gh/0xRadikal/Free-v2ray-Configs@main/index.json"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** A pool of the aggregator, read live off its index (so counts and files are today's). */
    data class RadikalPool(val id: String, val title: String, val count: Int, val url: String, val mirror: String)

    /**
     * The aggregator's pools, freshest first: «all», then light (more configs, lighter hand-pick)
     * and heavy. Built on the fly from index.json; on any failure the fixed fallback is returned.
     */
    fun radikalPools(): List<Pool> {
        val text = fetch(INDEX_URL, INDEX_MIRROR) ?: return listOf(
            Pool("radikal-all", "Raydikalx · همه", "همهٔ استخرها یکجا", "https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/main/all/configs.txt",
                "https://cdn.jsdelivr.net/gh/0xRadikal/Free-v2ray-Configs@main/all/configs.txt"),
        )
        return runCatching {
            val idx = JSONObject(text)
            val cats = idx.getJSONObject("categories")
            val out = ArrayList<Pool>()
            for (id in listOf("all", "light", "heavy")) {
                val c = cats.optJSONObject(id) ?: continue
                val files = c.optJSONObject("files") ?: continue
                val url = files.optString("configs_txt") ?: continue
                if (url.isBlank()) continue
                val title = when (id) {
                    "all" -> "Raydikalx · همه (${c.optInt("unique")})"
                    "light" -> "Raydikalx · سبک (${c.optInt("unique")})"
                    else -> "Raydikalx · سنگین (${c.optInt("unique")})"
                }
                out += Pool("radikal-$id", title, "تازه‌سازی هر ۱۵ دقیقه، تست‌شده در خود منبع", url, files.optString("configs_txt_mirror", ""))
            }
            out
        }.getOrDefault(emptyList())
    }

    /** Everything the engine can fetch right now, as one flat list of pools. */
    fun pools(): List<Pool> = radikalPools() + LEGACY

    /** Fetches [p] and returns only the standard share links it carries. */
    fun fetchPool(p: Pool): String? {
        val text = fetch(p.url, p.mirror) ?: return null
        val links = Regex("""(?:vless|vmess|trojan|ss|hysteria2|hy2|tuic)://[^\s"'<>\)\}]+""").findAll(text)
            .map { it.value.trimEnd(')', ',', '.', ';', ']', '}') }
            .distinct()
            .toList()
        return if (links.isEmpty()) null else links.joinToString("\n")
    }

    private fun fetch(url: String, mirror: String = ""): String? {
        tryUrl(url)?.let { return it }
        return if (mirror.isNotBlank()) tryUrl(mirror) else null
    }

    private fun tryUrl(url: String): String? = runCatching {
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) null else r.body?.string()?.takeIf { it.isNotBlank() }
        }
    }.getOrNull()
}

// ---------------------------------------------------------------- Registry

/**
 * What the «موتورها» page shows. A tunnel core is always on; a source engine is a button that
 * pulls fresh configs into the library. [id] doubles as the import's `source` tag.
 */
data class MlmEngine(
    val id: String,
    val title: String,
    val subtitle: String,
    val isCore: Boolean,
)

object MlmEngines {
    val CORES = listOf(
        MlmEngine("xray", "موتور Xray", "همهٔ لینک‌های استاندارد (vless، vmess، trojan، ss) با همین هسته وصل می‌شوند", true),
        MlmEngine("npv", "موتور NPV", "فایل‌های NPV Tunnel (npvt/npvs) را نگه می‌دارد و در NPV باز می‌کند", true),
        MlmEngine("warp", "موتور WARP · Cloudflare", "حساب وارپ واقعی می‌سازد و با outbound وایرگارد هستهٔ Xray وصل می‌شود", true),
        MlmEngine("aether", "موتور اتر · Aether", "موتور واقعی پروژهٔ Aether (کرن ۲.۴): خودش گیت‌وی وارپ را اسکن می‌کند و با MASQUE یا WireGuard وصل می‌شود", true),
    )
}
