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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.myclash.android.common.model.TrafficFormatter
import com.myclash.android.common.model.TrafficPeriod
import com.myclash.android.common.model.TrafficPeriodSnapshot
import com.myclash.android.common.model.UiSnapshot
import com.myclash.android.ui.components.DetailTrafficAnalyticsChart
import com.myclash.android.ui.components.MesoCard
import com.myclash.android.ui.components.MesoHairlineDivider
import com.myclash.android.ui.components.MesoSegmentedControl
import com.myclash.android.ui.components.TrafficChartStyle
import com.myclash.android.ui.theme.MesoTheme
import java.util.Locale

@Composable
fun TrafficAnalyticsScreen(
    snapshot: UiSnapshot,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts

    var period by rememberSaveable { mutableStateOf(TrafficPeriod.HOURS_24) }
    var chartStyle by rememberSaveable { mutableStateOf(TrafficChartStyle.LINE) }

    val data = snapshot.trafficAnalytics[period] ?: TrafficPeriodSnapshot(period = period)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(dimens.screenPad),
        verticalArrangement = Arrangement.spacedBy(dimens.gap),
    ) {
        MesoSegmentedControl(
            options = TrafficPeriod.entries,
            selected = period,
            labelOf = { it.shortLabel },
            onSelect = { period = it },
        )

        MesoCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                KpiSummaryBox(
                    label = "下载总量",
                    value = TrafficFormatter.formatBytes(data.totalDownloadBytes),
                    valueColor = colors.blueInk,
                    modifier = Modifier.weight(1f),
                )
                KpiSummaryBox(
                    label = "上传总量",
                    value = TrafficFormatter.formatBytes(data.totalUploadBytes),
                    valueColor = colors.greenInk,
                    modifier = Modifier.weight(1f),
                )
                KpiSummaryBox(
                    label = "峰值速率",
                    value = TrafficFormatter.formatRate(data.peakDownBytesPerSec),
                    valueColor = colors.ink,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LegendDot(label = "下载", color = colors.chartDown)
                    LegendDot(label = "上传", color = colors.chartUp)
                }
                MesoSegmentedControl(
                    options = TrafficChartStyle.entries,
                    selected = chartStyle,
                    labelOf = { it.displayLabel },
                    onSelect = { chartStyle = it },
                    modifier = Modifier.width(136.dp),
                )
            }

            Spacer(Modifier.height(8.dp))

            DetailTrafficAnalyticsChart(
                buckets = data.buckets,
                style = chartStyle,
                periodTitle = period.displayLabel,
                isRateSeries = period == TrafficPeriod.REALTIME_60S,
            )
        }

        Text(
            text = "应用流量消耗排行 (${period.displayLabel})",
            color = colors.muted,
            fontSize = fonts.small,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 4.dp),
        )

        if (data.appRankings.isEmpty()) {
            MesoCard {
                Text(
                    text = "当前统计周期内暂无按应用归属的代理流量记录。开启连接并产生会话后将自动聚合展示。",
                    color = colors.muted,
                    fontSize = fonts.small,
                )
            }
        } else {
            MesoCard(padded = false) {
                data.appRankings.forEachIndexed { idx, rank ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .background(avatarColorFor(rank.packageName), RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = rank.appLabel.take(1).uppercase(),
                                    color = Color.White,
                                    fontSize = fonts.small,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = rank.appLabel,
                                    color = colors.ink,
                                    fontSize = fonts.control,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = rank.packageName,
                                    color = colors.muted,
                                    fontSize = fonts.micro,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = TrafficFormatter.formatBytes(rank.totalBytes),
                                    color = colors.ink,
                                    fontSize = fonts.control,
                                    fontWeight = FontWeight.SemiBold,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                                Text(
                                    text = String.format(Locale.US, "%.0f%%", rank.shareFraction * 100f),
                                    color = colors.blueInk,
                                    fontSize = fonts.micro,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.field)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(rank.shareFraction.coerceIn(0.02f, 1f))
                                    .fillMaxHeight()
                                    .background(colors.chartDown, RoundedCornerShape(4.dp))
                            )
                        }
                    }
                    if (idx < data.appRankings.lastIndex) {
                        MesoHairlineDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiSummaryBox(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    Column(
        modifier = modifier
            .background(colors.group, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(text = label, color = colors.muted, fontSize = fonts.micro)
        Text(
            text = value,
            color = valueColor,
            fontSize = fonts.control,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(7.dp).background(color, RoundedCornerShape(3.5.dp)))
        Text(text = label, color = MesoTheme.colors.sub, fontSize = MesoTheme.fonts.small)
    }
}

internal fun avatarColorFor(seed: String): Color {
    val palette = listOf(
        Color(0xFF2574F5),
        Color(0xFF269ED9),
        Color(0xFF0D9488),
        Color(0xFF6366F1),
        Color(0xFFD97706),
        Color(0xFF475569),
    )
    val idx = (seed.hashCode() and 0x7FFF_FFFF) % palette.size
    return palette[idx]
}
