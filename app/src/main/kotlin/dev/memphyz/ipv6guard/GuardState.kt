package dev.memphyz.ipv6guard

import android.content.Context

enum class GuardStatus(val label: Int, val blocking: Boolean = false) {
    STOPPED(R.string.status_stopped),
    WAITING_NETWORK(R.string.status_waiting_network),
    BLOCKING(R.string.status_blocking, true),
    BLOCKING_WITH_ADS(R.string.status_blocking_with_ads, true),
    BLOCKING_APPS_ONLY(R.string.status_blocking_apps_only, true),
    BLOCKING_WITHOUT_DNS(R.string.status_blocking_without_dns, true),
    PAUSED_NOT_WIFI(R.string.status_paused_not_wifi),
    PAUSED_NO_IPV4(R.string.status_paused_no_ipv4),
    NEEDS_PERMISSION(R.string.status_needs_permission),
    REVOKED(R.string.status_revoked),
    FAILED(R.string.status_failed),
}

/** Live state of the service. Only touched on the main thread. */
object GuardState {
    var status = GuardStatus.STOPPED
        private set
    var alwaysOn = false
        private set
    val running: Boolean
        get() = status in RUNNING
    var listener: (() -> Unit)? = null

    private val RUNNING = setOf(
        GuardStatus.WAITING_NETWORK,
        GuardStatus.BLOCKING,
        GuardStatus.BLOCKING_WITH_ADS,
        GuardStatus.BLOCKING_APPS_ONLY,
        GuardStatus.BLOCKING_WITHOUT_DNS,
        GuardStatus.PAUSED_NOT_WIFI,
        GuardStatus.PAUSED_NO_IPV4,
    )

    fun update(status: GuardStatus, alwaysOn: Boolean = false) {
        this.status = status
        this.alwaysOn = alwaysOn
        listener?.invoke()
    }
}

/** The user's on/off choice, which survives reboots. */
object GuardSettings {
    private const val ENABLED = "enabled"
    private const val BLOCK_ADS = "block_ads"

    private fun preferences(context: Context) =
        context.getSharedPreferences("guard", Context.MODE_PRIVATE)

    fun isEnabled(context: Context) = preferences(context).getBoolean(ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) =
        preferences(context).edit().putBoolean(ENABLED, enabled).apply()

    fun isBlockingAds(context: Context) = preferences(context).getBoolean(BLOCK_ADS, false)

    fun setBlockingAds(context: Context, blockAds: Boolean) =
        preferences(context).edit().putBoolean(BLOCK_ADS, blockAds).apply()
}
