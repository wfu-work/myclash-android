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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.myclash.android.common.model.AccessControlMode
import com.myclash.android.common.model.ConnectionState
import com.myclash.android.common.model.ProxyScope
import com.myclash.android.common.model.RoutingMode
import com.myclash.android.common.model.SettingsModel
import com.myclash.android.common.model.ThemeMode
import com.myclash.android.common.model.TrafficChartSpan
import com.myclash.android.common.model.TrafficFormatter
import com.myclash.android.common.model.UiDensity
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.common.model.UserAction
import com.myclash.android.ui.components.FlatButtonVariant
import com.myclash.android.ui.components.MesoBrandLogo
import com.myclash.android.ui.components.MesoCard
import com.myclash.android.ui.components.MesoFlatButton
import com.myclash.android.ui.components.MesoFlatSwitch
import com.myclash.android.ui.components.MesoHairlineDivider
import com.myclash.android.ui.components.MesoSearchBox
import com.myclash.android.ui.components.MesoSegmentedControl
import com.myclash.android.ui.components.SignalLatencyBadge
import com.myclash.android.ui.navigation.SettingsSubPage
import com.myclash.android.ui.theme.MesoTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsDetailDispatcher(
    subPage: SettingsSubPage,
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    onRequestConnect: () -> Unit,
    onOpenImportSheet: () -> Unit,
    onShowToast: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (subPage) {
        SettingsSubPage.APPEARANCE -> AppearanceSettingsScreen(snapshot, onAction, modifier)
        SettingsSubPage.TYPOGRAPHY -> TypographySettingsScreen(snapshot, onAction, modifier)
        SettingsSubPage.PROXY_ROUTING -> ProxyRoutingSettingsScreen(snapshot, onAction, modifier)
        SettingsSubPage.PER_APP_PROXY -> PerAppProxySettingsScreen(snapshot, onAction, modifier)
        SettingsSubPage.PORTS_TERMINAL -> PortsTerminalSettingsScreen(snapshot, onAction, onShowToast, modifier)
        SettingsSubPage.SUBSCRIPTION_UPDATE -> SubscriptionUpdateSettingsScreen(snapshot, onAction, onOpenImportSheet, modifier)
        SettingsSubPage.TRAFFIC_ANALYTICS -> TrafficAnalyticsScreen(snapshot, modifier)
        SettingsSubPage.ACTIVE_CONNECTIONS -> ActiveConnectionsScreen(snapshot, onAction, onRequestConnect, modifier)
        SettingsSubPage.RUNTIME_LOGS -> RuntimeLogsScreen(snapshot, onAction, onShowToast, modifier)
        SettingsSubPage.CORE_DIAGNOSTICS -> CoreDiagnosticsSettingsScreen(snapshot, onAction, onShowToast, modifier)
        SettingsSubPage.ABOUT -> AboutSettingsScreen(snapshot, modifier)
    }
}

@Composable
private fun AppearanceSettingsScreen(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts
    val s = snapshot.settings
    fun update(block: SettingsModel.() -> SettingsModel) = onAction(UserAction.UpdateSettings(s.block()))

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        SectionTitle("外观模式")
        MesoCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (mode in ThemeMode.entries) {
                    val active = s.themeMode == mode
                    val shape = RoundedCornerShape(10.dp)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(shape)
                            .background(if (active) colors.tint else colors.field, shape)
                            .border(
                                BorderStroke(
                                    dimens.hairline,
                                    if (active) colors.blue.copy(alpha = 0.35f) else Color.Transparent,
                                ),
                                shape,
                            )
                            .clickable { update { copy(themeMode = mode) } }
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val thumbBg = when (mode) {
                            ThemeMode.LIGHT -> Color(0xFFFFFFFF)
                            ThemeMode.DARK -> Color(0xFF1E2127)
                            ThemeMode.SYSTEM -> Color(0xFF93C5FD)
                        }
                        Box(
                            modifier = Modifier
                                .size(width = 42.dp, height = 26.dp)
                                .background(thumbBg, RoundedCornerShape(6.dp))
                                .border(BorderStroke(0.5.dp, colors.line), RoundedCornerShape(6.dp))
                        )
                        Text(
                            text = mode.displayLabel,
                            color = if (active) colors.blueInk else colors.ink,
                            fontSize = fonts.small,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }
        }

        SectionTitle("布局与显示")
        MesoCard(padded = false) {
            SettingRowItem(
                title = "界面密度",
                caption = "紧凑模式缩小卡片与列表间距，单屏展示约 1.4 倍节点",
            ) {
                MesoSegmentedControl(
                    options = UiDensity.entries,
                    selected = s.density,
                    labelOf = { it.displayLabel },
                    onSelect = { update { copy(density = it) } },
                    modifier = Modifier.width(126.dp),
                )
            }
            MesoHairlineDivider()
            SettingRowItem(
                title = "流量图默认范围",
                caption = "概览页实时流量预览曲线的默认时间跨度",
            ) {
                MesoSegmentedControl(
                    options = TrafficChartSpan.entries,
                    selected = s.defaultTrafficSpan,
                    labelOf = { it.displayLabel },
                    onSelect = { update { copy(defaultTrafficSpan = it) } },
                    modifier = Modifier.width(136.dp),
                )
            }
            MesoHairlineDivider()
            SettingRowItem(
                title = "减少动态效果",
                caption = "暂停概览页点阵世界地图上的航线虚线动画",
            ) {
                MesoFlatSwitch(
                    checked = s.reduceMotion,
                    onCheckedChange = { update { copy(reduceMotion = it) } },
                )
            }
        }
    }
}

@Composable
private fun TypographySettingsScreen(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts
    val s = snapshot.settings

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        SectionTitle("字号缩放")
        MesoCard(padded = false) {
            SettingRowItem(
                title = "基础字号",
                caption = "范围 12–18 sp，标题、正文与辅助标注按比例实时缩放",
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MesoFlatButton(
                        text = "−",
                        small = true,
                        enabled = s.baseFontSp > 12,
                        onClick = { onAction(UserAction.UpdateSettings(s.copy(baseFontSp = (s.baseFontSp - 1).coerceAtLeast(12)))) },
                    )
                    Text(
                        text = "${s.baseFontSp} sp",
                        color = colors.ink,
                        fontSize = fonts.control,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                    MesoFlatButton(
                        text = "+",
                        small = true,
                        enabled = s.baseFontSp < 18,
                        onClick = { onAction(UserAction.UpdateSettings(s.copy(baseFontSp = (s.baseFontSp + 1).coerceAtMost(18)))) },
                    )
                }
            }
            MesoHairlineDivider()
            SettingRowItem(
                title = "恢复默认字号",
                caption = "还原为推荐的 14 sp 无衬线标准排版",
            ) {
                MesoFlatButton(
                    text = "还原 14 sp",
                    small = true,
                    enabled = s.baseFontSp != 14,
                    onClick = { onAction(UserAction.UpdateSettings(s.copy(baseFontSp = 14))) },
                )
            }
        }

        SectionTitle("实时排版预览")
        MesoCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(text = "香港 01 · IEPL 专线", color = colors.ink, fontSize = fonts.body, fontWeight = FontWeight.SemiBold)
                SignalLatencyBadge(delayMs = 28)
            }
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(text = "等宽数字 (tnum) 速率对齐", color = colors.sub, fontSize = fonts.small)
                Text(
                    text = "↓ 8.46 MB/s · ↑ 1.28 MB/s",
                    color = colors.blueInk,
                    fontSize = fonts.small,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
private fun ProxyRoutingSettingsScreen(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dimens = MesoTheme.dimens
    val s = snapshot.settings
    fun update(block: SettingsModel.() -> SettingsModel) = onAction(UserAction.UpdateSettings(s.block()))

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        SectionTitle("代理范围")
        MesoCard {
            ScopeOptionCard(
                title = "VPN 模式 (推荐)",
                description = "通过 Android VpnService 建立 sing_tun (mixed 栈, MTU 9000) 虚拟网卡接管系统流量。",
                selected = s.proxyScope == ProxyScope.VPN,
                onClick = { onAction(UserAction.SetProxyScope(ProxyScope.VPN)) },
            )
            Spacer(Modifier.height(8.dp))
            ScopeOptionCard(
                title = "本地端口模式",
                description = "免 VPN 授权，仅监听 127.0.0.1:${s.mixedPort} 混合端口，可与其它工具并存。",
                selected = s.proxyScope == ProxyScope.LOCAL_PORT,
                onClick = { onAction(UserAction.SetProxyScope(ProxyScope.LOCAL_PORT)) },
            )
        }

        SectionTitle("路由与虚拟网卡参数")
        MesoCard(padded = false) {
            SettingRowItem(
                title = "默认路由模式",
                caption = "规则分流 / 全局代理 / 全部直连",
            ) {
                MesoSegmentedControl(
                    options = RoutingMode.entries,
                    selected = s.routingMode,
                    labelOf = { it.displayLabel },
                    onSelect = { onAction(UserAction.SetRoutingMode(it)) },
                    modifier = Modifier.width(164.dp),
                )
            }
            MesoHairlineDivider()
            SettingRowItem(
                title = "绕过局域网与私有网段",
                caption = "剔除 RFC1918 私有网段并保留 172.19.0.2/32 虚拟 DNS 劫持路由",
            ) {
                MesoFlatSwitch(
                    checked = s.bypassLan,
                    onCheckedChange = { update { copy(bypassLan = it) } },
                )
            }
            MesoHairlineDivider()
            SettingRowItem(
                title = "允许 IPv6 路由",
                caption = "向虚拟网卡注入 fdfe:dcba:9876::1/126 与 IPv6 DNS 路由",
            ) {
                MesoFlatSwitch(
                    checked = s.allowIpv6,
                    onCheckedChange = { update { copy(allowIpv6 = it) } },
                )
            }
            MesoHairlineDivider()
            SettingRowItem(
                title = "附加系统 HTTP 代理",
                caption = "Android 10+ 调用 VpnService.Builder.setHttpProxy 辅助域名识别",
            ) {
                MesoFlatSwitch(
                    checked = s.appendSystemHttpProxy,
                    onCheckedChange = { update { copy(appendSystemHttpProxy = it) } },
                )
            }
        }
    }
}

@Composable
private fun PerAppProxySettingsScreen(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts
    val s = snapshot.settings

    var includeSystem by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    LifecycleStartEffect(includeSystem) {
        onAction(UserAction.RefreshInstalledApps(includeSystem))
        onStopOrDispose { }
    }

    val filteredApps = remember(snapshot.installedApps, query) {
        val q = query.trim().lowercase()
        snapshot.installedApps.filter {
            q.isEmpty() || "${it.appLabel} ${it.packageName}".lowercase().contains(q)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        MesoCard {
            MesoSegmentedControl(
                options = AccessControlMode.entries,
                selected = s.accessControlMode,
                labelOf = {
                    when (it) {
                        AccessControlMode.ALL -> "全部应用"
                        AccessControlMode.BLACKLIST -> "绕过选中"
                        AccessControlMode.WHITELIST -> "仅代理选中"
                    }
                },
                onSelect = { mode ->
                    onAction(UserAction.UpdateSettings(s.copy(accessControlMode = mode)))
                },
            )
            Spacer(Modifier.height(8.dp))
            val modeHelp = when (s.accessControlMode) {
                AccessControlMode.ALL -> "所有应用均经过 VPN 虚拟网卡（myclash 自身包名自动防回环豁免）。"
                AccessControlMode.BLACKLIST -> "黑名单模式：开启开关的应用将直连物理网络，不经过 TUN 虚拟网卡。"
                AccessControlMode.WHITELIST -> if (s.selectedPackages.isEmpty()) {
                    "请先选择至少一个应用，白名单为空时无法启动 VPN。"
                } else {
                    "白名单模式下，仅选中的应用进入 VPN，其余应用保持直连。"
                }
            }
            Text(text = modeHelp, color = colors.sub, fontSize = fonts.small)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MesoSearchBox(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索已安装应用名称或包名",
                modifier = Modifier.weight(1f),
            )
            MesoFlatButton(
                text = if (includeSystem) "隐藏系统" else "系统应用",
                variant = if (includeSystem) FlatButtonVariant.TONAL else FlatButtonVariant.NEUTRAL,
                small = true,
                onClick = { includeSystem = !includeSystem },
            )
        }

        if (filteredApps.isEmpty()) {
            MesoCard(modifier = Modifier.fillMaxWidth()) {
                Text(text = "正在加载或没有匹配的已安装应用…", color = colors.muted, fontSize = fonts.small)
            }
        } else {
            MesoCard(padded = false, modifier = Modifier.weight(1f)) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(filteredApps, key = { _, app -> app.packageName }) { idx, app ->
                        val checked = app.packageName in s.selectedPackages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .background(avatarColorFor(app.packageName), RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(text = app.appLabel.take(1).uppercase(), color = Color.White, fontSize = fonts.small, fontWeight = FontWeight.Bold)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = app.appLabel, color = colors.ink, fontSize = fonts.control, fontWeight = FontWeight.Medium)
                                Text(text = app.packageName, color = colors.muted, fontSize = fonts.micro)
                            }
                            MesoFlatSwitch(
                                checked = checked,
                                onCheckedChange = { want ->
                                    val nextSet = if (want) s.selectedPackages + app.packageName else s.selectedPackages - app.packageName
                                    onAction(UserAction.UpdateSettings(s.copy(selectedPackages = nextSet)))
                                },
                            )
                        }
                        if (idx < filteredApps.lastIndex) {
                            MesoHairlineDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PortsTerminalSettingsScreen(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    onShowToast: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts
    val s = snapshot.settings

    var portText by remember(s.mixedPort) { mutableStateOf(s.mixedPort.toString()) }
    val addr = "127.0.0.1:${s.mixedPort}"
    val exportCmd = "export http_proxy=http://$addr https_proxy=http://$addr all_proxy=socks5h://$addr"

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        SectionTitle("本地混合端口")
        val portEditable = snapshot.connectionState == ConnectionState.DISCONNECTED
        MesoCard(padded = false) {
            SettingRowItem(
                title = "HTTP / SOCKS5 混合端口",
                caption = if (portEditable) {
                    "范围 1024–65535，强制仅绑定本机回环 127.0.0.1"
                } else {
                    "连接期间端口已锁定，请先断开连接后再修改"
                },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BasicTextField(
                        value = portText,
                        onValueChange = { raw -> if (portEditable) portText = raw.filter(Char::isDigit).take(5) },
                        enabled = portEditable,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = TextStyle(
                            color = if (portEditable) colors.ink else colors.muted,
                            fontSize = fonts.control,
                            textAlign = TextAlign.Center,
                            fontFeatureSettings = "tnum",
                        ),
                        cursorBrush = SolidColor(colors.blue),
                        modifier = Modifier
                            .width(74.dp)
                            .background(colors.field, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                    MesoFlatButton(
                        text = "保存",
                        variant = FlatButtonVariant.PRIMARY,
                        small = true,
                        enabled = portEditable,
                        onClick = {
                            val parsed = portText.toIntOrNull()
                            if (parsed == null || parsed !in 1024..65535) {
                                onShowToast("端口范围需在 1024–65535 之间")
                            } else {
                                onAction(UserAction.UpdateSettings(s.copy(mixedPort = parsed)))
                                onShowToast("已保存混合端口 $parsed")
                            }
                        },
                    )
                }
            }
            MesoHairlineDivider()
            SettingRowItem(
                title = "回环监听地址",
                caption = addr,
            ) {
                MesoFlatButton(
                    text = "复制地址",
                    small = true,
                    onClick = {
                        copyToClipboard(context, "myclash_loopback", addr)
                        onShowToast("已复制 $addr")
                    },
                )
            }
        }

        SectionTitle("终端环境变量 (Termux)")
        MesoCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Shell 代理命令", color = colors.ink, fontSize = fonts.body, fontWeight = FontWeight.Medium)
                    Text(text = "在 Termux 或 ADB Shell 中粘贴，仅对当前终端生效", color = colors.muted, fontSize = fonts.small)
                }
                MesoFlatButton(
                    text = "复制命令",
                    small = true,
                    onClick = {
                        copyToClipboard(context, "myclash_termux_cmd", exportCmd)
                        onShowToast("已复制终端代理环境变量命令")
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.field, RoundedCornerShape(9.dp))
                    .padding(10.dp)
            ) {
                Text(
                    text = exportCmd,
                    color = colors.ink,
                    fontSize = fonts.small,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
private fun SubscriptionUpdateSettingsScreen(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    onOpenImportSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts
    val s = snapshot.settings
    val active = snapshot.activeProfile
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        SectionTitle("后台更新策略")
        MesoCard(padded = false) {
            SettingRowItem(
                title = "每天自动更新订阅",
                caption = "距上次刷新满 24h 后，在未连接或非计费 Wi-Fi 下自动刷新，失败退避 1 小时",
            ) {
                MesoFlatSwitch(
                    checked = s.autoUpdateDaily,
                    onCheckedChange = { onAction(UserAction.UpdateSettings(s.copy(autoUpdateDaily = it))) },
                )
            }
        }

        SectionTitle("当前激活订阅")
        if (active == null) {
            MesoCard {
                Text(text = "尚未导入任何订阅配置。", color = colors.muted, fontSize = fonts.small)
                Spacer(Modifier.height(8.dp))
                MesoFlatButton(text = "+ 导入订阅", variant = FlatButtonVariant.PRIMARY, small = true, onClick = onOpenImportSheet)
            }
        } else {
            MesoCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = active.name, color = colors.ink, fontSize = fonts.body, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (active.isRemote) "HTTPS 远程订阅" else "本地 YAML 配置",
                            color = colors.muted,
                            fontSize = fonts.small,
                        )
                    }
                    if (active.isRemote) {
                        MesoFlatButton(
                            text = "立即更新",
                            small = true,
                            onClick = { onAction(UserAction.RefreshProfile(active.id)) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                DetailKV("上次刷新", if (active.updatedAtEpochMs > 0L) fmt.format(Date(active.updatedAtEpochMs)) else "--")
                if (active.expireEpochSec > 0L) {
                    DetailKV("到期时间", SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(active.expireEpochSec * 1000L)))
                }
            }
        }
    }
}

@Composable
private fun CoreDiagnosticsSettingsScreen(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    onShowToast: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val dimens = MesoTheme.dimens
    val d = snapshot.diagnostics

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        SectionTitle("内核与进程状态")
        MesoCard {
            DetailKV("内核版本", d.coreVersion)
            DetailKV("运行架构 (ABI)", d.abi.ifBlank { "arm64-v8a" })
            DetailKV(":background 进程 PID", if (d.backgroundPid > 0) d.backgroundPid.toString() else "--")
            DetailKV("TUN 虚拟网卡", if (d.tunActive) "已建立 (sing_tun mixed, MTU ${d.tunMtu})" else "未激活")
            DetailKV("物理网络上游 DNS", d.physicalDns.joinToString(", ").ifBlank { "系统默认" })
            DetailKV("配置库安全状态", if (d.vaultLocked) "异常锁定 (防篡改保护)" else "AES-256-GCM 正常")
            DetailKV("Go 运行时堆内存", TrafficFormatter.formatBytes(d.goHeapBytes))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MesoFlatButton(
                text = "回收内核内存 (GC)",
                modifier = Modifier.weight(1f),
                onClick = {
                    onAction(UserAction.TriggerCoreGc)
                    onShowToast("已请求 Go 运行时回收空闲内存")
                },
            )
            MesoFlatButton(
                text = "复制脱敏诊断摘要",
                variant = FlatButtonVariant.TONAL,
                modifier = Modifier.weight(1f),
                onClick = {
                    val summary = buildString {
                        appendLine("myclash-android v0.1.0 diagnostics (redacted)")
                        appendLine("core=${d.coreVersion} abi=${d.abi}")
                        appendLine("state=${snapshot.connectionState} scope=${snapshot.settings.proxyScope} mode=${snapshot.settings.routingMode}")
                        appendLine("tunActive=${d.tunActive} bypassLan=${snapshot.settings.bypassLan} ipv6=${snapshot.settings.allowIpv6}")
                        appendLine("goHeap=${TrafficFormatter.formatBytes(d.goHeapBytes)} profiles=${snapshot.profiles.size}")
                    }
                    copyToClipboard(context, "myclash_diag", summary)
                    onShowToast("已复制脱敏诊断摘要（不含订阅地址与域名）")
                },
            )
        }
    }
}

@Composable
private fun AboutSettingsScreen(
    snapshot: UiSnapshot,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        MesoCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MesoBrandLogo(size = 40.dp)
                Column {
                    Text(text = "myclash for Android", color = colors.ink, fontSize = fonts.h1, fontWeight = FontWeight.Bold)
                    Text(text = "版本 v0.1.0 · Meso Mobile Design", color = colors.sub, fontSize = fonts.small)
                }
            }
            Spacer(Modifier.height(10.dp))
            MesoHairlineDivider()
            Spacer(Modifier.height(8.dp))
            DetailKV("代理内核", snapshot.diagnostics.coreVersion)
            DetailKV("加密保护", "Android Keystore + AES-256-GCM")
            DetailKV("配置安全策略", "10 字段正向白名单净化 · 零远程控制面暴露")
            DetailKV("开源许可声明", "GPL-3.0 / MIT Notice")
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        color = MesoTheme.colors.muted,
        fontSize = MesoTheme.fonts.small,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 4.dp),
    )
}

@Composable
private fun SettingRowItem(
    title: String,
    caption: String,
    trailing: @Composable () -> Unit,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, color = colors.ink, fontSize = fonts.body, fontWeight = FontWeight.Medium)
            Text(text = caption, color = colors.muted, fontSize = fonts.small)
        }
        trailing()
    }
}
