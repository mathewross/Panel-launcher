package com.panel.launcher.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.telephony.TelephonyManager

/** Battery and connection levels for the home screen's little status row. Levels are 0…4, -1 = off/none. */
data class DeviceStatus(
    val battery: Int = -1,
    val charging: Boolean = false,
    val wifi: Int = -1,
    val cell: Int = -1,
    /** AudioManager.RINGER_MODE_NORMAL / VIBRATE / SILENT */
    val ringer: Int = android.media.AudioManager.RINGER_MODE_NORMAL,
    /** Do Not Disturb (a "mode" on Android 15) is on. */
    val dnd: Boolean = false,
    /** When charging: estimated time the battery will be full (epoch ms), or 0. */
    val fullAt: Long = 0L,
    /** Headphones (wired, USB or Bluetooth) are connected. */
    val headphones: Boolean = false,
) {
    companion object {
        /** Wi-Fi bars 0…4 on the phone's own scale (the same one the status bar uses). */
        private fun wifiLevel(ctx: Context, caps: NetworkCapabilities): Int {
            val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION")
            var rssi = wm?.connectionInfo?.rssi ?: Int.MIN_VALUE
            if (rssi <= -127 || rssi == Int.MIN_VALUE) {
                rssi = if (Build.VERSION.SDK_INT >= 29) caps.signalStrength else Int.MIN_VALUE
            }
            if (rssi == Int.MIN_VALUE || rssi <= -127) return 4
            return if (Build.VERSION.SDK_INT >= 30 && wm != null) {
                val max = wm.maxSignalLevel.coerceAtLeast(1)
                (wm.calculateSignalLevel(rssi) * 4f / max).toInt().coerceIn(0, 4)
            } else {
                @Suppress("DEPRECATION")
                WifiManager.calculateSignalLevel(rssi, 5).coerceIn(0, 4)
            }
        }

        /** Reads everything at once. No permissions beyond the normal network-state one. */
        fun read(ctx: Context): DeviceStatus {
            val bat = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = bat?.let {
                val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (l >= 0 && s > 0) l * 100 / s else -1
            } ?: -1
            val plugged = (bat?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

            val wifi = runCatching {
                val cm = ctx.getSystemService(ConnectivityManager::class.java)
                val caps = cm.getNetworkCapabilities(cm.activeNetwork)
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) wifiLevel(ctx, caps) else -1
            }.getOrDefault(-1)

            val cell = runCatching {
                val tm = ctx.getSystemService(TelephonyManager::class.java)
                if (tm.simState != TelephonyManager.SIM_STATE_READY) -1
                else if (Build.VERSION.SDK_INT >= 28) tm.signalStrength?.level?.coerceIn(0, 4) ?: -1 else -1
            }.getOrDefault(-1)

            val ringer = runCatching { ctx.getSystemService(android.media.AudioManager::class.java).ringerMode }
                .getOrDefault(android.media.AudioManager.RINGER_MODE_NORMAL)
            val dnd = runCatching {
                ctx.getSystemService(android.app.NotificationManager::class.java).currentInterruptionFilter !=
                    android.app.NotificationManager.INTERRUPTION_FILTER_ALL
            }.getOrDefault(false)
            val fullAt = if (plugged && Build.VERSION.SDK_INT >= 28) runCatching {
                val ms = ctx.getSystemService(BatteryManager::class.java).computeChargeTimeRemaining()
                if (ms > 0) System.currentTimeMillis() + ms else 0L
            }.getOrDefault(0L) else 0L
            val headphones = runCatching {
                val am = ctx.getSystemService(android.media.AudioManager::class.java)
                am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).any {
                    it.type in setOf(
                        android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                        android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                        android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
                        android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
                    ) || (Build.VERSION.SDK_INT >= 31 && it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET)
                }
            }.getOrDefault(false)
            return DeviceStatus(level, plugged, wifi, cell, ringer, dnd, fullAt, headphones)
        }
    }
}
