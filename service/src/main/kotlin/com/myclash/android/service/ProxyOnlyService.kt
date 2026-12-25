package com.myclash.android.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.myclash.android.common.model.RoutingMode
import com.myclash.android.common.model.ProxyScope
import com.myclash.android.common.model.UserAction
import com.myclash.android.service.runtime.BackgroundHub
import com.myclash.android.service.runtime.NotificationPresenter

class ProxyOnlyService : Service() {
    private var activeRequest: Long? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = BackgroundHub.ensureInitialized(this)
        when (intent?.action) {
            NotificationPresenter.ACTION_DISCONNECT -> {
                activeRequest?.let(controller::onLocalServiceStopped)
                activeRequest = null
                stopSelf(startId)
                return START_NOT_STICKY
            }
            NotificationPresenter.ACTION_CYCLE_MODE -> {
                val cur = controller.snapshotFlow.value.settings.routingMode
                val next = when (cur) {
                    RoutingMode.RULE -> RoutingMode.GLOBAL
                    RoutingMode.GLOBAL -> RoutingMode.DIRECT
                    RoutingMode.DIRECT -> RoutingMode.RULE
                }
                controller.dispatch(UserAction.SetRoutingMode(next))
                return START_STICKY
            }
            ACTION_START_LOCAL, null -> {
                val snap = controller.snapshotFlow.value
                val notif = NotificationPresenter.buildForegroundNotification(
                    context = this,
                    serviceClass = ProxyOnlyService::class.java,
                    nodeName = snap.currentNode?.name.orEmpty(),
                    routingMode = snap.settings.routingMode,
                    uploadBytesPerSec = 0L,
                    downloadBytesPerSec = 0L,
                )
                val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                } else {
                    0
                }
                ServiceCompat.startForeground(this, NotificationPresenter.NOTIFICATION_ID, notif, fgType)
                val requestId = intent?.getLongExtra(BackgroundHub.EXTRA_REQUEST_ID, 0L)
                if (requestId == null) {
                    controller.resumeService(ProxyScope.LOCAL_PORT)
                    return START_STICKY
                }
                if (!BackgroundHub.localLaunch.onPromoted(requestId)) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                activeRequest = requestId
                controller.onLocalServiceReady(requestId)
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        activeRequest?.let(BackgroundHub.ensureInitialized(this)::onLocalServiceStopped)
        activeRequest = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        const val ACTION_START_LOCAL = "com.myclash.android.action.START_LOCAL"
    }
}
