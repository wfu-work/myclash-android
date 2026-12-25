package com.myclash.android

import android.app.ActivityManager
import android.app.KeyguardManager
import android.os.BatteryManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock.elapsedRealtime
import android.system.Os
import android.system.OsConstants
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.myclash.android.common.model.AccessControlMode
import com.myclash.android.common.model.ConnectionState
import com.myclash.android.common.model.ProxyScope
import com.myclash.android.common.model.SettingsModel
import com.myclash.android.common.model.UserAction
import com.myclash.android.service.ServiceClient
import com.myclash.android.service.TunService
import com.myclash.android.service.vpn.VpnRoutePlanner
import com.myclash.android.ui.navigation.MainTab
import com.myclash.android.ui.navigation.SettingsSubPage
import java.io.DataInputStream
import java.io.File
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt in on an empty, unlocked test device with VPN consent. All test traffic stays on loopback. */
class RuntimeBenchmarkTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()
    private val context = inst.targetContext
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val commands = ServiceClient(context).apply { setObserving(false) }
    private lateinit var model: MainViewModel
    private val state get() = model.snapshot.value
    private val bytes = AtomicLong()
    private val messages = AtomicLong()
    private val pairs = mutableListOf<Pair<Socket, Socket>>()
    private val nodes = args.getString("nodes", "1000").toInt()
    private val count = args.getString("connections", "200").toInt()
    private val seconds = args.getString("sampleSeconds", "30").toInt()
    private val soak = args.getString("soakSeconds", "0").toInt()
    private val measureUi = args.getString("exerciseUi") == "true"
    private val emulator = Build.HARDWARE == "ranchu"
    private var pid = 0

    @Test
    fun benchmark() = runBlocking {
        assumeTrue(args.getString("benchmark") == "true" && (emulator || args.getString("physicalDevice") == "true"))
        check(!context.getSystemService(KeyguardManager::class.java).isDeviceLocked)
        check(emulator || !context.getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            "Use a dedicated test phone without a secure lock for automated sleep and wake."
        }
        check(VpnService.prepare(context) == null)
        val activity = inst.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as MainActivity
        inst.runOnMainSync { model = ViewModelProvider(activity)[MainViewModel::class.java] }
        ServiceClient.snapshotSizeProbe = { bytes.addAndGet(it.toLong()); messages.incrementAndGet() }
        try {
            await { state.diagnostics.goHeapBytes > 0 && state.diagnostics.backgroundPid > 0 }
            check(state.profiles.isEmpty() && state.connectionState == ConnectionState.DISCONNECTED)
            require(seconds > 0 && nodes in 1..40000 && count in 1..500 && soak >= 0)
            val original = state.settings
            val settings = SettingsModel(
                proxyScope = ProxyScope.VPN, mixedPort = ServerSocket(0, 1, loopback).use { it.localPort },
                accessControlMode = AccessControlMode.WHITELIST, selectedPackages = setOf("com.android.settings"),
            )
            try {
                exercise(settings, activity)
            } finally {
                pairs.forEach { (client, origin) -> client.close(); origin.close() }
                shell("input keyevent KEYCODE_WAKEUP")
                commands.dispatch(UserAction.Disconnect).getOrThrow()
                await { state.connectionState == ConnectionState.DISCONNECTED && !hasTun() }
                state.profiles.singleOrNull { it.name == "Bench" }?.let {
                    commands.dispatch(UserAction.DeleteProfile(it.id)).getOrThrow()
                }
                commands.dispatch(UserAction.UpdateSettings(original)).getOrThrow()
                val addr = InetSocketAddress(loopback, settings.mixedPort)
                ServerSocket().use { it.bind(addr) }
                DatagramSocket(null).use { it.bind(addr) }
                report("cleanup tun=false portsReleased=true")
            }
        } finally {
            ServiceClient.snapshotSizeProbe = null
            commands.disconnect()
            inst.runOnMainSync { activity.finish() }
        }
    }

    private suspend fun exercise(settings: SettingsModel, activity: MainActivity) {
        commands.dispatch(UserAction.UpdateSettings(settings)).getOrThrow()
        val yaml = fixture()
        val start = elapsedRealtime()
        commands.dispatch(UserAction.ImportLocalProfile("Bench", yaml)).getOrThrow()
        await { state.profiles.any { it.name == "Bench" } }
        val imported = elapsedRealtime()
        commands.dispatch(UserAction.Connect).getOrThrow()
        await { state.connectionState == ConnectionState.CONNECTED && state.diagnostics.tunActive }
        pid = state.diagnostics.backgroundPid
        report("start nodes=$nodes yaml=${yaml.length} importMs=${imported-start} connectMs=${elapsedRealtime()-imported} pid=$pid")
        ServerSocket(0, count, loopback).use { server ->
            server.soTimeout = 8000
            repeat(count) { openPair(settings.mixedPort, server) }
        }
        heartbeat(0)
        verifyTunnel()
        report("ready sockets=${pairs.size}")
        window("home", seconds)
        if (measureUi) window("scroll", seconds)
        if (args.getString("verifyPages") == "true") {
            check(state.proxyGroups.isEmpty() && state.activeConnections.isEmpty())
            check(state.activeConnectionCount == count && state.logs.size <= 1)
        }
        if (args.getString("uiOnly") == "true") {
            require(measureUi && soak == 0)
            check(pid == state.diagnostics.backgroundPid && state.diagnostics.tunActive)
            heartbeat(222)
            verifyTunnel()
            report("uiOnly sockets=${pairs.size} stablePid=true")
            return
        }
        val before = bytes.get()
        val switch = elapsedRealtime()
        inst.runOnMainSync { model.selectTab(MainTab.PROXIES) }
        await { state.proxyGroups.any { it.name == "Bench" && it.nodes.size >= nodes } }
        report("nodes observed=${state.proxyGroups.first { it.name == "Bench" }.nodes.size} readyMs=${elapsedRealtime()-switch} switchBytes=${bytes.get()-before}")
        if (!measureUi) window("nodes", seconds)
        showConnections()
        val ids = state.activeConnections.map { it.id }.toSet()
        check(ids.size == count)
        if (!measureUi) window("connections", seconds)
        if (args.getString("verifyPages") == "true") check(state.proxyGroups.isEmpty())
        inst.runOnMainSync { model.selectTab(MainTab.DASHBOARD) }
        delay(2000)
        val download = state.sessionDownloadBytes
        shell("input keyevent KEYCODE_HOME")
        try {
            // Wait for onStop, including launcher transitions on slower devices.
            await { activity.lifecycle.currentState == Lifecycle.State.CREATED }
            window("background", seconds * 2)
            shell("input keyevent KEYCODE_SLEEP")
            await { shell("dumpsys power").contains("mWakefulness=Asleep") }
            if (measureUi) window("idleSleep", seconds * 2)
            window("sleep", if (measureUi) seconds else seconds * 2 + 5)
            if (soak > 0) window("soak", soak)
            check(shell("dumpsys power").contains("mWakefulness=Asleep"))
        } finally {
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            shell("am start -W -n ${context.packageName}/.MainActivity")
        }
        await { state.sessionDownloadBytes > download }
        val received = state.sessionDownloadBytes
        showConnections()
        check(ids == state.activeConnections.map { it.id }.toSet())
        heartbeat(222)
        verifyTunnel()
        check(state.diagnostics.backgroundPid == pid && state.diagnostics.tunActive)
        report("wake sockets=${state.activeConnections.size} pid=$pid received=$received stableIds=true")
    }

    private suspend fun showConnections() {
        inst.runOnMainSync {
            model.selectTab(MainTab.SETTINGS)
            model.openSubPage(SettingsSubPage.ACTIVE_CONNECTIONS)
        }
        await { state.activeConnections.size == count }
    }

    private suspend fun window(name: String, duration: Int) {
        delay(2500)
        val gfx = "dumpsys gfxinfo ${context.packageName}"
        shell("$gfx reset")
        val ui = Process.myPid()
        val before = bytes.get()
        val sent = messages.get()
        val power = context.getSystemService(BatteryManager::class.java)
        val initialCharge = power.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val batteryOnly = !emulator && !power.isCharging
        val cpu = ticks(ui)
        val bg = ticks(pid)
        val start = elapsedRealtime()
        val step = when (name) {
            "soak" -> 15
            "background", "idleSleep" -> duration
            "scroll" -> 2
            else -> 5
        }
        for (second in 0 until duration step step) {
            when (name) {
                "background", "idleSleep" -> Unit
                "scroll" -> {
                    val display = context.resources.displayMetrics
                    val x = display.widthPixels / 2
                    val top = display.heightPixels * 28 / 100
                    val bottom = display.heightPixels * 76 / 100
                    if (second % 4 == 0) shell("input swipe $x $bottom $x $top 600")
                    else shell("input swipe $x $top $x $bottom 600")
                    if (second % 10 == 0) heartbeat(second)
                }
                else -> heartbeat(second)
            }
            if (name == "soak" && second % 60 == 0) {
                checkpoint(second)
            }
            delay(start + minOf(second + step, duration) * 1000L - elapsedRealtime())
        }
        val elapsed = elapsedRealtime() - start
        check(elapsed >= duration * 1000L)
        if (name == "soak") checkpoint(duration)
        val hz = Os.sysconf(OsConstants._SC_CLK_TCK)
        val metrics = "ms=$elapsed bytes=${bytes.get()-before} messages=${messages.get()-sent} " +
            "uiCpuMs=${(ticks(ui)-cpu)*1000/hz} bgCpuMs=${(ticks(pid)-bg)*1000/hz}"
        val frames = shell(gfx)
        fun frame(label: String) = frames.substringAfter("$label: ", "-1").takeWhile { it.isDigit() }.toIntOrNull() ?: -1
        val charge = power.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val used = if (batteryOnly && !power.isCharging && initialCharge > 0 && charge > 0) initialCharge - charge else null
        val rendered = frame("Total frames rendered")
        report("$name $metrics uiKb=${pss(ui)} bgKb=${pss(pid)} frames=$rendered jank=${frame("Janky frames")} " +
            "p50Ms=${frame("50th percentile")} p95Ms=${frame("95th percentile")} chargeDeltaUah=${used ?: "na"}")
        if (name == "scroll") check(rendered > 0) { "No scrolling frames recorded" }
        if (name == "background" || name == "idleSleep") check(messages.get() == sent)
        verifyTunnel()
    }

    private fun checkpoint(second: Int) {
        verifyTunnel()
        check(shell("dumpsys power").contains("mWakefulness=Asleep"))
        val memory = shell("dumpsys meminfo -a $pid")
        val refs = Regex("[.]IndirectRef\\s+(\\d+)").find(memory)?.groupValues?.get(1)
        val fds = File("/proc/$pid/fd").list()?.size
        val alarms = shell("dumpsys alarm").lineSequence().count { context.packageName in it }
        report("checkpoint second=$second pid=$pid uiKb=${pss(Process.myPid())} bgKb=${pss(pid)} " +
            "fds=$fds indirectKb=$refs alarmMatches=$alarms")
    }

    private fun ticks(id: Int): Long {
        val fields = File("/proc/$id/stat").readText().substringAfterLast(") ").split(" ")
        return fields[11].toLong() + fields[12].toLong()
    }

    private fun pss(id: Int) = Regex("TOTAL PSS:\\s+(\\d+)").find(shell("dumpsys meminfo $id"))!!.groupValues[1]

    @Suppress("DEPRECATION")
    private fun verifyTunnel() {
        check(hasTun())
        check(context.getSystemService(ActivityManager::class.java).getRunningServices(100)
            .any { it.pid == pid && it.service.className == TunService::class.java.name && it.foreground })
    }

    private fun hasTun() = "inet ${VpnRoutePlanner.TUN_IPV4_ADDRESS}/" in shell("ip -o -4 addr show")

    private suspend fun await(condition: () -> Boolean) = withTimeout(30_000L) {
        while (!condition()) delay(50)
    }

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
        inst.uiAutomation.executeShellCommand(command)
    ).bufferedReader().use { it.readText() }

    private fun report(message: String) = inst.sendStatus(2, Bundle().apply { putString("metric", message) })

    private fun fixture(): String {
        val names = List(nodes) { "Node-$it-${(it * 1640531527).toUInt().toString(16)}" }
        return buildString {
            appendLine("proxies:")
            names.forEachIndexed { i, name ->
                appendLine("  - {name: $name, type: http, server: 127.0.0.1, port: ${20000 + i}}")
            }
            appendLine("proxy-groups:")
            appendLine("  - {name: Bench, type: select, proxies: [DIRECT, ${names.joinToString()}]}")
            appendLine("rules:")
            appendLine("  - MATCH,Bench")
        }
    }

    private fun openPair(port: Int, server: ServerSocket) {
        val socket = Socket(loopback, port)
        try {
            socket.soTimeout = 8000
            val input = DataInputStream(socket.getInputStream())
            val out = socket.getOutputStream()
            out.write(byteArrayOf(5, 1, 0))
            check(input.readUnsignedShort() == 0x0500)
            val target = server.localPort
            out.write(byteArrayOf(5, 1, 0, 1, 127, 0, 0, 1, (target shr 8).toByte(), target.toByte()))
            check(input.readUnsignedShort() == 0x0500)
            input.readByte()
            val size = when (input.readUnsignedByte()) {
                1 -> 4
                4 -> 16
                3 -> input.readUnsignedByte()
                else -> error("Invalid SOCKS address")
            }
            input.readFully(ByteArray(size + 2))
            out.write(1)
            val origin = server.accept()
            pairs.add(socket to origin)
            origin.soTimeout = 8000
            check(origin.getInputStream().read() == 1)
        } catch (failure: Exception) {
            socket.close()
            throw failure
        }
    }

    private fun heartbeat(sequence: Int) {
        pairs.forEachIndexed { index, (client, origin) ->
            val byte = (index + sequence) and 255
            client.getOutputStream().write(byte)
            check(origin.getInputStream().read() == byte)
            origin.getOutputStream().write(byte)
            check(client.getInputStream().read() == byte)
        }
    }
}
