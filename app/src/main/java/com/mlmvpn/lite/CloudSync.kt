package com.mlmvpn.lite

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * The Cloudflare side of the project: every install reports itself to the Worker once per app
 * open ([PANEL]/api/ping — the admin panel counts installs and opens there), and the app checks
 * for a published update ([PANEL]/api/config). When the panel has a newer version, [update]
 * holds it and the main page shows the update banner with the direct download link.
 */
object CloudSync {

    /** The admin panel + app API, deployed on Cloudflare Workers. */
    const val PANEL = "https://npv-panel.kmdnne3panel.workers.dev"

    data class UpdateInfo(
        val latest: String,
        val url: String,
        val notes: String,
        val force: Boolean,
        val current: String,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val _update = MutableStateFlow<UpdateInfo?>(null)

    /** A newer version the panel published, or null. Observed by the main page. */
    val update = _update.asStateFlow()

    /** Reports the install and checks for an update. Fire and forget, off the main thread. */
    fun start(context: Context) {
        val app = context.applicationContext
        scope.launch {
            runCatching {
                val prefs = app.getSharedPreferences("npv_cloud", Context.MODE_PRIVATE)
                val installId = prefs.getString("install_id", null) ?: UUID.randomUUID().toString().also {
                    prefs.edit().putString("install_id", it).apply()
                }
                val ver = BuildConfig.VERSION_NAME

                // one ping per app open: unique installs + total opens, both on the panel
                runCatching {
                    val body = JSONObject().put("installId", installId).put("version", ver).toString()
                        .toRequestBody("application/json".toMediaType())
                    client.newCall(Request.Builder().url("$PANEL/api/ping").post(body).build()).execute().close()
                }

                val cfg = client.newCall(Request.Builder().url("$PANEL/api/config").build()).execute().use { r ->
                    if (!r.isSuccessful) null else JSONObject(r.body?.string() ?: "")
                } ?: return@runCatching
                if (!cfg.optBoolean("ok", false)) return@runCatching
                val latest = cfg.optString("latest")
                if (latest.isBlank() || isNewer(latest, ver)) {
                    _update.value = UpdateInfo(
                        latest = latest,
                        url = cfg.optString("url").ifBlank { "https://github.com/kmdnne3-lang/npv-vpn-android/releases" },
                        notes = cfg.optString("notes"),
                        force = cfg.optBoolean("force", false),
                        current = ver,
                    )
                } else {
                    _update.value = null
                }
            }
        }
    }

    /** True when [candidate] is a strictly newer semver than [current] ("1.10.0" > "1.9.9"). */
    internal fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split('.').map { it.trim().toIntOrNull() ?: 0 }
        val a = parts(candidate); val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
