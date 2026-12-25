package com.myclash.android.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.myclash.android.common.model.TrafficFormatter
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.common.model.UserAction
import com.myclash.android.ui.components.FlatButtonVariant
import com.myclash.android.ui.components.MesoCard
import com.myclash.android.ui.components.MesoFlatButton
import com.myclash.android.ui.components.MesoTagChip
import com.myclash.android.ui.navigation.MainTab
import com.myclash.android.ui.theme.MesoTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProfilesScreen(
    snapshot: UiSnapshot,
    onAction: (UserAction) -> Unit,
    onOpenImportSheet: () -> Unit,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts

    if (snapshot.profiles.isEmpty()) {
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
                    Text(text = "还没有订阅配置", color = colors.ink, fontSize = fonts.h2, fontWeight = FontWeight.SemiBold)
                    Text(text = "支持 HTTPS 远程订阅、本地 YAML 文件及 clash:// 深链接导入", color = colors.muted, fontSize = fonts.small)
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

    var inspectedId by remember(snapshot.profiles, snapshot.activeProfileId) {
        mutableStateOf(snapshot.activeProfileId.ifBlank { snapshot.profiles.first().id })
    }
    val inspected = snapshot.profiles.firstOrNull { it.id == inspectedId } ?: snapshot.profiles.first()
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "我的订阅 · ${snapshot.profiles.size}",
                color = colors.ink,
                fontSize = fonts.h2,
                fontWeight = FontWeight.SemiBold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val remoteIds = snapshot.profiles.filter { it.isRemote }.map { it.id }
                if (remoteIds.isNotEmpty()) {
                    MesoFlatButton(
                        text = "全部更新",
                        small = true,
                        onClick = { remoteIds.forEach { id -> onAction(UserAction.RefreshProfile(id)) } },
                    )
                }
                MesoFlatButton(
                    text = "+ 导入",
                    variant = FlatButtonVariant.PRIMARY,
                    small = true,
                    onClick = onOpenImportSheet,
                )
            }
        }

        for (p in snapshot.profiles) {
            val isActive = p.id == snapshot.activeProfileId
            val isSelectedCard = p.id == inspected.id
            MesoCard(
                activeHighlight = isSelectedCard,
                onClick = { inspectedId = p.id },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = p.name,
                            color = colors.ink,
                            fontSize = fonts.body,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val srcDesc = if (p.isRemote) p.url.substringAfter("://").substringBefore("/") else "本地 YAML"
                        Text(text = "${p.proxyCount} 个节点 · $srcDesc", color = colors.muted, fontSize = fonts.small)
                    }
                    if (isActive) {
                        MesoTagChip(text = "当前使用", tintBg = colors.greenBg, tintFg = colors.greenInk)
                    }
                }
                if (p.totalQuotaBytes > 0L) {
                    val pct = (p.usedTotalBytes.toDouble() / p.totalQuotaBytes.toDouble()).toFloat().coerceIn(0f, 1f)
                    Spacer(Modifier.height(7.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "${TrafficFormatter.formatBytes(p.usedTotalBytes)} / ${TrafficFormatter.formatBytes(p.totalQuotaBytes)}",
                            color = colors.sub,
                            fontSize = fonts.small,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                        if (p.expireEpochSec > 0L) {
                            val exp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(p.expireEpochSec * 1000L))
                            Text(text = "到期 $exp", color = colors.muted, fontSize = fonts.small)
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.field)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(pct)
                                .fillMaxHeight()
                                .background(colors.chartDown, RoundedCornerShape(5.dp))
                        )
                    }
                }
                if (p.lastError.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(text = p.lastError, color = colors.red, fontSize = fonts.small)
                }
            }
        }

        // Detail panel for currently inspected profile
        val inspectedActive = inspected.id == snapshot.activeProfileId
        MesoCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = "「${inspected.name}」详情", color = colors.ink, fontSize = fonts.h2, fontWeight = FontWeight.SemiBold)
                MesoTagChip(
                    text = if (inspectedActive) "运行配置" else "备用",
                    tintBg = if (inspectedActive) colors.greenBg else colors.field,
                    tintFg = if (inspectedActive) colors.greenInk else colors.sub,
                )
            }
            Spacer(Modifier.height(8.dp))
            ProfileMetaRow(label = "安全存储", value = "Android Keystore · AES-256-GCM")
            ProfileMetaRow(
                label = "最近刷新",
                value = if (inspected.updatedAtEpochMs > 0L) dateFmt.format(Date(inspected.updatedAtEpochMs)) else "--",
            )
            ProfileMetaRow(
                label = "策略与规则",
                value = "${inspected.groupCount} 个策略组 · ${inspected.ruleCount} 条规则",
            )
            if (inspected.totalQuotaBytes > 0L) {
                val remain = (inspected.totalQuotaBytes - inspected.usedTotalBytes).coerceAtLeast(0L)
                ProfileMetaRow(label = "剩余配额", value = TrafficFormatter.formatBytes(remain))
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (inspectedActive) {
                    MesoFlatButton(
                        text = "查看节点",
                        variant = FlatButtonVariant.PRIMARY,
                        small = true,
                        onClick = { onSelectTab(MainTab.PROXIES) },
                    )
                } else {
                    MesoFlatButton(
                        text = "启用此订阅",
                        variant = FlatButtonVariant.PRIMARY,
                        small = true,
                        onClick = { onAction(UserAction.SelectActiveProfile(inspected.id)) },
                    )
                }
                if (inspected.isRemote) {
                    MesoFlatButton(
                        text = "更新",
                        small = true,
                        onClick = { onAction(UserAction.RefreshProfile(inspected.id)) },
                    )
                }
                Spacer(Modifier.weight(1f))
                MesoFlatButton(
                    text = "移除",
                    variant = FlatButtonVariant.DANGER,
                    small = true,
                    onClick = { onAction(UserAction.DeleteProfile(inspected.id)) },
                )
            }
        }

        Text(
            text = "正向白名单净化已开启：自动剥离远程订阅中的 external-controller、任意监听端口与非 HTTPS 集合路径。",
            color = colors.muted,
            fontSize = fonts.small,
        )
    }
}

@Composable
private fun ProfileMetaRow(label: String, value: String) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, color = colors.sub, fontSize = fonts.small)
        Text(text = value, color = colors.ink, fontSize = fonts.small, style = TextStyle(fontFeatureSettings = "tnum"))
    }
}
