package com.myclash.android.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.myclash.android.common.model.ActiveConnectionModel
import com.myclash.android.common.model.ConnectionState
import com.myclash.android.common.model.TrafficFormatter
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.common.model.UserAction
import com.myclash.android.ui.components.FlatButtonVariant
import com.myclash.android.ui.components.MesoCard
import com.myclash.android.ui.components.MesoFlatButton
import com.myclash.android.ui.components.MesoHairlineDivider
import com.myclash.android.ui.components.MesoPillTab
import com.myclash.android.ui.components.MesoSearchBox
import com.myclash.android.ui.components.MesoTagChip
import com.myclash.android.ui.theme.MesoTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActiveConnectionsScreen(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    onRequestConnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts

    var protoFilter by rememberSaveable { mutableStateOf("ALL") }
    var query by rememberSaveable { mutableStateOf("") }
    var selectedConn by remember { mutableStateOf<ActiveConnectionModel?>(null) }

    val isConnected = snapshot.connectionState == ConnectionState.CONNECTED

    val filtered = remember(snapshot.activeConnections, protoFilter, query) {
        val q = query.trim().lowercase()
        snapshot.activeConnections.filter { c ->
            val protoMatch = when (protoFilter) {
                "TCP" -> c.network.equals("TCP", ignoreCase = true)
                "UDP" -> c.network.equals("UDP", ignoreCase = true)
                "DIRECT" -> c.rule.contains("DIRECT", ignoreCase = true) || c.chains.any { it.equals("DIRECT", ignoreCase = true) }
                else -> true
            }
            val textMatch = q.isEmpty() ||
                "${c.host} ${c.destinationIp} ${c.appLabel} ${c.packageName} ${c.rule} ${c.chains.joinToString()}".lowercase().contains(q)
            protoMatch && textMatch
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MesoSearchBox(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索域名、应用名或命中规则",
                modifier = Modifier.weight(1f),
            )
            if (isConnected && snapshot.activeConnections.isNotEmpty()) {
                MesoFlatButton(
                    text = "全部断开",
                    variant = FlatButtonVariant.DANGER,
                    small = true,
                    onClick = { onAction(UserAction.CloseAllConnections) },
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for ((code, label) in listOf("ALL" to "全部", "TCP" to "TCP", "UDP" to "UDP", "DIRECT" to "直连")) {
                MesoPillTab(
                    text = label,
                    selected = protoFilter == code,
                    tonalSelected = true,
                    onClick = { protoFilter = code },
                )
            }
        }

        if (!isConnected) {
            MesoCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(text = "当前未连接", color = colors.ink, fontSize = fonts.body, fontWeight = FontWeight.SemiBold)
                    Text(text = "开启连接后可按 Android 归属应用查看实时网络会话", color = colors.muted, fontSize = fonts.small)
                    MesoFlatButton(text = "立即连接", variant = FlatButtonVariant.PRIMARY, small = true, onClick = onRequestConnect)
                }
            }
        } else if (filtered.isEmpty()) {
            MesoCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "暂无匹配的活动连接。",
                    color = colors.muted,
                    fontSize = fonts.small,
                )
            }
        } else {
            MesoCard(padded = false, modifier = Modifier.weight(1f)) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(filtered, key = { _, item -> item.id }) { idx, conn ->
                        val appTitle = conn.appLabel.ifBlank { conn.packageName.ifBlank { "系统会话" } }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedConn = conn }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(31.dp)
                                    .background(avatarColorFor(conn.packageName.ifBlank { appTitle }), RoundedCornerShape(9.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(text = appTitle.take(1).uppercase(), color = Color.White, fontSize = fonts.small, fontWeight = FontWeight.Bold)
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${conn.host}:${conn.destinationPort}",
                                        color = colors.ink,
                                        fontSize = fonts.control,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    MesoTagChip(text = conn.network)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    val exitNode = conn.chains.firstOrNull().orEmpty().ifBlank { conn.rule }
                                    Text(
                                        text = "$appTitle · $exitNode",
                                        color = colors.sub,
                                        fontSize = fonts.small,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "↓${TrafficFormatter.formatBytes(conn.downloadBytes)} ↑${TrafficFormatter.formatBytes(conn.uploadBytes)}",
                                        color = colors.muted,
                                        fontSize = fonts.micro,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                }
                            }
                            MesoFlatButton(
                                text = "断开",
                                variant = FlatButtonVariant.QUIET,
                                small = true,
                                onClick = { onAction(UserAction.CloseConnection(conn.id)) },
                            )
                        }
                        if (idx < filtered.lastIndex) {
                            MesoHairlineDivider()
                        }
                    }
                }
            }
        }
    }

    selectedConn?.let { detail ->
        ModalBottomSheet(
            onDismissRequest = { selectedConn = null },
            containerColor = colors.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(text = "会话链路详情", color = colors.ink, fontSize = fonts.h1, fontWeight = FontWeight.SemiBold)
                val appTitle = detail.appLabel.ifBlank { "未知应用" }
                Text(
                    text = "$appTitle (${detail.packageName.ifBlank { "N/A" }} · UID ${detail.uid})",
                    color = colors.sub,
                    fontSize = fonts.small,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                MesoCard {
                    DetailKV("目标地址", "${detail.host}:${detail.destinationPort} (${detail.network})")
                    if (detail.destinationIp.isNotBlank()) {
                        DetailKV("目标 IP", detail.destinationIp)
                    }
                    DetailKV("命中规则", detail.rule.ifBlank { "MATCH" })
                    DetailKV("出站代理链", detail.chains.asReversed().joinToString(" → ").ifBlank { "DIRECT" })
                    DetailKV(
                        "累计流量",
                        "下载 ${TrafficFormatter.formatBytes(detail.downloadBytes)} · 上传 ${TrafficFormatter.formatBytes(detail.uploadBytes)}",
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MesoFlatButton(
                        text = "关闭",
                        modifier = Modifier.weight(1f),
                        onClick = { selectedConn = null },
                    )
                    MesoFlatButton(
                        text = "断开此连接",
                        variant = FlatButtonVariant.DANGER,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onAction(UserAction.CloseConnection(detail.id))
                            selectedConn = null
                        },
                    )
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }
}

@Composable
fun RuntimeLogsScreen(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    onShowToast: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts

    var categoryFilter by rememberSaveable { mutableStateOf("all") }
    var query by rememberSaveable { mutableStateOf("") }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    val filtered = remember(snapshot.logs, categoryFilter, query) {
        val q = query.trim().lowercase()
        snapshot.logs.asReversed().filter { entry ->
            (categoryFilter == "all" || entry.category.equals(categoryFilter, ignoreCase = true)) &&
                (q.isEmpty() || "${entry.level} ${entry.category} ${entry.message}".lowercase().contains(q))
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MesoSearchBox(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索运行日志关键字",
                modifier = Modifier.weight(1f),
            )
            MesoFlatButton(
                text = "复制",
                small = true,
                onClick = {
                    val text = filtered.joinToString("\n") {
                        "${timeFmt.format(Date(it.timestampMs))} [${it.category}] ${it.message}"
                    }
                    copyToClipboard(context, "myclash_logs", text)
                    onShowToast("已复制 ${filtered.size} 条日志")
                },
            )
            MesoFlatButton(
                text = "清空",
                variant = FlatButtonVariant.QUIET,
                small = true,
                onClick = { onAction(UserAction.ClearLogs) },
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val cats = listOf(
                "all" to "全部",
                "connection" to "连接",
                "proxy" to "代理",
                "core" to "内核",
                "profile" to "订阅",
            )
            for ((code, label) in cats) {
                MesoPillTab(
                    text = label,
                    selected = categoryFilter == code,
                    tonalSelected = true,
                    onClick = { categoryFilter = code },
                )
            }
        }

        if (filtered.isEmpty()) {
            MesoCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "暂无匹配的日志记录（日志仅驻留内存，不落盘明文历史）。",
                    color = colors.muted,
                    fontSize = fonts.small,
                )
            }
        } else {
            MesoCard(padded = false, modifier = Modifier.weight(1f)) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(filtered, key = { _, item -> item.id }) { idx, log ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = timeFmt.format(Date(log.timestampMs)),
                                color = colors.muted,
                                fontSize = fonts.small,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            val label = when (log.category) {
                                "connection" -> "连接"
                                "proxy" -> "代理"
                                "profile" -> "订阅"
                                else -> "内核"
                            }
                            MesoTagChip(
                                text = label,
                                tintBg = if (log.level == "ERROR") colors.redBg else colors.tint,
                                tintFg = if (log.level == "ERROR") colors.red else colors.blueInk,
                            )
                            Text(
                                text = log.message,
                                color = colors.ink,
                                fontSize = fonts.secondary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (idx < filtered.lastIndex) {
                            MesoHairlineDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DetailKV(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, color = MesoTheme.colors.sub, fontSize = MesoTheme.fonts.small)
        Text(
            text = value,
            color = MesoTheme.colors.ink,
            fontSize = MesoTheme.fonts.small,
            fontWeight = FontWeight.Medium,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

internal fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
