package com.myclash.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.myclash.android.common.model.ConnectionState
import com.myclash.android.common.model.ProfileSummary
import com.myclash.android.common.model.ProxyScope
import com.myclash.android.common.model.RoutingMode
import com.myclash.android.common.model.TrafficChartSpan
import com.myclash.android.common.model.TrafficFormatter
import com.myclash.android.common.model.TrafficPeriod
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.common.model.UserAction
import com.myclash.android.ui.components.CountryFlagBadge
import com.myclash.android.ui.components.FlatButtonVariant
import com.myclash.android.ui.components.MesoBrandLogo
import com.myclash.android.ui.components.MesoCard
import com.myclash.android.ui.components.MesoChevronRight
import com.myclash.android.ui.components.MesoFlatButton
import com.myclash.android.ui.components.MesoHairlineDivider
import com.myclash.android.ui.components.MesoPowerButton
import com.myclash.android.ui.components.MesoSegmentedControl
import com.myclash.android.ui.components.MesoTagChip
import com.myclash.android.ui.components.MiniLiveTrafficChart
import com.myclash.android.ui.components.SignalLatencyBadge
import com.myclash.android.ui.components.WorldAtlasCanvas
import com.myclash.android.ui.navigation.MainTab
import com.myclash.android.ui.navigation.SettingsMenuCatalog
import com.myclash.android.ui.navigation.SettingsSubPage
import com.myclash.android.ui.theme.MesoTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    onRequestConnectToggle: () -> Unit,
    onOpenSubPage: (SettingsSubPage) -> Unit,
    onSelectTab: (MainTab) -> Unit,
    onOpenQuickNodeSheet: () -> Unit,
    onOpenImportSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dimens = MesoTheme.dimens
    val activeProfile = snapshot.activeProfile

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        if (activeProfile == null) {
            WelcomeEmptyDashboard(
                snapshot = snapshot,
                onAction = onAction,
                onOpenImportSheet = onOpenImportSheet,
                onSelectSettings = { onSelectTab(MainTab.SETTINGS) },
            )
        } else {
            ConnectedReadyDashboard(
                snapshot = snapshot,
                profile = activeProfile,
                onAction = onAction,
                onRequestConnectToggle = onRequestConnectToggle,
                onOpenSubPage = onOpenSubPage,
                onSelectTab = onSelectTab,
                onOpenQuickNodeSheet = onOpenQuickNodeSheet,
            )
        }
    }
}

@Composable
private fun WelcomeEmptyDashboard(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    onOpenImportSheet: () -> Unit,
    onSelectSettings: () -> Unit,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts
    val heroShape = RoundedCornerShape(dimens.cardRadius)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(heroShape)
            .background(Brush.linearGradient(listOf(colors.heroStart, colors.heroEnd)), heroShape)
            .border(BorderStroke(dimens.hairline, colors.heroBorder), heroShape)
    ) {
        WorldAtlasCanvas(
            showFlightRoute = false,
            destLon = 114.17f,
            destLat = 22.32f,
            cityLabel = "",
            reduceMotion = snapshot.settings.reduceMotion,
            heroBgStart = colors.heroStart,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxWidth(0.74f)
                .height(176.dp),
        )
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MesoBrandLogo(size = 42.dp)
                MesoTagChip(
                    text = "Mihomo v1.19.36",
                    tintBg = colors.tint,
                    tintFg = colors.blueInk,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "导入第一份订阅",
                    color = colors.ink,
                    fontSize = fonts.metricValue,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "无内置节点或账号体系。安全导入 Clash / Mihomo YAML 配置后即可一键开启代理。",
                    color = colors.sub,
                    fontSize = fonts.control,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MesoFlatButton(
                    text = "+ 导入订阅",
                    variant = FlatButtonVariant.PRIMARY,
                    onClick = onOpenImportSheet,
                )
            }
        }
    }

    MesoCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = "默认接入范围", color = colors.ink, fontSize = fonts.h2, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.clickable(onClick = onSelectSettings),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = "更多设置", color = colors.blueInk, fontSize = fonts.secondary, fontWeight = FontWeight.Medium)
                MesoChevronRight(tint = colors.blueInk, size = 14.dp)
            }
        }
        Spacer(Modifier.height(10.dp))
        ScopeOptionCard(
            title = "VPN 模式 (推荐)",
            description = "通过 Android VpnService 虚拟网卡接管系统流量，支持分应用代理。",
            selected = snapshot.settings.proxyScope == ProxyScope.VPN,
            onClick = { onAction(UserAction.SetProxyScope(ProxyScope.VPN)) },
        )
        Spacer(Modifier.height(8.dp))
        ScopeOptionCard(
            title = "仅本地端口",
            description = "免 VPN 授权，仅在 127.0.0.1:${snapshot.settings.mixedPort} 开放 HTTP/SOCKS5 混合端口。",
            selected = snapshot.settings.proxyScope == ProxyScope.LOCAL_PORT,
            onClick = { onAction(UserAction.SetProxyScope(ProxyScope.LOCAL_PORT)) },
        )
    }
}

internal fun dashboardElapsedSeconds(connected: Boolean, sinceMs: Long, lastBucketMs: Long?): Long {
    if (!connected || sinceMs <= 0 || lastBucketMs == null || lastBucketMs < sinceMs) return 0
    return (lastBucketMs - sinceMs) / 1_000L
}

@Composable
private fun ConnectedReadyDashboard(
    snapshot: UiSnapshot,
    profile: ProfileSummary,
    onAction: (UserAction) -> Unit,
    onRequestConnectToggle: () -> Unit,
    onOpenSubPage: (SettingsSubPage) -> Unit,
    onSelectTab: (MainTab) -> Unit,
    onOpenQuickNodeSheet: () -> Unit,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts
    val isConnected = snapshot.connectionState == ConnectionState.CONNECTED
    val isConnecting = snapshot.connectionState == ConnectionState.CONNECTING
    val isDirect = snapshot.settings.routingMode == RoutingMode.DIRECT
    val node = snapshot.currentNode

    // The service already publishes a timestamped sample each visible second.
    // Use that clock so the hero and the graph render in a single composition.
    val rtBuckets = if (snapshot.settings.defaultTrafficSpan == TrafficChartSpan.SPAN_5M) {
        snapshot.liveTraffic5m
    } else {
        snapshot.trafficAnalytics[TrafficPeriod.REALTIME_60S]?.buckets.orEmpty()
    }
    val elapsedSec = dashboardElapsedSeconds(
        isConnected, snapshot.connectedSinceEpochMs, rtBuckets.lastOrNull()?.timestampMs,
    )

    // 1. Hero Card with Dot-Matrix World Atlas
    val heroShape = RoundedCornerShape(dimens.cardRadius)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(heroShape)
            .background(Brush.linearGradient(listOf(colors.heroStart, colors.heroEnd)), heroShape)
            .border(BorderStroke(dimens.hairline, colors.heroBorder), heroShape)
    ) {
        WorldAtlasCanvas(
            showFlightRoute = isConnected && !isDirect && node != null,
            destLon = node?.longitude ?: 114.17f,
            destLat = node?.latitude ?: 22.32f,
            cityLabel = node?.cityLabel.orEmpty(),
            reduceMotion = snapshot.settings.reduceMotion,
            heroBgStart = colors.heroStart,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxWidth(0.72f)
                .height(148.dp),
        )

        Column(
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 15.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                MesoPowerButton(
                    connected = isConnected,
                    connecting = isConnecting,
                    onClick = onRequestConnectToggle,
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        val statusText = when {
                            isConnecting -> "正在连接…"
                            !isConnected -> "未连接"
                            isDirect -> "直连模式"
                            else -> "已连接"
                        }
                        Text(
                            text = statusText,
                            color = colors.ink,
                            fontSize = fonts.heroState,
                            fontWeight = FontWeight.Bold,
                        )
                        Box(
                            modifier = Modifier
                                .size(7.5.dp)
                                .background(
                                    if (isConnected) colors.green else colors.muted,
                                    CircleShape,
                                )
                        )
                    }
                    val scopeLabel = if (snapshot.settings.proxyScope == ProxyScope.VPN) {
                        "VPN 虚拟网卡"
                    } else {
                        "本地 127.0.0.1:${snapshot.settings.mixedPort}"
                    }
                    Text(
                        text = "${TrafficFormatter.formatDurationHms(elapsedSec)} · $scopeLabel",
                        color = colors.sub,
                        fontSize = fonts.control,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }

            val pickerShape = RoundedCornerShape(10.dp)
            if (isDirect) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .clip(pickerShape)
                        .background(colors.card.copy(alpha = 0.86f), pickerShape)
                        .border(BorderStroke(dimens.hairline, colors.heroBorder), pickerShape)
                        .clickable { onAction(UserAction.SetRoutingMode(RoutingMode.RULE)) }
                        .padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "当前为直连模式 · 点击切回规则分流",
                        color = colors.ink,
                        fontSize = fonts.control,
                        fontWeight = FontWeight.Medium,
                    )
                    MesoChevronRight(size = 14.dp)
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .clip(pickerShape)
                        .background(colors.card.copy(alpha = 0.86f), pickerShape)
                        .border(BorderStroke(dimens.hairline, colors.heroBorder), pickerShape)
                        .clickable(onClick = onOpenQuickNodeSheet)
                        .padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CountryFlagBadge(regionCode = node?.regionCode ?: "UN")
                    Text(
                        text = node?.name ?: "选择出口节点",
                        color = colors.ink,
                        fontSize = fonts.control,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (node != null) {
                        MesoTagChip(text = node.protocol)
                        SignalLatencyBadge(delayMs = node.delayMs)
                    }
                    MesoChevronRight(size = 14.dp)
                }
            }
        }
    }

    // 2. Routing & Proxy Scope Control Card
    MesoCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = "路由模式", color = colors.ink, fontSize = fonts.control, fontWeight = FontWeight.Medium)
            MesoSegmentedControl(
                options = RoutingMode.entries,
                selected = snapshot.settings.routingMode,
                labelOf = { it.displayLabel },
                onSelect = { onAction(UserAction.SetRoutingMode(it)) },
                modifier = Modifier.fillMaxWidth(0.66f),
            )
        }
        Spacer(Modifier.height(10.dp))
        MesoHairlineDivider()
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            ScopeFlatPill(
                label = "VPN 模式",
                selected = snapshot.settings.proxyScope == ProxyScope.VPN,
                onClick = { onAction(UserAction.SetProxyScope(ProxyScope.VPN)) },
                modifier = Modifier.weight(1f),
            )
            ScopeFlatPill(
                label = "本地端口",
                selected = snapshot.settings.proxyScope == ProxyScope.LOCAL_PORT,
                onClick = { onAction(UserAction.SetProxyScope(ProxyScope.LOCAL_PORT)) },
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val hint = if (snapshot.settings.proxyScope == ProxyScope.VPN) {
                if (snapshot.settings.bypassLan) "已绕过局域网与私有地址" else "接管全部 IPv4 路由"
            } else {
                "供浏览器或 Termux 手动接入"
            }
            Text(text = hint, color = colors.muted, fontSize = fonts.small)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onOpenSubPage(SettingsSubPage.PER_APP_PROXY) }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "分应用 · ${SettingsMenuCatalog.appAccessSummary(snapshot)}",
                    color = colors.blueInk,
                    fontSize = fonts.small,
                    fontWeight = FontWeight.Medium,
                )
                MesoChevronRight(tint = colors.blueInk, size = 13.dp)
            }
        }
    }

    // 3. Clickable Live Traffic Card -> pushes TrafficAnalyticsScreen
    val (downNum, downUnit) = TrafficFormatter.splitRateParts(snapshot.liveDownloadBytesPerSec)
    val (upNum, upUnit) = TrafficFormatter.splitRateParts(snapshot.liveUploadBytesPerSec)

    MesoCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onOpenSubPage(SettingsSubPage.TRAFFIC_ANALYTICS) }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(text = "实时流量", color = colors.ink, fontSize = fonts.h2, fontWeight = FontWeight.SemiBold)
                MesoTagChip(
                    text = "统计详情 >",
                    tintBg = colors.tint,
                    tintFg = colors.blueInk,
                )
            }
            val nextSpan = if (snapshot.settings.defaultTrafficSpan == TrafficChartSpan.SPAN_60S) {
                TrafficChartSpan.SPAN_5M
            } else {
                TrafficChartSpan.SPAN_60S
            }
            Text(
                text = "最近 ${snapshot.settings.defaultTrafficSpan.displayLabel}",
                color = colors.sub,
                fontSize = fonts.small,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        onAction(UserAction.UpdateSettings(snapshot.settings.copy(defaultTrafficSpan = nextSpan)))
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpenSubPage(SettingsSubPage.TRAFFIC_ANALYTICS) },
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpeedMetricItem(label = "↓ 下载", value = downNum, unit = downUnit, accent = colors.chartDown)
            SpeedMetricItem(label = "↑ 上传", value = upNum, unit = upUnit, accent = colors.chartUp)
        }
        Spacer(Modifier.height(8.dp))
        MiniLiveTrafficChart(
            buckets = rtBuckets,
            spanLabel = snapshot.settings.defaultTrafficSpan.displayLabel,
        )
    }

    // 4. Dual Monitoring Quick Entries: Active Connections & Runtime Logs
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MesoCard(
            modifier = Modifier.weight(1f),
            onClick = { onOpenSubPage(SettingsSubPage.ACTIVE_CONNECTIONS) },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .background(colors.greenBg, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(7.dp).background(colors.greenInk, CircleShape))
                    }
                    Text(text = "活动连接", color = colors.ink, fontSize = fonts.control, fontWeight = FontWeight.SemiBold)
                }
                MesoChevronRight(size = 14.dp)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (isConnected) "${snapshot.activeConnectionCount} 条活跃" else "未连接",
                color = colors.ink,
                fontSize = fonts.h1,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Text(
                text = "按应用识别与断开会话",
                color = colors.muted,
                fontSize = fonts.small,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        MesoCard(
            modifier = Modifier.weight(1f),
            onClick = { onOpenSubPage(SettingsSubPage.RUNTIME_LOGS) },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .background(colors.amberBg, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(7.dp).background(colors.amber, CircleShape))
                    }
                    Text(text = "运行日志", color = colors.ink, fontSize = fonts.control, fontWeight = FontWeight.SemiBold)
                }
                MesoChevronRight(size = 14.dp)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "${snapshot.logCount} 条记录",
                color = colors.ink,
                fontSize = fonts.h1,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Text(
                text = snapshot.logs.lastOrNull()?.message ?: "查看内核与路由事件",
                color = colors.muted,
                fontSize = fonts.small,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    // 5. Favorite Nodes 2x2 Grid Card
    val primaryGroupName = snapshot.activeGroupName.ifBlank { snapshot.proxyGroups.firstOrNull()?.name.orEmpty() }
    val favNodes = snapshot.favoriteNodes.take(4)
    MesoCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = "常用节点", color = colors.ink, fontSize = fonts.h2, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.clickable { onSelectTab(MainTab.PROXIES) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "全部 ${profile.proxyCount} 个",
                    color = colors.blueInk,
                    fontSize = fonts.small,
                    fontWeight = FontWeight.Medium,
                )
                MesoChevronRight(tint = colors.blueInk, size = 14.dp)
            }
        }
        Spacer(Modifier.height(8.dp))
        if (favNodes.isEmpty()) {
            Text(
                text = "在节点页点亮星标，即可固定到首页单手一键切换。",
                color = colors.muted,
                fontSize = fonts.small,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (rowItems in favNodes.chunked(2)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (fav in rowItems) {
                            val selected = fav.name == node?.name && !isDirect
                            MesoCard(
                                modifier = Modifier.weight(1f),
                                activeHighlight = selected,
                                onClick = {
                                    if (primaryGroupName.isNotEmpty()) {
                                        onAction(UserAction.SelectProxy(primaryGroupName, fav.name))
                                    }
                                },
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    CountryFlagBadge(regionCode = fav.regionCode)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = fav.name,
                                            color = colors.ink,
                                            fontSize = fonts.control,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        SignalLatencyBadge(delayMs = fav.delayMs)
                                    }
                                }
                            }
                        }
                        if (rowItems.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    // 6. Active Subscription Quota Card
    MesoCard(onClick = { onSelectTab(MainTab.PROFILES) }) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = profile.name,
                    color = colors.ink,
                    fontSize = fonts.body,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val kind = if (profile.isRemote) "HTTPS 订阅" else "本地 YAML"
                Text(text = "$kind · ${profile.proxyCount} 个节点", color = colors.muted, fontSize = fonts.small)
            }
            MesoChevronRight(size = 15.dp)
        }
        if (profile.totalQuotaBytes > 0L) {
            val fraction = (profile.usedTotalBytes.toDouble() / profile.totalQuotaBytes.toDouble())
                .toFloat()
                .coerceIn(0f, 1f)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "已用 ${TrafficFormatter.formatBytes(profile.usedTotalBytes)} / ${TrafficFormatter.formatBytes(profile.totalQuotaBytes)}",
                    color = colors.sub,
                    fontSize = fonts.small,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                Text(
                    text = String.format(Locale.US, "%.1f%%", fraction * 100f),
                    color = colors.blueInk,
                    fontSize = fonts.small,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(colors.field)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(colors.chartDown, RoundedCornerShape(5.dp))
                )
            }
            if (profile.expireEpochSec > 0L) {
                Spacer(Modifier.height(6.dp))
                val expText = remember(profile.expireEpochSec) {
                    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(profile.expireEpochSec * 1000L))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(text = "到期时间", color = colors.muted, fontSize = fonts.small)
                    Text(text = expText, color = colors.sub, fontSize = fonts.small, style = TextStyle(fontFeatureSettings = "tnum"))
                }
            }
        }
    }
}

@Composable
private fun SpeedMetricItem(
    label: String,
    value: String,
    unit: String,
    accent: Color,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    Column {
        Text(text = label, color = accent, fontSize = fonts.small, fontWeight = FontWeight.Medium)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = value,
                color = colors.ink,
                fontSize = fonts.metricValue,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Text(text = unit, color = colors.sub, fontSize = fonts.small)
        }
    }
}

@Composable
internal fun ScopeFlatPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val shape = RoundedCornerShape(9.dp)
    val bg = if (selected) colors.tint else colors.field
    val fg = if (selected) colors.blueInk else colors.sub
    val borderCol = if (selected) colors.blue.copy(alpha = 0.25f) else Color.Transparent

    Box(
        modifier = modifier
            .height(35.dp)
            .clip(shape)
            .background(bg, shape)
            .border(BorderStroke(MesoTheme.dimens.hairline, borderCol), shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = MesoTheme.fonts.secondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
internal fun ScopeOptionCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    val shape = RoundedCornerShape(10.dp)
    val bg = if (selected) colors.tint else colors.field
    val borderCol = if (selected) colors.blue.copy(alpha = 0.28f) else Color.Transparent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg, shape)
            .border(BorderStroke(MesoTheme.dimens.hairline, borderCol), shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = if (selected) colors.blueInk else colors.ink,
                fontSize = fonts.control,
                fontWeight = FontWeight.SemiBold,
            )
            Text(text = description, color = colors.sub, fontSize = fonts.small)
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .background(colors.blue, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(6.dp).background(Color.White, CircleShape))
            }
        }
    }
}
