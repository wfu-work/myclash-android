package com.xiaoxi.myclash.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xiaoxi.myclash.common.model.ConnectionState
import com.xiaoxi.myclash.common.model.ProxyNodeModel
import com.xiaoxi.myclash.common.model.UiDensity
import com.xiaoxi.myclash.common.model.UiSnapshot
import com.xiaoxi.myclash.common.model.UserAction
import com.xiaoxi.myclash.ui.components.CountryFlagBadge
import com.xiaoxi.myclash.ui.components.FlatButtonVariant
import com.xiaoxi.myclash.ui.components.MesoCard
import com.xiaoxi.myclash.ui.components.MesoFlatButton
import com.xiaoxi.myclash.ui.components.MesoPillTab
import com.xiaoxi.myclash.ui.components.MesoSearchBox
import com.xiaoxi.myclash.ui.components.MesoSegmentedControl
import com.xiaoxi.myclash.ui.components.MesoTagChip
import com.xiaoxi.myclash.ui.components.SignalLatencyBadge
import com.xiaoxi.myclash.ui.theme.MesoTheme

@Composable
fun ProxiesScreen(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    onOpenImportSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts

    if (snapshot.proxyGroups.isEmpty()) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(dimens.screenPad),
        ) {
            MesoCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val hasProfile = snapshot.activeProfile != null
                    Text(text = if (hasProfile) "暂无可显示的策略组" else "尚未导入订阅", color = colors.ink, fontSize = fonts.h2, fontWeight = FontWeight.SemiBold)
                    if (!hasProfile) Text(text = "导入 Clash / Mihomo YAML 订阅后可浏览与并发测速节点", color = colors.muted, fontSize = fonts.small)
                    Spacer(Modifier.height(4.dp))
                    MesoFlatButton(
                        text = "+ 导入订阅",
                        variant = FlatButtonVariant.PRIMARY,
                        onClick = onOpenImportSheet,
                    )
                }
            }
        }
        return
    }

    var query by rememberSaveable { mutableStateOf("") }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var sortByDelay by rememberSaveable { mutableStateOf(false) }

    val selectedGroup = snapshot.proxyGroups.firstOrNull { it.name == snapshot.activeGroupName }
        ?: snapshot.proxyGroups.first()

    val filteredNodes = remember(selectedGroup, query, favoritesOnly, sortByDelay) {
        val q = query.trim().lowercase()
        val base = if (q.isEmpty() && !favoritesOnly) selectedGroup.nodes else selectedGroup.nodes.filter { node ->
            (!favoritesOnly || node.isFavorite) &&
                (q.isEmpty() || "${node.name} ${node.protocol} ${node.cityLabel} ${node.regionCode}".lowercase().contains(q))
        }
        if (sortByDelay) {
            base.sortedBy { if (it.delayMs > 0) it.delayMs else Int.MAX_VALUE }
        } else {
            base
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = dimens.screenPad, vertical = dimens.gap),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        // Group Selector Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (group in snapshot.proxyGroups) {
                MesoPillTab(
                    text = group.name,
                    selected = group.name == selectedGroup.name,
                    onClick = { onAction(UserAction.SetActiveGroup(group.name)) },
                )
            }
        }

        // Search & 6-Way Delay Test Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MesoSearchBox(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索地区、名称或协议",
                modifier = Modifier.weight(1f),
            )
            if (selectedGroup.isTesting) {
                MesoFlatButton(
                    text = "取消测速",
                    variant = FlatButtonVariant.TONAL,
                    onClick = { onAction(UserAction.CancelDelayTest) },
                )
            } else {
                MesoFlatButton(
                    text = "分组测速",
                    variant = FlatButtonVariant.PRIMARY,
                    onClick = { onAction(UserAction.TestGroupDelay(selectedGroup.name)) },
                )
            }
        }

        // All / Favorites & Sort Row
        val favCount = selectedGroup.nodes.count { it.isFavorite }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MesoSegmentedControl(
                options = listOf(false, true),
                selected = favoritesOnly,
                labelOf = { fav -> if (fav) "常用 $favCount" else "全部 ${selectedGroup.nodes.size}" },
                onSelect = { favoritesOnly = it },
                modifier = Modifier.width(176.dp),
            )
            MesoFlatButton(
                text = if (sortByDelay) "按延迟排序" else "默认顺序",
                variant = FlatButtonVariant.QUIET,
                small = true,
                onClick = { sortByDelay = !sortByDelay },
            )
        }

        val groupHint = when {
            selectedGroup.isTesting -> "首次限时 5 秒，超时节点自动重试一次（12 秒）"
            snapshot.connectionState == ConnectionState.DISCONNECTED ->
                "无需连接即可测速 · 超时后自动重试一次"
            selectedGroup.isManualSelector -> "手动选择出口 · 超时后自动重试一次"
            else -> "自动选路组 (${selectedGroup.type}) · 当前命中：${selectedGroup.selectedNode}"
        }
        Text(text = groupHint, color = colors.muted, fontSize = fonts.small)

        if (filteredNodes.isEmpty()) {
            MesoCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(text = "没有匹配的节点", color = colors.ink, fontSize = fonts.body, fontWeight = FontWeight.SemiBold)
                    MesoFlatButton(
                        text = "重置筛选",
                        small = true,
                        onClick = {
                            query = ""
                            favoritesOnly = false
                        },
                    )
                }
            }
        } else if (dimens.density == UiDensity.COMPACT) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(filteredNodes, key = { it.name }) { node ->
                    CompactNodeRowCard(
                        node = node,
                        selected = node.name == selectedGroup.selectedNode,
                        manualSelectable = selectedGroup.isManualSelector,
                        onSelect = { onAction(UserAction.SelectProxy(selectedGroup.name, node.name)) },
                        onToggleFavorite = { onAction(UserAction.ToggleFavoriteNode(node.name)) },
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items((filteredNodes.size + 1) / 2) { row ->
                    val start = row * 2
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (index in start until minOf(start + 2, filteredNodes.size)) {
                            val node = filteredNodes[index]
                            ComfortableNodeGridCard(
                                node = node,
                                selected = node.name == selectedGroup.selectedNode,
                                manualSelectable = selectedGroup.isManualSelector,
                                onSelect = { onAction(UserAction.SelectProxy(selectedGroup.name, node.name)) },
                                onToggleFavorite = { onAction(UserAction.ToggleFavoriteNode(node.name)) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (start + 1 == filteredNodes.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComfortableNodeGridCard(
    node: ProxyNodeModel,
    selected: Boolean,
    manualSelectable: Boolean,
    onSelect: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    MesoCard(
        modifier = modifier,
        activeHighlight = selected,
        onClick = if (manualSelectable) onSelect else null,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CountryFlagBadge(node)
            Text(
                text = node.name,
                color = colors.ink,
                fontSize = fonts.control,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (node.isFavorite) "★" else "☆",
                color = if (node.isFavorite) Color(0xFFF5A521) else colors.muted,
                fontSize = fonts.body,
                modifier = Modifier
                    .clickable(onClick = onToggleFavorite)
                    .padding(horizontal = 2.dp),
            )
        }
        Spacer(Modifier.height(7.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MesoTagChip(text = node.protocol)
            SignalLatencyBadge(delayMs = node.delayMs)
        }
    }
}

@Composable
private fun CompactNodeRowCard(
    node: ProxyNodeModel,
    selected: Boolean,
    manualSelectable: Boolean,
    onSelect: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    MesoCard(
        activeHighlight = selected,
        onClick = if (manualSelectable) onSelect else null,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CountryFlagBadge(node)
            Text(
                text = node.name,
                color = colors.ink,
                fontSize = fonts.control,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            MesoTagChip(text = node.protocol)
            SignalLatencyBadge(delayMs = node.delayMs)
            Text(
                text = if (node.isFavorite) "★" else "☆",
                color = if (node.isFavorite) Color(0xFFF5A521) else colors.muted,
                fontSize = fonts.body,
                modifier = Modifier
                    .clickable(onClick = onToggleFavorite)
                    .padding(start = 4.dp),
            )
        }
    }
}
