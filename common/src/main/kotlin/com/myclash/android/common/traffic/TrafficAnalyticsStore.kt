package com.myclash.android.common.traffic

import com.myclash.android.common.model.AppTrafficRank
import com.myclash.android.common.model.TrafficBucket
import com.myclash.android.common.model.TrafficChartSpan
import com.myclash.android.common.model.TrafficPeriod
import com.myclash.android.common.model.TrafficPeriodSnapshot
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class TrafficAnalyticsStore(
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) {

    @Serializable
    private data class BucketAccumulator(
        var uploadBytes: Long = 0L,
        var downloadBytes: Long = 0L,
        var peakDownPerSec: Long = 0L,
        var peakUpPerSec: Long = 0L,
        val appBytes: MutableMap<String, Long> = mutableMapOf(),
    )

    @Serializable
    private data class PersistedState(
        val hourly: Map<Long, BucketAccumulator> = emptyMap(),
        val daily: Map<Long, BucketAccumulator> = emptyMap(),
        val appLabels: Map<String, String> = emptyMap(),
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val hourFmt = DateTimeFormatter.ofPattern("HH:00", Locale.US).withZone(zoneId)
    private val dayFmt = DateTimeFormatter.ofPattern("MM/dd", Locale.US)

    private val secondBuckets = LinkedHashMap<Long, BucketAccumulator>()
    private val hourlyBuckets = LinkedHashMap<Long, BucketAccumulator>()
    private val dailyBuckets = LinkedHashMap<Long, BucketAccumulator>()
    private val appLabels = LinkedHashMap<String, String>()

    private fun localEpochDay(timestampMs: Long): Long =
        Instant.ofEpochMilli(timestampMs).atZone(zoneId).toLocalDate().toEpochDay()

    @Synchronized
    fun recordDelta(
        timestampMs: Long,
        deltaUp: Long,
        deltaDown: Long,
        appDeltas: Map<String, Pair<String, Long>> = emptyMap(),
        upRate: Long? = null,
        downRate: Long? = null,
    ) {
        val up = deltaUp.coerceAtLeast(0L)
        val down = deltaDown.coerceAtLeast(0L)
        val secKey = timestampMs / 1_000L
        val hourKey = timestampMs / 3_600_000L
        val dayKey = localEpochDay(timestampMs)

        val secBucket = secondBuckets.getOrPut(secKey) { BucketAccumulator() }
        secBucket.uploadBytes += up
        secBucket.downloadBytes += down
        secBucket.peakDownPerSec = maxOf(secBucket.peakDownPerSec, downRate ?: secBucket.downloadBytes)
        secBucket.peakUpPerSec = maxOf(secBucket.peakUpPerSec, upRate ?: secBucket.uploadBytes)

        val hourBucket = hourlyBuckets.getOrPut(hourKey) { BucketAccumulator() }
        hourBucket.uploadBytes += up
        hourBucket.downloadBytes += down
        hourBucket.peakDownPerSec = maxOf(hourBucket.peakDownPerSec, secBucket.peakDownPerSec)
        hourBucket.peakUpPerSec = maxOf(hourBucket.peakUpPerSec, secBucket.peakUpPerSec)

        val dayBucket = dailyBuckets.getOrPut(dayKey) { BucketAccumulator() }
        dayBucket.uploadBytes += up
        dayBucket.downloadBytes += down
        dayBucket.peakDownPerSec = maxOf(dayBucket.peakDownPerSec, secBucket.peakDownPerSec)
        dayBucket.peakUpPerSec = maxOf(dayBucket.peakUpPerSec, secBucket.peakUpPerSec)

        for ((pkg, pair) in appDeltas) {
            val (label, bytes) = pair
            val safeBytes = bytes.coerceAtLeast(0L)
            if (pkg.isBlank() || safeBytes == 0L) continue
            appLabels[pkg] = label.ifBlank { pkg }
            secBucket.appBytes[pkg] = (secBucket.appBytes[pkg] ?: 0L) + safeBytes
            hourBucket.appBytes[pkg] = (hourBucket.appBytes[pkg] ?: 0L) + safeBytes
            dayBucket.appBytes[pkg] = (dayBucket.appBytes[pkg] ?: 0L) + safeBytes
        }

        pruneOlderThan(secKey - 360L, hourKey - 48L, dayKey - 35L)
    }

    @Synchronized
    fun liveBucketsForSpan(
        span: TrafficChartSpan,
        nowMs: Long = System.currentTimeMillis(),
    ): List<TrafficBucket> {
        val nowSec = nowMs / 1_000L
        if (span == TrafficChartSpan.SPAN_60S) {
            return (59 downTo 0).map { i ->
                val key = nowSec - i
                val acc = secondBuckets[key]
                TrafficBucket(
                    label = if (i == 0) "现在" else "-${i}s",
                    timestampMs = key * 1_000L,
                    uploadBytes = acc?.uploadBytes ?: 0L,
                    downloadBytes = acc?.downloadBytes ?: 0L,
                )
            }
        }
        // SPAN_5M: 60 buckets x 5 seconds = 300 seconds
        return (59 downTo 0).map { slot ->
            val slotEndSec = nowSec - slot * 5L
            var sumUp = 0L
            var sumDown = 0L
            for (offset in 0L..4L) {
                val acc = secondBuckets[slotEndSec - offset]
                if (acc != null) {
                    sumUp += acc.uploadBytes
                    sumDown += acc.downloadBytes
                }
            }
            TrafficBucket(
                label = if (slot == 0) "现在" else "-${slot * 5}s",
                timestampMs = slotEndSec * 1_000L,
                uploadBytes = sumUp,
                downloadBytes = sumDown,
            )
        }
    }

    @Synchronized
    fun snapshotFor(period: TrafficPeriod, nowMs: Long = System.currentTimeMillis()): TrafficPeriodSnapshot {
        val buckets = ArrayList<TrafficBucket>()
        val appTotals = HashMap<String, Long>()
        var totalUp = 0L
        var totalDown = 0L
        var peakDown = 0L
        var peakUp = 0L

        when (period) {
            TrafficPeriod.REALTIME_60S -> {
                val nowSec = nowMs / 1_000L
                for (i in 59 downTo 0) {
                    val key = nowSec - i
                    val acc = secondBuckets[key]
                    val u = acc?.uploadBytes ?: 0L
                    val d = acc?.downloadBytes ?: 0L
                    totalUp += u
                    totalDown += d
                    peakDown = maxOf(peakDown, acc?.peakDownPerSec ?: 0L)
                    peakUp = maxOf(peakUp, acc?.peakUpPerSec ?: 0L)
                    acc?.appBytes?.forEach { (pkg, b) -> appTotals[pkg] = (appTotals[pkg] ?: 0L) + b }
                    val label = if (i == 0) "现在" else "-${i}s"
                    buckets.add(TrafficBucket(label = label, timestampMs = key * 1_000L, uploadBytes = u, downloadBytes = d))
                }
            }

            TrafficPeriod.HOURS_24 -> {
                val nowHour = nowMs / 3_600_000L
                for (i in 23 downTo 0) {
                    val key = nowHour - i
                    val ts = key * 3_600_000L
                    val acc = hourlyBuckets[key]
                    val u = acc?.uploadBytes ?: 0L
                    val d = acc?.downloadBytes ?: 0L
                    totalUp += u
                    totalDown += d
                    peakDown = maxOf(peakDown, acc?.peakDownPerSec ?: 0L)
                    peakUp = maxOf(peakUp, acc?.peakUpPerSec ?: 0L)
                    acc?.appBytes?.forEach { (pkg, b) -> appTotals[pkg] = (appTotals[pkg] ?: 0L) + b }
                    buckets.add(TrafficBucket(label = hourFmt.format(Instant.ofEpochMilli(ts)), timestampMs = ts, uploadBytes = u, downloadBytes = d))
                }
            }

            TrafficPeriod.DAYS_7 -> {
                val nowDay = localEpochDay(nowMs)
                for (i in 6 downTo 0) {
                    val key = nowDay - i
                    val localDate = LocalDate.ofEpochDay(key)
                    val ts = localDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
                    val acc = dailyBuckets[key]
                    val u = acc?.uploadBytes ?: 0L
                    val d = acc?.downloadBytes ?: 0L
                    totalUp += u
                    totalDown += d
                    peakDown = maxOf(peakDown, acc?.peakDownPerSec ?: 0L)
                    peakUp = maxOf(peakUp, acc?.peakUpPerSec ?: 0L)
                    acc?.appBytes?.forEach { (pkg, b) -> appTotals[pkg] = (appTotals[pkg] ?: 0L) + b }
                    buckets.add(TrafficBucket(label = dayFmt.format(localDate), timestampMs = ts, uploadBytes = u, downloadBytes = d))
                }
            }

            TrafficPeriod.DAYS_30 -> {
                val nowDay = localEpochDay(nowMs)
                for (slot in 14 downTo 0) {
                    val dayEnd = nowDay - slot * 2L
                    val dayStart = dayEnd - 1L
                    val accA = dailyBuckets[dayStart]
                    val accB = dailyBuckets[dayEnd]
                    val u = (accA?.uploadBytes ?: 0L) + (accB?.uploadBytes ?: 0L)
                    val d = (accA?.downloadBytes ?: 0L) + (accB?.downloadBytes ?: 0L)
                    totalUp += u
                    totalDown += d
                    peakDown = maxOf(peakDown, accA?.peakDownPerSec ?: 0L, accB?.peakDownPerSec ?: 0L)
                    peakUp = maxOf(peakUp, accA?.peakUpPerSec ?: 0L, accB?.peakUpPerSec ?: 0L)
                    accA?.appBytes?.forEach { (pkg, b) -> appTotals[pkg] = (appTotals[pkg] ?: 0L) + b }
                    accB?.appBytes?.forEach { (pkg, b) -> appTotals[pkg] = (appTotals[pkg] ?: 0L) + b }
                    val localDate = LocalDate.ofEpochDay(dayEnd)
                    val ts = localDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
                    buckets.add(TrafficBucket(label = dayFmt.format(localDate), timestampMs = ts, uploadBytes = u, downloadBytes = d))
                }
            }
        }

        val appSum = appTotals.values.sum().coerceAtLeast(1L)
        val rankings = appTotals.entries
            .sortedByDescending { it.value }
            .take(12)
            .map { (pkg, bytes) ->
                AppTrafficRank(
                    packageName = pkg,
                    appLabel = appLabels[pkg] ?: pkg,
                    totalBytes = bytes,
                    shareFraction = (bytes.toDouble() / appSum.toDouble()).toFloat().coerceIn(0f, 1f),
                )
            }

        return TrafficPeriodSnapshot(
            period = period,
            buckets = buckets,
            totalUploadBytes = totalUp,
            totalDownloadBytes = totalDown,
            peakDownBytesPerSec = peakDown,
            peakUpBytesPerSec = peakUp,
            appRankings = rankings,
        )
    }

    @Synchronized
    fun allSnapshots(nowMs: Long = System.currentTimeMillis()): Map<TrafficPeriod, TrafficPeriodSnapshot> =
        TrafficPeriod.entries.associateWith { snapshotFor(it, nowMs) }

    @Synchronized
    fun todayTotalBytes(nowMs: Long = System.currentTimeMillis()): Long {
        val acc = dailyBuckets[localEpochDay(nowMs)] ?: return 0L
        return acc.uploadBytes + acc.downloadBytes
    }

    @Synchronized
    fun exportJson(): String = json.encodeToString(
        PersistedState(
            hourly = hourlyBuckets.toMap(),
            daily = dailyBuckets.toMap(),
            appLabels = appLabels.toMap(),
        )
    )

    @Synchronized
    fun restoreJson(serialized: String) {
        if (serialized.isBlank()) return
        val restored = runCatching { json.decodeFromString<PersistedState>(serialized) }.getOrNull() ?: return
        hourlyBuckets.clear()
        hourlyBuckets.putAll(restored.hourly)
        dailyBuckets.clear()
        dailyBuckets.putAll(restored.daily)
        appLabels.putAll(restored.appLabels)
    }

    private fun pruneOlderThan(minSec: Long, minHour: Long, minDay: Long) {
        secondBuckets.keys.removeIf { it < minSec }
        hourlyBuckets.keys.removeIf { it < minHour }
        dailyBuckets.keys.removeIf { it < minDay }
    }
}
