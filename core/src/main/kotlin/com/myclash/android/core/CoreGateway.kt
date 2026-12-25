package com.myclash.android.core

import com.myclash.android.common.model.ActiveConnectionModel
import com.myclash.android.common.model.ConnectionCounter
import com.myclash.android.common.model.LogEntryModel
import com.myclash.android.common.model.ProfileSummary
import com.myclash.android.common.model.ProxyGroupModel
import com.myclash.android.common.model.RoutingMode
import com.myclash.android.common.model.UserAction
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface TunPlatformCallbacks {
    fun protectSocket(fd: Int): Boolean
    fun querySocketUid(protocol: Int, source: String, target: String): Int
}

@Serializable
data class CoreStartOptions(
    val tunEnabled: Boolean,
    val tunFd: Int = -1,
    val tunMtu: Int = 9000,
    val allowIpv6: Boolean = false,
    val mixedPort: Int = 7890,
    val mode: String = RoutingMode.RULE.wireName,
    val hostManaged: Boolean = true,
)

@Serializable
data class CoreActionWire(
    val type: String,
    val requestId: Long? = null,
    val mode: String? = null,
    val groupName: String? = null,
    val nodeName: String? = null,
    val profileId: String? = null,
    val name: String? = null,
    val url: String? = null,
    val yamlContent: String? = null,
    val connectionId: String? = null,
)

@Serializable
data class CoreDecodedSnapshot(
    @Required val running: Boolean = false,
    val tunActive: Boolean = false,
    val activeProfileId: String = "",
    val profiles: List<ProfileSummary> = emptyList(),
    val proxyGroups: List<ProxyGroupModel> = emptyList(),
    val connections: List<ActiveConnectionModel> = emptyList(),
    val logs: List<LogEntryModel> = emptyList(),
    val vaultLocked: Boolean = false,
    val errorBanner: String = "",
    val goHeapBytes: Long = 0L,
)

@Serializable
data class CoreCounter(
    override val id: String,
    override val uid: Int,
    override val startEpochMs: Long,
    override val uploadBytes: Long,
    override val downloadBytes: Long,
) : ConnectionCounter

/** Dynamic data only. A pulse can never replace a full configuration snapshot. */
@Serializable
data class CorePulse(
    val connectionCount: Int,
    val logCount: Int,
    val logs: List<LogEntryModel> = emptyList(),
    val connections: List<ActiveConnectionModel> = emptyList(),
    val counters: List<CoreCounter> = emptyList(),
    val goHeapBytes: Long,
)

data class RuntimeStats(val running: Boolean, val tunActive: Boolean, val uploaded: Long, val downloaded: Long)

enum class DownloadStep(val wire: String) {
    BEGIN("begin_download"), FETCH("fetch_download"), COMMIT("commit_download"), CANCEL("cancel_download"),
}

object CoreWireCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        // Legacy Go snapshots used null for empty slices.
        coerceInputValues = true
    }

    val encodeStartOptions: (CoreStartOptions) -> String = { json.encodeToString(it) }

    fun encodeStartOptionsUtf8(options: CoreStartOptions): ByteArray =
        json.encodeToString(options).encodeToByteArray()

    fun encodeDownload(step: DownloadStep, id: Long, source: UserAction?): ByteArray {
        val wire = CoreActionWire(type = step.wire, requestId = id)
        val request = when (source) {
            is UserAction.ImportRemoteProfile -> wire.copy(name = source.name, url = source.url)
            is UserAction.RefreshProfile -> wire.copy(profileId = source.profileId)
            null -> wire
            else -> error("非远程订阅操作")
        }
        return json.encodeToString(request).encodeToByteArray()
    }

    fun encodeActionUtf8(action: UserAction): ByteArray =
        encodeAction(action).encodeToByteArray()

    fun decodeSnapshotUtf8(utf8Bytes: ByteArray): CoreDecodedSnapshot =
        decodeSnapshot(utf8Bytes.decodeToString(throwOnInvalidSequence = true))

    fun encodeAction(action: UserAction): String {
        val wire = when (action) {
            is UserAction.SetRoutingMode -> CoreActionWire(type = "set_routing_mode", mode = action.mode.wireName)
            is UserAction.SelectProxy -> CoreActionWire(
                type = "select_proxy",
                groupName = action.groupName,
                nodeName = action.nodeName,
            )
            is UserAction.ToggleFavoriteNode -> CoreActionWire(
                type = "toggle_favorite_node",
                nodeName = action.nodeName,
            )
            is UserAction.TestGroupDelay -> CoreActionWire(
                type = "test_group_delay",
                groupName = action.groupName,
            )
            UserAction.CancelDelayTest -> CoreActionWire(type = "cancel_delay_test")
            is UserAction.ImportRemoteProfile -> CoreActionWire(
                type = "import_remote_profile",
                name = action.name,
                url = action.url,
            )
            is UserAction.ImportLocalProfile -> CoreActionWire(
                type = "import_local_profile",
                name = action.name,
                yamlContent = action.yamlContent,
            )
            is UserAction.SelectActiveProfile -> CoreActionWire(
                type = "select_active_profile",
                profileId = action.profileId,
            )
            is UserAction.RefreshProfile -> CoreActionWire(
                type = "refresh_profile",
                profileId = action.profileId,
            )
            is UserAction.DeleteProfile -> CoreActionWire(
                type = "delete_profile",
                profileId = action.profileId,
            )
            is UserAction.CloseConnection -> CoreActionWire(
                type = "close_connection",
                connectionId = action.connectionId,
            )
            UserAction.CloseAllConnections -> CoreActionWire(type = "close_all_connections")
            UserAction.ClearLogs -> CoreActionWire(type = "clear_logs")
            UserAction.ClearNotice -> CoreActionWire(type = "clear_notice")
            UserAction.TriggerCoreGc -> CoreActionWire(type = "trigger_core_gc")
            else -> CoreActionWire(type = "noop")
        }
        return json.encodeToString(wire)
    }

    fun decodePulse(bytes: ByteArray): CorePulse =
        json.decodeFromString(bytes.decodeToString(throwOnInvalidSequence = true))

    fun decodeSnapshot(rawJson: String): CoreDecodedSnapshot =
        json.decodeFromString<CoreDecodedSnapshot>(rawJson)
}

interface CoreGateway {
    fun setPlatformCallbacks(callbacks: TunPlatformCallbacks?)
    suspend fun init(workDirPath: String, rawKey32: ByteArray): Result<Unit>
    // Consumes a detached TUN descriptor even if startup fails.
    suspend fun start(options: CoreStartOptions): Result<Unit>
    suspend fun stop(): Result<Unit>
    suspend fun dispatch(action: UserAction): Result<Unit>
    suspend fun readSnapshot(): CoreDecodedSnapshot
    suspend fun readPulse(connections: Boolean, logs: Boolean): CorePulse
    fun runtimeStats(): RuntimeStats
    suspend fun download(step: DownloadStep, id: Long, source: UserAction? = null): Result<Unit>
    fun queryTrafficPacked(): Long
    fun setSuspended(suspended: Boolean)
    fun notifyDnsChanged(dnsServers: List<String>)
    fun forceGc()
}
