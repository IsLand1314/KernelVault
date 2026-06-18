package com.khazix.kernelvault

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ForegroundInfo

object KernelVaultNotifications {
    private const val CHANNEL_MAINTENANCE = "kernelvault_maintenance"
    private const val CHANNEL_PROBE = "kernelvault_model_probe"
    private const val NOTIFICATION_ID_MAINTENANCE = 2001
    private const val NOTIFICATION_ID_MODEL_PROBE = 2002
    private const val MIN_MAINTENANCE_NOTIFY_INTERVAL_MS = 900L
    @Volatile private var lastMaintenanceNotifyAt = 0L
    @Volatile private var lastMaintenanceStageKey = ""

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val maintenance = NotificationChannel(
            CHANNEL_MAINTENANCE,
            "KernelVault 后台维护",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "显示首次大扫描后的增量同步、一致性检查与 AI 深度分析进度。"
        }
        val probe = NotificationChannel(
            CHANNEL_PROBE,
            "KernelVault 识别检查",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "显示真实模型加载与样本探测结果。"
        }
        manager.createNotificationChannel(maintenance)
        manager.createNotificationChannel(probe)
    }

    fun maintenanceForegroundInfo(
        context: Context,
        title: String,
        detail: String,
        progressCurrent: Int? = null,
        progressTotal: Int? = null,
    ): ForegroundInfo {
        ensureChannels(context)
        val notification = buildMaintenanceNotification(context, title, detail, progressCurrent, progressTotal)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID_MAINTENANCE,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID_MAINTENANCE, notification)
        }
    }

    fun showMaintenanceStatus(
        context: Context,
        title: String,
        detail: String,
        progressCurrent: Int? = null,
        progressTotal: Int? = null,
    ) {
        ensureChannels(context)
        val now = SystemClock.elapsedRealtime()
        val stageKey = "$title|${progressTotal ?: -1}"
        val shouldNotify = synchronized(this) {
            val stageChanged = stageKey != lastMaintenanceStageKey
            val completed = progressCurrent != null && progressTotal != null && progressTotal > 0 && progressCurrent >= progressTotal
            val intervalElapsed = now - lastMaintenanceNotifyAt >= MIN_MAINTENANCE_NOTIFY_INTERVAL_MS
            if (stageChanged || completed || intervalElapsed) {
                lastMaintenanceNotifyAt = now
                lastMaintenanceStageKey = stageKey
                true
            } else {
                false
            }
        }
        if (!shouldNotify) return
        runCatching {
            NotificationManagerCompat.from(context).notify(
                NOTIFICATION_ID_MAINTENANCE,
                buildMaintenanceNotification(context, title, detail, progressCurrent, progressTotal),
            )
        }
    }

    fun showModelProbeStatus(context: Context, title: String, detail: String, success: Boolean) {
        ensureChannels(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_PROBE)
            .setSmallIcon(if (success) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setAutoCancel(true)
            .setContentIntent(mainPendingIntent(context))
        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_MODEL_PROBE, builder.build())
        }
    }

    private fun mainPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildMaintenanceNotification(
        context: Context,
        title: String,
        detail: String,
        progressCurrent: Int? = null,
        progressTotal: Int? = null,
    ) = NotificationCompat.Builder(context, CHANNEL_MAINTENANCE)
        .setSmallIcon(android.R.drawable.stat_notify_sync)
        .setContentTitle(title)
        .setContentText(detail)
        .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setSilent(true)
        .setContentIntent(mainPendingIntent(context))
        .apply {
            if (progressCurrent != null && progressTotal != null && progressTotal > 0) {
                setProgress(progressTotal, progressCurrent.coerceIn(0, progressTotal), false)
            } else {
                setProgress(0, 0, true)
            }
        }
        .build()
}
