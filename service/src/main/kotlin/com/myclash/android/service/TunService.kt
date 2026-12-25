package com.myclash.android.service

import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.ServiceCompat
import com.myclash.android.common.model.RoutingMode
import com.myclash.android.common.model.ProxyScope
import com.myclash.android.common.model.SettingsModel
import com.myclash.android.common.model.UserAction
import com.myclash.android.service.runtime.BackgroundHub
import com.myclash.android.service.runtime.NotificationPresenter
import com.myclash.android.service.vpn.VpnRoutePlanner

class TunService : VpnService() {

    @Volatile private var requestId: Long? = null
    private val instanceProtector: (Int) -> Boolean = { fd -> this.protect(fd) }

    override fun onCreate() {
        super.onCreate()
        BackgroundHub.activeTunProtector = instanceProtector
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = BackgroundHub.ensureInitialized(this)
        when (intent?.action) {
            NotificationPresenter.ACTION_DISCONNECT, ACTION_STOP_TUN -> {
                finishSession()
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
            ACTION_START_TUN, null -> {
                val snap = controller.snapshotFlow.value
                promoteForeground(
                    nodeName = snap.currentNode?.name.orEmpty(),
                    mode = snap.settings.routingMode,
                )
                if (intent == null) {
                    // A sticky restart needs a fresh request after the vault has loaded.
                    controller.resumeService(ProxyScope.VPN)
                    return START_STICKY
                }
                val id = intent.getLongExtra(BackgroundHub.EXTRA_REQUEST_ID, 0L)
                if (!BackgroundHub.vpnLaunch.onPromoted(id) || !controller.isCurrentVpnRequest(id)) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                requestId = id
                val fd = runCatching { establishTunInterface(snap.settings) }.getOrElse { err ->
                    finishSession(err.message ?: "无法建立 VPN 虚拟网卡，请检查系统授权")
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                controller.onTunEstablished(id, fd) { staleFd ->
                    ParcelFileDescriptor.adoptFd(staleFd).close()
                }
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        finishSession("VPN 授权已被撤销")
        super.onRevoke()
    }

    override fun onDestroy() {
        if (BackgroundHub.activeTunProtector === instanceProtector) {
            BackgroundHub.activeTunProtector = null
        }
        finishSession()
        super.onDestroy()
    }

    private fun promoteForeground(nodeName: String, mode: RoutingMode) {
        val notif = NotificationPresenter.buildForegroundNotification(
            context = this,
            serviceClass = TunService::class.java,
            nodeName = nodeName,
            routingMode = mode,
            uploadBytesPerSec = 0L,
            downloadBytesPerSec = 0L,
        )
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NotificationPresenter.NOTIFICATION_ID, notif, fgType)
    }

    private fun establishTunInterface(settings: SettingsModel): Int {
        val builder = Builder()
            .setSession("myclash")
            .setMtu(VpnRoutePlanner.DEFAULT_MTU)
            .addAddress(VpnRoutePlanner.TUN_IPV4_ADDRESS, VpnRoutePlanner.TUN_IPV4_PREFIX)
            .addDnsServer(VpnRoutePlanner.TUN_VIRTUAL_DNS_IPV4)

        for (route in VpnRoutePlanner.planIpv4Routes(settings.bypassLan)) {
            builder.addRoute(route.address, route.prefixLength)
        }

        if (settings.allowIpv6) {
            builder.addAddress(VpnRoutePlanner.TUN_IPV6_ADDRESS, VpnRoutePlanner.TUN_IPV6_PREFIX)
            builder.addDnsServer(VpnRoutePlanner.TUN_VIRTUAL_DNS_IPV6)
            if (settings.bypassLan) {
                builder.addRoute("2000::", 3)
                builder.addRoute(VpnRoutePlanner.TUN_VIRTUAL_DNS_IPV6, 128)
            } else {
                builder.addRoute("::", 0)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
            if (settings.appendSystemHttpProxy) {
                builder.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", settings.mixedPort))
            }
        }

        VpnRoutePlanner.applyAppAccess(
            BackgroundHub.vpnAccessPlan(this, settings),
            addAllowed = { pkg ->
                try {
                    builder.addAllowedApplication(pkg)
                    true
                } catch (_: PackageManager.NameNotFoundException) {
                    false
                }
            },
            addDisallowed = { pkg ->
                try {
                    builder.addDisallowedApplication(pkg)
                } catch (e: PackageManager.NameNotFoundException) {
                    if (pkg == packageName) throw e
                }
            },
        )

        // Only this local handle is owned by the service. After detach the
        // controller either hands it to Go or closes a stale request.
        val pfd = builder.establish() ?: error("无法建立 VPN 虚拟网卡，请检查系统授权")
        return pfd.use { it.detachFd() }
    }

    private fun finishSession(reason: String = "") {
        val id = requestId
        requestId = null
        if (id != null) BackgroundHub.ensureInitialized(this).onTunRevokedOrStopped(id, reason)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    companion object {
        const val ACTION_START_TUN = "com.myclash.android.action.START_TUN"
        const val ACTION_STOP_TUN = "com.myclash.android.action.STOP_TUN"
    }
}
