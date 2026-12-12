package com.spektralab.android.engine.host

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.spektralab.android.R

/**
 * 冲印前台通知（id 106，channel `theia-export`）。
 *
 * 通知由 :render 进程的 [RenderHostService] 挂前台；主进程导出流程掌握队列索引与进度，
 * 直接用同一 id / channel 覆盖内容。口径：
 *  - 批量队列：正文「第几张/总张数，当前照片百分比」，进度条按当前照片百分比走；
 *  - 逐张（单张导出 / 自动冲印 / 重发）：正文只显示当前完成百分比；
 *  - 进度尚未就绪：不定态进度条，不挂占位说明文案。
 *
 * 横幅提醒走独立渠道 [ALERT_CHANNEL]（高重要性、静音、不挂角标）：只在开始 / 完成 /
 * 失败三个节点弹 heads-up，常驻进度仍由 [CHANNEL] 静默刷新，不会每张都弹。
 */
internal object ExportNotification {
    const val CHANNEL = "theia-export"
    const val NOTIFICATION = 106

    private const val ALERT_CHANNEL = "theia-alert"
    private const val ALERT_START = 109
    private const val ALERT_DONE = 110
    private const val ALERT_FAIL = 111
    private const val ALERT_BATTERY = 112

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.export_host_channel), NotificationManager.IMPORTANCE_LOW)
                    .apply { setShowBadge(true) },
            )
        }
        ensureAlertChannel(context, manager)
    }

    private fun ensureAlertChannel(context: Context, manager: NotificationManager) {
        if (manager.getNotificationChannel(ALERT_CHANNEL) != null) return
        val channel = NotificationChannel(
            ALERT_CHANNEL, context.getString(R.string.export_alert_channel), NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            // 只弹横幅，不响铃、不震动；角标留给后续批次的剩余张数口径。
            setSound(null, null)
            vibrationPattern = null
            setShowBadge(false)
            description = "导出开始、完成或失败时的横幅提醒"
        }
        manager.createNotificationChannel(channel)
    }

    /**
     * @param current 队列中第几张（从 1 起）；null = 非队列逐张模式。
     * @param total 队列总张数；只有 current 与 total 都非空才显示「x/y」。
     * @param percent 当前这张 0..100；null = 进度未定态。
     */
    fun update(context: Context, current: Int?, total: Int?, percent: Float?) {
        ensureChannel(context)
        val percentInt = percent?.coerceIn(0f, 100f)?.toInt()
        val body = when {
            current != null && total != null -> "$current/$total，${percentInt ?: 0}%"
            percentInt != null -> "$percentInt%"
            else -> null
        }
        // 批量队列剩余张数：当前这张仍算未完成，出一张减一；清零后由 cancel() 移除通知，角标随之消除。
        val badgeNumber = if (current != null && total != null) {
            (total - current + 1).coerceIn(0, total)
        } else null
        context.getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION, buildProgress(context, body, percentInt, badgeNumber))
    }

    fun cancel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancel(NOTIFICATION)
        // 任务结束或取消时收起开始横幅；完成 / 失败横幅保留在通知栏供回看。
        manager.cancel(ALERT_START)
    }

    private fun buildProgress(context: Context, body: String?, percentInt: Int?, badgeNumber: Int?): Notification {
        val intent = Intent()
            .setClassName(context.packageName, "com.spektralab.android.MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val contentIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_export)
            .setContentTitle(context.getString(R.string.export_host_title))
            .setContentText(body)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (percentInt != null) setProgress(100, percentInt, false)
                else setProgress(0, 0, true)
                // 批量剩余张数角标；为 0 或逐张模式不挂数字（launcher 仍可能按通知存在显示红点）。
                if (badgeNumber != null && badgeNumber > 0) setNumber(badgeNumber)
            }
            .build()
    }

    /** 开始横幅：让用户不下拉通知栏也能确认任务已经在跑。 */
    fun alertStart(context: Context, body: String?) {
        postAlert(context, ALERT_START, context.getString(R.string.export_alert_start), body)
    }

    /** 完成横幅；同时收起开始横幅，避免通知栏堆叠。 */
    fun alertDone(context: Context, body: String?) {
        context.getSystemService(NotificationManager::class.java).cancel(ALERT_START)
        postAlert(context, ALERT_DONE, context.getString(R.string.export_alert_done), body)
    }

    /** 失败横幅；同时收起开始横幅。 */
    fun alertFail(context: Context, body: String?) {
        context.getSystemService(NotificationManager::class.java).cancel(ALERT_START)
        postAlert(context, ALERT_FAIL, context.getString(R.string.export_alert_fail), body)
    }

    /** 通用横幅提示：走高重要性 `theia-alert` 渠道，能 heads-up 弹出；自定义标题与跳转 PendingIntent。 */
    fun alertHint(context: Context, notificationId: Int, title: String, body: String?, contentIntent: PendingIntent) {
        val manager = context.getSystemService(NotificationManager::class.java)
        ensureAlertChannel(context, manager)
        val notification = Notification.Builder(context, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_export)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .build()
        manager.notify(notificationId, notification)
    }

    /**
     * 后台受限引导横幅：走高重要性 `theia-alert` 渠道，能 heads-up 弹出；点击跳到设置页。
     * 未放行时每轮任务开始刷新，放行后由 [dismissBatteryHint] 收起。
     */
    fun alertBatteryHint(context: Context, contentIntent: PendingIntent, body: String?) {
        alertHint(context, ALERT_BATTERY, context.getString(R.string.export_battery_hint_title), body, contentIntent)
    }

    /** 已加入后台无限制列表后，收起之前的引导横幅。 */
    fun dismissBatteryHint(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ALERT_BATTERY)
    }

    private fun postAlert(context: Context, id: Int, title: String, body: String?) {
        val manager = context.getSystemService(NotificationManager::class.java)
        ensureAlertChannel(context, manager)
        val intent = Intent()
            .setClassName(context.packageName, "com.spektralab.android.MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val contentIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_export)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .build()
        manager.notify(id, notification)
    }

}
