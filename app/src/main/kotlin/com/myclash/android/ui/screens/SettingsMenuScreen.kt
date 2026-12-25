package com.myclash.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.myclash.android.common.model.ConnectionState
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.ui.components.MesoCard
import com.myclash.android.ui.components.MesoChevronRight
import com.myclash.android.ui.components.MesoFlatButton
import com.myclash.android.ui.components.MesoHairlineDivider
import com.myclash.android.ui.components.MesoSearchBox
import com.myclash.android.ui.navigation.SettingsMenuCatalog
import com.myclash.android.ui.navigation.SettingsSubPage
import com.myclash.android.ui.theme.MesoTheme

@Composable
fun SettingsMenuScreen(
    snapshot: UiSnapshot,
    onOpenSubPage: (SettingsSubPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts
    var query by rememberSaveable { mutableStateOf("") }

    val filtered = remember(query, snapshot) {
        SettingsMenuCatalog.filterEntries(query, snapshot)
    }
    val grouped = remember(filtered) {
        filtered.groupBy { it.page.groupTitle }
    }
    val isConnected = snapshot.connectionState == ConnectionState.CONNECTED

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        MesoSearchBox(
            value = query,
            onValueChange = { query = it },
            placeholder = "搜索设置项 (如: 分应用、密度、柱状图、端口)",
            modifier = Modifier.fillMaxWidth(),
        )

        if (query.isBlank()) {
            MesoCard(onClick = { onOpenSubPage(SettingsSubPage.CORE_DIAGNOSTICS) }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .background(colors.tint, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .background(if (isConnected) colors.green else colors.blue, CircleShape)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Mihomo 内核 · v1.19.36",
                            color = colors.ink,
                            fontSize = fonts.body,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val subText = if (isConnected) {
                            "${snapshot.settings.proxyScope.displayLabel}运行中 · :background 独立进程"
                        } else {
                            "未启动 · 零后台驻留耗电"
                        }
                        Text(text = subText, color = colors.muted, fontSize = fonts.small)
                    }
                    MesoChevronRight()
                }
            }
        }

        if (grouped.isEmpty()) {
            MesoCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(text = "未找到匹配的设置项", color = colors.ink, fontSize = fonts.body, fontWeight = FontWeight.SemiBold)
                    MesoFlatButton(text = "显示全部菜单", small = true, onClick = { query = "" })
                }
            }
        } else {
            for ((groupName, entries) in grouped) {
                Text(
                    text = groupName,
                    color = colors.muted,
                    fontSize = fonts.small,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                )
                MesoCard(padded = false) {
                    entries.forEachIndexed { idx, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = dimens.rowMinHeight)
                                .clickable { onOpenSubPage(item.page) }
                                .padding(horizontal = 13.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp),
                        ) {
                            val accent = item.page.accentColor
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .background(accent.copy(alpha = 0.13f), RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = item.page.title.take(1),
                                    color = accent,
                                    fontSize = fonts.small,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Text(
                                text = item.page.title,
                                color = colors.ink,
                                fontSize = fonts.body,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = item.summary,
                                color = colors.muted,
                                fontSize = fonts.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            MesoChevronRight()
                        }
                        if (idx < entries.lastIndex) {
                            MesoHairlineDivider()
                        }
                    }
                }
            }
        }
    }
}
