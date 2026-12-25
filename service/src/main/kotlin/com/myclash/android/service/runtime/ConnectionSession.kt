package com.myclash.android.service.runtime

import com.myclash.android.common.model.ConnectionState
import com.myclash.android.common.model.ProxyScope
import com.myclash.android.core.CoreDecodedSnapshot
import com.myclash.android.core.CoreGateway
import com.myclash.android.core.CoreStartOptions
import com.myclash.android.service.vpn.VpnRoutePlanner
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean

/** A detached fd is either consumed by CoreGateway.start or closed by its original owner. */
internal class PendingTun(private val fd: Int, private val discard: (Int) -> Unit) {
    private val owned = AtomicBoolean(true)
    fun take(): Int {
        check(owned.compareAndSet(true, false))
        return fd
    }
    fun close() {
        if (owned.compareAndSet(true, false)) discard(fd)
    }
}

/**
 * Sole writer of the connection state. All mutations are serialized by the controller.
 * A service acknowledgement and a matching core snapshot are both required to connect.
 */
internal class ConnectionSession(
    private val gateway: CoreGateway,
    private val snapshots: RuntimeSnapshots,
    private val host: TunnelHostCallbacks,
    private val persistence: SettingsPersistence,
    private val traffic: SessionTraffic,
    private val schedule: (Long, suspend () -> Unit) -> Job,
) {
    private data class Request(val id: Long, val scope: ProxyScope, val profileId: String)
    private var nextId = 0L
    @Volatile private var request: Request? = null
    private var timer: Job? = null
    private var startAttempted = false
    private var coreStarted = false
    private var stopAttempts = 0
    val state get() = snapshots.value.connectionState
    val active get() = state != ConnectionState.DISCONNECTED
    val connected get() = state == ConnectionState.CONNECTED

    fun matches(id: Long, scope: ProxyScope): Boolean {
        val current = request ?: return false
        return current.id == id && current.scope == scope && state != ConnectionState.DISCONNECTING
    }

    suspend fun connect() {
        if (active) return
        val snapshot = snapshots.value
        check(!snapshot.diagnostics.vaultLocked) { snapshot.errorBanner.ifBlank { "配置库已锁定" } }
        val profile = checkNotNull(snapshot.activeProfile) { "请先导入一份 Clash / Mihomo 订阅后再开启连接" }
        val settings = snapshot.settings
        if (settings.proxyScope == ProxyScope.VPN) host.validateVpnAccess(settings)
        val pending = Request(++nextId, settings.proxyScope, profile.id)
        request = pending
        snapshots.flow.update { it.copy(connectionState = ConnectionState.CONNECTING, noticeMessage = "") }
        try {
            val start = when (pending.scope) {
                ProxyScope.VPN -> host.startVpnTunnel(pending.id)
                ProxyScope.LOCAL_PORT -> host.startLocalPortService(pending.id)
            }
            start.getOrThrow()
            timer = schedule(15_000) {
                if (request == pending && state == ConnectionState.CONNECTING) {
                    stop("等待前台服务启动超时，请重试")
                }
            }
        } catch (error: Exception) {
            stop(error.message ?: "无法启动前台服务")
            throw error
        }
    }

    suspend fun ready(id: Long, tun: PendingTun?) {
        val scope = if (tun == null) ProxyScope.LOCAL_PORT else ProxyScope.VPN
        if (!matches(id, scope) || state != ConnectionState.CONNECTING) return
        val pending = checkNotNull(request)
        timer?.cancel()
        timer = null
        val settings = snapshots.value.settings
        try {
            val options = CoreStartOptions(
                tunEnabled = tun != null,
                tunFd = tun?.take() ?: -1,
                tunMtu = VpnRoutePlanner.DEFAULT_MTU,
                allowIpv6 = settings.allowIpv6,
                mixedPort = settings.mixedPort,
                mode = settings.routingMode.wireName,
            )
            startAttempted = true
            gateway.start(options).getOrThrow()
            coreStarted = true
            traffic.begin()
            val core = checkNotNull(snapshots.read()) { "无法确认内核启动状态" }
            check(agrees(core, pending)) { "内核未按当前配置启动，已停止代理" }
            snapshots.publish(core)
            persistence.saveResumeScope(scope)
            snapshots.flow.update {
                it.copy(
                    connectionState = ConnectionState.CONNECTED,
                    connectedSinceEpochMs = System.currentTimeMillis(),
                    sessionUploadBytes = 0, sessionDownloadBytes = 0,
                    diagnostics = it.diagnostics.copy(tunActive = core.tunActive),
                    noticeMessage = "",
                )
            }
        } catch (error: Exception) {
            stop(error.message ?: "启动代理内核失败")
        }
    }

    private fun agrees(core: CoreDecodedSnapshot, pending: Request) =
        core.running && !core.vaultLocked && core.tunActive == (pending.scope == ProxyScope.VPN) &&
            core.activeProfileId == pending.profileId && core.profiles.any { it.id == pending.profileId }

    suspend fun sync(core: CoreDecodedSnapshot) {
        val current = request
        if (connected && current != null && !agrees(core, current)) {
            stop("内核状态与当前连接不一致，已停止代理")
            if (core.running) {
                snapshots.read()?.let(snapshots::publish)
                return
            }
        }
        snapshots.publish(core)
    }

    suspend fun serviceEnded(id: Long, scope: ProxyScope, reason: String) {
        if (!matches(id, scope)) return
        stop(reason)
        snapshots.read()?.let(snapshots::publish)
    }

    suspend fun stop(reason: String = "") {
        val current = request ?: return
        timer?.cancel()
        timer = null
        snapshots.flow.update { it.copy(connectionState = ConnectionState.DISCONNECTING) }
        var finalNotice = reason
        runCatching { persistence.saveResumeScope(null) }.onFailure { finalNotice = "保存断开状态失败" }
        // Retain ownership until teardown succeeds. Do not advertise a released port on failure.
        try {
            if (startAttempted) {
                gateway.stop().getOrThrow()
                startAttempted = false
                if (coreStarted) {
                    coreStarted = false
                    runCatching { traffic.finish() }.onFailure { finalNotice = "保存流量统计失败" }
                }
            }
            when (current.scope) {
                ProxyScope.VPN -> host.stopVpnTunnel()
                ProxyScope.LOCAL_PORT -> host.stopLocalPortService()
            }
        } catch (error: Exception) {
            snapshots.notice("停止代理失败，正在重试")
            val retryDelay = (1_000L shl stopAttempts.coerceAtMost(4))
            stopAttempts++
            timer = schedule(retryDelay) { if (request == current) stop(reason) }
            throw error
        }
        request = null
        stopAttempts = 0
        snapshots.flow.update {
            it.copy(
                connectionState = ConnectionState.DISCONNECTED,
                connectedSinceEpochMs = 0,
                liveUploadBytesPerSec = 0, liveDownloadBytesPerSec = 0,
                activeConnections = emptyList(),
                activeConnectionCount = 0,
                diagnostics = it.diagnostics.copy(tunActive = false),
                noticeMessage = finalNotice,
            )
        }
    }

    suspend fun resume(scope: ProxyScope) {
        if (request?.scope == scope) return
        if (!active && persistence.loadResumeScope() == scope && snapshots.value.settings.proxyScope == scope) {
            try {
                connect()
                return
            } catch (error: Exception) {
                snapshots.notice(error.message.orEmpty())
            }
        }
        // Android may deliver a delayed null intent after the user has already disconnected.
        if (scope == ProxyScope.VPN) host.stopVpnTunnel() else host.stopLocalPortService()
    }
}
