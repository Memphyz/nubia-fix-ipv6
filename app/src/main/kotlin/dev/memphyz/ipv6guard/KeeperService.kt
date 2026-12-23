package dev.memphyz.ipv6guard

import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.IBinder
import android.util.Log

/**
 * Brings [GuardService] back when the process dies.
 *
 * Android loses track of a VPN service whose process dies with the tunnel open: the failed unbind
 * detaches the service before the step that schedules its restart. This service has no bindings,
 * so it is restarted normally. It does no work of its own.
 */
class KeeperService : Service() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A null intent means that the system recreated this service after a process death.
        if (intent == null) reviveGuard()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun reviveGuard() {
        if (!GuardSettings.isEnabled(this) || VpnService.prepare(this) != null) {
            stopSelf()
            return
        }
        Log.i(TAG, "Process was recreated, starting the guard again")
        try {
            GuardService.start(this)
        } catch (e: IllegalStateException) {
            Log.e(TAG, "The system refused to start the guard", e)
        }
    }

    companion object {
        private const val TAG = "Ipv6Guard"

        fun start(context: Context) {
            context.startService(Intent(context, KeeperService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, KeeperService::class.java))
        }
    }
}
