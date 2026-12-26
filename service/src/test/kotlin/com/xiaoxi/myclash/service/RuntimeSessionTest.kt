package com.xiaoxi.myclash.service

import com.xiaoxi.myclash.common.model.ActiveConnectionModel
import com.xiaoxi.myclash.common.model.ConnectionState
import com.xiaoxi.myclash.common.model.TrafficChartSpan
import com.xiaoxi.myclash.common.model.TrafficPeriod
import com.xiaoxi.myclash.core.CoreCounter
import com.xiaoxi.myclash.core.CorePulse
import com.xiaoxi.myclash.common.model.ProxyScope
import com.xiaoxi.myclash.common.model.SettingsModel
import com.xiaoxi.myclash.common.model.UserAction
import com.xiaoxi.myclash.core.DownloadStep
import com.xiaoxi.myclash.service.runtime.PhysicalNetwork
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RuntimeSessionTest {
    private val host = RecordingHost()
    private val core = FakeCoreGateway()

    @Test
    fun disconnectedProbesRefreshOnlyDuringVisibleTestsAndNeverStartServices() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.VPN, ticker = true)
        controller.onUiObserverCountChanged(1)
        runCurrent()
        controller.dispatchSuspend(UserAction.TestGroupDelay("节点选择")).getOrThrow()
        assertTrue(controller.snapshotFlow.value.proxyGroups.single().isTesting)
        core.delayMs = 39
        advanceTimeBy(1_001)
        assertEquals(39, controller.snapshotFlow.value.currentNode?.delayMs)
        core.delayMs = 51
        core.testing = false
        advanceTimeBy(1_001)
        val result = controller.snapshotFlow.value
        assertEquals(51, result.currentNode?.delayMs)
        assertFalse(result.proxyGroups.single().isTesting)
        assertEquals(ConnectionState.DISCONNECTED, result.connectionState)
        val reads = core.detailedReads
        advanceTimeBy(5_000)
        assertEquals(reads, core.detailedReads)
        assertEquals(0, core.statsReads)
        assertTrue(host.requests.isEmpty())
        assertEquals(0, host.notificationUpdates)
        assertFalse(core.started)
    }

    @Test
    fun disconnectedProbeFinishingWhileHiddenReconcilesOnReturn() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT, ticker = true)
        controller.onUiObserverCountChanged(1)
        runCurrent()
        controller.dispatchSuspend(UserAction.TestGroupDelay("节点选择")).getOrThrow()
        controller.onUiObserverCountChanged(0)
        runCurrent()
        val reads = core.detailedReads
        core.testing = false
        core.delayMs = 18
        advanceTimeBy(5_000)
        assertEquals(reads, core.detailedReads)
        controller.onUiObserverCountChanged(1)
        runCurrent()
        assertFalse(controller.snapshotFlow.value.proxyGroups.single().isTesting)
        assertEquals(18, controller.snapshotFlow.value.currentNode?.delayMs)
        assertFalse(host.localRunning)
    }

    @Test
    fun missingForegroundTimesOutAndLateCallbacksCannotConnect() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.VPN)
        repeat(2) { controller.dispatchSuspend(UserAction.Connect).getOrThrow() }
        val id = host.requests.single()
        advanceTimeBy(15_001)
        val closed = mutableListOf<Int>()
        controller.onTunEstablished(id, 51, closed::add)
        runCurrent()
        assertEquals(listOf(51), closed)
        assertEquals(1, host.stops)
        assertEquals(ConnectionState.DISCONNECTED, controller.snapshotFlow.value.connectionState)
        assertTrue(controller.snapshotFlow.value.noticeMessage.contains("超时"))
        assertFalse(core.started)
    }

    @Test
    fun cancelledCallbackScopeDiscardsDetachedFd() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.VPN)
        backgroundScope.cancel()
        val closed = mutableListOf<Int>()
        controller.onTunEstablished(42, 10, closed::add)
        runCurrent()
        assertEquals(listOf(10), closed)
    }

    @Test
    fun serviceAckMustMatchCoreBeforeConnecting() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.VPN)
        controller.dispatchSuspend(UserAction.Connect).getOrThrow()
        core.mismatch = true
        controller.onTunEstablished(host.requests.single(), 75) { error("fd already handed off") }
        runCurrent()
        assertFalse(core.started)
        assertEquals(ConnectionState.DISCONNECTED, controller.snapshotFlow.value.connectionState)
        assertEquals(1, host.stops)
        assertTrue(controller.snapshotFlow.value.noticeMessage.contains("未按当前配置"))
    }

    @Test
    fun staleLocalDestroyIsIgnoredAndCurrentDestroyStopsEngine() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT)
        repeat(2) { index ->
            controller.dispatchSuspend(UserAction.Connect)
            controller.onLocalServiceReady(host.requests.last())
            runCurrent()
            if (index == 0) controller.dispatchSuspend(UserAction.Disconnect)
        }
        controller.onLocalServiceStopped(host.requests.first())
        runCurrent()
        assertTrue(core.started)
        controller.onLocalServiceStopped(host.requests.last())
        runCurrent()
        assertFalse(core.started)
        assertEquals(ConnectionState.DISCONNECTED, controller.snapshotFlow.value.connectionState)
    }

    @Test
    fun failedStopKeepsOwnershipUntilRetrySucceeds() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT)
        controller.dispatchSuspend(UserAction.Connect)
        controller.onLocalServiceReady(host.requests.single())
        runCurrent()
        core.stopFailures = 1
        assertTrue(controller.dispatchSuspend(UserAction.Disconnect).isFailure)
        assertTrue(host.localRunning)
        assertEquals(ConnectionState.DISCONNECTING, controller.snapshotFlow.value.connectionState)
        controller.dispatchSuspend(UserAction.Connect)
        assertEquals(1, host.requests.size)
        advanceTimeBy(1_001)
        assertFalse(host.localRunning)
        assertFalse(core.started)
        assertEquals(ConnectionState.DISCONNECTED, controller.snapshotFlow.value.connectionState)
    }

    @Test
    fun stickyRestartHonorsLastConfirmedScopeAndExplicitDisconnect() = runTest {
        val prefs = InMemoryPersistence(SettingsModel(proxyScope = ProxyScope.LOCAL_PORT))
        prefs.resume = ProxyScope.LOCAL_PORT
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT, persistence = prefs)
        controller.resumeService(ProxyScope.LOCAL_PORT)
        runCurrent()
        controller.onLocalServiceReady(host.requests.single())
        runCurrent()
        assertTrue(core.started)
        controller.dispatchSuspend(UserAction.Disconnect)
        controller.resumeService(ProxyScope.LOCAL_PORT)
        runCurrent()
        assertFalse(core.started)
        assertFalse(host.localRunning)
        assertEquals(1, host.requests.size)
        assertEquals(null, prefs.resume)
    }

    @Test
    fun countersSurviveScreenOffAndFinalSampleWithoutDoubleCounting() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT, ticker = true)
        controller.dispatchSuspend(UserAction.Connect)
        controller.onLocalServiceReady(host.requests.single())
        runCurrent()
        core.uploaded = 1L shl 33
        core.downloaded = 300
        advanceTimeBy(1_001)
        val reads = core.detailedReads
        controller.onScreenInteractiveChanged(false)
        runCurrent()
        core.downloaded = 9_000
        advanceTimeBy(20_000)
        controller.onScreenInteractiveChanged(true)
        runCurrent()
        advanceTimeBy(2_000)
        assertEquals(reads, core.detailedReads)
        val before = controller.snapshotFlow.value
        assertEquals(9_000L, before.sessionDownloadBytes)
        assertEquals(1L shl 33, before.sessionUploadBytes)
        core.downloaded = 9_999
        controller.dispatchSuspend(UserAction.Disconnect)
        val after = controller.snapshotFlow.value
        assertEquals(9_999L, after.sessionDownloadBytes)
        assertEquals((1L shl 33) + 9_999, after.todayTotalBytes)
        controller.dispatchSuspend(UserAction.Connect)
        controller.onLocalServiceReady(host.requests.last())
        runCurrent()
        assertEquals(0L, controller.snapshotFlow.value.sessionDownloadBytes)
        assertEquals(after.todayTotalBytes, controller.snapshotFlow.value.todayTotalBytes)
    }

    @Test
    fun monitorsFollowObserversAndSessionAndUnexpectedCoreExit() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT, ticker = true)
        controller.onUiObserverCountChanged(1)
        runCurrent()
        controller.dispatchSuspend(UserAction.Connect)
        controller.onLocalServiceReady(host.requests.single())
        controller.onUiObserverCountChanged(0)
        runCurrent()
        assertEquals(listOf(true), host.monitoring)
        core.started = false
        advanceTimeBy(1_001)
        assertEquals(listOf(true, false), host.monitoring)
        assertFalse(host.localRunning)
        assertEquals(ConnectionState.DISCONNECTED, controller.snapshotFlow.value.connectionState)
    }

    @Test
    fun disconnectDoesNotWaitForTwentySecondRefreshAndCompletionNeverReconnects() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT)
        controller.dispatchSuspend(UserAction.Connect)
        controller.onLocalServiceReady(host.requests.single())
        val operation = async { controller.dispatchSuspend(UserAction.RefreshProfile("p1")) }
        runCurrent()
        assertTrue(core.started)
        controller.dispatchSuspend(UserAction.Disconnect).getOrThrow()
        assertFalse(core.started)
        assertFalse(operation.isCompleted)
        advanceTimeBy(20_001)
        operation.await().getOrThrow()
        assertFalse(core.started)
        assertEquals(1, host.requests.size)
    }

    @Test
    fun newerRefreshAndDeletionInvalidateOutstandingDownloads() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT)
        repeat(2) {
            controller.dispatch(UserAction.RefreshProfile("p1"))
            runCurrent()
        }
        advanceTimeBy(20_001)
        assertTrue(DownloadStep.CANCEL to 1L in core.downloads)
        assertTrue(DownloadStep.COMMIT to 2L in core.downloads)
        controller.dispatch(UserAction.RefreshProfile("p1"))
        runCurrent()
        controller.dispatchSuspend(UserAction.DeleteProfile("p1"))
        advanceTimeBy(20_001)
        assertTrue(DownloadStep.CANCEL to 3L in core.downloads)
        assertEquals(1, core.downloads.count { it.first == DownloadStep.COMMIT })
        assertTrue(controller.snapshotFlow.value.profiles.isEmpty())
    }

    @Test
    fun snapshotsExposeOnlySourceHostAndTileSkipsDetailLists() = runTest {
        core.profileUrl = "https://example.invalid/path?token=private"
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT)
        val state = controller.snapshotFlow.value
        assertEquals("example.invalid", state.activeProfile?.url)
        val tile = state.tileSummary()
        assertTrue(tile.proxyGroups.isEmpty() && tile.liveTraffic5m.isEmpty() && tile.logs.isEmpty())
        assertEquals(state.activeProfileId, tile.activeProfileId)
        assertEquals(state.currentNode, tile.currentNode)
    }

    @Test
    fun pageDemandReadsOnlyRequestedDetailsAndReconcilesPeriodically() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT, ticker = true)
        controller.observeFields(SnapshotFields.HOME)
        runCurrent()
        controller.dispatchSuspend(UserAction.Connect).getOrThrow()
        controller.onLocalServiceReady(host.requests.single())
        runCurrent()
        val initialReads = core.detailedReads
        advanceTimeBy(20_001)
        assertEquals(initialReads, core.detailedReads)
        assertTrue(core.pulses.isNotEmpty() && core.pulses.all { it == (false to false) })
        assertEquals(1, controller.snapshotFlow.value.trafficAnalytics.size)
        controller.observeFields(SnapshotFields.CONNECTIONS or SnapshotFields.LOGS)
        runCurrent()
        assertEquals(true to true, core.pulses.last())
        assertTrue(controller.snapshotFlow.value.trafficAnalytics.isEmpty())
        controller.observeFields(SnapshotFields.LOGS)
        runCurrent()
        assertEquals(false to true, core.pulses.last())
        advanceTimeBy(10_000)
        assertEquals(initialReads + 1, core.detailedReads)
        assertEquals(1, host.notificationUpdates)
    }

    @Test
    fun unattendedSessionBacksOffAndWakingAccountsForUnobservedTraffic() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT, ticker = true)
        controller.dispatchSuspend(UserAction.Connect).getOrThrow()
        controller.onLocalServiceReady(host.requests.single())
        runCurrent()
        val before = core.statsReads
        advanceTimeBy(60_000)
        assertEquals(6, core.statsReads - before)
        assertEquals(1, host.notificationUpdates)
        controller.onScreenInteractiveChanged(false)
        runCurrent()
        core.downloaded = 12_345
        val sleeping = core.statsReads
        advanceTimeBy(65_000)
        assertEquals(0, core.statsReads - sleeping)
        assertEquals(1, host.notificationUpdates)
        assertTrue(core.pulses.isEmpty())
        controller.onScreenInteractiveChanged(true)
        runCurrent()
        assertEquals(12_345L, controller.snapshotFlow.value.sessionDownloadBytes)
    }

    @Test
    fun activeBackgroundTrafficRestoresOneSecondNotificationCadence() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT, ticker = true)
        controller.dispatchSuspend(UserAction.Connect).getOrThrow()
        controller.onLocalServiceReady(host.requests.single())
        runCurrent()
        core.rate = 256L
        advanceTimeBy(1_001)
        val initial = core.statsReads
        core.rate = 512L
        advanceTimeBy(3_000)
        assertEquals(3, core.statsReads - initial)
        assertEquals(2, host.notificationUpdates)
        assertTrue(core.pulses.isEmpty())
    }

    @Test
    fun switchingBetweenCountersAndRowsPreservesUidTotalsAndReleasesRows() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT, ticker = true)
        controller.observeFields(SnapshotFields.HOME)
        runCurrent()
        controller.dispatchSuspend(UserAction.Connect).getOrThrow()
        controller.onLocalServiceReady(host.requests.single())
        runCurrent()
        val counter = CoreCounter("stable", 10001, 1, 50, 0)
        core.pulse = CorePulse(2, 0, counters = listOf(counter), goHeapBytes = 1)
        core.uploaded = 100
        advanceTimeBy(1_001)
        assertEquals(2, controller.snapshotFlow.value.activeConnectionCount)
        assertTrue(controller.snapshotFlow.value.activeConnections.isEmpty())
        val row = ActiveConnectionModel(
            id = "stable", network = "tcp", host = "local", rule = "DIRECT",
            uploadBytes = 75, startEpochMs = 1, uid = 10001,
        )
        core.pulse = CorePulse(1, 0, connections = listOf(row), goHeapBytes = 1)
        core.uploaded = 125
        controller.observeFields(SnapshotFields.CONNECTIONS)
        runCurrent()
        assertEquals("fixture.app", controller.snapshotFlow.value.activeConnections.single().packageName)
        core.pulse = CorePulse(1, 0, counters = listOf(counter.copy(uploadBytes = 85)), goHeapBytes = 1)
        core.uploaded = 135
        controller.observeFields(SnapshotFields.TRAFFIC)
        runCurrent()
        val state = controller.snapshotFlow.value
        assertTrue(state.activeConnections.isEmpty())
        assertEquals(135L, state.sessionUploadBytes)
        val rankings = state.trafficAnalytics.getValue(TrafficPeriod.REALTIME_60S).appRankings
        assertEquals(mapOf("fixture.app" to 85L, "system.unattributed" to 50L),
            rankings.associate { it.packageName to it.totalBytes })
    }

    @Test
    fun homeOnlyBuildsSelectedBucketsAndTrafficPageRehydratesRankings() = runTest {
        val settings = SettingsModel(proxyScope = ProxyScope.LOCAL_PORT, defaultTrafficSpan = TrafficChartSpan.SPAN_5M)
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT, true, InMemoryPersistence(settings))
        controller.observeFields(SnapshotFields.HOME)
        runCurrent()
        controller.dispatchSuspend(UserAction.Connect).getOrThrow()
        controller.onLocalServiceReady(host.requests.single())
        runCurrent()
        core.downloaded = 256
        advanceTimeBy(1_001)
        val five = controller.snapshotFlow.value
        assertEquals(60, five.liveTraffic5m.size)
        assertTrue(five.trafficAnalytics.isEmpty())
        controller.dispatchSuspend(UserAction.UpdateSettings(settings.copy(defaultTrafficSpan = TrafficChartSpan.SPAN_60S))).getOrThrow()
        advanceTimeBy(1_001)
        val minute = controller.snapshotFlow.value
        assertTrue(minute.liveTraffic5m.isEmpty())
        val chart = minute.trafficAnalytics.getValue(TrafficPeriod.REALTIME_60S)
        assertEquals(60, chart.buckets.size)
        assertTrue(chart.appRankings.isEmpty())
        controller.observeFields(SnapshotFields.TRAFFIC)
        runCurrent()
        val detail = controller.snapshotFlow.value.trafficAnalytics.getValue(TrafficPeriod.REALTIME_60S)
        assertEquals(256L, detail.totalDownloadBytes)
        assertEquals(256L, detail.appRankings.sumOf { it.totalBytes })
    }

    @Test
    fun handoffInvalidatesResolversEvenWhenDnsMatchesAndSkipsSupersededEvents() = runTest {
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT)
        controller.dispatchSuspend(UserAction.Connect).getOrThrow()
        controller.onLocalServiceReady(host.requests.single())
        runCurrent()
        val wifi = PhysicalNetwork(1, listOf("192.0.2.53"))
        controller.onPhysicalNetworkChanged(wifi)
        runCurrent()
        controller.onPhysicalNetworkChanged(wifi.copy(unmeteredWifi = true))
        runCurrent()
        assertEquals(listOf(wifi.dns), core.dnsUpdates)
        controller.onPhysicalNetworkChanged(PhysicalNetwork(3, listOf("192.0.2.1")))
        controller.onPhysicalNetworkChanged(wifi.copy(handle = 2))
        runCurrent()
        controller.onPhysicalNetworkChanged(PhysicalNetwork())
        runCurrent()
        assertTrue(controller.snapshotFlow.value.diagnostics.physicalDns.isEmpty())
        controller.onPhysicalNetworkChanged(wifi)
        runCurrent()
        controller.onPhysicalNetworkChanged(wifi.copy(dns = listOf("2001:db8::53")))
        runCurrent()
        assertEquals(listOf(wifi.dns, wifi.dns, emptyList(), wifi.dns, listOf("2001:db8::53")), core.dnsUpdates)
        assertTrue(core.started)
        assertEquals(1, host.requests.size)
    }

    @Test
    fun shortBurstReactivatesSamplingAndOnlyChangedTrafficIsSaved() = runTest {
        val prefs = InMemoryPersistence(SettingsModel(proxyScope = ProxyScope.LOCAL_PORT))
        val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT, true, prefs)
        controller.dispatchSuspend(UserAction.Connect).getOrThrow()
        controller.onLocalServiceReady(host.requests.single())
        runCurrent()
        advanceTimeBy(25_500)
        val idle = core.statsReads
        core.uploaded = 1024
        advanceTimeBy(1_600)
        assertEquals(2, core.statsReads - idle)
        assertEquals(0, prefs.trafficWrites)
        controller.onScreenInteractiveChanged(false)
        runCurrent()
        assertEquals(1, prefs.trafficWrites)
        val parked = core.statsReads
        advanceTimeBy(90_000)
        assertEquals(parked, core.statsReads)
        controller.onScreenInteractiveChanged(true)
        runCurrent()
        controller.dispatchSuspend(UserAction.Disconnect).getOrThrow()
        assertEquals(1, prefs.trafficWrites)
        assertEquals(1024L, controller.snapshotFlow.value.todayTotalBytes)
    }
}
