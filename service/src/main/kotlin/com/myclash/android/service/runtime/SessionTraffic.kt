package com.myclash.android.service.runtime

import com.myclash.android.common.model.ConnectionCounter
import com.myclash.android.common.traffic.TrafficAnalyticsStore
import com.myclash.android.common.traffic.TrafficBitPacker
import com.myclash.android.core.CoreGateway
import com.myclash.android.core.RuntimeStats
import com.myclash.android.core.CorePulse

/** Called under the runtime mutex. Mihomo resets both byte counters on every Start. */
internal class SessionTraffic(
    private val gateway: CoreGateway,
    private val snapshots: RuntimeSnapshots,
    private val analytics: TrafficAnalyticsStore,
    private val persistence: SettingsPersistence,
    private val uidLookup: UidAppLookup,
) {
    private var up = 0L
    private var down = 0L
    private var lastPersistedAt = 0L
    private var dirty = false
    private var lastUnobservedAt = 0L
    private val previous = mutableMapOf<String, Long>()

    fun begin() {
        up = 0
        down = 0
        lastPersistedAt = System.currentTimeMillis()
        lastUnobservedAt = 0
        previous.clear()
    }

    fun hasTraffic(stats: RuntimeStats) = stats.uploaded != up || stats.downloaded != down

    fun sample(stats: RuntimeStats, connections: List<ConnectionCounter>?, pulse: CorePulse? = null) {
        val deltaUp = delta(up, stats.uploaded)
        val deltaDown = delta(down, stats.downloaded)
        val (upRate, downRate) = TrafficBitPacker.unpack(gateway.queryTrafficPacked())
        val now = System.currentTimeMillis()
        if (connections == null) lastUnobservedAt = now
        if (deltaUp > 0 || deltaDown > 0) dirty = true
        if (connections == null && deltaUp == 0L && deltaDown == 0L &&
            upRate == 0L && downRate == 0L && snapshots.value.liveUploadBytesPerSec == 0L &&
            snapshots.value.liveDownloadBytesPerSec == 0L
        ) {
            previous.clear()
            persistIfDue(now)
            return
        }
        val apps = attribution(connections, deltaUp + deltaDown)
        analytics.recordDelta(now, deltaUp, deltaDown, apps, upRate, downRate)
        up = stats.uploaded
        down = stats.downloaded
        snapshots.updateSample(pulse) {
            it.copy(
                liveUploadBytesPerSec = upRate,
                liveDownloadBytesPerSec = downRate,
                sessionUploadBytes = it.sessionUploadBytes + deltaUp,
                sessionDownloadBytes = it.sessionDownloadBytes + deltaDown,
                todayTotalBytes = analytics.todayTotalBytes(now),
            )
        }
        persistIfDue(now)
    }

    private fun persistIfDue(now: Long) {
        if (now - lastPersistedAt >= 30_000L || now < lastPersistedAt) {
            persist()
            lastPersistedAt = now
        }
    }

    fun finish() {
        // Stop leaves the final cumulative counters readable until the next Start.
        try {
            sample(gateway.runtimeStats(), null)
        } finally {
            previous.clear()
            snapshots.refreshTraffic()
            persist()
        }
    }

    fun persist() {
        if (!dirty) return
        persistence.saveTrafficJson(analytics.exportJson())
        dirty = false
    }

    private fun delta(last: Long, current: Long) = if (current >= last) current - last else current.coerceAtLeast(0)

    // A connection may close between samples. Never charge its traffic to another UID.
    private fun attribution(connections: List<ConnectionCounter>?, bytes: Long): Map<String, Pair<String, Long>> {
        val result = mutableMapOf<String, Pair<String, Long>>()
        val alive = mutableSetOf<String>()
        var remaining = bytes
        fun add(pkg: String, label: String, amount: Long) {
            result[pkg] = label to ((result[pkg]?.second ?: 0L) + amount)
            remaining -= amount
        }
        for (connection in connections.orEmpty()) {
            alive.add(connection.id)
            val total = connection.uploadBytes + connection.downloadBytes
            val last = previous.put(connection.id, total)
            // A pre-existing socket can contain bytes already counted without a UI observer.
            if (last == null && lastUnobservedAt > 0 && connection.startEpochMs <= lastUnobservedAt) continue
            val change = delta(last ?: 0, total).coerceAtMost(remaining)
            if (change <= 0) continue
            val app = uidLookup.resolveUid(connection.uid) ?: continue
            add(app.first, app.second, change)
        }
        previous.keys.retainAll(alive)
        if (remaining > 0) add("system.unattributed", "未归属流量", remaining)
        return result
    }
}
