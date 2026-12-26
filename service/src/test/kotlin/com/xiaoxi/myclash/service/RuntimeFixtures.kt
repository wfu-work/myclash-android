package com.xiaoxi.myclash.service

import com.xiaoxi.myclash.common.model.InstalledAppInfo
import com.xiaoxi.myclash.common.model.ProfileSummary
import com.xiaoxi.myclash.common.model.ProxyGroupModel
import com.xiaoxi.myclash.common.model.ProxyNodeModel
import com.xiaoxi.myclash.common.model.ProxyScope
import com.xiaoxi.myclash.common.model.SettingsModel
import com.xiaoxi.myclash.common.model.RoutingMode
import com.xiaoxi.myclash.common.model.UserAction
import com.xiaoxi.myclash.common.traffic.TrafficAnalyticsStore
import com.xiaoxi.myclash.core.CoreDecodedSnapshot
import com.xiaoxi.myclash.core.CoreGateway
import com.xiaoxi.myclash.core.CorePulse
import com.xiaoxi.myclash.core.DownloadStep
import com.xiaoxi.myclash.core.RuntimeStats
import com.xiaoxi.myclash.core.CoreStartOptions
import com.xiaoxi.myclash.core.TunPlatformCallbacks
import com.xiaoxi.myclash.service.runtime.ClashRuntimeController
import com.xiaoxi.myclash.service.runtime.SettingsPersistence
import com.xiaoxi.myclash.service.runtime.TunnelHostCallbacks
import com.xiaoxi.myclash.service.runtime.UidAppLookup
import com.xiaoxi.myclash.service.vpn.VpnRoutePlanner

internal class RecordingHost : TunnelHostCallbacks {
    val requests = mutableListOf<Long>()
    var notificationUpdates = 0
    override fun onNotificationTick(nodeName: String, mode: RoutingMode, upRate: Long, downRate: Long) {
        notificationUpdates++
    }
    var stops = 0
    var localRunning = false
    val monitoring = mutableListOf<Boolean>()
    override fun onRuntimeActive(active: Boolean) { monitoring.add(active) }

    override fun validateVpnAccess(settings: SettingsModel) {
        VpnRoutePlanner.planAppAccess(settings.accessControlMode, settings.selectedPackages, "self")
    }
    override fun startVpnTunnel(requestId: Long): Result<Unit> {
        requests.add(requestId)
        return Result.success(Unit)
    }
    override fun stopVpnTunnel() { stops++ }
    override fun startLocalPortService(requestId: Long): Result<Unit> {
        requests.add(requestId)
        localRunning = true
        return Result.success(Unit)
    }
    override fun stopLocalPortService() { localRunning = false }
}

internal suspend fun testController(
    core: FakeCoreGateway,
    host: RecordingHost,
    scope: kotlinx.coroutines.CoroutineScope,
    proxyScope: ProxyScope,
    ticker: Boolean = false,
    persistence: InMemoryPersistence = InMemoryPersistence(SettingsModel(proxyScope = proxyScope)),
) = ClashRuntimeController(
    core, TrafficAnalyticsStore(), host, persistence,
    object : UidAppLookup {
        override fun resolveUid(uid: Int) = if (uid == 10001) "fixture.app" to "Fixture" else null
        override fun listInstalledApps(includeSystem: Boolean): List<InstalledAppInfo> = emptyList()
    },
    scope, enablePeriodicTicker = ticker,
).also { it.initialize("test", ByteArray(32)) }

internal class InMemoryPersistence(initialSettings: SettingsModel) : SettingsPersistence {
    var resume: ProxyScope? = null
    override fun saveResumeScope(scope: ProxyScope?) { resume = scope }
    override fun loadResumeScope() = resume
    private var current = initialSettings
    private var trafficJson = ""
    override fun loadSettings(): SettingsModel = current
    override fun saveSettings(settings: SettingsModel) { current = settings }
    override fun loadTrafficJson(): String = trafficJson
    var trafficWrites = 0
    override fun saveTrafficJson(serialized: String) {
        trafficJson = serialized
        trafficWrites++
    }
}

internal class FakeCoreGateway : CoreGateway {
    var started = false
    var tun = false
    var mismatch = false
    var stopFailures = 0
    var uploaded = 0L
    var downloaded = 0L
    var detailedReads = 0
    var testing = false
    var delayMs = 24
    var profileUrl = ""
    val downloads = mutableListOf<Pair<DownloadStep, Long>>()
    var suspendedFlag = false
    var failReload = false
    var badSnapshot = false
    private var deleted = false
    override fun setPlatformCallbacks(callbacks: TunPlatformCallbacks?) {}
    override suspend fun init(workDirPath: String, rawKey32: ByteArray): Result<Unit> = Result.success(Unit)
    override suspend fun start(options: CoreStartOptions): Result<Unit> {
        started = true
        uploaded = 0
        downloaded = 0
        tun = options.tunEnabled
        return Result.success(Unit)
    }
    override suspend fun stop(): Result<Unit> {
        if (stopFailures > 0) {
            stopFailures--
            return Result.failure(IllegalStateException("stop failed"))
        }
        started = false
        return Result.success(Unit)
    }
    override suspend fun dispatch(action: UserAction): Result<Unit> = runCatching {
        if (action is UserAction.TestGroupDelay) testing = true
        if (action == UserAction.CancelDelayTest) testing = false
        if (action is UserAction.DeleteProfile) {
            started = false
            if (failReload) error("重载失败")
            deleted = true
        }
    }
    override suspend fun readSnapshot(): CoreDecodedSnapshot = if (badSnapshot) {
        error("decode failure")
    } else CoreDecodedSnapshot(
        running = started,
        tunActive = started && (tun != mismatch),
        activeProfileId = if (deleted) "" else "p1",
        profiles = if (deleted) emptyList() else listOf(ProfileSummary(id = "p1", name = "Sub", proxyCount = 2, url = profileUrl, isRemote = profileUrl.isNotEmpty())),
        proxyGroups = listOf(
            ProxyGroupModel(
                name = "节点选择",
                type = "Selector",
                selectedNode = "香港 01",
                isTesting = testing,
                nodes = listOf(ProxyNodeModel(name = "香港 01", protocol = "VLESS", regionCode = "HK", delayMs = delayMs)),
            )
        ),
    ).also { detailedReads++ }
    val pulses = mutableListOf<Pair<Boolean, Boolean>>()
    var pulse = CorePulse(0, 0, goHeapBytes = 1L)
    override suspend fun readPulse(connections: Boolean, logs: Boolean): CorePulse {
        pulses += connections to logs
        return pulse
    }
    var statsReads = 0
    override fun runtimeStats() = RuntimeStats(started, started && tun, uploaded, downloaded).also { statsReads++ }
    override suspend fun download(step: DownloadStep, id: Long, source: UserAction?): Result<Unit> {
        downloads += step to id
        if (step == DownloadStep.FETCH) kotlinx.coroutines.delay(20_000)
        return Result.success(Unit)
    }
    var rate = 0L
    override fun queryTrafficPacked(): Long = rate
    override fun setSuspended(suspended: Boolean) { this.suspendedFlag = suspended }
    val dnsUpdates = mutableListOf<List<String>>()
    override fun notifyDnsChanged(dnsServers: List<String>) { dnsUpdates.add(dnsServers) }
    override fun forceGc() {}
}
