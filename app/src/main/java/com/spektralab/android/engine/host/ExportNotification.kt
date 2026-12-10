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
 */
internal object ExportNotification {
    const val CHANNEL = "theia-export"
    const val NOTIFICATION = 106

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.export_host_channel), NotificationManager.IMPORTANCE_LOW),
            )
        }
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
        val intent = Intent()
            .setClassName(context.packageName, "com.spektralab.android.MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val contentIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_export)
            .setContentTitle(context.getString(R.string.export_host_title))
            .setContentText(body)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (percentInt != null) setProgress(100, percentInt, false)
                else setProgress(0, 0, true)
            }
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification)
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
    }
}
