package com.mlmvpn.lite

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Profiles + subscriptions, persisted in SharedPreferences as JSON.
 * Simple, offline-capable, no database dependency.
 */
object ProfileStore {

    private const val PREFS = "mlm_lite_store"
    private const val KEY_PROFILES = "profiles"
    private const val KEY_SUBS = "subs"
    private const val KEY_LAST = "last_used"

    // ------------------------------------------------------------- profiles

    fun all(context: Context): List<Profile> = try {
        val raw = prefs(context).getString(KEY_PROFILES, null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Profile(
                id = o.optString("id"),
                name = o.optString("name"),
                kind = o.optString("kind"),
                host = o.optString("host"),
                port = o.optInt("port"),
                uri = o.optString("uri"),
            )
        }
    } catch (_: Exception) { emptyList() }

    fun find(context: Context, id: String): Profile? = all(context).firstOrNull { it.id == id }

    fun add(context: Context, profile: Profile) {
        val list = all(context).filter { it.uri != profile.uri }.toMutableList()
        list.add(0, profile)
        save(context, list)
    }

    fun addMany(context: Context, profiles: List<Profile>): Int {
        val existing = all(context).map { it.uri }.toMutableSet()
        val list = all(context).toMutableList()
        var added = 0
        for (p in profiles) {
            if (existing.contains(p.uri)) continue
            existing.add(p.uri)
            list.add(0, p)
            added++
        }
        save(context, list)
        return added
    }

    fun remove(context: Context, id: String) {
        save(context, all(context).filter { it.id != id })
        if (lastUsedId(context) == id) clearLastUsed(context)
    }

    fun clearAll(context: Context) {
        save(context, emptyList())
        clearLastUsed(context)
    }

    private fun save(context: Context, list: List<Profile>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("kind", p.kind)
                put("host", p.host)
                put("port", p.port)
                put("uri", p.uri)
            })
        }
        prefs(context).edit().putString(KEY_PROFILES, arr.toString()).apply()
    }

    // -------------------------------------------------------- subscriptions

    data class Sub(val url: String, val name: String)

    fun subs(context: Context): List<Sub> = try {
        val raw = prefs(context).getString(KEY_SUBS, null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Sub(url = o.optString("url"), name = o.optString("name").ifBlank { "اشتراک" })
        }
    } catch (_: Exception) { emptyList() }

    fun addSub(context: Context, url: String, name: String) {
        val list = subs(context).filter { it.url != url }.toMutableList()
        list.add(Sub(url, name))
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("url", it.url).put("name", it.name)) }
        prefs(context).edit().putString(KEY_SUBS, arr.toString()).apply()
    }

    fun removeSub(context: Context, url: String) {
        val list = subs(context).filter { it.url != url }
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("url", it.url).put("name", it.name)) }
        prefs(context).edit().putString(KEY_SUBS, arr.toString()).apply()
    }

    // ------------------------------------------------------------- last used

    fun lastUsedId(context: Context): String? = prefs(context).getString(KEY_LAST, null)

    fun setLastUsed(context: Context, id: String) {
        prefs(context).edit().putString(KEY_LAST, id).apply()
    }

    fun clearLastUsed(context: Context) {
        prefs(context).edit().remove(KEY_LAST).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ------------------------------------------------------------- fetch sub

    /**
     * Fetch a subscription URL and parse every link in it. Subscription bodies are
     * usually one big base64 blob; plain-text lists are accepted too.
     */
    suspend fun fetchSubscription(url: String): Result<List<Profile>> = withContext(Dispatchers.IO) {
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.setRequestProperty("User-Agent", "MLMVPN-Lite/1.0")
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return@withContext Result.failure(Exception("HTTP $code"))
            }
            val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            conn.disconnect()

            val links = decodeSubBody(body)
            val profiles = ConfigParser.parseMany(links.joinToString("\n"))
            if (profiles.isEmpty()) {
                Result.failure(Exception("هیچ کانفیگی در اشتراک پیدا نشد"))
            } else {
                Result.success(profiles)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun decodeSubBody(body: String): List<String> {
        val trimmed = body.trim()
        // Subscription bodies are usually one big base64 blob; plain lists work too.
        val text = if (B64.looksLikeBase64(trimmed)) {
            B64.decode(trimmed)?.toString(Charsets.UTF_8)?.trim()?.takeIf { it.isNotBlank() } ?: trimmed
        } else trimmed
        return text.split('\n', '\r').map { it.trim() }.filter { it.isNotBlank() }
    }
}
