package com.myclash.android.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.myclash.android.common.model.ConnectionState
import com.myclash.android.common.model.ThemeMode
import com.myclash.android.common.model.UiDensity
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.common.model.UserAction
import com.myclash.android.ui.components.CountryFlagBadge
import com.myclash.android.ui.components.FlatButtonVariant
import com.myclash.android.ui.components.MesoCard
import com.myclash.android.ui.components.MesoFlatButton
import com.myclash.android.ui.components.MesoSearchBox
import com.myclash.android.ui.components.MesoSegmentedControl
import com.myclash.android.ui.components.MesoTagChip
import com.myclash.android.ui.components.SignalLatencyBadge
import com.myclash.android.ui.navigation.DeepLinkGuard
import com.myclash.android.ui.navigation.MainTab
import com.myclash.android.ui.navigation.PendingDeepLinkImport
import com.myclash.android.ui.navigation.SettingsSubPage
import com.myclash.android.ui.theme.MesoTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickNodePickerSheet(
    snapshot: UiSnapshot,
    onSelectNode: (groupName: String, nodeName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    val group = snapshot.proxyGroups.firstOrNull { it.isManualSelector }
        ?: snapshot.proxyGroups.firstOrNull()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "快速切换节点 · ${group?.name ?: "未加载"}",
                    color = colors.ink,
                    fontSize = fonts.h1,
                    fontWeight = FontWeight.SemiBold,
                )
                MesoFlatButton(text = "关闭", variant = FlatButtonVariant.QUIET, small = true, onClick = onDismiss)
            }

            if (group == null || group.nodes.isEmpty()) {
                Text(text = "当前订阅暂无可选节点", color = colors.muted, fontSize = fonts.small)
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    items(group.nodes, key = { it.name }) { node ->
                        val active = node.name == group.selectedNode
                        MesoCard(
                            activeHighlight = active,
                            onClick = {
                                if (group.isManualSelector) {
                                    onSelectNode(group.name, node.name)
                                }
                                onDismiss()
                            },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CountryFlagBadge(regionCode = node.regionCode)
                                Text(
                                    text = node.name,
                                    color = colors.ink,
                                    fontSize = fonts.control,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                MesoTagChip(text = node.protocol)
                                SignalLatencyBadge(delayMs = node.delayMs)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportProfileSheet(
    onImportRemote: (name: String, url: String) -> Unit,
    onPickLocalYamlFile: () -> Unit,
    onStageDeepLink: (PendingDeepLinkImport) -> Unit,
    onShowToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    var modeIdx by remember { mutableIntStateOf(0) }
    var nameInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var linkInput by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Text(text = "导入订阅配置", color = colors.ink, fontSize = fonts.h1, fontWeight = FontWeight.SemiBold)

            MesoSegmentedControl(
                options = listOf(0, 1, 2),
                selected = modeIdx,
                labelOf = {
                    when (it) {
                        0 -> "HTTPS 订阅"
                        1 -> "本地 YAML"
                        else -> "深链接识别"
                    }
                },
                onSelect = { modeIdx = it },
            )

            when (modeIdx) {
                0 -> {
                    FlatTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        placeholder = "订阅名称 (可选，留空自动取域名)",
                    )
                    FlatTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        placeholder = "https://example.com/api/v1/client/subscribe?token=...",
                    )
                    Text(
                        text = "安全策略：仅允许 https:// 加密传输，禁止内嵌账号密码，最大 8 MiB，导入前自动执行 10 字段正向白名单净化。",
                        color = colors.muted,
                        fontSize = fonts.small,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MesoFlatButton(text = "取消", modifier = Modifier.weight(1f), onClick = onDismiss)
                        MesoFlatButton(
                            text = "校验并导入",
                            variant = FlatButtonVariant.PRIMARY,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val validated = DeepLinkGuard.validateHttpsTarget(urlInput, nameInput)
                                if (validated == null) {
                                    onShowToast("请输入合法的 https:// 订阅地址（不含明文账号密码）")
                                } else {
                                    onImportRemote(validated.suggestedName, validated.httpsUrl)
                                    onDismiss()
                                }
                            },
                        )
                    }
                }

                1 -> {
                    Text(
                        text = "通过系统文件选择器 (SAF) 读取本地 Clash / Mihomo .yaml 或 .yml 文件，无需授予存储读写权限。",
                        color = colors.sub,
                        fontSize = fonts.small,
                    )
                    MesoFlatButton(
                        text = "选择本地 YAML 配置文件",
                        variant = FlatButtonVariant.PRIMARY,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            onDismiss()
                            onPickLocalYamlFile()
                        },
                    )
                }

                else -> {
                    FlatTextField(
                        value = linkInput,
                        onValueChange = { linkInput = it },
                        placeholder = "粘贴 clash://install-config?url=... 或二维码内容",
                    )
                    MesoFlatButton(
                        text = "解析来源并确认",
                        variant = FlatButtonVariant.PRIMARY,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            val parsed = DeepLinkGuard.parseInstallConfigUri(linkInput)
                            if (parsed == null) {
                                onShowToast("未识别到合法的 HTTPS 订阅深链接")
                            } else {
                                onDismiss()
                                onStageDeepLink(parsed)
                            }
                        },
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
fun DeepLinkConfirmDialog(
    pending: PendingDeepLinkImport,
    onConfirm: (customName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    var editableName by remember(pending) { mutableStateOf(pending.suggestedName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = {
            Text(text = "确认导入外部订阅", color = colors.ink, fontSize = fonts.h1, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "检测到外部订阅导入请求，请核对来源域名可信后再继续：",
                    color = colors.sub,
                    fontSize = fonts.small,
                )
                MesoCard {
                    Text(text = "来源域名：${pending.hostDomain}", color = colors.blueInk, fontSize = fonts.control, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(text = pending.httpsUrl, color = colors.muted, fontSize = fonts.micro, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                FlatTextField(
                    value = editableName,
                    onValueChange = { editableName = it },
                    placeholder = "订阅显示名称",
                )
            }
        },
        confirmButton = {
            MesoFlatButton(
                text = "确认下载并导入",
                variant = FlatButtonVariant.PRIMARY,
                small = true,
                onClick = { onConfirm(editableName.ifBlank { pending.suggestedName }) },
            )
        },
        dismissButton = {
            MesoFlatButton(
                text = "取消",
                small = true,
                onClick = onDismiss,
            )
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickFindCommandSheet(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    onRequestConnectToggle: () -> Unit,
    onOpenSubPage: (SettingsSubPage) -> Unit,
    onSelectTab: (MainTab) -> Unit,
    onOpenImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    var query by remember { mutableStateOf("") }

    val isConnected = snapshot.connectionState == ConnectionState.CONNECTED
    val commands = remember(snapshot, isConnected) {
        listOf(
            (if (isConnected) "断开当前代理连接" else "立即开启代理连接") to { onRequestConnectToggle() },
            "查看流量统计详情 (折线图 / 柱状图)" to { onOpenSubPage(SettingsSubPage.TRAFFIC_ANALYTICS) },
            "查看活动连接 (${snapshot.activeConnectionCount})" to { onOpenSubPage(SettingsSubPage.ACTIVE_CONNECTIONS) },
            "查看运行日志 (${snapshot.logCount})" to { onOpenSubPage(SettingsSubPage.RUNTIME_LOGS) },
            "分应用代理设置" to { onOpenSubPage(SettingsSubPage.PER_APP_PROXY) },
            "导入新订阅配置 (HTTPS / 本地 YAML)" to { onOpenImport() },
            "切换浅色 / 深色外观" to {
                val next = if (colors.isDark) ThemeMode.LIGHT else ThemeMode.DARK
                onAction(UserAction.UpdateSettings(snapshot.settings.copy(themeMode = next)))
            },
            "切换舒适 / 紧凑界面密度" to {
                val next = if (snapshot.settings.density == UiDensity.COMPACT) UiDensity.COMFORTABLE else UiDensity.COMPACT
                onAction(UserAction.UpdateSettings(snapshot.settings.copy(density = next)))
            },
            "打开设置分组菜单" to { onSelectTab(MainTab.SETTINGS) },
        )
    }

    val activeGroup = snapshot.proxyGroups.firstOrNull { it.isManualSelector } ?: snapshot.proxyGroups.firstOrNull()
    val q = query.trim().lowercase()
    val matchedCmds = commands.filter { q.isEmpty() || it.first.lowercase().contains(q) }
    val matchedNodes = remember(q, activeGroup) {
        if (q.isEmpty()) emptyList() else activeGroup?.nodes?.filter {
            "${it.name} ${it.protocol} ${it.cityLabel}".lowercase().contains(q)
        }.orEmpty()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MesoSearchBox(
                value = query,
                onValueChange = { query = it },
                placeholder = "快速查找节点、功能页面或切换指令",
                modifier = Modifier.fillMaxWidth(),
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(matchedCmds) { (title, action) ->
                    MesoCard(
                        onClick = {
                            onDismiss()
                            action()
                        }
                    ) {
                        Text(text = title, color = colors.ink, fontSize = fonts.control, fontWeight = FontWeight.Medium)
                    }
                }
                if (activeGroup != null) {
                    items(matchedNodes, key = { it.name }) { node ->
                        MesoCard(
                            onClick = {
                                if (activeGroup.isManualSelector) {
                                    onAction(UserAction.SelectProxy(activeGroup.name, node.name))
                                }
                                onDismiss()
                            }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CountryFlagBadge(regionCode = node.regionCode)
                                Text(text = node.name, color = colors.ink, fontSize = fonts.control, modifier = Modifier.weight(1f))
                                MesoTagChip(text = node.protocol)
                                SignalLatencyBadge(delayMs = node.delayMs)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun FlatTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.field, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = colors.ink, fontSize = fonts.control),
            cursorBrush = SolidColor(colors.blue),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(text = placeholder, color = colors.muted, fontSize = fonts.control, maxLines = 1)
                }
                inner()
            },
        )
    }
}
