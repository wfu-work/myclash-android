package com.myclash.android.service

import com.myclash.android.common.model.AccessControlMode
import com.myclash.android.common.model.ConnectionState
import com.myclash.android.common.model.InstalledAppInfo
import com.myclash.android.common.model.ProxyScope
import com.myclash.android.common.model.SettingsModel
import com.myclash.android.common.model.UserAction
import com.myclash.android.common.traffic.TrafficAnalyticsStore
import com.myclash.android.service.runtime.ClashRuntimeController
import com.myclash.android.service.runtime.ForegroundLaunch
import com.myclash.android.service.runtime.IpcPayloadCodec
import com.myclash.android.service.runtime.TunnelHostCallbacks
import com.myclash.android.service.runtime.UidAppLookup
import com.myclash.android.service.vpn.VpnRoutePlanner
import java.io.ByteArrayInputStream
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnRouteAndControllerTest {

    @Test
    fun `pipe rejects truncated and oversized YAML before import`() {
        val payload = "rules: []".encodeToByteArray()
        assertTrue(payload.contentEquals(IpcPayloadCodec.readYaml(payload.inputStream(), payload.size)))
        for (size in listOf(0, payload.size - 1, payload.size + 1, IpcPayloadCodec.MAX_YAML_BYTES + 1)) {
            assertTrue(runCatching { IpcPayloadCodec.readYaml(payload.inputStream(), size) }.isFailure)
        }
    }


    @Test
    fun `VpnRoutePlanner excludes RFC1918 LAN subnets while retaining virtual DNS 172_19_0_2`() {
        val fullRoutes = VpnRoutePlanner.planIpv4Routes(bypassLan = false)
        assertEquals(1, fullRoutes.size)
        assertEquals("0.0.0.0", fullRoutes.first().address)
        assertEquals(0, fullRoutes.first().prefixLength)

        val bypassRoutes = VpnRoutePlanner.planIpv4Routes(bypassLan = true, virtualDnsIp = "172.19.0.2")
        fun routed(ip: String): Boolean = bypassRoutes.any { it.containsIpv4(ip) }

        // Public internet destinations must be routed into TUN
        assertTrue(routed("1.1.1.1"))
        assertTrue(routed("8.8.8.8"))
        assertTrue(routed("140.82.114.6"))
        assertTrue(routed("223.5.5.5"))

        // Private RFC1918 and loopback addresses must bypass TUN
        assertFalse(routed("10.0.0.1"))
        assertFalse(routed("127.0.0.1"))
        assertFalse(routed("169.254.10.20"))
        assertFalse(routed("172.16.0.1"))
        assertFalse(routed("172.19.0.10"))
        assertFalse(routed("172.31.255.254"))
        assertFalse(routed("192.168.1.1"))

        // Virtual DNS 172.19.0.2/32 inside 172.16.0.0/12 MUST still be routed into TUN
        assertTrue("Virtual DNS 172.19.0.2 must stay routed for sing_tun DNSHijack", routed("172.19.0.2"))
    }

    @Test
    fun `VpnRoutePlanner always excludes self package from VPN capture`() {
        val self = "com.myclash.android"

        val allPlan = VpnRoutePlanner.planAppAccess(AccessControlMode.ALL, emptySet(), self)
        assertTrue(allPlan.allowedPackages.isEmpty())
        assertTrue(self in allPlan.disallowedPackages)

        val blackPlan = VpnRoutePlanner.planAppAccess(
            AccessControlMode.BLACKLIST,
            setOf("com.tencent.mm"),
            self,
        )
        assertTrue("com.tencent.mm" in blackPlan.disallowedPackages)
        assertTrue(self in blackPlan.disallowedPackages)

        val whitePlan = VpnRoutePlanner.planAppAccess(
            AccessControlMode.WHITELIST,
            setOf("org.telegram.messenger", self),
            self,
        )
        assertEquals(setOf("org.telegram.messenger"), whitePlan.allowedPackages)
        assertFalse(self in whitePlan.allowedPackages)

        assertTrue(runCatching {
            VpnRoutePlanner.resolveInstalledAccessPlan(whitePlan, { false }, self)
        }.isFailure)
        for (packages in listOf(emptySet(), setOf(self, " "))) {
            assertTrue(runCatching {
                VpnRoutePlanner.planAppAccess(AccessControlMode.WHITELIST, packages, self)
            }.isFailure)
        }
        val partial = VpnRoutePlanner.resolveInstalledAccessPlan(
            VpnRoutePlanner.planAppAccess(AccessControlMode.WHITELIST, setOf("gone", "valid"), self),
            { it == "valid" }, self,
        )
        assertEquals(setOf("valid"), partial.allowedPackages)
        assertTrue(partial.disallowedPackages.isEmpty())
    }

    @Test
    fun `IpcPayloadCodec enforces bounded stream reads and GZIP compresses large snapshots`() {
        val okData = ByteArray(4096) { (it % 251).toByte() }
        val readOk = IpcPayloadCodec.readBoundedBytes(ByteArrayInputStream(okData), maxBytes = 8192)
        assertEquals(4096, readOk.size)

        val oversized = ByteArray(9000) { 0x41 }
        var rejected = false
        try {
            IpcPayloadCodec.readBoundedBytes(ByteArrayInputStream(oversized), maxBytes = 4096)
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue("Oversized stream must be rejected before reading entire stream", rejected)

        val bigJson = "{\"nodes\":[" + (1..1000).joinToString(",") { "{\"name\":\"🇭🇰 香港 $it\",\"delay\":28}" } + "]}"
        val gz = IpcPayloadCodec.gzipEncode(bigJson)
        assertTrue("GZIP payload should shrink repetitive JSON dramatically", gz.size < bigJson.length / 4)
        assertEquals(bigJson, IpcPayloadCodec.gzipDecode(gz))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `ClashRuntimeController serializes local-port connect, screen-off suspend, and disconnect`() = runTest {
        val fakeGateway = FakeCoreGateway()
        var localServiceRunning = false
        var pending = 0L
        val host = object : TunnelHostCallbacks {
            override fun validateVpnAccess(settings: SettingsModel) {}
            override fun startVpnTunnel(requestId: Long): Result<Unit> = Result.success(Unit)
            override fun stopVpnTunnel() {}
            override fun startLocalPortService(requestId: Long): Result<Unit> {
                localServiceRunning = true
                pending = requestId
                return Result.success(Unit)
            }
            override fun stopLocalPortService() {
                localServiceRunning = false
            }
        }
        val persistence = InMemoryPersistence(
            initialSettings = SettingsModel(proxyScope = ProxyScope.LOCAL_PORT)
        )
        val uidLookup = object : UidAppLookup {
            override fun resolveUid(uid: Int): Pair<String, String>? =
                if (uid == 10245) "org.telegram.messenger" to "Telegram" else null
            override fun listInstalledApps(includeSystem: Boolean): List<InstalledAppInfo> = emptyList()
        }

        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val controller = ClashRuntimeController(
            gateway = fakeGateway,
            analyticsStore = TrafficAnalyticsStore(),
            tunnelHost = host,
            persistence = persistence,
            uidLookup = uidLookup,
            scope = controllerScope,
            enablePeriodicTicker = false,
        )

        controller.initialize("/tmp/myclash-test", ByteArray(32) { 1 })
        controller.dispatch(UserAction.Connect)
        runCurrent()
        assertEquals(ConnectionState.CONNECTING, controller.snapshotFlow.value.connectionState)
        assertFalse(fakeGateway.started)
        controller.onLocalServiceReady(pending)
        runCurrent()

        assertEquals(ConnectionState.CONNECTED, controller.snapshotFlow.value.connectionState)
        assertTrue(localServiceRunning)
        assertTrue(fakeGateway.started)

        controller.onScreenInteractiveChanged(false)
        runCurrent()
        assertTrue(fakeGateway.suspendedFlag)

        controller.onScreenInteractiveChanged(true)
        runCurrent()
        assertFalse(fakeGateway.suspendedFlag)

        controller.dispatch(UserAction.Disconnect)
        runCurrent()
        assertEquals(ConnectionState.DISCONNECTED, controller.snapshotFlow.value.connectionState)
        assertFalse(localServiceRunning)
        assertFalse(fakeGateway.started)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `ClashRuntimeController surfaces hardware DEK tamper lock without crashing and reconnects VPN on settings or profile change`() = runTest {
        val fakeGateway = FakeCoreGateway()
        var vpnStarts = 0
        var vpnStops = 0
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        lateinit var controller: ClashRuntimeController

        val host = object : TunnelHostCallbacks {
            override fun validateVpnAccess(settings: SettingsModel) {}
            override fun startVpnTunnel(requestId: Long): Result<Unit> {
                vpnStarts++
                controller.onTunEstablished(requestId, 42 + vpnStarts) { error("unexpected stale fd") }
                return Result.success(Unit)
            }
            override fun stopVpnTunnel() {
                vpnStops++
            }
            override fun startLocalPortService(requestId: Long): Result<Unit> = Result.success(Unit)
            override fun stopLocalPortService() {}
        }

        // 1. Hardware DEK unwrap failure must lock vault cleanly without crashing
        val lockedController = ClashRuntimeController(
            gateway = fakeGateway,
            analyticsStore = TrafficAnalyticsStore(),
            tunnelHost = host,
            persistence = InMemoryPersistence(SettingsModel(proxyScope = ProxyScope.VPN)),
            uidLookup = object : UidAppLookup {
                override fun resolveUid(uid: Int): Pair<String, String>? = null
                override fun listInstalledApps(includeSystem: Boolean): List<InstalledAppInfo> = emptyList()
            },
            scope = controllerScope,
            enablePeriodicTicker = false,
        )
        lockedController.initializeWithVaultFailure("无法解密本地硬件密钥库，已停止写入以保护原数据")
        runCurrent()
        assertTrue(lockedController.snapshotFlow.value.diagnostics.vaultLocked)
        assertTrue(lockedController.snapshotFlow.value.errorBanner.contains("硬件密钥"))

        // 2. Normal VPN controller reconnects tunnel when bypassLan or activeProfile changes while CONNECTED
        controller = ClashRuntimeController(
            gateway = fakeGateway,
            analyticsStore = TrafficAnalyticsStore(),
            tunnelHost = host,
            persistence = InMemoryPersistence(SettingsModel(proxyScope = ProxyScope.VPN, bypassLan = true)),
            uidLookup = object : UidAppLookup {
                override fun resolveUid(uid: Int): Pair<String, String>? = null
                override fun listInstalledApps(includeSystem: Boolean): List<InstalledAppInfo> = emptyList()
            },
            scope = controllerScope,
            enablePeriodicTicker = false,
        )
        controller.initialize("/tmp/myclash-vpn-test", ByteArray(32) { 2 })
        controller.dispatch(UserAction.Connect)
        runCurrent()
        assertEquals(ConnectionState.CONNECTED, controller.snapshotFlow.value.connectionState)
        assertEquals(1, vpnStarts)

        // Toggle bypassLan while connected -> must rebuild VPN tunnel
        controller.dispatch(
            UserAction.UpdateSettings(controller.snapshotFlow.value.settings.copy(bypassLan = false))
        )
        runCurrent()
        assertEquals(2, vpnStarts)
        assertTrue(vpnStops >= 1)

        // Switch active profile while connected in VPN mode -> must rebuild VPN tunnel
        controller.dispatch(UserAction.SelectActiveProfile("p2"))
        runCurrent()
        assertEquals(3, vpnStarts)
    }

    @Test
    fun `whitelist application never falls back when all builder calls fail`() {
        val plan = VpnRoutePlanner.planAppAccess(AccessControlMode.WHITELIST, setOf("one", "two"), "self")
        var exclusions = 0
        assertTrue(runCatching {
            VpnRoutePlanner.applyAppAccess(plan, { false }, { exclusions++ })
        }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(0, exclusions)
        val attempted = mutableSetOf<String>()
        VpnRoutePlanner.applyAppAccess(plan, { attempted.add(it); it == "one" }, { exclusions++ })
        assertEquals(plan.allowedPackages, attempted)
        assertEquals(0, exclusions)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `stale VPN establish and destroy callbacks cannot revive or terminate another session`() = runTest {
        val core = FakeCoreGateway()
        val host = RecordingHost()
        val controller = testController(core, host, backgroundScope, ProxyScope.VPN)
        controller.dispatchSuspend(UserAction.Connect).getOrThrow()
        val first = host.requests.single()
        controller.dispatchSuspend(UserAction.Disconnect).getOrThrow()
        controller.dispatchSuspend(UserAction.Connect).getOrThrow()
        val second = host.requests.last()
        val discarded = mutableListOf<Int>()
        controller.onTunEstablished(first, 10, discarded::add)
        controller.onTunRevokedOrStopped(first)
        runCurrent()
        assertEquals(listOf(10), discarded)
        assertFalse(core.started)
        assertEquals(ConnectionState.CONNECTING, controller.snapshotFlow.value.connectionState)
        controller.onTunEstablished(second, 11, discarded::add)
        runCurrent()
        assertEquals(ConnectionState.CONNECTED, controller.snapshotFlow.value.connectionState)
        controller.onTunRevokedOrStopped(first)
        runCurrent()
        assertTrue(core.started)
        controller.onTunRevokedOrStopped(second, "授权已撤销")
        runCurrent()
        assertFalse(core.started)
        assertEquals(ConnectionState.DISCONNECTED, controller.snapshotFlow.value.connectionState)
        assertEquals("授权已撤销", controller.snapshotFlow.value.noticeMessage)
    }

    @Test
    fun `invalid live VPN edits preserve previous settings and session`() = runTest {
        val core = FakeCoreGateway()
        val host = RecordingHost()
        val controller = testController(core, host, backgroundScope, ProxyScope.VPN)
        controller.dispatchSuspend(UserAction.Connect).getOrThrow()
        val invalid = controller.snapshotFlow.value.settings.copy(accessControlMode = AccessControlMode.WHITELIST)
        assertTrue(controller.dispatchSuspend(UserAction.UpdateSettings(invalid)).isFailure)
        assertEquals(AccessControlMode.ALL, controller.snapshotFlow.value.settings.accessControlMode)
        assertEquals(0, host.stops)
        controller.dispatchSuspend(UserAction.Disconnect)
        controller.dispatchSuspend(UserAction.UpdateSettings(invalid)).getOrThrow()
        assertTrue(controller.dispatchSuspend(UserAction.Connect).isFailure)
        assertEquals(1, host.requests.size)
        assertEquals(ConnectionState.DISCONNECTED, controller.snapshotFlow.value.connectionState)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `last deletion or failed local reload stops host and resets connection state`() = runTest {
        for (fail in listOf(false, true)) {
            val core = FakeCoreGateway()
            val host = RecordingHost()
            val controller = testController(core, host, backgroundScope, ProxyScope.LOCAL_PORT)
            controller.dispatchSuspend(UserAction.Connect).getOrThrow()
            assertTrue(host.localRunning)
            controller.onLocalServiceReady(host.requests.single())
            runCurrent()
            assertTrue(core.started)
            core.failReload = fail
            val result = controller.dispatchSuspend(UserAction.DeleteProfile("p1"))
            assertEquals(fail, result.isFailure)
            assertFalse(host.localRunning)
            val snapshot = controller.snapshotFlow.value
            assertEquals(ConnectionState.DISCONNECTED, snapshot.connectionState)
            assertEquals(!fail, snapshot.profiles.isEmpty())
            if (fail) assertTrue(snapshot.noticeMessage.contains("重载失败"))
        }
    }

    @Test
    fun `snapshot error retains last trusted profile and recovers`() = runTest {
        val core = FakeCoreGateway()
        val controller = testController(core, RecordingHost(), backgroundScope, ProxyScope.LOCAL_PORT)
        core.badSnapshot = true
        controller.dispatchSuspend(UserAction.ClearLogs)
        assertEquals("p1", controller.snapshotFlow.value.profiles.single().id)
        assertTrue(controller.snapshotFlow.value.errorBanner.contains("同步失败"))
        core.badSnapshot = false
        controller.dispatchSuspend(UserAction.ClearLogs)
        assertTrue(controller.snapshotFlow.value.errorBanner.isEmpty())
    }

    @Test
    fun `VPN profile change with an unreadable snapshot cannot reconnect stale settings`() = runTest {
        val core = FakeCoreGateway()
        val host = RecordingHost()
        val controller = testController(core, host, backgroundScope, ProxyScope.VPN)
        controller.dispatchSuspend(UserAction.Connect).getOrThrow()
        core.badSnapshot = true
        controller.dispatchSuspend(UserAction.DeleteProfile("p1"))
        val snapshot = controller.snapshotFlow.value
        assertEquals(ConnectionState.DISCONNECTED, snapshot.connectionState)
        assertEquals(1, host.requests.size)
        assertFalse(snapshot.diagnostics.tunActive)
        assertTrue(snapshot.errorBanner.contains("同步失败"))
    }

    @Test
    fun `cancel before promotion waits for foreground and never stops a later start`() {
        val launch = ForegroundLaunch()
        launch.start(1) {}
        assertFalse(launch.requestStop())
        assertFalse(launch.onPromoted(1))
        assertTrue(launch.requestStop())
        launch.start(2) {}
        assertFalse(launch.requestStop())
        launch.start(3) {}
        assertFalse(launch.onPromoted(2))
        assertTrue(launch.onPromoted(3))
        assertTrue(launch.requestStop())
        assertTrue(runCatching { launch.start(4) { error("start failed") } }.isFailure)
        assertTrue(launch.requestStop())
    }
}
