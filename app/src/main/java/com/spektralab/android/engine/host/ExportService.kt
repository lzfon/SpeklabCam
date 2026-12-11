package com.spektralab.android.engine.host

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.spektralab.android.R
import java.util.concurrent.atomic.AtomicInteger

/**
 * 主进程导出保活前台服务：有冲印 / 批量 / 联系表任务在跑时挂前台、持 PARTIAL WakeLock，
 * 避免切应用、锁屏息屏、来电时主进程被冻结或 CPU 休眠打断编排。像素渲染仍在 :render 宿主进程。
 *
 * 引用计数：五条链路各自 [begin] / [end]，计数归零后释放唤醒锁并自停。前台通知复用常驻
 * 进度渠道 [ExportNotification.CHANNEL]，进度正文由导出链路通过 [ExportNotification.update] 覆盖。
 *
 * 前台类型统一用 DATA_SYNC：与已验证可在后台保持调度的联机服务一致；mediaProcessing 在
 * Android 14+ 受更严的可见性/启动限制，实测不如 dataSync 稳。
 */
class ExportService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val pm = getSystemService(PowerManager::class.java)
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SpekLab:Export")
                .apply { setReferenceCounted(false) }
        }
        wakeLock?.let { if (!it.isHeld) it.acquire() }
        startForegroundNotification(pm)
        return START_STICKY
    }

    private fun startForegroundNotification(pm: PowerManager) {
        ExportNotification.ensureChannel(this)
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent().setClassName(packageName, "com.spektralab.android.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, ExportNotification.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_export)
            .setContentTitle(getString(R.string.export_host_title))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .build()
        // startForeground 偶发被框架拒绝时不能抛崩服务；记日志留待排查。
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    ExportNotification.NOTIFICATION, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(ExportNotification.NOTIFICATION, notification)
            }
        }.onFailure { Log.w(TAG, "startForeground failed: ${it.message}") }

        // 没进省电无限制列表时，发一条一次性引导通知；检测本身失败按已放行处理，不打扰。
        if (!runCatching { pm.isIgnoringBatteryOptimizations(packageName) }.getOrDefault(true)) {
            notifyBatteryHint()
        }
    }

    /** 未加入电池无限制列表时提示用户手动放行；只发一次，不弹窗打断操作。 */
    private fun notifyBatteryHint() {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_HINT_SENT, false)) return
        prefs.edit().putBoolean(KEY_HINT_SENT, true).apply()

        val detail = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val battery = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val target = if (detail.resolveActivity(packageManager) != null) detail else battery

        val contentIntent = PendingIntent.getActivity(
            this, 1, target,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, ExportNotification.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_export)
            .setContentTitle(getString(R.string.export_battery_hint_title))
            .setContentText(getString(R.string.export_battery_hint_body))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(HINT_NOTIFICATION, notification)
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SpekLab:Export"
        private const val PREFS = "export"
        private const val KEY_HINT_SENT = "battery_hint_sent"
        private const val HINT_NOTIFICATION = 112

        private val refs = AtomicInteger(0)

        /** 任务开始：拉起前台服务并计数。可重复调用，幂等；后台受 FGS 启动限制时退化为不保活，不中断链路。 */
        fun begin(context: Context) {
            refs.incrementAndGet()
            runCatching {
                context.applicationContext.startForegroundService(
                    Intent(context.applicationContext, ExportService::class.java),
                )
            }
        }

        /** 任务结束：计数减一，归零释放唤醒锁并自停。 */
        fun end(context: Context) {
            if (refs.decrementAndGet() > 0) return
            refs.set(0)
            runCatching {
                context.applicationContext.stopService(
                    Intent(context.applicationContext, ExportService::class.java),
                )
            }
        }
    }
}
