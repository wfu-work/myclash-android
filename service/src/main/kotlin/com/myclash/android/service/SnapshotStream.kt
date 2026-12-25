package com.myclash.android.service

import com.myclash.android.common.model.ActiveConnectionModel
import com.myclash.android.common.model.TrafficChartSpan
import com.myclash.android.common.model.TrafficPeriod
import com.myclash.android.common.model.UiSnapshot
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

/** Multiple windows may observe different pages. A picker can overlay any page. */
object SnapshotFields {
    const val HOME = 1
    const val NODES = 2
    const val CONNECTIONS = 4
    const val LOGS = 8
    const val TRAFFIC = 16
    const val APPS = 32
    const val DIAGNOSTICS = 64
    const val BASIC = 128
    const val PICKER = 256
    const val FULL = 511
}

internal fun Int.includes(flag: Int) = this and flag != 0

internal fun UiSnapshot.project(fields: Int): UiSnapshot {
    if (fields == SnapshotFields.FULL) return this
    if (fields == 0) return tileSummary()
    val home = fields.includes(SnapshotFields.HOME)
    val summary = home || fields.includes(SnapshotFields.PICKER or SnapshotFields.BASIC)
    val chart5m = home && settings.defaultTrafficSpan == TrafficChartSpan.SPAN_5M
    return copy(
        proxyGroups = if (fields.includes(SnapshotFields.NODES or SnapshotFields.PICKER)) proxyGroups else emptyList(),
        favoriteNodes = if (home) favoriteNodes.take(4) else emptyList(),
        activeConnections = if (fields.includes(SnapshotFields.CONNECTIONS)) activeConnections else emptyList(),
        activeConnectionCount = if (summary || fields.includes(SnapshotFields.CONNECTIONS)) activeConnectionCount else 0,
        logCount = if (summary || fields.includes(SnapshotFields.LOGS)) logCount else 0,
        logs = when {
            fields.includes(SnapshotFields.LOGS) -> logs
            home -> logs.takeLast(1)
            else -> emptyList()
        },
        installedApps = if (fields.includes(SnapshotFields.APPS)) installedApps else emptyList(),
        liveTraffic5m = if (chart5m) liveTraffic5m else emptyList(),
        trafficAnalytics = when {
            fields.includes(SnapshotFields.TRAFFIC) -> trafficAnalytics
            home && !chart5m -> trafficAnalytics.filterKeys { it == TrafficPeriod.REALTIME_60S }
            else -> emptyMap()
        },
        liveUploadBytesPerSec = if (home) liveUploadBytesPerSec else 0,
        liveDownloadBytesPerSec = if (home) liveDownloadBytesPerSec else 0,
        sessionUploadBytes = if (home) sessionUploadBytes else 0,
        sessionDownloadBytes = if (home) sessionDownloadBytes else 0,
        todayTotalBytes = if (summary) todayTotalBytes else 0,
        diagnostics = if (home || fields.includes(SnapshotFields.DIAGNOSTICS)) diagnostics else diagnostics.copy(goHeapBytes = 0),
    )
}

private const val PROFILES = 1
private const val GROUPS = 2
private const val APPS = 4
private const val LOGS = 8
private const val CONNECTIONS = 16
private const val HISTORY = 32
private const val LIVE = 64

/** Empty collections clear the receiver unless explicitly marked as retained. */
@Serializable
internal data class SnapshotPacket(
    val sequence: Long,
    val state: UiSnapshot,
    val retained: Int = 0,
    val counters: List<Long> = emptyList(),
) {
    fun applyTo(previous: UiSnapshot, lastSequence: Long): UiSnapshot {
        require(sequence == 1L && retained == 0 || sequence == lastSequence + 1)
        if (retained == 0) return state
        return state.copy(
            profiles = if (retained.includes(PROFILES)) previous.profiles else state.profiles,
            proxyGroups = if (retained.includes(GROUPS)) previous.proxyGroups else state.proxyGroups,
            installedApps = if (retained.includes(APPS)) previous.installedApps else state.installedApps,
            logs = if (retained.includes(LOGS)) previous.logs else state.logs,
            activeConnections = if (retained.includes(CONNECTIONS)) applyCounters(previous.activeConnections) else state.activeConnections,
            trafficAnalytics = if (retained.includes(HISTORY)) previous.trafficAnalytics else state.trafficAnalytics,
            liveTraffic5m = if (retained.includes(LIVE)) previous.liveTraffic5m else state.liveTraffic5m,
        )
    }

    private fun applyCounters(base: List<ActiveConnectionModel>): List<ActiveConnectionModel> {
        if (counters.isEmpty()) return base
        require(counters.size % 3 == 0)
        val result = base.toMutableList()
        for (i in counters.indices step 3) {
            val index = counters[i].toInt()
            result[index] = base[index].copy(uploadBytes = counters[i+1], downloadBytes = counters[i+2])
        }
        return result
    }

    companion object {
        fun between(sequence: Long, prev: UiSnapshot?, next: UiSnapshot): SnapshotPacket {
            if (prev == null) return SnapshotPacket(1, next)
            var retained = 0
            fun <T> changed(flag: Int, old: List<T>, new: List<T>): List<T> {
                if (new.isEmpty() || new != old) return new
                retained = retained or flag
                return emptyList()
            }
            val counters = connectionChanges(prev.activeConnections, next.activeConnections)
            if (counters != null) retained = retained or CONNECTIONS
            if (next.trafficAnalytics.isNotEmpty() && next.trafficAnalytics == prev.trafficAnalytics) {
                retained = retained or HISTORY
            }
            val state = next.copy(
                profiles = changed(PROFILES, prev.profiles, next.profiles),
                proxyGroups = changed(GROUPS, prev.proxyGroups, next.proxyGroups),
                installedApps = changed(APPS, prev.installedApps, next.installedApps),
                logs = changed(LOGS, prev.logs, next.logs),
                activeConnections = if (counters == null) next.activeConnections else emptyList(),
                trafficAnalytics = if (retained.includes(HISTORY)) emptyMap() else next.trafficAnalytics,
                liveTraffic5m = changed(LIVE, prev.liveTraffic5m, next.liveTraffic5m),
            )
            return SnapshotPacket(sequence, state, retained, counters.orEmpty())
        }

        // Index triples are valid only against the same ordered identities and metadata.
        private fun connectionChanges(old: List<ActiveConnectionModel>, new: List<ActiveConnectionModel>): List<Long>? {
            if (old.size != new.size || new.isEmpty()) return null
            if (old === new) return emptyList()
            val changes = mutableListOf<Long>()
            new.forEachIndexed { i, current ->
                val last = old[i]
                if (last != current) {
                    if (last.copy(uploadBytes = current.uploadBytes, downloadBytes = current.downloadBytes) != current) return null
                    changes.add(i.toLong())
                    changes.add(current.uploadBytes)
                    changes.add(current.downloadBytes)
                }
            }
            return changes
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
internal object SnapshotCodec {
    fun encode(packet: SnapshotPacket): ByteArray {
        val output = ByteArrayOutputStream(1024)
        GZIPOutputStream(output, 8192).use { Json.encodeToStream(packet, it) }
        return output.toByteArray()
    }

    fun decode(bytes: ByteArray): SnapshotPacket =
        GZIPInputStream(bytes.inputStream(), 8192).use { Json.decodeFromStream(it) }
}

internal class SnapshotStream(val fields: Int) {
    private var previous: UiSnapshot? = null
    private var sequence = 0L

    fun send(snapshot: UiSnapshot, deliver: (ByteArray) -> Unit) {
        val view = snapshot.project(fields)
        if (view == previous) return
        val packet = SnapshotPacket.between(sequence + 1, previous, view)
        try {
            deliver(SnapshotCodec.encode(packet))
            previous = view
            sequence = packet.sequence
        } catch (failure: Exception) {
            previous = null
            throw failure
        }
    }
}
