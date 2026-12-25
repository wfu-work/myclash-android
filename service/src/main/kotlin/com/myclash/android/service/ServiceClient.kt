package com.myclash.android.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.VpnService
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.common.model.UserAction
import com.myclash.android.service.ipc.IActionResult
import com.myclash.android.service.ipc.IMyClashService
import com.myclash.android.service.ipc.ISnapshotObserver
import com.myclash.android.service.runtime.IpcPayloadCodec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ServiceClient(context: Context, private val summaryOnly: Boolean = false) {
    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _snapshot = MutableStateFlow(UiSnapshot())
    val snapshot: StateFlow<UiSnapshot> = _snapshot.asStateFlow()
    private val remoteFlow = MutableStateFlow<IMyClashService?>(null)
    private val subscription = Mutex()
    private var registered: IMyClashService? = null
    @Volatile private var bound = false
    @Volatile private var observing = true

    @Volatile private var observer: Observer? = null

    @Volatile private var fields = if (summaryOnly) 0 else SnapshotFields.FULL

    @Volatile private var generation = 0L

    @Synchronized
    fun setFields(value: Int) {
        require(!summaryOnly && value in 1..SnapshotFields.FULL)
        if (fields == value) return
        fields = value
        generation++
        reconcileSubscription()
    }

    private inner class Observer(val requested: Int, val token: Long, val recovering: Boolean) : ISnapshotObserver.Stub() {
        private var sequence = 0L

        private fun current() = observer === this && bound && observing && requested == fields && token == generation

        override fun onSnapshotGzip(snapshotGzip: ByteArray?, pipe: ParcelFileDescriptor?, size: Int) {
            if (!current()) {
                pipe?.close()
                return
            }
            runCatching {
                val payload = if (pipe == null) requireNotNull(snapshotGzip) else {
                    ParcelFileDescriptor.AutoCloseInputStream(pipe).use {
                        IpcPayloadCodec.readExact(it, size, IpcPayloadCodec.MAX_SNAPSHOT_BYTES)
                    }
                }
                snapshotSizeProbe?.invoke(payload.size)
                val packet = SnapshotCodec.decode(payload)
                val updated = packet.applyTo(_snapshot.value, sequence)
                synchronized(this@ServiceClient) {
                    if (current()) {
                        sequence = packet.sequence
                        _snapshot.value = updated
                    }
                }
            }.onFailure {
                // A dropped frame invalidates positional deltas. Request a new page baseline.
                if (current()) {
                    if (sequence == 0L && recovering) {
                        _snapshot.value = _snapshot.value.copy(errorBanner = "后台状态解码失败，请重新打开页面")
                    } else reconcileSubscription(reset = this)
                }
            }
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (!bound) return
            remoteFlow.value = IMyClashService.Stub.asInterface(service)
            reconcileSubscription()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remoteFlow.value = null
            reconcileSubscription()
        }
    }

    @Synchronized
    fun setObserving(enabled: Boolean) {
        if (observing == enabled) return
        observing = enabled
        generation++
        if (!enabled && !summaryOnly) _snapshot.value = _snapshot.value.project(SnapshotFields.BASIC)
        reconcileSubscription()
    }

    private fun reconcileSubscription(reset: Observer? = null) {
        scope.launch {
            subscription.withLock {
                val target = remoteFlow.value.takeIf { bound && observing }
                val token = generation
                val requested = fields
                val old = observer
                if (reset != null && reset !== old) return@withLock
                if (reset == null && target === registered && (target == null || old?.token == token)) return@withLock
                observer = null
                if (old != null) runCatching { registered?.unregisterObserver(old) }
                registered = null
                if (target == null) return@withLock
                val next = Observer(requested, token, recovering = reset != null)
                observer = next
                runCatching {
                    target.registerObserver(next, requested)
                    registered = target
                }.onFailure {
                    observer = null
                    runCatching { target.unregisterObserver(next) }
                    _snapshot.value = _snapshot.value.copy(errorBanner = "后台状态订阅失败，请重新打开应用")
                }
            }
        }
    }

    @Synchronized
    fun connect() {
        if (bound) return
        val intent = Intent(appContext, RemoteService::class.java)
        // A warm service can deliver its callback on the main thread before bindService returns.
        bound = true
        try {
            bound = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) {
            bound = false
            throw e
        }
    }

    @Synchronized
    fun disconnect() {
        if (!bound) return
        bound = false
        generation++
        remoteFlow.value = null
        reconcileSubscription()
        runCatching { appContext.unbindService(connection) }
    }

    suspend fun dispatch(action: UserAction): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            connect()
            val svc = remoteFlow.value
                ?: withTimeoutOrNull(3_500L) { remoteFlow.filterNotNull().first() }
                ?: error("后台服务连接超时，请稍后重试")
            val yaml = (action as? UserAction.ImportLocalProfile)?.yamlContent
                ?.takeIf { it.length > IpcPayloadCodec.PIPE_THRESHOLD }?.encodeToByteArray()
            require(yaml == null || yaml.size <= IpcPayloadCodec.MAX_YAML_BYTES) { "配置文件超过 8 MiB 上限" }
            val wireAction = if (action is UserAction.ImportLocalProfile && yaml != null) action.copy(yamlContent = "") else action
            val payload = IpcPayloadCodec.gzipEncode(json.encodeToString(wireAction))
            send(svc, payload, yaml)
        }
    }

    private suspend fun send(service: IMyClashService, payload: ByteArray, yaml: ByteArray?) {
        val response = CompletableDeferred<String>()
        val callback = object : IActionResult.Stub() {
            override fun onComplete(error: String) { response.complete(error) }
        }
        val binder = service.asBinder()
        val death = IBinder.DeathRecipient { response.complete("后台服务已断开") }
        binder.linkToDeath(death, 0)
        try {
            if (yaml == null) {
                service.dispatchActionGzip(payload, null, 0, callback)
            } else {
                val (read, write) = ParcelFileDescriptor.createPipe()
                write.use {
                    read.use { service.dispatchActionGzip(payload, it, yaml.size, callback) }
                    ParcelFileDescriptor.AutoCloseOutputStream(write).use { it.write(yaml) }
                }
            }
            val message = withTimeoutOrNull(60_000L) { response.await() } ?: error("后台操作响应超时")
            if (message.isNotBlank()) error(message)
        } finally {
            runCatching { binder.unlinkToDeath(death, 0) }
        }
    }

    companion object {
        /** Optional instrumentation hook. Never exposes content. */
        @Volatile var snapshotSizeProbe: ((Int) -> Unit)? = null

        fun prepareVpnPermission(context: Context): Intent? = VpnService.prepare(context)
    }
}
