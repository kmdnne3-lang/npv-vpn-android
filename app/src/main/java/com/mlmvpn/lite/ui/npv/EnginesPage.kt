package com.mlmvpn.lite.ui.npv

import android.app.Activity
import android.net.VpnService
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Rocket
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mlmvpn.lite.engines.FreeConfigEngine
import com.mlmvpn.lite.engines.MlmEngines
import com.mlmvpn.lite.engines.WarpEngine
import com.mlmvpn.lite.npv.NpvEngine
import com.mlmvpn.lite.npv.NpvLibrary.Shelf
import com.mlmvpn.lite.ui.Ios
import com.mlmvpn.lite.ui.IosScreen
import com.mlmvpn.lite.ui.SettingsActionRow
import com.mlmvpn.lite.ui.SettingsFooter
import com.mlmvpn.lite.ui.SettingsGroup
import com.mlmvpn.lite.ui.SettingsRow
import com.mlmvpn.lite.ui.SettingsSectionHeader
import com.mlmvpn.lite.ui.fa
import com.mlmvpn.lite.ui.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * «موتورها»: the mlmvpn engines this app carries. The three tunnel cores (Xray, NPV, WARP) are
 * always on; the source engines pull fresh free configs into «انبار» the moment they are tapped.
 */
@Composable
fun EnginesPage(onBack: () -> Unit, onOpenSources: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    // WARP: one launcher for the VPN consent dialog, like the main page's connect.
    var pendingWarpUri by remember { mutableStateOf<String?>(null) }
    val vpnPrepare = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = pendingWarpUri
        pendingWarpUri = null
        if (r.resultCode == Activity.RESULT_OK && uri != null) NpvEngine.connect(ctx, uri)
    }
    var warping by remember { mutableStateOf(false) }
    val newWarp: () -> Unit = {
        warping = true
        scope.launch {
            val uri = withContext(Dispatchers.IO) { WarpEngine.register() }
            warping = false
            when {
                uri == null -> Toast.makeText(ctx, tr(
                    "ساخت حساب وارپ نشد. اینترنت را بیازمایید و دوباره بزنید.",
                    "Could not register a WARP account. Check the internet and try again.",
                ), Toast.LENGTH_LONG).show()
                else -> {
                    val n = withContext(Dispatchers.IO) { NpvEngine.importText(ctx, uri, "warp", Shelf.MAIN) }
                    val consent = runCatching { VpnService.prepare(ctx) }.getOrNull()
                    if (consent != null) { pendingWarpUri = uri; vpnPrepare.launch(consent) }
                    else NpvEngine.connect(ctx, uri)
                    Toast.makeText(ctx, if (n > 0) tr(
                        "حساب وارپ ساخته شد و در حال اتصال است.",
                        "WARP account created; connecting.",
                    ) else tr("حساب وارپ تازه‌سازی شد.", "WARP account refreshed."), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Aether: same launcher pattern as WARP — import the aether link and connect through
    // the real engine (libaether.so spawned by LiteVpnService).
    var aethering by remember { mutableStateOf(false) }
    val newAether: () -> Unit = {
        aethering = true
        scope.launch {
            val uri = "aether://warp#Aether"
            val ok = withContext(Dispatchers.IO) {
                NpvEngine.importText(ctx, uri, "aether", Shelf.MAIN) > 0
            }
            aethering = false
            if (!ok) {
                Toast.makeText(ctx, tr(
                    "ساخت کانفیگ اتر نشد.",
                    "Could not create the Aether profile.",
                ), Toast.LENGTH_LONG).show()
            } else {
                val consent = runCatching { VpnService.prepare(ctx) }.getOrNull()
                if (consent != null) {
                    pendingWarpUri = uri
                    vpnPrepare.launch(consent)
                } else {
                    NpvEngine.connect(ctx, uri)
                }
            }
        }
    }

    var busyPool by remember { mutableStateOf<String?>(null) }
    // The pool list comes off the network (the aggregator's live index) — never inside remember,
    // which would block composition. The four fixed lists show immediately; the Radikal pools
    // fill in when the index answers.
    var pools by remember { mutableStateOf(FreeConfigEngine.LEGACY) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        pools = withContext(Dispatchers.IO) { FreeConfigEngine.pools() }
    }
    val fetchPool: (FreeConfigEngine.Pool) -> Unit = { p ->
        busyPool = p.id
        scope.launch {
            val text = withContext(Dispatchers.IO) { FreeConfigEngine.fetchPool(p) }
            val n = text?.let { withContext(Dispatchers.IO) { NpvEngine.importText(ctx, it, p.id, Shelf.STORE) } } ?: 0
            busyPool = null
            Toast.makeText(ctx, when {
                n > 0 -> tr(
                    "${fa(n)} کانفیگ تازه به انبار آمد. برای آزمودن «سنجش» را در صفحهٔ اصلی بزنید.",
                    "$n new configs went into the store. Tap «Measure» on the main page to test them.",
                )
                else -> tr("چیزی از این منبع نیامد.", "Nothing came from this source.")
            }, Toast.LENGTH_LONG).show()
        }
    }

    IosScreen(largeTitle = tr("موتورها", "Engines"), onBack = onBack) {
        SettingsSectionHeader(tr("هسته‌های تونل", "Tunnel cores"))
        SettingsGroup {
            MlmEngines.CORES.forEachIndexed { i, e ->
                if (i > 0) Separator()
                SettingsRow(
                    title = e.title,
                    subtitle = e.subtitle,
                    icon = when (e.id) {
                        "warp" -> Icons.Default.Rocket
                        "aether" -> Icons.Default.Bolt
                        "npv" -> Icons.Default.Inventory2
                        else -> Icons.Default.CloudSync
                    },
                    tint = when (e.id) {
                        "warp" -> Ios.Teal
                        "aether" -> Ios.Blue
                        "npv" -> Ios.Indigo
                        else -> NPV_VIOLET
                    },
                    showChevron = false,
                )
            }
        }
        SettingsFooter(tr(
            "هستهٔ Xray همهٔ لینک‌های استاندارد را می‌گرداند؛ موتور WARP حساب واقعی کلادفلر می‌سازد و با وایرگارد وصل می‌شود.",
            "The Xray core runs every standard link; the WARP engine registers a real Cloudflare account and dials over WireGuard.",
        ))

        SettingsGroup(Modifier.padding(top = 10.dp)) {
            SettingsActionRow(
                label = tr("ساخت حساب وارپ و اتصال", "Create a WARP account and connect"),
                icon = Icons.Default.Rocket,
                tint = Ios.Teal,
                busy = warping,
                onClick = newWarp,
            )
        }
        SettingsFooter(tr(
            "هر بار یک حساب تازه ساخته می‌شود؛ اگر وارپ قطع شده بود، دوباره همین را بزنید. اتصال وارپ روی هستهٔ Xray همین برنامه است، بدون هیچ افزونهٔ تازه.",
            "Each tap registers a fresh account; if WARP went down, tap again. WARP connects on this app's own Xray core, no new plugins.",
        ))

        SettingsGroup(Modifier.padding(top = 10.dp)) {
            SettingsActionRow(
                label = tr("اتصال با موتور اتر (Aether)", "Connect with the Aether engine"),
                icon = Icons.Default.Bolt,
                tint = Ios.Blue,
                busy = aethering,
                onClick = newAether,
            )
        }
        SettingsFooter(tr(
            "موتور اتر همان هستهٔ اصلی پروژهٔ Aether است که داخل همین برنامه کامپایل شده. بار نخست حساب وارپ می‌سازد و گیت‌وی را اسکن می‌کند (ممکن است تا یک دقیقه طول بکشد) و بعد همهٔ ترافیک از WARP می‌گذرد.",
            "The Aether engine is the real core of the Aether project, compiled into this app. On first run it provisions a WARP identity and scans for a gateway (this can take up to a minute); afterwards all traffic rides WARP.",
        ))

        SettingsSectionHeader(tr("منابع رایگان (موتورهای منبع)", "Free sources (source engines)"))
        SettingsGroup {
            pools.forEachIndexed { i, p ->
                if (i > 0) Separator()
                SettingsActionRow(
                    label = p.title,
                    icon = Icons.Default.Bolt,
                    tint = Ios.Blue,
                    busy = busyPool == p.id,
                    onClick = { fetchPool(p) },
                )
            }
            Separator()
            SettingsActionRow(
                label = tr("کانال‌های تلگرام و انبار", "Telegram channels and the store"),
                icon = Icons.Default.Inventory2,
                tint = Ios.Indigo,
                onClick = onOpenSources,
            )
        }
        SettingsFooter(tr(
            "هر منبع کانفیگ‌های تازه را به «انبار» می‌فرستد؛ آنجا علامتشان بزنید و به صفحهٔ اصلی بفرستید، یا «سنجش» را بزنید تا خراب‌ها حذف و سریع‌ترین‌ها بالا بیایند. همهٔ این موتورها از پروژهٔ mlmvpn آمده‌اند و همین‌جا واقعاً کار می‌کنند.",
            "Every source sends fresh configs to the store; tick them there and send to the main page, or just tap «Measure» to prune the broken ones and float the fastest up. All these engines come from the mlmvpn project and really work here.",
        ))
        Spacer(Modifier.height(28.dp))
    }
}
