package com.myclash.android.ui.navigation

import androidx.compose.ui.graphics.Color
import com.myclash.android.common.model.AccessControlMode
import com.myclash.android.common.model.ConnectionState
import com.myclash.android.common.model.ProxyScope
import com.myclash.android.common.model.ThemeMode
import com.myclash.android.common.model.TrafficFormatter
import com.myclash.android.common.model.UiSnapshot
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

enum class MainTab(val title: String) {
    DASHBOARD("概览"),
    PROXIES("节点"),
    PROFILES("订阅"),
    SETTINGS("设置"),
}

enum class SettingsSubPage(
    val title: String,
    val groupTitle: String,
    val accentHex: Long,
    val keywords: String,
) {
    APPEARANCE(
        title = "通用与外观",
        groupTitle = "偏好设置",
        accentHex = 0xFF3B82F6,
        keywords = "外观 主题 深色 浅色 跟随系统 界面密度 舒适 紧凑 流量图 减少动态效果 动画",
    ),
    TYPOGRAPHY(
        title = "字体与排版",
        groupTitle = "偏好设置",
        accentHex = 0xFF6366F1,
        keywords = "字号 字体 排版 大小 缩放 等宽 数字 sp",
    ),
    PROXY_ROUTING(
        title = "代理与路由",
        groupTitle = "网络与代理",
        accentHex = 0xFF0878F8,
        keywords = "代理范围 VPN 本地端口 路由 规则 全局 直连 绕过局域网 私有 IPv6 系统代理 HTTP",
    ),
    PER_APP_PROXY(
        title = "分应用代理",
        groupTitle = "网络与代理",
        accentHex = 0xFF0D9488,
        keywords = "分应用 包名 白名单 黑名单 绕过 应用 Chrome Telegram",
    ),
    PORTS_TERMINAL(
        title = "端口与终端",
        groupTitle = "网络与代理",
        accentHex = 0xFF475569,
        keywords = "端口 混合端口 7890 Termux 终端 命令 SOCKS5 HTTP 127.0.0.1",
    ),
    SUBSCRIPTION_UPDATE(
        title = "订阅自动更新",
        groupTitle = "网络与代理",
        accentHex = 0xFF0284C7,
        keywords = "订阅 自动更新 每天 刷新 到期",
    ),
    TRAFFIC_ANALYTICS(
        title = "流量统计详情",
        groupTitle = "监控与诊断",
        accentHex = 0xFF0878F8,
        keywords = "流量 统计 折线图 柱状图 小时 每天 排行 峰值 实时",
    ),
    ACTIVE_CONNECTIONS(
        title = "活动连接",
        groupTitle = "监控与诊断",
        accentHex = 0xFF15AB77,
        keywords = "监控 活动连接 会话 域名 流量 TCP UDP 断开 应用",
    ),
    RUNTIME_LOGS(
        title = "运行日志",
        groupTitle = "监控与诊断",
        accentHex = 0xFFD97706,
        keywords = "监控 运行日志 记录 事件 排查",
    ),
    CORE_DIAGNOSTICS(
        title = "内核与诊断",
        groupTitle = "监控与诊断",
        accentHex = 0xFF7C3AED,
        keywords = "内核 Mihomo GC 内存 诊断 恢复 息屏 省电 DNS",
    ),
    ABOUT(
        title = "关于 myclash",
        groupTitle = "支持与关于",
        accentHex = 0xFF2563EB,
        keywords = "关于 版本 许可证 GPL Keystore 架构",
    );

    val accentColor: Color get() = Color(accentHex)
}

data class NavControllerState(
    val currentTab: MainTab = MainTab.DASHBOARD,
    val activeSubPage: SettingsSubPage? = null,
    val originTab: MainTab = MainTab.SETTINGS,
) {
    fun selectTab(tab: MainTab): NavControllerState = copy(
        currentTab = tab,
        activeSubPage = null,
        originTab = tab,
    )

    fun openSubPage(subPage: SettingsSubPage): NavControllerState = copy(
        originTab = if (activeSubPage == null) currentTab else originTab,
        activeSubPage = subPage,
    )

    fun popSubPage(): NavControllerState = copy(
        currentTab = originTab,
        activeSubPage = null,
    )
}

data class SettingsMenuEntry(
    val page: SettingsSubPage,
    val summary: String,
)

object SettingsMenuCatalog {
    fun summaryFor(page: SettingsSubPage, snapshot: UiSnapshot): String {
        val s = snapshot.settings
        val connected = snapshot.connectionState == ConnectionState.CONNECTED
        return when (page) {
            SettingsSubPage.APPEARANCE -> "${s.themeMode.displayLabel} · ${s.density.displayLabel}"
            SettingsSubPage.TYPOGRAPHY -> "${s.baseFontSp} sp"
            SettingsSubPage.PROXY_ROUTING -> "${s.proxyScope.displayLabel} · ${s.routingMode.displayLabel}"
            SettingsSubPage.PER_APP_PROXY -> appAccessSummary(snapshot)
            SettingsSubPage.PORTS_TERMINAL -> "127.0.0.1:${s.mixedPort}"
            SettingsSubPage.SUBSCRIPTION_UPDATE -> if (s.autoUpdateDaily) "每天自动" else "手动更新"
            SettingsSubPage.TRAFFIC_ANALYTICS -> "今日 ${TrafficFormatter.formatBytes(snapshot.todayTotalBytes)}"
            SettingsSubPage.ACTIVE_CONNECTIONS -> if (connected) "${snapshot.activeConnectionCount} 个活跃" else "未连接"
            SettingsSubPage.RUNTIME_LOGS -> "${snapshot.logCount} 条记录"
            SettingsSubPage.CORE_DIAGNOSTICS -> if (connected) "运行中" else "已停止"
            SettingsSubPage.ABOUT -> "v0.1.0"
        }
    }

    fun appAccessSummary(snapshot: UiSnapshot): String {
        val count = snapshot.settings.selectedPackages.size
        return when (snapshot.settings.accessControlMode) {
            AccessControlMode.ALL -> "全部应用"
            AccessControlMode.BLACKLIST -> "绕过 $count 个"
            AccessControlMode.WHITELIST -> "仅代理 $count 个"
        }
    }

    fun filterEntries(query: String, snapshot: UiSnapshot = UiSnapshot()): List<SettingsMenuEntry> {
        val q = query.trim().lowercase()
        return SettingsSubPage.entries
            .map { page -> SettingsMenuEntry(page = page, summary = summaryFor(page, snapshot)) }
            .filter { entry ->
                if (q.isEmpty()) {
                    true
                } else {
                    val haystack = "${entry.page.title} ${entry.page.groupTitle} ${entry.page.keywords} ${entry.summary}"
                        .lowercase()
                    haystack.contains(q)
                }
            }
    }
}

data class PendingDeepLinkImport(
    val suggestedName: String,
    val httpsUrl: String,
    val hostDomain: String,
)

object DeepLinkGuard {
    fun parseInstallConfigUri(rawUri: String?): PendingDeepLinkImport? {
        val trimmed = rawUri?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        // Direct https:// URL check (e.g., QR code scan)
        if (trimmed.startsWith("https://", ignoreCase = true)) {
            return validateHttpsTarget(httpsUrl = trimmed, explicitName = null)
        }

        val outer = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = outer.scheme?.lowercase() ?: return null
        if (scheme != "clash" && scheme != "clashmeta") return null
        val host = outer.host?.lowercase().orEmpty()
        if (host.isNotEmpty() && host != "install-config") return null

        val rawQuery = outer.rawQuery ?: return null
        var targetUrl: String? = null
        var customName: String? = null
        for (pair in rawQuery.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val key = decodePercent(pair.substring(0, idx)).lowercase()
            val value = decodePercent(pair.substring(idx + 1))
            when (key) {
                "url" -> targetUrl = value
                "name" -> customName = value
            }
        }
        val urlCandidate = targetUrl?.trim().orEmpty()
        if (urlCandidate.isEmpty()) return null
        return validateHttpsTarget(httpsUrl = urlCandidate, explicitName = customName)
    }

    fun validateHttpsTarget(httpsUrl: String, explicitName: String?): PendingDeepLinkImport? {
        val parsed = runCatching { URI(httpsUrl.trim()) }.getOrNull() ?: return null
        if (!parsed.scheme.equals("https", ignoreCase = true)) return null
        if (parsed.rawUserInfo != null || parsed.userInfo != null) return null
        val domain = parsed.host?.takeIf { it.isNotBlank() } ?: return null
        val name = explicitName?.trim()?.takeIf { it.isNotEmpty() } ?: domain
        return PendingDeepLinkImport(
            suggestedName = name,
            httpsUrl = httpsUrl.trim(),
            hostDomain = domain,
        )
    }

    private fun decodePercent(encoded: String): String =
        runCatching { URLDecoder.decode(encoded, StandardCharsets.UTF_8.name()) }.getOrDefault(encoded)
}

object ProxyScopeSwitchGuard {
    fun requiresVpnConsent(
        targetScope: ProxyScope,
        currentlyConnected: Boolean,
        hasVpnPermission: Boolean,
    ): Boolean = targetScope == ProxyScope.VPN && currentlyConnected && !hasVpnPermission
}
