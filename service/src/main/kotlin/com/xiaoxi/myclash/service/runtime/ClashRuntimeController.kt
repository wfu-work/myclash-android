package com.xiaoxi.myclash.service.runtime

import com.xiaoxi.myclash.common.model.ConnectionState
import com.xiaoxi.myclash.common.model.ProxyScope
import com.xiaoxi.myclash.common.model.RoutingMode
import com.xiaoxi.myclash.common.model.SettingsModel
import com.xiaoxi.myclash.common.model.UserAction
import com.xiaoxi.myclash.common.traffic.TrafficAnalyticsStore
import com.xiaoxi.myclash.core.CoreGateway
import com.xiaoxi.myclash.service.SnapshotFields
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

interface TunnelHostCallbacks {
    fun validateVpnAccess(settings: SettingsModel)
    fun startVpnTunnel(requestId: Long): Result<Unit>
    fun stopVpnTunnel()
    fun startLocalPortService(requestId: Long): Result<Unit>
    fun stopLocalPortService()
    fun onRuntimeActive(active: Boolean) {}
    fun onNotificationTick(nodeName: String, mode: RoutingMode, upRate: Long, downRate: Long) {}
}

interface SettingsPersistence {
    fun loadSettings(): SettingsModel
    fun saveSettings(settings: SettingsModel)
    fun loadTrafficJson(): String
    fun saveTrafficJson(serialized: String)
    fun loadResumeScope(): ProxyScope? = null
    fun saveResumeScope(scope: ProxyScope?) {}
}

/** Process-level entry point. Only short, committed runtime changes own the mutex. */
class ClashRuntimeController(
    private val gateway: CoreGateway,
    analyticsStore: TrafficAnalyticsStore,
    private val tunnelHost: TunnelHostCallbacks,
    private val persistence: SettingsPersistence,
    private val uidLookup: UidAppLookup,
    private val scope: CoroutineScope,
    enablePeriodicTicker: Boolean = true,
) {
    private val mutex = Mutex()
    private val initialized = CompletableDeferred<Unit>()
    private val requestedFields = AtomicInteger()
    private val snapshots = RuntimeSnapshots(gateway, analyticsStore, persistence, uidLookup)
    val snapshotFlow = snapshots.flow.asStateFlow()
    private val traffic = SessionTraffic(gateway, snapshots, analyticsStore, persistence, uidLookup)
    private val session = ConnectionSession(gateway, snapshots, tunnelHost, persistence, traffic) { ms, block ->
        scope.launch { delay(ms); report { serialized(block) } }
    }
    private val profiles = ProfileOperations(gateway, snapshots, session, ::serialized)
    private val scheduler = RuntimeScheduler(
        scope, gateway, tunnelHost, snapshots, traffic, session, profiles,
        enablePeriodicTicker, { block -> report { serialized(block) } }, ::dispatch,
    )

    suspend fun initialize(workDirPath: String, rawKey32: ByteArray) = initializeOnce {
        gateway.init(workDirPath, rawKey32).getOrThrow()
    }

    suspend fun initializeWithVaultFailure(errorMessage: String) = initializeOnce { error(errorMessage) }

    private suspend fun initializeOnce(init: suspend () -> Unit) {
        mutex.withLock {
            if (initialized.isCompleted) return
            try {
                init()
                snapshots.initialize("")
                snapshots.read()?.let(snapshots::publish)
            } catch (error: Exception) {
                snapshots.initialize(error.message ?: "内核初始化失败")
            } finally {
                initialized.complete(Unit)
            }
            scheduler.update()
        }
    }

    private suspend fun serialized(block: suspend () -> Unit) {
        initialized.await()
        mutex.withLock {
            // Once JNI has taken ownership, complete the transition even if its caller goes away.
            withContext(NonCancellable) {
                try {
                    block()
                } finally {
                    scheduler.update()
                }
            }
        }
    }

    private suspend fun report(block: suspend () -> Unit): Result<Unit> = try {
        block()
        Result.success(Unit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        snapshots.notice(error.message ?: "操作执行失败")
        Result.failure(error)
    }

    private fun enqueue(block: suspend () -> Unit) = scope.launch { report { serialized(block) } }

    fun dispatch(action: UserAction) {
        scope.launch { dispatchSuspend(action) }
    }

    suspend fun dispatchSuspend(action: UserAction): Result<Unit> = report {
        initialized.await()
        if (snapshots.value.diagnostics.vaultLocked && action.mutatesVault()) {
            error(snapshots.value.errorBanner.ifBlank { "配置库已锁定" })
        }
        when (action) {
            is UserAction.ImportRemoteProfile, is UserAction.RefreshProfile -> profiles.download(action)
            is UserAction.RefreshInstalledApps -> {
                val apps = uidLookup.listInstalledApps(action.includeSystem)
                snapshots.flow.update { it.copy(installedApps = apps) }
            }
            else -> serialized { apply(action) }
        }
    }

    private suspend fun apply(action: UserAction) {
        val settings = snapshots.value.settings
        when (action) {
            UserAction.Connect -> session.connect()
            UserAction.Disconnect -> disconnect()
            UserAction.ToggleConnection -> if (session.active) disconnect() else session.connect()
            is UserAction.SetProxyScope -> changeSettings(settings.copy(proxyScope = action.scope))
            is UserAction.SetRoutingMode -> changeSettings(settings.copy(routingMode = action.mode))
            is UserAction.UpdateSettings -> changeSettings(action.settings.normalized())
            is UserAction.SetActiveGroup -> {
                snapshots.flow.update { it.copy(activeGroupName = action.groupName) }
                snapshots.read()?.let { session.sync(it) }
            }
            UserAction.ClearNotice -> {
                snapshots.notice("")
                if (!snapshots.value.diagnostics.vaultLocked) profiles.dispatch(action)
            }
            else -> profiles.dispatch(action)
        }
    }

    private suspend fun disconnect() {
        if (!session.active) return
        session.stop()
        snapshots.read()?.let(snapshots::publish)
    }

    private suspend fun changeSettings(next: SettingsModel) {
        val prev = snapshots.value.settings
        val vpnChanged = next.proxyScope == ProxyScope.VPN &&
            (prev.bypassLan != next.bypassLan || prev.appendSystemHttpProxy != next.appendSystemHttpProxy ||
                prev.accessControlMode != next.accessControlMode || prev.selectedPackages != next.selectedPackages)
        val restart = session.active && session.state != ConnectionState.DISCONNECTING &&
            (prev.proxyScope != next.proxyScope || prev.mixedPort != next.mixedPort ||
                prev.allowIpv6 != next.allowIpv6 || vpnChanged)
        if (restart && next.proxyScope == ProxyScope.VPN) tunnelHost.validateVpnAccess(next)
        if (restart) disconnect()
        if (prev.routingMode != next.routingMode && !restart) {
            gateway.dispatch(UserAction.SetRoutingMode(next.routingMode)).getOrThrow()
        }
        persistence.saveSettings(next)
        snapshots.flow.update { it.copy(settings = next) }
        if (prev.defaultTrafficSpan != next.defaultTrafficSpan) snapshots.refreshTraffic()
        if (restart) session.connect()
    }

    fun isCurrentVpnRequest(requestId: Long) = session.matches(requestId, ProxyScope.VPN)

    fun onTunEstablished(requestId: Long, tunFd: Int, discard: (Int) -> Unit) {
        val tun = PendingTun(tunFd, discard)
        enqueue { session.ready(requestId, tun) }.invokeOnCompletion { tun.close() }
    }

    fun onLocalServiceReady(requestId: Long) {
        enqueue { session.ready(requestId, null) }
    }

    fun onTunRevokedOrStopped(requestId: Long, reason: String = "") {
        enqueue { session.serviceEnded(requestId, ProxyScope.VPN, reason) }
    }

    fun onLocalServiceStopped(requestId: Long) {
        enqueue { session.serviceEnded(requestId, ProxyScope.LOCAL_PORT, "") }
    }

    fun resumeService(proxyScope: ProxyScope) {
        enqueue { session.resume(proxyScope) }
    }

    fun onScreenInteractiveChanged(interactive: Boolean) {
        enqueue {
            scheduler.interactive = interactive
            gateway.setSuspended(!interactive)
            if (interactive) {
                scheduler.sample()
                scheduler.checkAutoUpdate()
            } else if (session.connected) {
                // Flush once before parking. The next wake or stop reads cumulative totals.
                scheduler.sample()
                traffic.persist()
            }
        }
    }

    private val network = java.util.concurrent.atomic.AtomicReference(PhysicalNetwork())

    internal fun onPhysicalNetworkChanged(next: PhysicalNetwork) {
        network.set(next)
        enqueue {
            if (network.get() !== next) return@enqueue
            scheduler.onNetwork(next)
        }
    }

    fun onUiObserverCountChanged(count: Int) = observeFields(if (count > 0) SnapshotFields.FULL else 0)

    internal fun observeFields(fields: Int) {
        if (requestedFields.getAndSet(fields) == fields) return
        enqueue {
            val requested = requestedFields.get()
            if (snapshots.fields != requested) {
                snapshots.fields = requested
                snapshots.releaseDetails()
                if (requested != 0 && !snapshots.value.diagnostics.vaultLocked) {
                    if (session.connected || scheduler.testing) scheduler.sample()
                    else snapshots.readPulse()?.let { snapshots.updateSample(it) }
                }
            }
        }
    }

    private fun UserAction.mutatesVault() = when (this) {
        is UserAction.ImportRemoteProfile, is UserAction.ImportLocalProfile, is UserAction.RefreshProfile,
        is UserAction.DeleteProfile, is UserAction.SelectActiveProfile, is UserAction.ToggleFavoriteNode,
        is UserAction.SelectProxy -> true
        else -> false
    }
}
