package com.myclash.android.service.runtime

import android.os.Build
import android.os.Process
import com.myclash.android.common.model.ActiveConnectionModel
import com.myclash.android.common.model.DiagnosticsInfo
import com.myclash.android.common.model.TrafficPeriod
import com.myclash.android.common.model.TrafficPeriodSnapshot
import com.myclash.android.core.CorePulse
import com.myclash.android.service.SnapshotFields
import com.myclash.android.service.includes
import com.myclash.android.common.model.TrafficChartSpan
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.common.traffic.TrafficAnalyticsStore
import com.myclash.android.core.CoreDecodedSnapshot
import com.myclash.android.core.CoreGateway
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Projects a trusted core snapshot. Connection transitions belong to ConnectionSession. */
internal class RuntimeSnapshots(
    private val gateway: CoreGateway,
    private val analytics: TrafficAnalyticsStore,
    private val persistence: SettingsPersistence,
    private val uidLookup: UidAppLookup,
) {
    val flow = MutableStateFlow(UiSnapshot(settings = persistence.loadSettings().normalized()))
    val value get() = flow.value
    var fields = 0
    val needsConnections get() = fields.includes(SnapshotFields.CONNECTIONS)
    val needsLogs get() = fields.includes(SnapshotFields.LOGS)

    fun initialize(error: String) {
        analytics.restoreJson(persistence.loadTrafficJson())
        val diagnostics = DiagnosticsInfo(
            abi = Build.SUPPORTED_ABIS?.firstOrNull().orEmpty(),
            backgroundPid = runCatching { Process.myPid() }.getOrDefault(0),
            vaultLocked = error.isNotEmpty(),
        )
        flow.update { it.copy(errorBanner = error, diagnostics = diagnostics).withTraffic() }
    }

    fun notice(message: String) = flow.update { it.copy(noticeMessage = message) }

    suspend fun read() = safeRead { gateway.readSnapshot() }

    suspend fun readPulse() = safeRead { gateway.readPulse(needsConnections, needsLogs) }

    private suspend fun <T> safeRead(block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        flow.update { it.copy(errorBanner = "内核状态同步失败，已保留上次状态") }
        null
    }

    fun refreshTraffic() = flow.update { it.withTraffic() }

    private fun UiSnapshot.withTraffic(): UiSnapshot {
        val now = System.currentTimeMillis()
        val home = fields.includes(SnapshotFields.HOME)
        val fiveMinutes = settings.defaultTrafficSpan == TrafficChartSpan.SPAN_5M
        return copy(
            liveTraffic5m = if (home && (fiveMinutes || fields == SnapshotFields.FULL)) {
                analytics.liveBucketsForSpan(TrafficChartSpan.SPAN_5M, now)
            } else emptyList(),
            trafficAnalytics = when {
                fields.includes(SnapshotFields.TRAFFIC) -> analytics.allSnapshots(now)
                home && !fiveMinutes -> mapOf(
                    TrafficPeriod.REALTIME_60S to TrafficPeriodSnapshot(
                        period = TrafficPeriod.REALTIME_60S,
                        buckets = analytics.liveBucketsForSpan(TrafficChartSpan.SPAN_60S, now),
                    ),
                )
                else -> emptyMap()
            },
            todayTotalBytes = analytics.todayTotalBytes(now),
        )
    }

    private fun resolve(connections: List<ActiveConnectionModel>) = connections.map { conn ->
        val app = uidLookup.resolveUid(conn.uid)
        if (app == null) conn else conn.copy(packageName = app.first, appLabel = app.second)
    }

    fun updateSample(pulse: CorePulse?, changes: (UiSnapshot) -> UiSnapshot = { it }) {
        val resolved = pulse?.connections?.let(::resolve)
        flow.update {
            val state = changes(it)
            if (pulse == null) state else state.copy(
                activeConnectionCount = pulse.connectionCount,
                activeConnections = resolved.orEmpty(),
                logs = pulse.logs,
                logCount = pulse.logCount,
                diagnostics = if (fields.includes(SnapshotFields.DIAGNOSTICS)) {
                    state.diagnostics.copy(goHeapBytes = pulse.goHeapBytes)
                } else state.diagnostics,
            ).withTraffic()
        }
    }

    fun releaseDetails() {
        flow.update {
            it.copy(
                activeConnections = if (needsConnections) it.activeConnections else emptyList(),
                logs = if (needsLogs) it.logs else it.logs.takeLast(1),
                installedApps = if (fields.includes(SnapshotFields.APPS)) it.installedApps else emptyList(),
            ).withTraffic()
        }
    }

    fun publish(core: CoreDecodedSnapshot) {
        val groups = core.proxyGroups
        val primary = groups.firstOrNull { it.name == value.activeGroupName }
            ?: groups.firstOrNull { it.isManualSelector } ?: groups.firstOrNull()
        val node = primary?.nodes?.firstOrNull { it.name == primary.selectedNode } ?: primary?.nodes?.firstOrNull()
        val favorites = groups.asSequence().flatMap { it.nodes.asSequence() }
            .filter { it.isFavorite }.distinctBy { it.name }.toList()
        val connections = if (needsConnections) resolve(core.connections) else emptyList()
        flow.update {
            it.copy(
                activeProfileId = core.activeProfileId,
                // The UI only displays the source host. Keep credentials and query strings out of Binder.
                profiles = core.profiles.map { profile ->
                    if (!profile.isRemote) profile else profile.copy(
                        url = runCatching { URI(profile.url).host }.getOrNull().orEmpty(),
                    )
                },
                proxyGroups = groups,
                activeGroupName = primary?.name.orEmpty(),
                currentNode = node,
                favoriteNodes = favorites,
                activeConnections = connections,
                activeConnectionCount = core.connections.size,
                logCount = core.logs.size,
                logs = if (needsLogs) core.logs else core.logs.takeLast(1),
                errorBanner = core.errorBanner,
                diagnostics = it.diagnostics.copy(
                    vaultLocked = core.vaultLocked,
                    goHeapBytes = core.goHeapBytes,
                ),
            ).withTraffic()
        }
    }
}
