package com.spektralab.android.data.tether

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.spektralab.android.R

/**
 * 联机保活前台服务：连接相机期间常驻前台，持 PARTIAL WakeLock，
 * 避免切后台、锁屏后系统回收进程 / 休眠导致事件通道与照片传输中断。
 * 实际 PTP 会话仍由 NikonPtpClient 单例持有，本服务只负责保活与持锁。
 *
 * 锁屏后光有 CPU 锁还不够：Wi-Fi 基带照样会被省电策略降频、掉线，
 * 所以这里再加一把 FULL_LOW_LATENCY 的 Wi-Fi 锁（连接期间持有，断开即释放）。
 */
class TetherService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null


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
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_export)
            .setContentTitle("尼康联机拍摄中")
            .setContentText("后台保持连接，回传照片继续接收")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION, notification)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        wifiLock?.let { if (it.isHeld) it.release() }
        wifiLock = null
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "tether"
        const val NOTIFICATION = 107
    }
}
