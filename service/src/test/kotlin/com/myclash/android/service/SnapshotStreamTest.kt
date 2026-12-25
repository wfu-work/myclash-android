package com.myclash.android.service

import com.myclash.android.common.model.ActiveConnectionModel
import com.myclash.android.common.model.LogEntryModel
import com.myclash.android.common.model.ProxyGroupModel
import com.myclash.android.common.model.ProxyNodeModel
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.service.runtime.IpcPayloadCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotStreamTest {
    private val nodes = List(1000) { ProxyNodeModel("Node-$it", "HTTP") }
    private val connections = List(200) { ActiveConnectionModel("id$it", "TCP", host = "local", rule = "DIRECT") }
    private val full = UiSnapshot(
        proxyGroups = listOf(ProxyGroupModel("Bench", "Selector", "Node-1", nodes)),
        activeConnections = connections, activeConnectionCount = connections.size,
        logCount = 2, logs = List(2) { LogEntryModel(it.toLong(), 1, "INFO", "core", "Line$it") },
    )

    @Test
    fun pageProjectionPreservesSummariesAndOverlayDoesNotLeakDetails() {
        val home = full.project(SnapshotFields.HOME)
        assertEquals(200, home.activeConnectionCount)
        assertEquals(2, home.logCount)
        assertEquals("Line1", home.logs.single().message)
        assertTrue(home.proxyGroups.isEmpty() && home.activeConnections.isEmpty())
        val overlay = full.project(SnapshotFields.HOME or SnapshotFields.PICKER)
        assertEquals(1000, overlay.proxyGroups.single().nodes.size)
        assertTrue(overlay.activeConnections.isEmpty())
        assertEquals(2, full.project(SnapshotFields.LOGS).logs.size)
        assertEquals(200, full.project(SnapshotFields.BASIC).activeConnectionCount)
    }

    @Test
    fun unchangedNodePageIsSilentAndExplicitClearsDoNotResurrectNodes() {
        val observer = SnapshotStream(SnapshotFields.NODES)
        val frames = mutableListOf<ByteArray>()
        observer.send(full, frames::add)
        repeat(30) { observer.send(full.copy(liveUploadBytesPerSec = it.toLong()), frames::add) }
        assertEquals(1, frames.size)
        val first = SnapshotCodec.decode(frames.first()).applyTo(UiSnapshot(), 0)
        val notice = full.copy(noticeMessage = "已切换")
        observer.send(notice, frames::add)
        assertTrue(frames.last().size * 5 < frames.first().size)
        val second = SnapshotCodec.decode(frames.last()).applyTo(first, 1)
        assertSame(first.proxyGroups, second.proxyGroups)
        observer.send(UiSnapshot(), frames::add)
        assertEquals(UiSnapshot(), SnapshotCodec.decode(frames.last()).applyTo(second, 2))
    }

    @Test
    fun positionalCountersRequireMatchingBaseAndFallBackOnReorderOrClosure() {
        val updated = full.copy(activeConnections = connections.mapIndexed { i, c ->
            if (i == 50) c.copy(downloadBytes = 1L shl 34) else c
        })
        val packet = SnapshotCodec.decode(SnapshotCodec.encode(SnapshotPacket.between(2, full, updated)))
        assertEquals(listOf(50L, 0L, 1L shl 34), packet.counters)
        assertTrue(packet.state.activeConnections.isEmpty())
        assertEquals(updated, packet.applyTo(full, 1))
        assertTrue(runCatching { packet.applyTo(UiSnapshot(), 0) }.isFailure)
        for (next in listOf(connections.reversed(), connections.drop(1), emptyList())) {
            val view = full.copy(activeConnections = next, activeConnectionCount = next.size)
            val change = SnapshotPacket.between(3, updated, view)
            assertEquals(next, change.state.activeConnections)
            assertEquals(view, change.applyTo(updated, 2))
        }
    }

    @Test
    fun failedDeliveryForcesANewIndependentBaseline() {
        val stream = SnapshotStream(SnapshotFields.FULL)
        stream.send(full) {}
        val next = full.copy(noticeMessage = "切换")
        assertTrue(runCatching { stream.send(next) { error("Binder failure") } }.isFailure)
        var recovered: UiSnapshot? = null
        stream.send(next) { recovered = SnapshotCodec.decode(it).applyTo(UiSnapshot(), 0) }
        assertEquals(next, recovered)
    }

    @Test
    fun pipeUsesDeclaredSizeAndRejectsPartialOrOversizedFrames() {
        val bytes = ByteArray(90_000) { it.toByte() }
        assertTrue(bytes.contentEquals(IpcPayloadCodec.readExact(bytes.inputStream(), bytes.size, bytes.size)))
        listOf(0, bytes.size - 1, bytes.size + 1, Int.MAX_VALUE).forEach {
            assertTrue(runCatching { IpcPayloadCodec.readExact(bytes.inputStream(), it, bytes.size + 1) }.isFailure)
        }
    }
}
