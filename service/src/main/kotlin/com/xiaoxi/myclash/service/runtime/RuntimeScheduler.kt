package com.xiaoxi.myclash.service.runtime

import com.xiaoxi.myclash.common.model.ConnectionState
import com.xiaoxi.myclash.common.model.ProxyScope
import com.xiaoxi.myclash.common.model.UserAction
import com.xiaoxi.myclash.common.model.RoutingMode
import com.xiaoxi.myclash.core.CoreGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update

/** No periodic work while idle. The data plane remains active while the screen is off. */
internal class RuntimeScheduler(
    private val scope: CoroutineScope,
    private val gateway: CoreGateway,
    private val host: TunnelHostCallbacks,
    private val snapshots: RuntimeSnapshots,
    private val traffic: SessionTraffic,
    private val session: ConnectionSession,
    private val profiles: ProfileOperations,
    private val enabled: Boolean,
    private val serialized: suspend (suspend () -> Unit) -> Unit,
    private val dispatch: (UserAction) -> Unit,
) {
    private val observed get() = snapshots.fields != 0
    val testing get() = snapshots.value.proxyGroups.any { it.isTesting }
    private var visibleTicks = 0
    private var movingTraffic = false
    private var idleSamples = 0
    private data class Notification(val node: String, val mode: RoutingMode, val up: Long, val down: Long)
    private var notification: Notification? = null
    var interactive = true
    private var physicalNetwork: PhysicalNetwork? = null
    private var monitoring = false
    private var lastRefresh = 0L
    private var ticker: Job? = null
    private var interval = 0L

    fun update() {
        val auto = snapshots.value.settings.autoUpdateDaily && !snapshots.value.diagnostics.vaultLocked
        val needed = session.active || observed || profiles.busy || auto
        if (monitoring != needed) {
            host.onRuntimeActive(needed)
            monitoring = needed
            if (!needed) physicalNetwork = null
        }
        val next = when {
            !enabled || !interactive -> 0L
            observed && testing -> 1_000L
            session.connected && (observed || movingTraffic) -> 1_000L
            session.connected -> 5_000L
            auto -> 60_000L
            else -> 0L
        }
        if (next != 5_000L) idleSamples = 0
        if (!session.connected) {
            movingTraffic = false
            notification = null
            visibleTicks = 0
        }
        if (interval == next && (next == 0L || ticker?.isActive == true)) return
        interval = next
        ticker?.cancel()
        ticker = if (next == 0L) null else scope.launch {
            // Check startup health promptly before backing off on an unattended device.
            var wait = if (next == 5_000L) 1_000L else next
            while (true) {
                delay(wait)
                serialized {
                    // A tick may have been queued just before screen-off or a cadence change.
                    if (interval != next || !interactive) return@serialized
                    sample()
                    checkAutoUpdate()
                    wait = if (next == 5_000L && idleSamples >= 3) 15_000L else next
                }
            }
        }
    }

    suspend fun sample() {
        if (!session.connected) {
            // A standalone probe only needs the catalog, never traffic or service updates.
            if (interactive && observed && testing) snapshots.read()?.let(snapshots::publish)
            return
        }
        val stats = gateway.runtimeStats()
        if (!stats.running || stats.tunActive != (snapshots.value.settings.proxyScope == ProxyScope.VPN)) {
            session.stop("代理内核已停止或网卡状态异常")
            snapshots.read()?.let(snapshots::publish)
            return
        }
        val transferred = traffic.hasTraffic(stats)
        val visible = interactive && observed
        // User actions publish immediately. Reconcile provider changes periodically and
        // keep asynchronous latency tests live, without rebuilding the catalog every tick.
        val reconcile = visible && (++visibleTicks >= 30 || testing)
        if (reconcile) visibleTicks = 0
        val core = if (reconcile) snapshots.read() else null
        val pulse = if (visible && !reconcile) snapshots.readPulse() else null
        val counters = core?.connections ?: if (snapshots.needsConnections) pulse?.connections else pulse?.counters
        traffic.sample(stats, counters, pulse)
        if (core != null) session.sync(core)
        if (!interactive || !session.connected) return
        val latest = snapshots.value
        val next = Notification(
            latest.currentNode?.name.orEmpty(), latest.settings.routingMode,
            latest.liveUploadBytesPerSec, latest.liveDownloadBytesPerSec,
        )
        // A burst can start and finish between two one-second rate samples.
        movingTraffic = transferred || next.up > 0 || next.down > 0
        idleSamples = if (movingTraffic || observed) 0 else (idleSamples + 1).coerceAtMost(3)
        if (next != notification) {
            host.onNotificationTick(next.node, next.mode, next.up, next.down)
            notification = next
        }
    }

    fun onNetwork(next: PhysicalNetwork) {
        if (!monitoring || physicalNetwork == next) return
        val previous = physicalNetwork
        if (previous?.handle != next.handle || previous?.dns != next.dns) {
            gateway.notifyDnsChanged(next.dns)
            snapshots.flow.update { it.copy(diagnostics = it.diagnostics.copy(physicalDns = next.dns)) }
        }
        physicalNetwork = next
        if (next.handle != null) checkAutoUpdate()
    }

    fun checkAutoUpdate() {
        val state = snapshots.value
        if (physicalNetwork?.handle == null) return
        if (!enabled || !interactive || !state.settings.autoUpdateDaily || state.diagnostics.vaultLocked || profiles.busy) return
        if (state.connectionState != ConnectionState.DISCONNECTED && physicalNetwork?.unmeteredWifi != true) return
        val now = System.currentTimeMillis()
        if (now - lastRefresh < 3_600_000L) return
        val stale = state.profiles.firstOrNull { it.isRemote && now - it.updatedAtEpochMs > 86_400_000L } ?: return
        lastRefresh = now
        dispatch(UserAction.RefreshProfile(stale.id))
    }
}
