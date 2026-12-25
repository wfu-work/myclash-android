package com.myclash.android.core

object NativeBridge {
    @Volatile
    var platformCallbacks: TunPlatformCallbacks? = null

    private val loaded by lazy {
        System.loadLibrary("myclash")
        System.loadLibrary("myclash_bridge")
        true
    }

    fun ensureLoaded() {
        check(loaded)
    }

    @JvmStatic
    fun onProtectSocket(fd: Int): Boolean {
        return platformCallbacks?.protectSocket(fd) ?: false
    }

    @JvmStatic
    fun onQuerySocketUid(protocol: Int, source: String, target: String): Int {
        return platformCallbacks?.querySocketUid(protocol, source, target) ?: -1
    }

    @JvmStatic
    external fun nativeInit(workDirUtf8: ByteArray, hexKeyUtf8: ByteArray): ByteArray

    @JvmStatic
    external fun nativeStart(optionsJsonUtf8: ByteArray): ByteArray

    @JvmStatic
    external fun nativeStop(): ByteArray

    @JvmStatic
    external fun nativeDispatchJson(actionJsonUtf8: ByteArray): ByteArray

    @JvmStatic
    external fun nativeGetSnapshotJson(): ByteArray

    @JvmStatic
    external fun nativeGetPulseJson(connections: Boolean, logs: Boolean): ByteArray

    @JvmStatic
    external fun nativeRuntimeStats(): LongArray

    @JvmStatic
    external fun nativeQueryTrafficPacked(): Long

    @JvmStatic
    external fun nativeSuspend(suspended: Boolean)

    @JvmStatic
    external fun nativeNotifyDnsChanged(dnsCsvUtf8: ByteArray)

    @JvmStatic
    external fun nativeForceGc()
}
