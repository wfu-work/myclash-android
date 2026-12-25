package com.myclash.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.myclash.android.common.model.TrafficBucket
import com.myclash.android.common.model.TrafficFormatter
import com.myclash.android.ui.theme.MesoTheme
import kotlin.math.roundToInt

enum class TrafficChartStyle(val displayLabel: String) {
    LINE("折线图"),
    BAR("柱状图"),
}

object ChartMath {
    fun scrubBucketIndex(touchX: Float, plotWidth: Float, bucketCount: Int): Int {
        if (bucketCount <= 1 || plotWidth <= 0f) return 0
        val ratio = (touchX / plotWidth).coerceIn(0f, 1f)
        return (ratio * (bucketCount - 1)).roundToInt().coerceIn(0, bucketCount - 1)
    }

    fun computeYCeiling(values: List<Long>): Float {
        return ceiling(values.maxOrNull() ?: 0L)
    }

    fun bucketCeiling(buckets: List<TrafficBucket>): Float =
        ceiling(buckets.maxOfOrNull { maxOf(it.downloadBytes, it.uploadBytes) } ?: 0L)

    private fun ceiling(peak: Long): Float {
        return if (peak <= 0L) 1024f else peak.toFloat() * 1.14f
    }
}

@Composable
fun MiniLiveTrafficChart(
    buckets: List<TrafficBucket>,
    spanLabel: String,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val fonts = MesoTheme.fonts
    val points = if (buckets.size >= 2) {
        buckets
    } else {
        List(30) { TrafficBucket(label = "-${29 - it}s", timestampMs = 0L, uploadBytes = 0L, downloadBytes = 0L) }
    }

    var scrubbedIdx by remember(points.size) { mutableStateOf<Int?>(null) }
    var widthPx by remember { mutableStateOf(1f) }

    val yMax = remember(points) {
        ChartMath.bucketCeiling(points)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(dimens.miniChartHeight)
                .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(points.size) {
                    detectTapGestures(
                        onPress = { offset ->
                            scrubbedIdx = ChartMath.scrubBucketIndex(offset.x, widthPx, points.size)
                            tryAwaitRelease()
                            scrubbedIdx = null
                        }
                    )
                }
                .pointerInput(points.size) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            scrubbedIdx = ChartMath.scrubBucketIndex(offset.x, widthPx, points.size)
                        },
                        onDragEnd = { scrubbedIdx = null },
                        onDragCancel = { scrubbedIdx = null },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            scrubbedIdx = ChartMath.scrubBucketIndex(change.position.x, widthPx, points.size)
                        },
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawDualSmoothLines(
                    points = points,
                    yMax = yMax,
                    width = w,
                    height = h,
                    downColor = colors.chartDown,
                    upColor = colors.chartUp,
                    dividerColor = colors.divider,
                    selectedIdx = scrubbedIdx,
                    cursorColor = colors.muted,
                    surfaceColor = colors.surface,
                )
            }

            scrubbedIdx?.let { idx ->
                val b = points.getOrNull(idx)
                if (b != null) {
                    val shape = RoundedCornerShape(7.dp)
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .background(colors.surface, shape)
                            .border(BorderStroke(dimens.hairline, colors.line), shape)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "${b.label} · ↓ ${TrafficFormatter.formatRate(b.downloadBytes)} · ↑ ${TrafficFormatter.formatRate(b.uploadBytes)}",
                            color = colors.ink,
                            fontSize = fonts.micro,
                            fontWeight = FontWeight.Medium,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = "-$spanLabel", color = colors.muted, fontSize = fonts.micro)
            Text(text = "现在", color = colors.muted, fontSize = fonts.micro)
        }
    }
}

@Composable
fun DetailTrafficAnalyticsChart(
    buckets: List<TrafficBucket>,
    style: TrafficChartStyle,
    periodTitle: String,
    isRateSeries: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    val safeBuckets = if (buckets.isNotEmpty()) {
        buckets
    } else {
        List(12) { TrafficBucket(label = "--", timestampMs = 0L, uploadBytes = 0L, downloadBytes = 0L) }
    }

    var scrubbedIdx by remember(safeBuckets, style) { mutableStateOf<Int?>(null) }
    var plotWidthPx by remember { mutableStateOf(1f) }

    val yMax = remember(safeBuckets) {
        ChartMath.bucketCeiling(safeBuckets)
    }

    fun formatVal(bytes: Long): String =
        if (isRateSeries) TrafficFormatter.formatRate(bytes) else TrafficFormatter.formatBytes(bytes)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val selectedBucket = scrubbedIdx?.let { safeBuckets.getOrNull(it) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectedBucket != null) {
                Text(
                    text = "${selectedBucket.label} · ↓ ${formatVal(selectedBucket.downloadBytes)} · ↑ ${formatVal(selectedBucket.uploadBytes)}",
                    color = colors.ink,
                    fontSize = fonts.small,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            } else {
                Text(
                    text = "$periodTitle · 滑动或点按图表查看单时段明细",
                    color = colors.muted,
                    fontSize = fonts.small,
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(168.dp)
                .onSizeChanged { plotWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(safeBuckets.size, style) {
                    detectTapGestures(
                        onPress = { offset ->
                            scrubbedIdx = ChartMath.scrubBucketIndex(offset.x, plotWidthPx, safeBuckets.size)
                            tryAwaitRelease()
                            scrubbedIdx = null
                        }
                    )
                }
                .pointerInput(safeBuckets.size, style) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            scrubbedIdx = ChartMath.scrubBucketIndex(offset.x, plotWidthPx, safeBuckets.size)
                        },
                        onDragEnd = { scrubbedIdx = null },
                        onDragCancel = { scrubbedIdx = null },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            scrubbedIdx = ChartMath.scrubBucketIndex(change.position.x, plotWidthPx, safeBuckets.size)
                        },
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                if (style == TrafficChartStyle.LINE) {
                    drawDualSmoothLines(
                        points = safeBuckets,
                        yMax = yMax,
                        width = w,
                        height = h,
                        downColor = colors.chartDown,
                        upColor = colors.chartUp,
                        dividerColor = colors.divider,
                        selectedIdx = scrubbedIdx,
                        cursorColor = colors.muted,
                        surfaceColor = colors.surface,
                    )
                } else {
                    drawDualRoundedBars(
                        points = safeBuckets,
                        yMax = yMax,
                        width = w,
                        height = h,
                        downColor = colors.chartDown,
                        upColor = colors.chartUp,
                        dividerColor = colors.divider,
                        highlightColor = colors.blue.copy(alpha = 0.09f),
                        selectedIdx = scrubbedIdx,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val firstLabel = safeBuckets.firstOrNull()?.label.orEmpty()
            val midLabel = safeBuckets.getOrNull(safeBuckets.size / 2)?.label.orEmpty()
            val lastLabel = safeBuckets.lastOrNull()?.label.orEmpty()
            Text(text = firstLabel, color = colors.muted, fontSize = fonts.micro)
            Text(text = midLabel, color = colors.muted, fontSize = fonts.micro)
            Text(text = lastLabel, color = colors.muted, fontSize = fonts.micro)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDualSmoothLines(
    points: List<TrafficBucket>,
    yMax: Float,
    width: Float,
    height: Float,
    downColor: Color,
    upColor: Color,
    dividerColor: Color,
    selectedIdx: Int?,
    cursorColor: Color,
    surfaceColor: Color,
) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()), 0f)
    for (row in 1..3) {
        val y = height * (row / 4f)
        drawLine(
            color = dividerColor,
            start = Offset(0f, y),
            end = Offset(width, y),
            strokeWidth = 0.6.dp.toPx(),
            pathEffect = dash,
        )
    }

    fun buildSeriesPaths(selector: (TrafficBucket) -> Long): Pair<Path, Path> {
        val line = Path()
        val area = Path()
        val n = points.size
        fun pt(i: Int): Offset {
            val x = if (n <= 1) width * 0.5f else (i.toFloat() / (n - 1).toFloat()) * width
            val ratio = (selector(points[i]).toFloat() / yMax).coerceIn(0f, 1f)
            val y = height - ratio * (height - 6.dp.toPx()) - 2.dp.toPx()
            return Offset(x, y)
        }
        val first = pt(0)
        line.moveTo(first.x, first.y)
        area.moveTo(first.x, height)
        area.lineTo(first.x, first.y)

        for (i in 1 until n) {
            val prev = pt(i - 1)
            val cur = pt(i)
            val midX = (prev.x + cur.x) * 0.5f
            line.cubicTo(midX, prev.y, midX, cur.y, cur.x, cur.y)
            area.cubicTo(midX, prev.y, midX, cur.y, cur.x, cur.y)
        }
        val last = pt(n - 1)
        area.lineTo(last.x, height)
        area.close()
        return line to area
    }

    val (downLine, downArea) = buildSeriesPaths { it.downloadBytes }
    val (upLine, upArea) = buildSeriesPaths { it.uploadBytes }

    drawPath(
        path = downArea,
        brush = Brush.verticalGradient(
            listOf(downColor.copy(alpha = 0.22f), downColor.copy(alpha = 0.0f)),
        ),
    )
    drawPath(
        path = upArea,
        brush = Brush.verticalGradient(
            listOf(upColor.copy(alpha = 0.16f), upColor.copy(alpha = 0.0f)),
        ),
    )
    drawPath(downLine, color = downColor, style = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round))
    drawPath(upLine, color = upColor, style = Stroke(width = 1.65.dp.toPx(), cap = StrokeCap.Round))

    if (selectedIdx != null && selectedIdx in points.indices) {
        val n = points.size
        val cx = if (n <= 1) width * 0.5f else (selectedIdx.toFloat() / (n - 1).toFloat()) * width
        val downY = height - ((points[selectedIdx].downloadBytes.toFloat() / yMax).coerceIn(0f, 1f)) * (height - 6.dp.toPx()) - 2.dp.toPx()
        val upY = height - ((points[selectedIdx].uploadBytes.toFloat() / yMax).coerceIn(0f, 1f)) * (height - 6.dp.toPx()) - 2.dp.toPx()

        drawLine(
            color = cursorColor,
            start = Offset(cx, 0f),
            end = Offset(cx, height),
            strokeWidth = 0.8.dp.toPx(),
            pathEffect = dash,
        )
        drawCircle(color = surfaceColor, radius = 4.6.dp.toPx(), center = Offset(cx, downY))
        drawCircle(color = downColor, radius = 3.2.dp.toPx(), center = Offset(cx, downY))
        drawCircle(color = surfaceColor, radius = 4.2.dp.toPx(), center = Offset(cx, upY))
        drawCircle(color = upColor, radius = 2.8.dp.toPx(), center = Offset(cx, upY))
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDualRoundedBars(
    points: List<TrafficBucket>,
    yMax: Float,
    width: Float,
    height: Float,
    downColor: Color,
    upColor: Color,
    dividerColor: Color,
    highlightColor: Color,
    selectedIdx: Int?,
) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()), 0f)
    for (row in 1..3) {
        val y = height * (row / 4f)
        drawLine(
            color = dividerColor,
            start = Offset(0f, y),
            end = Offset(width, y),
            strokeWidth = 0.6.dp.toPx(),
            pathEffect = dash,
        )
    }

    val n = points.size.coerceAtLeast(1)
    val slotW = width / n.toFloat()
    val pairW = (slotW * 0.68f).coerceAtMost(24.dp.toPx())
    val singleBarW = (pairW * 0.46f).coerceAtLeast(1.8.dp.toPx())
    val barGap = (pairW - singleBarW * 2f).coerceAtLeast(0.8.dp.toPx())
    val corner = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
    val minBarH = 2.dp.toPx()

    for (i in points.indices) {
        val slotLeft = i * slotW
        if (selectedIdx == i) {
            drawRoundRect(
                color = highlightColor,
                topLeft = Offset(slotLeft, 0f),
                size = Size(slotW, height),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
            )
        }

        val b = points[i]
        val downH = ((b.downloadBytes.toFloat() / yMax).coerceIn(0f, 1f) * (height - 6.dp.toPx()))
            .let { if (b.downloadBytes > 0L) it.coerceAtLeast(minBarH) else minBarH * 0.5f }
        val upH = ((b.uploadBytes.toFloat() / yMax).coerceIn(0f, 1f) * (height - 6.dp.toPx()))
            .let { if (b.uploadBytes > 0L) it.coerceAtLeast(minBarH) else minBarH * 0.5f }

        val pairLeft = slotLeft + (slotW - (singleBarW * 2f + barGap)) * 0.5f
        drawRoundRect(
            color = downColor,
            topLeft = Offset(pairLeft, height - downH),
            size = Size(singleBarW, downH),
            cornerRadius = corner,
        )
        drawRoundRect(
            color = upColor,
            topLeft = Offset(pairLeft + singleBarW + barGap, height - upH),
            size = Size(singleBarW, upH),
            cornerRadius = corner,
        )
    }
}
