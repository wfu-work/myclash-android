package com.myclash.android.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteCallbackList
import com.myclash.android.common.model.SettingsModel
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.common.model.UserAction
import com.myclash.android.common.traffic.TrafficBitPacker
import com.myclash.android.service.ipc.IActionResult
import com.myclash.android.service.ipc.IMyClashService
import com.myclash.android.service.ipc.ISnapshotObserver
import com.myclash.android.service.runtime.BackgroundHub
import com.myclash.android.service.runtime.ClashRuntimeController
import com.myclash.android.service.runtime.IpcPayloadCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

internal fun UiSnapshot.tileSummary() = UiSnapshot(
    connectionState = connectionState,
    settings = SettingsModel(proxyScope = settings.proxyScope, routingMode = settings.routingMode),
    profiles = listOfNotNull(activeProfile),
    activeProfileId = activeProfileId,
    currentNode = currentNode,
)

class RemoteService : Service() {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var controller: ClashRuntimeController
    private val observers: RemoteCallbackList<ISnapshotObserver> = object : RemoteCallbackList<ISnapshotObserver>() {
        override fun onCallbackDied(callback: ISnapshotObserver?) {
            serviceScope.launch { updateDemand() }
        }
    }

    private val binder = object : IMyClashService.Stub() {
        override fun dispatchActionGzip(actionGzip: ByteArray?, yaml: ParcelFileDescriptor?, yamlSize: Int, callback: IActionResult) {
            // Binder threads never wait for a download, the controller mutex or a pipe writer.
            serviceScope.async(Dispatchers.IO) {
                val action = decodeAction(requireNotNull(actionGzip), yaml, yamlSize)
                controller.dispatchSuspend(action).getOrThrow()
            }.invokeOnCompletion { failure ->
                runCatching { yaml?.close() }
                runCatching { callback.onComplete(failure?.message ?: if (failure == null) "" else "操作执行失败") }
            }
        }

        override fun queryTrafficPacked(): Long {
            val snap = controller.snapshotFlow.value
            return TrafficBitPacker.pack(snap.liveUploadBytesPerSec, snap.liveDownloadBytesPerSec)
        }

        override fun registerObserver(observer: ISnapshotObserver, fields: Int) = addObserver(observer, fields)

        override fun unregisterObserver(observer: ISnapshotObserver) = removeObserver(observer)
    }

    private fun decodeAction(bytes: ByteArray, pipe: ParcelFileDescriptor?, yamlSize: Int): UserAction {
        val action = json.decodeFromString<UserAction>(IpcPayloadCodec.gzipDecode(bytes))
        if (pipe == null) {
            require(yamlSize == 0) { "缺少配置数据" }
            return action
        }
        require(action is UserAction.ImportLocalProfile && action.yamlContent.isEmpty()) { "无效的导入请求" }
        val yaml = ParcelFileDescriptor.AutoCloseInputStream(pipe).use {
            IpcPayloadCodec.readYaml(it, yamlSize)
        }
        return action.copy(yamlContent = yaml.decodeToString(throwOnInvalidSequence = true))
    }

    override fun onCreate() {
        super.onCreate()
        controller = BackgroundHub.ensureInitialized(this)
        serviceScope.launch {
            controller.snapshotFlow.collect { broadcast() }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    @Synchronized
    override fun onDestroy() {
        observers.kill()
        controller.onUiObserverCountChanged(0)
        serviceScope.cancel()
        super.onDestroy()
    }

    @Synchronized
    private fun updateDemand() {
        var fields = 0
        val count = observers.beginBroadcast()
        try {
            repeat(count) { fields = fields or (observers.getBroadcastCookie(it) as SnapshotStream).fields }
        } finally {
            observers.finishBroadcast()
        }
        controller.observeFields(fields)
    }

    @Synchronized
    private fun removeObserver(observer: ISnapshotObserver) {
        if (observers.unregister(observer)) updateDemand()
    }

    // Initial and subsequent frames use the same ordered, one-way Binder channel.
    @Synchronized
    private fun addObserver(observer: ISnapshotObserver, fields: Int) {
        require(fields in 0..SnapshotFields.FULL)
        val stream = SnapshotStream(fields)
        check(observers.register(observer, stream))
        try {
            stream.send(controller.snapshotFlow.value) { deliver(observer, it) }
            updateDemand()
        } catch (error: Exception) {
            removeObserver(observer)
            throw error
        }
    }

    @Synchronized
    private fun broadcast() {
        val current = controller.snapshotFlow.value
        val count = observers.beginBroadcast()
        try {
            repeat(count) { index ->
                val stream = observers.getBroadcastCookie(index) as SnapshotStream
                val observer = observers.getBroadcastItem(index)
                runCatching { stream.send(current) { deliver(observer, it) } }
            }
        } finally {
            observers.finishBroadcast()
        }
    }

    private fun deliver(observer: ISnapshotObserver, bytes: ByteArray) {
        if (bytes.size <= IpcPayloadCodec.PIPE_THRESHOLD) {
            observer.onSnapshotGzip(bytes, null, bytes.size)
            return
        }
        // Large first frames use a pipe so a single subscription cannot exhaust Binder's buffer.
        val (read, write) = ParcelFileDescriptor.createPipe()
        try {
            read.use { observer.onSnapshotGzip(null, it, bytes.size) }
            serviceScope.launch(Dispatchers.IO) {
                runCatching { ParcelFileDescriptor.AutoCloseOutputStream(write).use { it.write(bytes) } }
            }.invokeOnCompletion { runCatching { write.close() } }
        } catch (failure: Exception) {
            write.close()
            throw failure
        }
    }
}
