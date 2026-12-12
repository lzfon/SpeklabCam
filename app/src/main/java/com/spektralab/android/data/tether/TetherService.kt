package com.spektralab.android.data.tether

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.app.Service
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.spektralab.android.R
import com.spektralab.android.engine.host.ExportNotification

/**
 * 联机保活前台服务：连接相机期间常驻前台，避免切后台、锁屏后系统回收进程 / 休眠
 * 导致事件通道与照片传输中断。实际 PTP 会话仍由 NikonPtpClient 单例持有，本服务只负责保活与持锁。
 *
 * 锁屏掉线在国产 ROM 上有三层原因，这里一层各给一道处理：
 * 1. CPU 休眠 → PARTIAL WakeLock；
 * 2. Wi-Fi 基带省电降频 → FULL_LOW_LATENCY 的 Wi-Fi 锁（29 以下回退 HIGH_PERF）；
 * 3. 相机热点这条 WLAN **没有互联网**，系统灭屏后按"休眠时保持 WLAN 连接"的策略直接把它断开——
 *    这一层锁不管用，得让框架认为这条网络还在被使用：**常驻一条 TRANSPORT_WIFI 的 NetworkRequest**，
 *    并把链路得失写进联机日志，这样掉线到底是"相机断的"还是"WLAN 被系统回收的"能一眼分清。
 * 另外：省电白名单没加时，国产 ROM 仍可能整体冻结本应用，这里发一条一次性通知引导用户放行，
 * 不弹窗、不打扰界面。
 */
class TetherService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val pm = getSystemService(PowerManager::class.java)
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SpekLab:Tether")
                .apply { setReferenceCounted(false) }
        }
        wakeLock?.let { if (!it.isHeld) it.acquire() }
        if (wifiLock == null) {
            val wm = getSystemService(WifiManager::class.java)
            // 29 起推荐 LOW_LATENCY；老机型回退 HIGH_PERF，两者都能压住锁屏后的 Wi-Fi 降频。
            wifiLock = if (Build.VERSION.SDK_INT >= 29) {
                runCatching {
                    wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "SpekLab:TetherWifi")
                }.getOrNull() ?: wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "SpekLab:TetherWifi")
            } else {
                wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "SpekLab:TetherWifi")
            }?.apply { setReferenceCounted(false) }
        }
        wifiLock?.let { if (!it.isHeld) it.acquire() }
        holdWifiNetwork()

        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "联机拍摄", NotificationManager.IMPORTANCE_LOW),
        )
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent().setClassName(packageName, "$packageName.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val armed = com.spektralab.android.data.auto.AutoModeStore.isEnabled(this)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_export)
            .setContentTitle(if (armed) "自动冲印进行中" else "尼康联机拍摄中")
            .setContentText(if (armed) "后台自动显影并导出，锁屏息屏不中断" else "后台保持连接，回传照片继续接收")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        // startForeground 偶发被框架拒绝时不能抛崩服务；记日志留待排查（与 ExportService 同口径）。
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION, notification)
            }
        }.onFailure { Log.w(TAG, "startForeground failed: ${it.message}") }
        if (!ignoringBatteryOptimizations(pm)) notifyBatteryWhitelist()
        return START_STICKY
    }

    /** 常驻一条 Wi-Fi 网络请求：让系统知道这条 WLAN 还在被使用，别在灭屏时把它回收掉。 */
    private fun holdWifiNetwork() {
        if (networkCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java)
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                NikonTether.logFromService("WLAN 链路已保住（相机热点）")
            }
            override fun onLost(network: Network) {
                // 掉线时先问这一句：日志里出现" WLAN 链路丢失"，就说明是系统把 WLAN 收了，不是相机掐的。
                NikonTether.logFromService("WLAN 链路丢失：系统在回收这条相机热点，正在等它回来")
            }
            override fun onUnavailable() {
                NikonTether.logFromService("当前没有可用的 WLAN 网络")
            }
        }
        runCatching { cm.requestNetwork(request, callback, 20_000) }
            .onFailure { NikonTether.logFromService("保住 WLAN 链路的请求没发出去：${it.message}") }
        networkCallback = callback
    }

    private fun releaseWifiNetwork() {
        val callback = networkCallback ?: return
        networkCallback = null
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(callback) }
    }

    private fun ignoringBatteryOptimizations(pm: PowerManager): Boolean =
        runCatching { pm.isIgnoringBatteryOptimizations(packageName) }.getOrDefault(true)

    /** 没进省电白名单时发一条可点的横幅（只发一次），不去弹系统对话框打断操作。 */
    private fun notifyBatteryWhitelist() {
        if (getSharedPreferences("tether", Context.MODE_PRIVATE).getBoolean("battery_hint_sent_v2", false)) return
        getSharedPreferences("tether", Context.MODE_PRIVATE).edit().putBoolean("battery_hint_sent_v2", true).apply()
        val intent = PendingIntent.getActivity(
            this, 1,
            Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        ExportNotification.alertHint(
            this, BATTERY_NOTIFICATION,
            "联机在锁屏后容易被断开",
            "点此把 SpeklabCam 加入无限制列表，锁屏也能不断连",
            intent,
        )
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        wifiLock?.let { if (it.isHeld) it.release() }
        wifiLock = null
        releaseWifiNetwork()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "SpekLab:Tether"
        const val CHANNEL = "tether"
        const val NOTIFICATION = 107
        const val BATTERY_NOTIFICATION = 108
    }
}
