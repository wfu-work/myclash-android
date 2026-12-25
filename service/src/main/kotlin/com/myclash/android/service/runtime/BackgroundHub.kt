package com.myclash.android.service.runtime

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.core.content.ContextCompat
import com.myclash.android.common.crypto.VaultCrypto
import com.myclash.android.common.model.ProxyScope
import com.myclash.android.common.model.RoutingMode
import com.myclash.android.common.model.SettingsModel
import com.myclash.android.common.traffic.TrafficAnalyticsStore
import com.myclash.android.core.JniCoreGateway
import com.myclash.android.core.TunPlatformCallbacks
import com.myclash.android.service.ProxyOnlyService
import com.myclash.android.service.TunService
import com.myclash.android.service.vpn.AppAccessPlan
import com.myclash.android.service.vpn.VpnRoutePlanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

// Android can crash the process if stopService races the first startForeground.
// A cancelled launch must still promote, then stop itself with its own startId.
internal class ForegroundLaunch {
    private var pendingId: Long? = null
    private var cancelled = false

    @Synchronized
    fun start(requestId: Long, launch: () -> Unit) {
        launch()
        pendingId = requestId
        cancelled = false
    }

    @Synchronized
    fun onPromoted(requestId: Long): Boolean {
        if (pendingId != requestId) return false
        pendingId = null
        return !cancelled
    }

    @Synchronized
    fun requestStop(): Boolean {
        cancelled = true
        return pendingId == null
    }
}

object BackgroundHub {
    internal const val EXTRA_REQUEST_ID = "com.myclash.android.extra.REQUEST_ID"
    internal val vpnLaunch = ForegroundLaunch()
    internal val localLaunch = ForegroundLaunch()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val hubScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var controllerInstance: ClashRuntimeController? = null

    @Volatile
    var activeTunProtector: ((Int) -> Boolean)? = null

    fun vpnAccessPlan(context: Context, settings: SettingsModel): AppAccessPlan {
        val plan = VpnRoutePlanner.planAppAccess(
            settings.accessControlMode, settings.selectedPackages, context.packageName,
        )
        return VpnRoutePlanner.resolveInstalledAccessPlan(
            plan,
            installedChecker = { pkg ->
                runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.isSuccess
            },
            selfPackage = context.packageName,
        )
    }

    @Synchronized
    fun ensureInitialized(context: Context): ClashRuntimeController {
        controllerInstance?.let { return it }

        val appCtx = context.applicationContext
        val uidResolver = AppUidResolver(appCtx)
        val gateway = JniCoreGateway(appCtx)

        val callbacks = object : TunPlatformCallbacks {
            override fun protectSocket(fd: Int): Boolean {
                return activeTunProtector?.invoke(fd) ?: false
            }

            override fun querySocketUid(protocol: Int, source: String, target: String): Int {
                return uidResolver.queryConnectionOwnerUid(protocol, source, target)
            }
        }

        val prefs = appCtx.getSharedPreferences("myclash_bg_prefs", Context.MODE_PRIVATE)
        val trafficFile = File(appCtx.filesDir, "myclash_traffic_buckets.json")
        val persistence = object : SettingsPersistence {
            override fun loadSettings(): SettingsModel {
                val raw = prefs.getString("settings_json", null) ?: return SettingsModel()
                return runCatching { json.decodeFromString<SettingsModel>(raw) }.getOrDefault(SettingsModel())
            }

            override fun saveSettings(settings: SettingsModel) {
                prefs.edit().putString("settings_json", json.encodeToString(settings)).apply()
            }

            override fun loadResumeScope(): ProxyScope? =
                ProxyScope.entries.find { it.name == prefs.getString("resume_scope", null) }

            override fun saveResumeScope(scope: ProxyScope?) {
                prefs.edit().putString("resume_scope", scope?.name).apply()
            }

            override fun loadTrafficJson(): String =
                if (trafficFile.exists()) runCatching { trafficFile.readText() }.getOrDefault("") else ""

            override fun saveTrafficJson(serialized: String) {
                runCatching { trafficFile.writeText(serialized) }
            }
        }

        val memoryCallbacks = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
                    runCatching { gateway.forceGc() }
                }
            }

            override fun onConfigurationChanged(newConfig: Configuration) {}

            @Deprecated("Deprecated in ComponentCallbacks")
            override fun onLowMemory() {
                runCatching { gateway.forceGc() }
            }
        }

        lateinit var monitor: NetworkMonitor
        val hostCallbacks = object : TunnelHostCallbacks {
            override fun onRuntimeActive(active: Boolean) {
                if (active) {
                    gateway.setPlatformCallbacks(callbacks)
                    uidResolver.start()
                    monitor.start()
                    appCtx.registerComponentCallbacks(memoryCallbacks)
                } else {
                    monitor.stop()
                    uidResolver.stop()
                    appCtx.unregisterComponentCallbacks(memoryCallbacks)
                    gateway.setPlatformCallbacks(null)
                }
            }

            override fun validateVpnAccess(settings: SettingsModel) {
                vpnAccessPlan(appCtx, settings)
            }

            override fun startVpnTunnel(requestId: Long): Result<Unit> = runCatching {
                val intent = Intent(appCtx, TunService::class.java)
                    .setAction(TunService.ACTION_START_TUN)
                    .putExtra(EXTRA_REQUEST_ID, requestId)
                vpnLaunch.start(requestId) {
                    checkNotNull(ContextCompat.startForegroundService(appCtx, intent)) { "无法启动 VPN 服务" }
                }
            }

            override fun stopVpnTunnel() {
                if (!vpnLaunch.requestStop()) return
                appCtx.stopService(Intent(appCtx, TunService::class.java))
            }

            override fun startLocalPortService(requestId: Long): Result<Unit> = runCatching {
                val intent = Intent(appCtx, ProxyOnlyService::class.java)
                    .setAction(ProxyOnlyService.ACTION_START_LOCAL)
                    .putExtra(EXTRA_REQUEST_ID, requestId)
                localLaunch.start(requestId) {
                    checkNotNull(ContextCompat.startForegroundService(appCtx, intent)) { "无法启动本地端口服务" }
                }
            }

            override fun stopLocalPortService() {
                if (!localLaunch.requestStop()) return
                appCtx.stopService(Intent(appCtx, ProxyOnlyService::class.java))
            }

            override fun onNotificationTick(nodeName: String, mode: RoutingMode, upRate: Long, downRate: Long) {
                val scope = controllerInstance?.snapshotFlow?.value?.settings?.proxyScope ?: ProxyScope.VPN
                val cls = if (scope == ProxyScope.VPN) TunService::class.java else ProxyOnlyService::class.java
                NotificationPresenter.updateNotificationIfConnected(appCtx, cls, nodeName, mode, upRate, downRate)
            }
        }

        val controller = ClashRuntimeController(
            gateway = gateway,
            analyticsStore = TrafficAnalyticsStore(),
            tunnelHost = hostCallbacks,
            persistence = persistence,
            uidLookup = uidResolver,
            scope = hubScope,
        )
        controllerInstance = controller

        monitor = NetworkMonitor(
            context = appCtx,
            onPhysicalNetworkChanged = controller::onPhysicalNetworkChanged,
            onScreenInteractiveChanged = controller::onScreenInteractiveChanged,
        )

        hubScope.launch {
            val coreDir = File(appCtx.filesDir, "mihomo_core").apply { mkdirs() }
            val wrappedDekFile = File(appCtx.filesDir, "vault_dek.wrapped")
            runCatching {
                VaultCrypto.loadOrCreateHardwareWrappedDek(wrappedDekFile)
            }.onSuccess { dek ->
                try {
                    controller.initialize(coreDir.absolutePath, dek)
                } finally {
                    dek.fill(0)
                }
            }.onFailure {
                controller.initializeWithVaultFailure("无法解密本地硬件密钥库，已停止写入以保护原数据")
            }
        }

        return controller
    }
}
