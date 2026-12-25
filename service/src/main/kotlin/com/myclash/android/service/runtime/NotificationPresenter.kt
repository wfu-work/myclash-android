package com.myclash.android.service.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.myclash.android.common.model.RoutingMode
import com.myclash.android.common.model.TrafficFormatter
import com.myclash.android.service.R

object NotificationPresenter {
    const val CHANNEL_ID = "myclash_tunnel_status"
    const val NOTIFICATION_ID = 7890
    const val ACTION_DISCONNECT = "com.myclash.android.action.DISCONNECT"
    const val ACTION_CYCLE_MODE = "com.myclash.android.action.CYCLE_MODE"

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "myclash 连接与实时速率",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "显示当前活跃节点、路由模式与上下行实时网速"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    fun buildForegroundNotification(
        context: Context,
        serviceClass: Class<*>,
        nodeName: String,
        routingMode: RoutingMode,
        uploadBytesPerSec: Long,
        downloadBytesPerSec: Long,
    ): Notification {
        ensureChannel(context)

        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val contentPi = launchIntent?.let {
            PendingIntent.getActivity(
                context,
                0,
                it.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        val cycleModePi = PendingIntent.getService(
            context,
            1,
            Intent(context, serviceClass).setAction(ACTION_CYCLE_MODE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val disconnectPi = PendingIntent.getService(
            context,
            2,
            Intent(context, serviceClass).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = if (routingMode == RoutingMode.DIRECT) {
            "myclash · 直连模式"
        } else {
            "${nodeName.ifBlank { "已连接" }} · ${routingMode.displayLabel}"
        }
        val content = "↓ ${TrafficFormatter.formatRate(downloadBytesPerSec)}   ↑ ${TrafficFormatter.formatRate(uploadBytesPerSec)}"

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_myclash_tile)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentPi)
            .addAction(0, "切换模式", cycleModePi)
            .addAction(0, "断开", disconnectPi)
            .build()
    }

    fun updateNotificationIfConnected(
        context: Context,
        serviceClass: Class<*>,
        nodeName: String,
        routingMode: RoutingMode,
        uploadBytesPerSec: Long,
        downloadBytesPerSec: Long,
    ) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val notif = buildForegroundNotification(
            context = context,
            serviceClass = serviceClass,
            nodeName = nodeName,
            routingMode = routingMode,
            uploadBytesPerSec = uploadBytesPerSec,
            downloadBytesPerSec = downloadBytesPerSec,
        )
        runCatching { nm.notify(NOTIFICATION_ID, notif) }
    }
}
