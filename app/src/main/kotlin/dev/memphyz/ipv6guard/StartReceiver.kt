package dev.memphyz.ipv6guard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService

/** Brings the service back after a reboot or an app update. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                if (GuardSettings.isEnabled(context) && VpnService.prepare(context) == null) {
                    GuardService.start(context)
                }
        }
    }
}
