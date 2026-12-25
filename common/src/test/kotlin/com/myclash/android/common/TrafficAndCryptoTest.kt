package com.myclash.android.common

import com.myclash.android.common.crypto.VaultCrypto
import com.myclash.android.common.model.TrafficChartSpan
import com.myclash.android.common.model.TrafficPeriod
import com.myclash.android.common.traffic.TrafficAnalyticsStore
import com.myclash.android.common.traffic.TrafficBitPacker
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TrafficAndCryptoTest {

    @Test
    fun `delayed counter sample contributes bytes without inventing a rate spike`() {
        val store = TrafficAnalyticsStore()
        val now = System.currentTimeMillis()
        store.recordDelta(now, 5000, 10000, upRate = 25, downRate = 100)
        val stats = store.snapshotFor(TrafficPeriod.REALTIME_60S, now)
        assertEquals(10000L, stats.totalDownloadBytes)
        assertEquals(25L, stats.peakUpBytesPerSec)
        assertEquals(100L, stats.peakDownBytesPerSec)
        assertEquals(15000L, store.todayTotalBytes(now))
    }


    @Test
    fun `TrafficBitPacker packs and unpacks zero, bytes, MB and GB without sign overflow`() {
        val zero = TrafficBitPacker.pack(0L, 0L)
        assertEquals(0L to 0L, TrafficBitPacker.unpack(zero))

        val small = TrafficBitPacker.pack(512L, 980L)
        assertEquals(512L to 980L, TrafficBitPacker.unpack(small))

        // 8.46 MB/s download, 1.28 MB/s upload (high 32-bit upload > 0x7fffffff check)
        val upBytes = (1.28 * 1024 * 1024).toLong()
        val downBytes = (8.46 * 1024 * 1024).toLong()
        val packedMb = TrafficBitPacker.pack(upBytes, downBytes)
        val (unpackedUp, unpackedDown) = TrafficBitPacker.unpack(packedMb)
        assertTrue("Upload within 2% precision", kotlin.math.abs(unpackedUp - upBytes) < 30_000L)
        assertTrue("Download within 2% precision", kotlin.math.abs(unpackedDown - downBytes) < 30_000L)

        // Multi-GB values exercise scale=3 (top bits 11 in unsigned 32-bit word)
        val gbUp = (3.5 * 1024 * 1024 * 1024).toLong()
        val gbDown = (18.4 * 1024 * 1024 * 1024).toLong()
        val (uGb, dGb) = TrafficBitPacker.unpack(TrafficBitPacker.pack(gbUp, gbDown))
        assertTrue("GB upload positive and within 2%", uGb > 0 && kotlin.math.abs(uGb - gbUp) < 50_000_000L)
        assertTrue("GB download positive and within 2%", dGb > 0 && kotlin.math.abs(dGb - gbDown) < 50_000_000L)
    }

    @Test
    fun `TrafficAnalyticsStore aggregates realtime, hourly, daily buckets and per-app ranking`() {
        val store = TrafficAnalyticsStore()
        val t0 = 1_735_100_000_000L // baseline epoch ms

        store.recordDelta(
            timestampMs = t0,
            deltaUp = 100_000L,
            deltaDown = 800_000L,
            appDeltas = mapOf("org.telegram.messenger" to ("Telegram" to 600_000L), "com.android.chrome" to ("Chrome" to 300_000L))
        )
        store.recordDelta(
            timestampMs = t0 + 1_000L,
            deltaUp = 200_000L,
            deltaDown = 1_200_000L,
            appDeltas = mapOf("org.telegram.messenger" to ("Telegram" to 1_100_000L), "com.github.android" to ("GitHub" to 300_000L))
        )

        val rt = store.snapshotFor(TrafficPeriod.REALTIME_60S, nowMs = t0 + 1_000L)
        assertEquals(300_000L, rt.totalUploadBytes)
        assertEquals(2_000_000L, rt.totalDownloadBytes)
        assertEquals(1_200_000L, rt.peakDownBytesPerSec)
        assertEquals("org.telegram.messenger", rt.appRankings.first().packageName)
        assertEquals(1_700_000L, rt.appRankings.first().totalBytes)

        val h24 = store.snapshotFor(TrafficPeriod.HOURS_24, nowMs = t0 + 1_000L)
        assertEquals(24, h24.buckets.size)
        assertEquals(2_000_000L, h24.totalDownloadBytes)

        val d7 = store.snapshotFor(TrafficPeriod.DAYS_7, nowMs = t0 + 1_000L)
        assertEquals(7, d7.buckets.size)

        val d30 = store.snapshotFor(TrafficPeriod.DAYS_30, nowMs = t0 + 1_000L)
        assertEquals(15, d30.buckets.size)

        // 5-minute span must include sample from 4 minutes ago while 60s span excludes it
        val t5m = t0 + 300_000L
        store.recordDelta(timestampMs = t5m - 240_000L, deltaUp = 50_000L, deltaDown = 500_000L)
        store.recordDelta(timestampMs = t5m, deltaUp = 10_000L, deltaDown = 100_000L)
        val span60 = store.liveBucketsForSpan(TrafficChartSpan.SPAN_60S, nowMs = t5m)
        val span300 = store.liveBucketsForSpan(TrafficChartSpan.SPAN_5M, nowMs = t5m)
        assertEquals(60, span60.size)
        assertEquals(60, span300.size)
        assertEquals(100_000L, span60.sumOf { it.downloadBytes })
        assertTrue("5m span must include sample from 4m ago", span300.sumOf { it.downloadBytes } >= 600_000L)

        // Local midnight rollover check (e.g. Asia/Shanghai +08:00 where 00:30 local is still previous UTC day)
        val shanghai = ZoneId.of("Asia/Shanghai")
        val localStore = TrafficAnalyticsStore(zoneId = shanghai)
        val day1Late = LocalDate.of(2026, 5, 10).atTime(23, 50).atZone(shanghai).toInstant().toEpochMilli()
        val day2Early = LocalDate.of(2026, 5, 11).atTime(0, 15).atZone(shanghai).toInstant().toEpochMilli()
        localStore.recordDelta(timestampMs = day1Late, deltaUp = 0L, deltaDown = 900_000L)
        localStore.recordDelta(timestampMs = day2Early, deltaUp = 0L, deltaDown = 400_000L)
        assertEquals("todayTotalBytes must roll over at local midnight", 400_000L, localStore.todayTotalBytes(day2Early))
    }

    @Test
    fun `VaultCrypto seals and opens AES-256-GCM payload and rejects tampered ciphertext`() {
        val key = VaultCrypto.generateRawKey()
        assertEquals(32, key.size)
        val plain = """{"active":"p1","port":7890}""".encodeToByteArray()

        val sealed = VaultCrypto.seal(key, plain)
        val opened = VaultCrypto.open(key, sealed)
        assertArrayEquals(plain, opened)

        // Flip a byte in ciphertext and ensure authentication tag rejects it
        val tampered = sealed.copyOf()
        tampered[tampered.lastIndex - 2] = (tampered[tampered.lastIndex - 2].toInt() xor 0x55).toByte()
        try {
            VaultCrypto.open(key, tampered)
            fail("Expected AEADBadTagException on tampered ciphertext")
        } catch (_: Exception) {
            // expected
        }
    }
}
