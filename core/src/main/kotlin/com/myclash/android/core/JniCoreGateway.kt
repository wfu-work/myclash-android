package com.myclash.android.core

import android.content.Context
import android.os.ParcelFileDescriptor
import com.myclash.android.common.model.UserAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class JniCoreGateway(private val appContext: Context) : CoreGateway {

    override fun setPlatformCallbacks(callbacks: TunPlatformCallbacks?) {
        NativeBridge.platformCallbacks = callbacks
    }

    override suspend fun init(workDirPath: String, rawKey32: ByteArray): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                NativeBridge.ensureLoaded()
                val dir = File(workDirPath).apply { mkdirs() }
                stageBundledGeoAssets(dir)
                val hexKey = rawKey32.joinToString("") { "%02x".format(it) }
                val err = NativeBridge.nativeInit(
                    dir.absolutePath.encodeToByteArray(),
                    hexKey.encodeToByteArray(),
                ).decodeToString()
                if (err.isNotBlank()) throw IllegalStateException(err)
            }
        }

    override suspend fun start(options: CoreStartOptions): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = try {
                    NativeBridge.ensureLoaded()
                    CoreWireCodec.encodeStartOptionsUtf8(options)
                } catch (failure: Throwable) {
                    if (options.tunEnabled && options.tunFd >= 0) ParcelFileDescriptor.adoptFd(options.tunFd).close()
                    throw failure
                }
                val err = NativeBridge.nativeStart(payload).decodeToString()
                if (err.isNotBlank()) throw IllegalStateException(err)
            }
        }

    override suspend fun stop(): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                NativeBridge.ensureLoaded()
                val err = NativeBridge.nativeStop().decodeToString()
                if (err.isNotBlank()) throw IllegalStateException(err)
            }
        }

    override suspend fun dispatch(action: UserAction): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                NativeBridge.ensureLoaded()
                val err = NativeBridge.nativeDispatchJson(CoreWireCodec.encodeActionUtf8(action)).decodeToString()
                if (err.isNotBlank()) throw IllegalStateException(err)
            }
        }

    override suspend fun readSnapshot(): CoreDecodedSnapshot =
        withContext(Dispatchers.IO) {
            NativeBridge.ensureLoaded()
            CoreWireCodec.decodeSnapshotUtf8(NativeBridge.nativeGetSnapshotJson())
        }

    override suspend fun readPulse(connections: Boolean, logs: Boolean): CorePulse =
        withContext(Dispatchers.IO) {
            NativeBridge.ensureLoaded()
            CoreWireCodec.decodePulse(NativeBridge.nativeGetPulseJson(connections, logs))
        }

    override fun runtimeStats(): RuntimeStats {
        NativeBridge.ensureLoaded()
        val values = NativeBridge.nativeRuntimeStats()
        return RuntimeStats(values[0] and 1L != 0L, values[0] and 2L != 0L, values[1], values[2])
    }

    override suspend fun download(step: DownloadStep, id: Long, source: UserAction?): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                NativeBridge.ensureLoaded()
                val bytes = CoreWireCodec.encodeDownload(step, id, source)
                val err = NativeBridge.nativeDispatchJson(bytes).decodeToString()
                if (err.isNotBlank()) throw IllegalStateException(err)
            }
        }

    override fun queryTrafficPacked(): Long {
        NativeBridge.ensureLoaded()
        return NativeBridge.nativeQueryTrafficPacked()
    }

    override fun setSuspended(suspended: Boolean) {
        NativeBridge.ensureLoaded()
        NativeBridge.nativeSuspend(suspended)
    }

    override fun notifyDnsChanged(dnsServers: List<String>) {
        NativeBridge.ensureLoaded()
        NativeBridge.nativeNotifyDnsChanged(dnsServers.joinToString(",").encodeToByteArray())
    }

    override fun forceGc() {
        NativeBridge.ensureLoaded()
        NativeBridge.nativeForceGc()
    }

    private fun stageBundledGeoAssets(workDir: File) {
        val assetNames = listOf("geoip.metadb", "GeoSite.dat", "ASN.mmdb")
        for (name in assetNames) {
            val target = File(workDir, name)
            if (target.exists() && target.length() > 0L) continue
            runCatching {
                appContext.assets.open(name).use { input ->
                    val tmp = File(workDir, "$name.tmp")
                    tmp.outputStream().use { output -> input.copyTo(output) }
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                }
            }
        }
    }
}
