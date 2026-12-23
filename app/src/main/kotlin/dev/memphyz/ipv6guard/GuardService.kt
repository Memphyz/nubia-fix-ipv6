package dev.memphyz.ipv6guard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.OsConstants
import android.util.Log
import java.net.Inet4Address

/**
 * Rejects IPv6 while the phone is on Wi-Fi. It never reads a packet unless ad blocking is on, and
 * then only DNS queries enter the tunnel; see [DnsFilter].
 *
 * The tunnel has an IPv4 address, no routes and no IPv6, so Android installs an "unreachable"
 * IPv6 default route for it while IPv4 falls through to the Wi-Fi.
 *
 * Without DNS servers of its own, a VPN does not affect the system resolver, which queries through
 * the Wi-Fi with sockets that bypass the tunnel. So the tunnel announces the IPv4 DNS servers of
 * the Wi-Fi, except when private DNS uses a hostname: Android would then discard the private DNS
 * servers, because the tunnel has no route to them, and no name would resolve at all.
 */
class GuardService : VpnService() {

    private val handler = Handler(Looper.getMainLooper())
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }

    private var watching = false
    private var tunnel: ParcelFileDescriptor? = null
    private var tunnelSetup: TunnelSetup? = null
    private var filter: DnsFilter? = null
    private val blocklist by lazy { resources.openRawResource(R.raw.blocklist).use(Blocklist::read) }

    private var network: Network? = null
    private var capabilities: NetworkCapabilities? = null
    private var links: LinkProperties? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            this@GuardService.network = network
            capabilities = null
            links = null
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            if (network != this@GuardService.network) return
            this@GuardService.capabilities = capabilities
            applyNetwork()
        }

        override fun onLinkPropertiesChanged(network: Network, links: LinkProperties) {
            if (network != this@GuardService.network) return
            this@GuardService.links = links
            applyNetwork()
        }

        override fun onLost(network: Network) {
            if (network != this@GuardService.network) return
            this@GuardService.network = null
            capabilities = null
            links = null
            applyNetwork()
        }
    }

    override fun onCreate() {
        super.onCreate()
        // The system crash dialog stops the service for good once the user closes it. Dying quietly
        // instead makes Android restart it, with its own back-off.
        Thread.setDefaultUncaughtExceptionHandler { _, error ->
            Log.e(TAG, "Crashed, waiting for the system to restart the service", error)
            Process.killProcess(Process.myPid())
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !GuardSettings.isEnabled(this)) {
            shutDown(GuardStatus.STOPPED)
            return START_NOT_STICKY
        }
        if (!enterForeground()) {
            shutDown(GuardStatus.FAILED)
            return START_NOT_STICKY
        }
        if (prepare(this) != null) {
            shutDown(GuardStatus.NEEDS_PERMISSION)
            return START_NOT_STICKY
        }
        if (!watching) {
            report(GuardStatus.WAITING_NETWORK)
            // NetworkRequest excludes VPNs by default, so this follows the real network and
            // never our own tunnel.
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivity.registerBestMatchingNetworkCallback(request, networkCallback, handler)
            watching = true
            KeeperService.start(this)
        } else {
            // Picks up a change in the always-on or ad blocking settings.
            applyNetwork()
            report(GuardState.status)
        }
        return START_STICKY
    }

    /** May run on a binder thread. */
    override fun onRevoke() {
        handler.post { shutDown(GuardStatus.REVOKED) }
    }

    override fun onDestroy() {
        stopWatching()
        closeTunnel()
        if (GuardState.running) GuardState.update(GuardStatus.STOPPED)
        super.onDestroy()
    }

    private fun applyNetwork() {
        if (!watching) return
        val network = network ?: return pause(GuardStatus.WAITING_NETWORK)
        val capabilities = capabilities ?: return
        val links = links ?: return

        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            return pause(GuardStatus.PAUSED_NOT_WIFI)
        }
        if (links.linkAddresses.none { it.address is Inet4Address }) {
            return pause(GuardStatus.PAUSED_NO_IPV4)
        }
        if (links.privateDnsServerName != null) {
            block(TunnelSetup(emptyList()), GuardStatus.BLOCKING_APPS_ONLY)
            return
        }
        val dns = links.dnsServers.filterIsInstance<Inet4Address>()
        when {
            dns.isEmpty() -> block(TunnelSetup(dns), GuardStatus.BLOCKING_WITHOUT_DNS)
            GuardSettings.isBlockingAds(this) ->
                block(TunnelSetup(dns, filterOn = network), GuardStatus.BLOCKING_WITH_ADS)
            else -> block(TunnelSetup(dns), GuardStatus.BLOCKING)
        }
    }

    private fun block(setup: TunnelSetup, status: GuardStatus) {
        if (tunnel == null || setup != tunnelSetup) {
            val replacement = try {
                buildTunnel(setup)
            } catch (e: RuntimeException) {
                Log.e(TAG, "Could not establish the tunnel", e)
                return shutDown(GuardStatus.FAILED)
            } ?: return shutDown(GuardStatus.NEEDS_PERMISSION)
            closeTunnel()
            tunnel = replacement
            tunnelSetup = setup
            if (setup.filterOn != null) {
                filter = DnsFilter(replacement, blocklist, DnsUpstream(this, setup.filterOn, setup.dns))
            }
        }
        report(status)
    }

    private fun buildTunnel(setup: TunnelSetup): ParcelFileDescriptor? =
        Builder()
            .setSession(getString(R.string.app_name))
            .setConfigureIntent(screenIntent(this))
            .addAddress(TUNNEL_ADDRESS, 32)
            .allowFamily(OsConstants.AF_INET)
            .setMetered(false)
            .apply {
                if (setup.filterOn == null) {
                    setup.dns.forEach(::addDnsServer)
                } else {
                    // Only queries to this made-up address enter the tunnel.
                    addDnsServer(FILTER_ADDRESS)
                    addRoute(FILTER_ADDRESS, 32)
                }
            }
            .establish()

    private fun pause(status: GuardStatus) {
        closeTunnel()
        report(status)
    }

    private fun closeTunnel() {
        filter?.close()
        filter = null
        tunnel?.close()
        tunnel = null
        tunnelSetup = null
    }

    private fun stopWatching() {
        if (!watching) return
        watching = false
        connectivity.unregisterNetworkCallback(networkCallback)
        network = null
        capabilities = null
        links = null
    }

    private fun shutDown(status: GuardStatus) {
        stopWatching()
        // While the tunnel is open the system stays bound to us, so stopSelf alone is not enough.
        closeTunnel()
        KeeperService.stop(this)
        GuardState.update(status)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun report(status: GuardStatus) {
        if (status == GuardState.status && isAlwaysOn == GuardState.alwaysOn) return
        Log.i(TAG, "Status: $status")
        GuardState.update(status, isAlwaysOn)
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(status))
    }

    private fun enterForeground(): Boolean {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_MIN,
            ),
        )
        return try {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(if (watching) GuardState.status else GuardStatus.WAITING_NETWORK),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED,
            )
            true
        } catch (e: RuntimeException) {
            Log.e(TAG, "Could not enter the foreground", e)
            false
        }
    }

    private fun buildNotification(status: GuardStatus): Notification =
        Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(status.label))
            .setContentIntent(screenIntent(this))
            .setOngoing(true)
            .setShowWhen(false)
            .build()

    /** [filterOn] is the network used by the ad filter, or null when it is off. */
    private data class TunnelSetup(val dns: List<Inet4Address>, val filterOn: Network? = null)

    companion object {
        private const val TAG = "Ipv6Guard"
        private const val ACTION_STOP = "dev.memphyz.ipv6guard.STOP"
        private const val CHANNEL_ID = "guard"
        private const val NOTIFICATION_ID = 1
        private const val TUNNEL_ADDRESS = "172.31.255.253"
        private const val FILTER_ADDRESS = "172.31.255.254"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, GuardService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, GuardService::class.java).setAction(ACTION_STOP))
        }

        fun screenIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
