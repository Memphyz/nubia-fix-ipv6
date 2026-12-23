package dev.memphyz.ipv6guard

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val toggle by lazy { findViewById<Switch>(R.id.toggle) }
    private val blockAds by lazy { findViewById<Switch>(R.id.block_ads) }
    private val status by lazy { findViewById<TextView>(R.id.status) }
    private val details by lazy { findViewById<TextView>(R.id.details) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        toggle.setOnClickListener { if (toggle.isChecked) turnOn() else turnOff() }
        blockAds.setOnClickListener {
            GuardSettings.setBlockingAds(this, blockAds.isChecked)
            if (GuardState.running) GuardService.start(this)
        }
        findViewById<Button>(R.id.grant).setOnClickListener { turnOn() }
        findViewById<Button>(R.id.open_vpn).setOnClickListener {
            open(Intent(Settings.ACTION_VPN_SETTINGS))
        }
        findViewById<Button>(R.id.open_battery).setOnClickListener {
            open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
        findViewById<Button>(R.id.open_app_info).setOnClickListener {
            open(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null),
                ),
            )
        }
    }

    override fun onResume() {
        super.onResume()
        GuardState.listener = ::render
        // Also brings the service back after a force stop.
        val stopped = GuardState.status == GuardStatus.STOPPED
        if (GuardSettings.isEnabled(this) && (GuardState.running || stopped)) GuardService.start(this)
        render()
    }

    override fun onPause() {
        GuardState.listener = null
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQUEST_VPN) return
        if (resultCode == RESULT_OK) {
            enable()
        } else {
            GuardState.update(GuardStatus.NEEDS_PERMISSION)
            render()
        }
    }

    private fun turnOn() {
        val consent = VpnService.prepare(this)
        if (consent == null) enable() else startActivityForResult(consent, REQUEST_VPN)
    }

    private fun enable() {
        GuardSettings.setEnabled(this, true)
        GuardService.start(this)
        val notifications = Manifest.permission.POST_NOTIFICATIONS
        if (checkSelfPermission(notifications) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(notifications), REQUEST_NOTIFICATIONS)
        }
        render()
    }

    private fun turnOff() {
        GuardSettings.setEnabled(this, false)
        GuardService.stop(this)
        render()
    }

    private fun render() {
        toggle.isChecked = GuardSettings.isEnabled(this)
        blockAds.isChecked = GuardSettings.isBlockingAds(this)
        status.setText(GuardState.status.label)
        val unrestricted = getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(packageName)
        details.text = getString(
            R.string.details,
            getString(if (GuardState.alwaysOn) R.string.yes else R.string.no),
            getString(if (unrestricted) R.string.yes else R.string.no),
            DnsFilter.blockedCount.get(),
        )
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.screen_not_found, Toast.LENGTH_LONG).show()
        }
    }

    private companion object {
        const val REQUEST_VPN = 1
        const val REQUEST_NOTIFICATIONS = 2
    }
}
