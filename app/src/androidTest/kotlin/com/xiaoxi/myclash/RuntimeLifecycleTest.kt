package com.xiaoxi.myclash

import android.app.ActivityManager
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Bundle
import android.os.SystemClock
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import com.xiaoxi.myclash.common.model.AccessControlMode
import com.xiaoxi.myclash.common.model.ConnectionState
import com.xiaoxi.myclash.common.model.ProxyNodeModel
import com.xiaoxi.myclash.common.model.ProxyScope
import com.xiaoxi.myclash.common.model.SettingsModel
import com.xiaoxi.myclash.common.model.UiSnapshot
import com.xiaoxi.myclash.common.model.UserAction
import com.xiaoxi.myclash.service.ProxyOnlyService
import com.xiaoxi.myclash.service.ServiceClient
import com.xiaoxi.myclash.service.SnapshotFields
import com.xiaoxi.myclash.service.runtime.IpcPayloadCodec
import com.xiaoxi.myclash.service.TunService
import com.xiaoxi.myclash.service.vpn.VpnRoutePlanner
import java.io.DataInputStream
import java.io.File
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Use an empty emulator. The VPN test needs prior system consent on that device. */
class RuntimeLifecycleTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val client = ServiceClient(context)
    private val snapshot: UiSnapshot get() = client.snapshot.value
    private val importedIds = mutableListOf<String>()
    private val loopback = InetAddress.getByName("127.0.0.1")

    private suspend fun importProbeProfile(node: ServerSocket) {
        node.soTimeout = 10_000
        val yaml = """
            proxies:
              - {name: Local, type: http, server: 127.0.0.1, port: ${node.localPort}}
            proxy-groups:
              - {name: Probe, type: select, proxies: [Local]}
        """.trimIndent()
        send(UserAction.ImportLocalProfile("Probe", yaml))
        await("probe subscription") { snapshot.activeProfile?.name == "Probe" }
        importedIds.add(snapshot.activeProfileId)
    }

    @Test
    fun vpnProbeRetriesSameNodeAndKeepsTunnelRunning() {
        assumeTrue("Grant VPN consent on the test emulator first", VpnService.prepare(context) == null)
        withEmptyWorkspace {
            val settings = SettingsModel(
                proxyScope = ProxyScope.VPN,
                mixedPort = freePort(),
                accessControlMode = AccessControlMode.WHITELIST,
                selectedPackages = setOf("com.android.settings"),
            )
            send(UserAction.UpdateSettings(settings))
            ServerSocket(0, 1, loopback).use { node ->
                importProbeProfile(node)
                send(UserAction.Connect)
                await("VPN ready") { snapshot.connectionState == ConnectionState.CONNECTED && snapshot.diagnostics.tunActive }
                val pid = snapshot.diagnostics.backgroundPid
                send(UserAction.TestGroupDelay("Probe"))
                node.accept().use { first ->
                    first.soTimeout = 5_000
                    assertEquals("CONNECT www.gstatic.com:443 HTTP/1.1", first.getInputStream().bufferedReader().readLine())
                    node.accept().use { retry ->
                        retry.soTimeout = 5_000
                        assertEquals("CONNECT www.gstatic.com:443 HTTP/1.1", retry.getInputStream().bufferedReader().readLine())
                        await("retry while connected") { snapshot.currentNode?.delayMs == ProxyNodeModel.DELAY_RETRYING }
                        retry.getOutputStream().write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    }
                }
                await("proxy refusal") {
                    !snapshot.proxyGroups.single().isTesting && snapshot.currentNode?.delayMs == ProxyNodeModel.DELAY_FAILED
                }
                assertEquals(pid, snapshot.diagnostics.backgroundPid)
                assertEquals(ConnectionState.CONNECTED, snapshot.connectionState)
                assertTrue(snapshot.diagnostics.tunActive && hasTunAddress() && isForeground(TunService::class.java))
            }
        }
    }

    @Test
    fun disconnectedGroupProbeUsesNodeWithoutStartingEitherService() = withEmptyWorkspace {
        val settings = SettingsModel(proxyScope = ProxyScope.VPN, mixedPort = freePort())
        send(UserAction.UpdateSettings(settings))
        ServerSocket(0, 1, loopback).use { node ->
            importProbeProfile(node)
            assertEquals(ProxyNodeModel.DELAY_UNMEASURED, snapshot.currentNode?.delayMs)
            send(UserAction.TestGroupDelay("Probe"))
            node.accept().use { request ->
                request.soTimeout = 5_000
                val reader = request.getInputStream().bufferedReader()
                assertEquals("CONNECT www.gstatic.com:443 HTTP/1.1", reader.readLine())
                await("progress while disconnected") {
                    snapshot.proxyGroups.single().isTesting && snapshot.currentNode?.delayMs == ProxyNodeModel.DELAY_PENDING
                }
                assertStopped(settings)
                // Refuse the tunnel locally. No traffic reaches the external test endpoint.
                request.getOutputStream().write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n".toByteArray())
            }
            await("failed probe without a user action") {
                !snapshot.proxyGroups.single().isTesting && snapshot.currentNode?.delayMs == ProxyNodeModel.DELAY_FAILED
            }
            send(UserAction.TestGroupDelay("Probe"))
            node.accept().use {
                await("retest hides stale values") { snapshot.currentNode?.delayMs == ProxyNodeModel.DELAY_PENDING }
                send(UserAction.CancelDelayTest)
                await("cancel restores previous result") {
                    !snapshot.proxyGroups.single().isTesting && snapshot.currentNode?.delayMs == ProxyNodeModel.DELAY_FAILED
                }
            }
            send(UserAction.TestGroupDelay("Probe"))
            node.accept().use {
                // A stalled handshake should cause one retry through this same proxy.
                node.accept().use {
                    await("probe retry") {
                        snapshot.proxyGroups.single().isTesting && snapshot.currentNode?.delayMs == ProxyNodeModel.DELAY_RETRYING
                    }
                    assertStopped(settings)
                    await("probe timeout") {
                        !snapshot.proxyGroups.single().isTesting && snapshot.currentNode?.delayMs == ProxyNodeModel.DELAY_TIMED_OUT
                    }
                }
            }
            assertStopped(settings)
        }
    }

    @Test
    fun importSwitchDeleteAndReleaseLocalPort() = withEmptyWorkspace {
        val settings = SettingsModel(proxyScope = ProxyScope.LOCAL_PORT, mixedPort = freePort())
        send(UserAction.UpdateSettings(settings))
        val first = importProfile("First")
        val second = importProfile("Second")
        send(UserAction.ClearLogs)
        await("clear logs without losing profiles") { snapshot.profiles.size == 2 && snapshot.logs.isEmpty() }
        connect("First", settings)
        send(UserAction.SelectActiveProfile(second))
        awaitActive("Second")
        send(UserAction.DeleteProfile(second))
        awaitActive("First")
        assertEquals(first, snapshot.activeProfileId)
        checkSocks(settings.mixedPort)
        checkLoopbackHttp(settings.mixedPort)
        send(UserAction.Disconnect)
        assertStopped(settings)
        assertEquals(first, snapshot.profiles.single().id)
        connect("First", settings)
        send(UserAction.DeleteProfile(first))
        assertStopped(settings)
        await("delete last profile") { snapshot.profiles.isEmpty() }
    }

    @Test
    fun vpnRejectsEmptyWhitelistAndRemainsForegroundAcrossRebuild() {
        assumeTrue("Grant VPN consent on the test emulator first", VpnService.prepare(context) == null)
        withEmptyWorkspace {
            val first = importProfile("VpnFirst")
            val second = importProfile("VpnSecond")
            val empty = SettingsModel(
                proxyScope = ProxyScope.VPN,
                mixedPort = freePort(),
                accessControlMode = AccessControlMode.WHITELIST,
            )
            for (packages in listOf(emptySet(), setOf("test.package.not.installed"))) {
                send(UserAction.UpdateSettings(empty.copy(selectedPackages = packages)))
                val denied = client.dispatch(UserAction.Connect)
                assertTrue(denied.exceptionOrNull()?.message.orEmpty().contains("白名单"))
                assertStopped(empty)
            }
            val valid = empty.copy(selectedPackages = setOf("com.android.settings", "test.package.not.installed"))
            send(UserAction.UpdateSettings(valid))
            connect("VpnFirst", valid)
            assertTrue(client.dispatch(UserAction.UpdateSettings(empty)).isFailure)
            assertTrue(isForeground(TunService::class.java))
            assertEquals(valid.selectedPackages, snapshot.settings.selectedPackages)
            send(UserAction.DeleteProfile(first))
            awaitActive("VpnSecond")
            assertEquals(second, snapshot.activeProfileId)
            await("VPN re-established in foreground") {
                snapshot.diagnostics.tunActive && isForeground(TunService::class.java)
            }
            assertTrue(hasTunAddress())
            checkSocks(valid.mixedPort)
            send(UserAction.DeleteProfile(second))
            assertStopped(valid)
            await("delete last VPN profile") { snapshot.profiles.isEmpty() }
        }
    }

    @Test
    fun vpnRollsBackFailedStartupAndSupportsImmediateCancellation() {
        assumeTrue("Grant VPN consent on the test emulator first", VpnService.prepare(context) == null)
        withEmptyWorkspace {
            importProfile("Retry")
            val settings = SettingsModel(
                proxyScope = ProxyScope.VPN,
                mixedPort = freePort(),
                accessControlMode = AccessControlMode.WHITELIST,
                selectedPackages = setOf("com.android.settings"),
            )
            send(UserAction.UpdateSettings(settings))
            // Force failure after both the Android TUN and the TCP listener exist.
            DatagramSocket(settings.mixedPort, loopback).use {
                send(UserAction.Connect)
                await("UDP bind failure") {
                    snapshot.connectionState == ConnectionState.DISCONNECTED &&
                        snapshot.noticeMessage.contains(settings.mixedPort.toString())
                }
            }
            assertStopped(settings)
            val pid = snapshot.diagnostics.backgroundPid
            repeat(3) {
                send(UserAction.Connect)
                send(UserAction.Disconnect)
                assertStopped(settings)
            }
            connect("Retry", settings)
            assertEquals(pid, snapshot.diagnostics.backgroundPid)
            // Exercise service-initiated teardown, the same path used by onRevoke.
            context.startService(Intent(context, TunService::class.java).setAction(TunService.ACTION_STOP_TUN))
            assertStopped(settings)
        }
    }

    @Test
    fun vpnSystemRevocationReleasesInterfaceAndPort() {
        assumeTrue("Requires an opted-in disposable emulator", Build.HARDWARE == "ranchu" &&
            InstrumentationRegistry.getArguments().getString("testVpnRevocation") == "true")
        assumeTrue("Grant VPN consent on the test emulator first", VpnService.prepare(context) == null)
        withEmptyWorkspace {
            importProfile("Revoke")
            val settings = SettingsModel(
                proxyScope = ProxyScope.VPN,
                mixedPort = freePort(),
                accessControlMode = AccessControlMode.WHITELIST,
                selectedPackages = setOf("com.android.settings"),
            )
            send(UserAction.UpdateSettings(settings))
            connect("Revoke", settings)
            val appOp = "${context.packageName} ACTIVATE_VPN"
            check("ACTIVATE_VPN: allow" in shell("appops get $appOp"))
            try {
                shell("appops set $appOp ignore")
                // Force the platform to recheck consent for the active VPN.
                assertTrue(VpnService.prepare(context) != null)
                assertStopped(settings)
                await("system revocation callback") { snapshot.noticeMessage.contains("撤销") }
            } finally {
                shell("appops set $appOp allow")
            }
        }
    }

    @Test
    fun largeNodePageSwitchesAndConcurrentObserversRecoverFreshBaselines() = withEmptyWorkspace {
        val random = kotlin.random.Random(42)
        val alphabet = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val yaml = buildString {
            appendLine("proxies:")
            repeat(1000) { i ->
                val name = buildString { repeat(112) { append(alphabet.random(random)) } }
                appendLine("  - {name: N$i-$name, type: http, server: 127.0.0.1, port: ${20000+i}}")
            }
        }
        val page = ServiceClient(context).apply { setFields(SnapshotFields.HOME) }
        val largest = java.util.concurrent.atomic.AtomicInteger()
        ServiceClient.snapshotSizeProbe = { n -> largest.updateAndGet { maxOf(it, n) } }
        try {
            page.connect()
            send(UserAction.ImportLocalProfile("LargePage", yaml))
            await("full client gets the catalog") { snapshot.proxyGroups.firstOrNull()?.nodes?.size == 1000 }
            val id = snapshot.activeProfileId.also(importedIds::add)
            await("home summary") { page.snapshot.value.activeProfileId == id }
            assertTrue(page.snapshot.value.proxyGroups.isEmpty())
            assertTrue(largest.get() > IpcPayloadCodec.PIPE_THRESHOLD)
            repeat(10) {
                page.setFields(SnapshotFields.NODES)
                page.setFields(SnapshotFields.LOGS)
            }
            page.setFields(SnapshotFields.HOME or SnapshotFields.PICKER)
            await("picker overlay") { page.snapshot.value.proxyGroups == snapshot.proxyGroups }
            page.setFields(SnapshotFields.HOME)
            await("release unused catalog") { page.snapshot.value.proxyGroups.isEmpty() }
            assertEquals(1000, snapshot.proxyGroups.single().nodes.size)
            page.setFields(SnapshotFields.LOGS)
            await("log page") { page.snapshot.value.logs == snapshot.logs && snapshot.logs.size > 1 }
            send(UserAction.ClearLogs)
            await("clear log delta") { page.snapshot.value.logs.isEmpty() && snapshot.logs.isEmpty() }
        } finally {
            page.disconnect()
            ServiceClient.snapshotSizeProbe = null
        }
    }

    @Test
    fun largeImportAndRebindingDeliverCurrentStateWithoutCacheFiles() = withEmptyWorkspace {
        val id = importProfile("Pipe", padding = 1_200_000)
        assertTrue(File(context.cacheDir, "ipc_staged").listFiles().isNullOrEmpty())
        repeat(8) { index ->
            val tile = index % 2 == 1
            val observer = ServiceClient(context, summaryOnly = tile)
            try {
                observer.connect()
                await("initial snapshot on bind $index") { observer.snapshot.value.activeProfileId == id }
                val state = observer.snapshot.value
                assertEquals(tile, state.proxyGroups.isEmpty())
                if (tile) assertTrue(state.logs.isEmpty() && state.liveTraffic5m.isEmpty())
            } finally {
                observer.disconnect()
            }
        }
        client.setObserving(false)
        send(UserAction.DeleteProfile(id))
        client.setObserving(true)
        await("resubscribe") { snapshot.profiles.isEmpty() }
    }

    @Test
    fun localForegroundLossStopsCoreAndFinalCountersSurviveReconnect() = withEmptyWorkspace {
        val settings = SettingsModel(proxyScope = ProxyScope.LOCAL_PORT, mixedPort = freePort())
        send(UserAction.UpdateSettings(settings))
        importProfile("Transfer")
        connect("Transfer", settings)
        val pid = snapshot.diagnostics.backgroundPid
        transferLoopback(settings.mixedPort)
        await("real cumulative download") { snapshot.sessionDownloadBytes >= 32768 }
        val bytes = snapshot.todayTotalBytes
        assertTrue(context.stopService(Intent(context, ProxyOnlyService::class.java)))
        assertStopped(settings)
        assertTrue(snapshot.sessionDownloadBytes >= 32768)
        connect("Transfer", settings)
        assertEquals(pid, snapshot.diagnostics.backgroundPid)
        assertTrue(snapshot.todayTotalBytes >= bytes)
        assertTrue(snapshot.sessionDownloadBytes < 32768)
        send(UserAction.Disconnect)
        assertStopped(settings)
    }

    @Test
    fun switchesBetweenLocalAndVpnWithoutRetainingOldResources() {
        assumeTrue("Grant VPN consent on the test emulator first", VpnService.prepare(context) == null)
        withEmptyWorkspace {
            val local = SettingsModel(
                proxyScope = ProxyScope.LOCAL_PORT, mixedPort = freePort(),
                accessControlMode = AccessControlMode.WHITELIST, selectedPackages = setOf("com.android.settings"),
            )
            send(UserAction.UpdateSettings(local))
            importProfile("Switch")
            connect("Switch", local)
            val pid = snapshot.diagnostics.backgroundPid
            send(UserAction.SetProxyScope(ProxyScope.VPN))
            await("transfer local to VPN") {
                snapshot.connectionState == ConnectionState.CONNECTED && snapshot.diagnostics.tunActive &&
                    isForeground(TunService::class.java) && !isForeground(ProxyOnlyService::class.java)
            }
            assertTrue(hasTunAddress())
            checkSocks(local.mixedPort)
            send(UserAction.SetProxyScope(ProxyScope.LOCAL_PORT))
            await("transfer VPN to local") {
                snapshot.connectionState == ConnectionState.CONNECTED && !snapshot.diagnostics.tunActive &&
                    isForeground(ProxyOnlyService::class.java) && !isForeground(TunService::class.java)
            }
            await("release VPN address") { !hasTunAddress() }
            assertEquals(pid, snapshot.diagnostics.backgroundPid)
            checkLoopbackHttp(local.mixedPort)
            send(UserAction.Disconnect)
            assertStopped(local)
        }
    }

    @Test
    fun vpnSurvivesScreenOffAndCountsTrafficOnWake() {
        assumeTrue("Requires an opted-in disposable emulator", Build.HARDWARE == "ranchu" &&
            InstrumentationRegistry.getArguments().getString("testScreenOff") == "true")
        assumeTrue("Grant VPN consent on the test emulator first", VpnService.prepare(context) == null)
        withEmptyWorkspace {
            val settings = SettingsModel(
                proxyScope = ProxyScope.VPN, mixedPort = freePort(),
                accessControlMode = AccessControlMode.WHITELIST, selectedPackages = setOf("com.android.settings"),
            )
            send(UserAction.UpdateSettings(settings))
            importProfile("Screen")
            connect("Screen", settings)
            val pid = snapshot.diagnostics.backgroundPid
            client.setObserving(false)
            try {
                shell("input keyevent KEYCODE_SLEEP")
                await("screen off") { shell("dumpsys power").contains("mWakefulness=Asleep") }
                assertTrue(hasTunAddress())
                assertTrue(isForeground(TunService::class.java))
                transferLoopback(settings.mixedPort)
            } finally {
                shell("input keyevent KEYCODE_WAKEUP")
                client.setObserving(true)
            }
            await("bytes after screen on") { snapshot.sessionDownloadBytes >= 32768 }
            assertEquals(pid, snapshot.diagnostics.backgroundPid)
            assertTrue(snapshot.diagnostics.tunActive)
            send(UserAction.Disconnect)
            assertStopped(settings)
        }
    }

    /** Explicit opt-in. Requires a dedicated device with Wi-Fi and mobile data available. */
    @Test
    fun networkTransitionsKeepTunnelAndRefreshResolvers() {
        val args = InstrumentationRegistry.getArguments()
        val emulator = Build.HARDWARE == "ranchu"
        assumeTrue(args.getString("testNetworkSwitch") == "true" &&
            (emulator || args.getString("physicalDevice") == "true"))
        check(VpnService.prepare(context) == null)
        val origin = args.getString("originPort")?.toInt()
        require(origin == null || (emulator && origin in 1..65535))
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val wifi = NetworkCapabilities.TRANSPORT_WIFI
        val cell = NetworkCapabilities.TRANSPORT_CELLULAR
        fun initialSwitch(key: String) = when (shell("settings get global $key").trim()) {
            "0" -> "disable"
            "1" -> "enable"
            else -> error("Unknown radio state for $key")
        }
        val initialWifi = initialSwitch("wifi_on")
        val initialData = initialSwitch("mobile_data")
        withEmptyWorkspace {
            val settings = SettingsModel(
                proxyScope = ProxyScope.VPN, mixedPort = freePort(),
                accessControlMode = AccessControlMode.WHITELIST, selectedPackages = setOf("com.android.settings"),
            )
            send(UserAction.UpdateSettings(settings))
            importProfile("Handoff")
            connect("Handoff", settings)
            val pid = snapshot.diagnostics.backgroundPid

            @Suppress("DEPRECATION")
            fun matches(transport: Int?): Boolean {
                val links = cm.allNetworks.filter { net ->
                    val caps = cm.getNetworkCapabilities(net) ?: return@filter false
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                }
                val dns = snapshot.diagnostics.physicalDns
                if (transport == null) return links.isEmpty() && dns.isEmpty()
                return links.isNotEmpty() && links.all { net ->
                    cm.getNetworkCapabilities(net)?.hasTransport(transport) == true &&
                        dns.isNotEmpty() && dns == cm.getLinkProperties(net)?.dnsServers?.mapNotNull { it.hostAddress }?.distinct()
                }
            }

            suspend fun verify(name: String, transport: Int?, change: suspend () -> Unit) {
                val start = SystemClock.elapsedRealtime()
                change()
                await(name) { matches(transport) }
                // The two emulator transports can advertise identical addresses.
                delay(600)
                await("$name settled") { matches(transport) }
                assertEquals(ConnectionState.CONNECTED, snapshot.connectionState)
                assertEquals(pid, snapshot.diagnostics.backgroundPid)
                assertTrue(snapshot.diagnostics.tunActive && hasTunAddress() && isForeground(TunService::class.java))
                checkLoopbackHttp(settings.mixedPort)
                if (transport != null && origin != null) {
                    await("$name external route") {
                        try {
                            Socket(loopback, settings.mixedPort).use { proxy ->
                                proxy.soTimeout = 3000
                                val host = "10.0.2.2:$origin"
                                val request = "GET http://$host/probe HTTP/1.1\r\nHost: $host\r\nConnection: close\r\n\r\n"
                                proxy.getOutputStream().write(request.encodeToByteArray())
                                proxy.getInputStream().bufferedReader().readLine()?.contains(" 204 ") == true
                            }
                        } catch (_: java.io.IOException) { false }
                    }
                }
                val elapsed = SystemClock.elapsedRealtime() - start
                instrumentation.sendStatus(2, Bundle().apply {
                    putString("metric", "network phase=$name ms=$elapsed pid=$pid dnsCount=${snapshot.diagnostics.physicalDns.size}")
                })
            }

            try {
                verify("wifi", wifi) { shell("svc wifi enable"); shell("svc data disable") }
                verify("mobile", cell) { shell("svc data enable"); shell("svc wifi disable") }
                verify("offline", null) { shell("svc data disable") }
                verify("recovered", cell) { shell("svc data enable") }
                verify("flap", wifi) {
                    shell("svc wifi enable")
                    delay(900)
                    shell("svc wifi disable")
                    delay(900)
                    shell("svc wifi enable")
                    shell("svc data disable")
                }
            } finally {
                try { shell("svc data $initialData") } finally { shell("svc wifi $initialWifi") }
            }
            send(UserAction.Disconnect)
            assertStopped(settings)
        }
    }

    private fun transferLoopback(port: Int) {
        ServerSocket(0, 1, loopback).use { server ->
            server.soTimeout = 8_000
            Socket(loopback, port).use { socket ->
                socket.soTimeout = 8_000
                val input = DataInputStream(socket.getInputStream())
                val output = socket.getOutputStream()
                output.write(byteArrayOf(5, 1, 0))
                assertEquals(0x0500, input.readUnsignedShort())
                val target = server.localPort
                output.write(byteArrayOf(5, 1, 0, 1, 127, 0, 0, 1, (target shr 8).toByte(), target.toByte()))
                assertEquals(0x0500, input.readUnsignedShort())
                input.readByte()
                val addressSize = when (input.readUnsignedByte()) {
                    1 -> 4
                    4 -> 16
                    3 -> input.readUnsignedByte()
                    else -> error("Invalid SOCKS address")
                }
                input.readFully(ByteArray(addressSize + 2))
                output.write(1)
                val data = ByteArray(32768) { it.toByte() }
                server.accept().use { origin ->
                    origin.soTimeout = 8_000
                    assertEquals(1, origin.getInputStream().read())
                    origin.getOutputStream().write(data)
                    val received = ByteArray(data.size)
                    input.readFully(received)
                    assertTrue(received.contentEquals(data))
                }
            }
        }
    }

    private fun withEmptyWorkspace(test: suspend () -> Unit) = runBlocking {
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        try {
            client.connect()
            await("background ready") {
                snapshot.diagnostics.backgroundPid > 0 &&
                    (snapshot.diagnostics.goHeapBytes > 0 || snapshot.diagnostics.vaultLocked)
            }
            assertTrue(snapshot.diagnostics.backgroundPid != Process.myPid())
            assumeTrue("Requires a fresh test device", snapshot.profiles.isEmpty() &&
                snapshot.connectionState == ConnectionState.DISCONNECTED && !snapshot.diagnostics.vaultLocked)
            val initial = snapshot.settings
            try {
                test()
            } finally {
                client.dispatch(UserAction.Disconnect)
                importedIds.forEach { id ->
                    if (snapshot.profiles.any { it.id == id }) client.dispatch(UserAction.DeleteProfile(id))
                }
                client.dispatch(UserAction.UpdateSettings(initial))
            }
        } finally {
            client.disconnect()
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private suspend fun importProfile(name: String, padding: Int = 0): String {
        val yaml = """
            proxies:
              - {name: Loopback, type: http, server: 127.0.0.1, port: 19888}
            proxy-groups:
              - {name: $name, type: select, proxies: [DIRECT, Loopback]}
            rules:
              - MATCH,$name
        """.trimIndent()
        val content = if (padding == 0) yaml else "# " + "x".repeat(padding) + "\n" + yaml
        send(UserAction.ImportLocalProfile(name, content))
        await("import $name") { snapshot.profiles.any { it.name == name } }
        return snapshot.profiles.single { it.name == name }.id.also(importedIds::add)
    }

    private suspend fun connect(group: String, settings: SettingsModel) {
        send(UserAction.Connect)
        awaitActive(group)
        val vpn = settings.proxyScope == ProxyScope.VPN
        await("active foreground service") {
            snapshot.diagnostics.tunActive == vpn && isForeground(
                if (vpn) TunService::class.java else ProxyOnlyService::class.java
            )
        }
        if (vpn) assertTrue(hasTunAddress())
        checkSocks(settings.mixedPort)
    }

    private fun shell(command: String): String {
        val fd = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText() }
    }

    private fun hasTunAddress(): Boolean {
        val addresses = shell("ip -o -4 addr show")
        check("127.0.0.1/" in addresses) { "Could not inspect Android network interfaces" }
        return "inet ${VpnRoutePlanner.TUN_IPV4_ADDRESS}/" in addresses
    }

    private suspend fun awaitActive(group: String) = await("active $group") {
        snapshot.connectionState == ConnectionState.CONNECTED && snapshot.activeProfile?.name == group &&
            snapshot.proxyGroups.any { it.name == group } && snapshot.currentNode?.name == "DIRECT"
    }

    @Suppress("DEPRECATION") // The platform still exposes the caller's own services.
    private fun services() = context.getSystemService(ActivityManager::class.java).getRunningServices(100)

    private fun isForeground(type: Class<*>) =
        services().any { it.service.className == type.name && it.foreground }

    private suspend fun assertStopped(settings: SettingsModel) {
        await("fully stopped") {
            snapshot.connectionState == ConnectionState.DISCONNECTED && !snapshot.diagnostics.tunActive &&
                services().none {
                    it.service.className in setOf(TunService::class.java.name, ProxyOnlyService::class.java.name)
                }
        }
        if (settings.proxyScope == ProxyScope.VPN) await("release TUN interface") { !hasTunAddress() }
        val addr = InetSocketAddress(loopback, settings.mixedPort)
        ServerSocket().use { it.bind(addr) }
        DatagramSocket(null).use { it.bind(addr) }
        assertFalse(snapshot.connectionState == ConnectionState.CONNECTED)
    }

    private fun freePort() = ServerSocket(0, 1, loopback).use { it.localPort }

    private fun checkLoopbackHttp(port: Int) {
        ServerSocket(0, 1, loopback).use { origin ->
            origin.soTimeout = 5_000
            val host = "127.0.0.1:${origin.localPort}"
            Socket(loopback, port).use { proxy ->
                proxy.soTimeout = 5_000
                val request = "GET http://$host/check HTTP/1.1\r\nHost: $host\r\nConnection: close\r\n\r\n"
                proxy.getOutputStream().write(request.encodeToByteArray())
                origin.accept().use { client ->
                    client.soTimeout = 5_000
                    val input = client.getInputStream().bufferedReader()
                    assertEquals("GET /check HTTP/1.1", input.readLine())
                    while (!input.readLine().isNullOrEmpty()) { /* drain headers */ }
                    client.getOutputStream().write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".encodeToByteArray())
                }
                assertTrue(proxy.getInputStream().bufferedReader().readLine().contains(" 204 "))
            }
        }
    }

    private fun checkSocks(port: Int) {
        Socket(loopback, port).use { socket ->
            socket.soTimeout = 5_000
            socket.getOutputStream().write(byteArrayOf(5, 1, 0))
            assertEquals(5, socket.getInputStream().read())
            assertEquals(0, socket.getInputStream().read())
        }
    }

    private suspend fun send(action: UserAction) = client.dispatch(action).getOrThrow()

    private suspend fun await(label: String, predicate: () -> Boolean) {
        val success = withTimeoutOrNull(45_000) {
            while (!predicate()) delay(150)
            true
        }
        check(success == true) {
            "$label timed out, state=${snapshot.connectionState}, TUN=${snapshot.diagnostics.tunActive}, " +
                "pid=${snapshot.diagnostics.backgroundPid}, profiles=${snapshot.profiles.size}, groups=${snapshot.proxyGroups.map { it.name }}, " +
                "error=${snapshot.errorBanner} ${snapshot.noticeMessage}"
        }
    }
}
