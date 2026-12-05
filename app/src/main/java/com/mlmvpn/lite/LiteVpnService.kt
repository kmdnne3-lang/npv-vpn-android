package com.mlmvpn.lite

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * The VPN tunnel, wired like the mlmvpn project's MyVpnService:
 *
 *  1. establish() the TUN (10.0.0.2, default route, MTU 1420, own app excluded)
 *  2. hand the fd to the Xray core with a "tun" inbound config (XrayConfig)
 *  3. count traffic through queryAllOutboundTrafficStats, like mlmvpn's tunnelStats
 */
class LiteVpnService : VpnService() {

    enum class Phase { IDLE, CONNECTING, CONNECTED, FAILED }

    private var vpnInterface: ParcelFileDescriptor? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var statsJob: Job? = null
    // No wake lock on purpose: a partial wake lock here (as in earlier builds) keeps the CPU up
    // around the clock and was the app's biggest battery drain. The foreground service alone
    // keeps the tunnel alive; Android wakes the process for network traffic on its own.

    companion object {
        private const val ACTION_CONNECT = "com.mlmvpn.lite.CONNECT"
        private const val ACTION_DISCONNECT = "com.mlmvpn.lite.DISCONNECT"
        private const val EXTRA_PROFILE_ID = "profile_id"
        private const val CHANNEL_ID = "mlmvpn_channel"
        private const val NOTIF_ID = 1
        private const val TAG = "LiteVpnService"

        val phaseFlow = MutableStateFlow(Phase.IDLE)
        val activeProfileNameFlow = MutableStateFlow<String?>(null)
        val activeProfileIdFlow = MutableStateFlow<String?>(null)
        val connectedSinceFlow = MutableStateFlow<Long?>(null)
        val speedBytesPerSec = MutableStateFlow(0L)
        val totalBytes = MutableStateFlow(0L)
        // Separate upload/download, what the main page's tiles read.
        val upSpeedFlow = MutableStateFlow(0L)
        val downSpeedFlow = MutableStateFlow(0L)
        val upTotalFlow = MutableStateFlow(0L)
        val downTotalFlow = MutableStateFlow(0L)
        val failReasonFlow = MutableStateFlow<String?>(null)

        @Volatile
        var instance: LiteVpnService? = null

        fun connect(context: Context, profileId: String) {
            val intent = Intent(context, LiteVpnService::class.java)
                .setAction(ACTION_CONNECT)
                .putExtra(EXTRA_PROFILE_ID, profileId)
            context.startService(intent)
        }

        fun disconnect(context: Context) {
            context.startService(
                Intent(context, LiteVpnService::class.java).setAction(ACTION_DISCONNECT)
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    /**
     * The system takes the tunnel away (another VPN app connected, or the user revoked
     * consent). Shut the core and the TUN down cleanly instead of leaving them running.
     */
    override fun onRevoke() {
        scope.launch {
            teardown()
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> scope.launch { teardown(); stopSelf() }
            ACTION_CONNECT -> {
                startForegroundPlaceholder()
                scope.launch { connect(intent.getStringExtra(EXTRA_PROFILE_ID)) }
            }
            else -> {
                // START_STICKY restart with a null intent: bring the last tunnel back
                val last = activeProfileIdFlow.value ?: ProfileStore.lastUsedId(this)
                if (last != null && intent == null) {
                    startForegroundPlaceholder()
                    scope.launch { connect(last) }
                }
            }
        }
        return START_STICKY
    }

    private fun startForegroundPlaceholder() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL_ID, "NPV VPN", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("NPV VPN")
            .setContentText("در حال اتصال…")
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private suspend fun connect(profileId: String?) {
        val profile = profileId?.let { ProfileStore.find(this, it) }
        if (profile == null) {
            fail("no profile")
            return
        }
        phaseFlow.value = Phase.CONNECTING
        failReasonFlow.value = null
        Log.i(TAG, "connect: ${profile.kind} ${profile.host}:${profile.port}")

        teardown()

        // 1. TUN
        val fd = setupTun()
        if (fd <= 0) {
            fail("TUN برقرار نشد — دسترسی VPN را بررسی کنید")
            return
        }

        // 2. engine
        // The Aether engine must be alive BEFORE the core starts: its local SOCKS5 on
        // 127.0.0.1:1819 is the profile's outbound, and it only ANSWERS once its WARP
        // tunnel is up (it binds earlier). 90s covers a full gateway scan on a bad link.
        if (profile.kind == "aether") {
            val aether = com.mlmvpn.lite.engines.AetherEngine
            val spawned = aether.start(this)
            if (!spawned) {
                teardown()
                fail("موتور اتر در این دستگاه موجود نیست (libaether.so یافت نشد)")
                return
            }
            val ready = aether.awaitServing(90_000)
            if (!ready) {
                val why = aether.fatalLine?.let { " — $it" } ?: ""
                teardown()
                fail("موتور اتر آماده نشد$why")
                return
            }
        }
        val config = try {
            XrayConfig.build(profile, includeTun = true)
        } catch (t: Throwable) {
            Log.e(TAG, "config build failed", t)
            teardown()
            fail("کانفیگ نامعتبر: ${t.message}")
            return
        }
        val ok = XrayEngine.start(this, config, fd)
        if (!ok) {
            teardown()
            fail("موتور استارت نشد")
            return
        }

        // 3. connected
        phaseFlow.value = Phase.CONNECTED
        connectedSinceFlow.value = System.currentTimeMillis()
        totalBytes.value = 0L
        speedBytesPerSec.value = 0L
        upSpeedFlow.value = 0L
        downSpeedFlow.value = 0L
        upTotalFlow.value = 0L
        downTotalFlow.value = 0L
        activeProfileNameFlow.value = profile.name
        activeProfileIdFlow.value = profile.id
        ProfileStore.setLastUsed(this, profile.id)
        showConnectedNotification(profile.name)

        statsJob?.cancel()
        statsJob = scope.launch { statsLoop() }
        Log.i(TAG, "connected: ${profile.name}")
    }

    private fun fail(reason: String) {
        Log.e(TAG, "failed: $reason")
        failReasonFlow.value = reason
        phaseFlow.value = Phase.FAILED
        scope.launch {
            delay(1500)
            if (phaseFlow.value == Phase.FAILED) {
                // Full teardown: the core and the TUN fd must not survive a failed connect.
                teardown()
                phaseFlow.value = Phase.IDLE
                stopSelf()
            }
        }
    }

    private suspend fun teardown() {
        statsJob?.cancel()
        statsJob = null
        XrayEngine.stop()
        com.mlmvpn.lite.engines.AetherEngine.stop()
        try { vpnInterface?.close() } catch (_: Exception) {}
        vpnInterface = null
        if (phaseFlow.value != Phase.IDLE) {
            phaseFlow.value = Phase.IDLE
            activeProfileNameFlow.value = null
            activeProfileIdFlow.value = null
            connectedSinceFlow.value = null
            speedBytesPerSec.value = 0L
            upSpeedFlow.value = 0L
            downSpeedFlow.value = 0L
            upTotalFlow.value = 0L
            downTotalFlow.value = 0L
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun statsLoop() {
        while (phaseFlow.value == Phase.CONNECTED) {
            val d = XrayEngine.pullTrafficStats()
            speedBytesPerSec.value = d.total
            upSpeedFlow.value = d.up
            downSpeedFlow.value = d.down
            if (d.up > 0) upTotalFlow.value = upTotalFlow.value + d.up
            if (d.down > 0) downTotalFlow.value = downTotalFlow.value + d.down
            if (d.total > 0) totalBytes.value = totalBytes.value + d.total
            try { Thread.sleep(1000) } catch (_: InterruptedException) { return }
        }
    }

    // ------------------------------------------------------------- TUN setup

    private fun setupTun(): Int {
        return try {
            val builder = Builder()
                .setSession("NPV VPN")
                .addAddress("10.0.0.2", 32)
                .addRoute("0.0.0.0", 0)
            try {
                builder.addAddress("fd00:1:2:3:4:5:6:2", 128)
                builder.addRoute("::", 0)
            } catch (e: Exception) {
                Log.w(TAG, "ipv6 not available: ${e.message}")
            }
            builder.addDnsServer("1.1.1.1")
            builder.addDnsServer("8.8.8.8")
            builder.setMtu(XrayConfig.MTU)
            // the app's own sockets must bypass the tunnel or the core loops into itself
            try { builder.addDisallowedApplication(packageName) } catch (e: Exception) {
                Log.w(TAG, "disallow self failed: ${e.message}")
            }
            builder.setUnderlyingNetworks(null)
            vpnInterface = builder.establish()
            val fd = vpnInterface?.fd ?: 0
            Log.i(TAG, "tun established, fd=$fd")
            fd
        } catch (e: Exception) {
            Log.e(TAG, "setupTun failed", e)
            0
        }
    }

    // ---------------------------------------------------------- notification

    private fun showConnectedNotification(profileName: String) {
        val notif = buildNotification("متصل شد — $profileName")
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL_ID, "NPV VPN", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("NPV VPN")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }
}
