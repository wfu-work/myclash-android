package com.xiaoxi.myclash.common.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
enum class RoutingMode(val wireName: String, val displayLabel: String) {
    @SerialName("rule")
    RULE("rule", "规则"),

    @SerialName("global")
    GLOBAL("global", "全局"),

    @SerialName("direct")
    DIRECT("direct", "直连"),
}

@Serializable
enum class ProxyScope(val wireName: String, val displayLabel: String) {
    @SerialName("vpn")
    VPN("vpn", "VPN 模式"),

    @SerialName("local_port")
    LOCAL_PORT("local_port", "本地端口"),
}

@Serializable
enum class ThemeMode(val displayLabel: String) {
    @SerialName("system")
    SYSTEM("跟随系统"),

    @SerialName("light")
    LIGHT("浅色"),

    @SerialName("dark")
    DARK("深色"),
}

@Serializable
enum class UiDensity(val displayLabel: String) {
    @SerialName("comfortable")
    COMFORTABLE("舒适"),

    @SerialName("compact")
    COMPACT("紧凑"),
}

@Serializable
enum class AccessControlMode(val displayLabel: String) {
    @SerialName("all")
    ALL("代理全部应用"),

    @SerialName("blacklist")
    BLACKLIST("绕过选中应用"),

    @SerialName("whitelist")
    WHITELIST("仅代理选中应用"),
}

@Serializable
enum class TrafficPeriod(val displayLabel: String, val shortLabel: String) {
    @SerialName("realtime_60s")
    REALTIME_60S("实时 60秒", "60秒"),

    @SerialName("hours_24")
    HOURS_24("近 24 小时", "24小时"),

    @SerialName("days_7")
    DAYS_7("近 7 天", "7天"),

    @SerialName("days_30")
    DAYS_30("近 30 天", "30天"),
}

@Serializable
enum class TrafficChartSpan(val seconds: Int, val displayLabel: String) {
    @SerialName("60s")
    SPAN_60S(60, "60 秒"),

    @SerialName("5m")
    SPAN_5M(300, "5 分钟"),
}

@Serializable
enum class ConnectionState {
    @SerialName("disconnected")
    DISCONNECTED,

    @SerialName("connecting")
    CONNECTING,

    @SerialName("connected")
    CONNECTED,

    @SerialName("disconnecting")
    DISCONNECTING,
}

@Serializable
data class ProfileSummary(
    val id: String,
    val name: String,
    val url: String = "",
    val isRemote: Boolean = false,
    val updatedAtEpochMs: Long = 0L,
    val usedUploadBytes: Long = 0L,
    val usedDownloadBytes: Long = 0L,
    val totalQuotaBytes: Long = 0L,
    val expireEpochSec: Long = 0L,
    val proxyCount: Int = 0,
    val groupCount: Int = 0,
    val ruleCount: Int = 0,
    val lastError: String = "",
) {
    val usedTotalBytes: Long
        get() = (usedUploadBytes + usedDownloadBytes).coerceAtLeast(0L)
}

@Serializable
data class ProxyNodeModel(
    val name: String,
    val protocol: String,
    val regionCode: String = "UN",
    val cityLabel: String = "",
    val latitude: Float = 0f,
    val longitude: Float = 0f,
    val delayMs: Int = DELAY_UNMEASURED,
    val isFavorite: Boolean = false,
) {
    // Shared with engine/delay.go. Positive values are milliseconds.
    companion object {
        const val DELAY_RETRYING = -4
        const val DELAY_PENDING = -3
        const val DELAY_TIMED_OUT = -2
        const val DELAY_UNMEASURED = -1
        const val DELAY_FAILED = 0
    }
}

@Serializable
data class ProxyGroupModel(
    val name: String,
    val type: String,
    val selectedNode: String,
    val nodes: List<ProxyNodeModel> = emptyList(),
    val isTesting: Boolean = false,
) {
    val isManualSelector: Boolean
        get() = type.equals("Selector", ignoreCase = true) || type.equals("select", ignoreCase = true)
}

interface ConnectionCounter {
    val id: String
    val uid: Int
    val uploadBytes: Long
    val downloadBytes: Long
    val startEpochMs: Long
}

@Serializable
data class ActiveConnectionModel(
    override val id: String,
    val network: String,
    val sourceIpPort: String = "",
    val host: String,
    val destinationPort: Int = 0,
    val destinationIp: String = "",
    val rule: String,
    val chains: List<String> = emptyList(),
    override val uploadBytes: Long = 0L,
    override val downloadBytes: Long = 0L,
    override val startEpochMs: Long = 0L,
    override val uid: Int = -1,
    val packageName: String = "",
    val appLabel: String = "",
) : ConnectionCounter

@Serializable
data class LogEntryModel(
    val id: Long,
    val timestampMs: Long,
    val level: String,
    val category: String,
    val message: String,
)

@Serializable
data class TrafficBucket(
    val label: String,
    val timestampMs: Long,
    val uploadBytes: Long,
    val downloadBytes: Long,
)

@Serializable
data class AppTrafficRank(
    val packageName: String,
    val appLabel: String,
    val totalBytes: Long,
    val shareFraction: Float,
)

@Serializable
data class TrafficPeriodSnapshot(
    val period: TrafficPeriod,
    val buckets: List<TrafficBucket> = emptyList(),
    val totalUploadBytes: Long = 0L,
    val totalDownloadBytes: Long = 0L,
    val peakDownBytesPerSec: Long = 0L,
    val peakUpBytesPerSec: Long = 0L,
    val appRankings: List<AppTrafficRank> = emptyList(),
)

@Serializable
data class InstalledAppInfo(
    val packageName: String,
    val appLabel: String,
    val uid: Int,
    val isSystemApp: Boolean,
)

@Serializable
data class DiagnosticsInfo(
    val coreVersion: String = "Mihomo v1.19.36",
    val abi: String = "",
    val backgroundPid: Int = 0,
    val tunActive: Boolean = false,
    val tunMtu: Int = 9000,
    val physicalDns: List<String> = emptyList(),
    val vaultEncrypted: Boolean = true,
    val vaultLocked: Boolean = false,
    val goHeapBytes: Long = 0L,
)

@Serializable
data class SettingsModel(
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    val density: UiDensity = UiDensity.COMFORTABLE,
    val baseFontSp: Int = 14,
    val defaultTrafficSpan: TrafficChartSpan = TrafficChartSpan.SPAN_60S,
    val reduceMotion: Boolean = false,
    val proxyScope: ProxyScope = ProxyScope.VPN,
    val routingMode: RoutingMode = RoutingMode.RULE,
    val bypassLan: Boolean = true,
    val allowIpv6: Boolean = false,
    val appendSystemHttpProxy: Boolean = false,
    val accessControlMode: AccessControlMode = AccessControlMode.ALL,
    val selectedPackages: Set<String> = emptySet(),
    val mixedPort: Int = 7890,
    val autoUpdateDaily: Boolean = false,
) {
    fun normalized(): SettingsModel = copy(
        baseFontSp = baseFontSp.coerceIn(12, 18),
        mixedPort = mixedPort.coerceIn(1024, 65535),
    )
}

@Serializable
data class UiSnapshot(
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val connectedSinceEpochMs: Long = 0L,
    val activeProfileId: String = "",
    val profiles: List<ProfileSummary> = emptyList(),
    val proxyGroups: List<ProxyGroupModel> = emptyList(),
    val activeGroupName: String = "",
    val currentNode: ProxyNodeModel? = null,
    val favoriteNodes: List<ProxyNodeModel> = emptyList(),
    val liveUploadBytesPerSec: Long = 0L,
    val liveDownloadBytesPerSec: Long = 0L,
    val sessionUploadBytes: Long = 0L,
    val sessionDownloadBytes: Long = 0L,
    val todayTotalBytes: Long = 0L,
    val liveTraffic5m: List<TrafficBucket> = emptyList(),
    val trafficAnalytics: Map<TrafficPeriod, TrafficPeriodSnapshot> = emptyMap(),
    val activeConnectionCount: Int = 0,
    val logCount: Int = 0,
    val activeConnections: List<ActiveConnectionModel> = emptyList(),
    val logs: List<LogEntryModel> = emptyList(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val settings: SettingsModel = SettingsModel(),
    val diagnostics: DiagnosticsInfo = DiagnosticsInfo(),
    val noticeMessage: String = "",
    val errorBanner: String = "",
) {
    val activeProfile: ProfileSummary?
        get() = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.firstOrNull()
}

@Serializable
sealed interface UserAction {
    @Serializable
    @SerialName("connect")
    data object Connect : UserAction

    @Serializable
    @SerialName("disconnect")
    data object Disconnect : UserAction

    @Serializable
    @SerialName("toggle_connection")
    data object ToggleConnection : UserAction

    @Serializable
    @SerialName("set_routing_mode")
    data class SetRoutingMode(val mode: RoutingMode) : UserAction

    @Serializable
    @SerialName("set_proxy_scope")
    data class SetProxyScope(val scope: ProxyScope) : UserAction

    @Serializable
    @SerialName("select_proxy")
    data class SelectProxy(val groupName: String, val nodeName: String) : UserAction

    @Serializable
    @SerialName("toggle_favorite_node")
    data class ToggleFavoriteNode(val nodeName: String) : UserAction

    @Serializable
    @SerialName("set_active_group")
    data class SetActiveGroup(val groupName: String) : UserAction

    @Serializable
    @SerialName("test_group_delay")
    data class TestGroupDelay(val groupName: String) : UserAction

    @Serializable
    @SerialName("cancel_delay_test")
    data object CancelDelayTest : UserAction

    @Serializable
    @SerialName("import_remote_profile")
    data class ImportRemoteProfile(val name: String, val url: String) : UserAction

    @Serializable
    @SerialName("import_local_profile")
    data class ImportLocalProfile(val name: String, val yamlContent: String) : UserAction

    @Serializable
    @SerialName("select_active_profile")
    data class SelectActiveProfile(val profileId: String) : UserAction

    @Serializable
    @SerialName("refresh_profile")
    data class RefreshProfile(val profileId: String) : UserAction

    @Serializable
    @SerialName("delete_profile")
    data class DeleteProfile(val profileId: String) : UserAction

    @Serializable
    @SerialName("update_settings")
    data class UpdateSettings(val settings: SettingsModel) : UserAction

    @Serializable
    @SerialName("close_connection")
    data class CloseConnection(val connectionId: String) : UserAction

    @Serializable
    @SerialName("close_all_connections")
    data object CloseAllConnections : UserAction

    @Serializable
    @SerialName("clear_logs")
    data object ClearLogs : UserAction

    @Serializable
    @SerialName("clear_notice")
    data object ClearNotice : UserAction

    @Serializable
    @SerialName("trigger_core_gc")
    data object TriggerCoreGc : UserAction

    @Serializable
    @SerialName("refresh_installed_apps")
    data class RefreshInstalledApps(val includeSystem: Boolean) : UserAction
}

object TrafficFormatter {
    private const val KB = 1024.0
    private const val MB = KB * 1024.0
    private const val GB = MB * 1024.0

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= GB -> String.format(Locale.US, "%.2f GB", safe / GB)
            safe >= MB -> String.format(Locale.US, "%.2f MB", safe / MB)
            safe >= KB -> String.format(Locale.US, "%.1f KB", safe / KB)
            else -> "$safe B"
        }
    }

    fun formatRate(bytesPerSec: Long): String = "${formatBytes(bytesPerSec)}/s"

    fun splitRateParts(bytesPerSec: Long): Pair<String, String> {
        val safe = bytesPerSec.coerceAtLeast(0L)
        return when {
            safe >= GB -> String.format(Locale.US, "%.2f", safe / GB) to "GB/s"
            safe >= MB -> String.format(Locale.US, "%.2f", safe / MB) to "MB/s"
            safe >= KB -> String.format(Locale.US, "%.1f", safe / KB) to "KB/s"
            else -> safe.toString() to "B/s"
        }
    }

    fun formatDurationHms(elapsedSeconds: Long): String {
        val s = elapsedSeconds.coerceAtLeast(0L)
        val hours = s / 3600L
        val mins = (s % 3600L) / 60L
        val secs = s % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", hours, mins, secs)
    }
}
