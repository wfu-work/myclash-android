package com.xiaoxi.myclash.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import com.xiaoxi.myclash.common.model.ProxyNodeModel
import com.xiaoxi.myclash.ui.theme.MesoTheme

enum class FlatButtonVariant {
    PRIMARY,
    NEUTRAL,
    TONAL,
    DANGER,
    QUIET,
}

@Composable
fun MesoCard(
    modifier: Modifier = Modifier,
    padded: Boolean = true,
    activeHighlight: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MesoTheme.colors
    val dimens = MesoTheme.dimens
    val shape = RoundedCornerShape(dimens.cardRadius)
    val bgColor = if (activeHighlight) colors.blue.copy(alpha = 0.055f).compositeOver(colors.card) else colors.card
    val borderColor = if (activeHighlight) colors.blue.copy(alpha = 0.42f) else colors.line

    val baseMod = modifier
        .clip(shape)
        .background(bgColor, shape)
        .border(BorderStroke(dimens.hairline, borderColor), shape)
        .let { m ->
            if (onClick != null) m.clickable(role = Role.Button, onClick = onClick) else m
        }
        .let { m ->
            if (padded) m.padding(horizontal = dimens.cardPadH, vertical = dimens.cardPadV) else m
        }

    Column(modifier = baseMod, content = content)
}

@Composable
fun MesoHairlineDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(MesoTheme.dimens.hairline)
            .background(MesoTheme.colors.divider)
    )
}

@Composable
fun MesoFlatButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: FlatButtonVariant = FlatButtonVariant.NEUTRAL,
    small: Boolean = false,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    val (bg, fg) = when (variant) {
        FlatButtonVariant.PRIMARY -> colors.blue to Color.White
        FlatButtonVariant.NEUTRAL -> colors.field to colors.ink
        FlatButtonVariant.TONAL -> colors.tint to colors.blueInk
        FlatButtonVariant.DANGER -> colors.redBg to colors.red
        FlatButtonVariant.QUIET -> Color.Transparent to colors.sub
    }
    val height = if (small) 28.dp else 34.dp
    val radius = if (small) 8.dp else 9.dp
    val padH = if (small) 10.dp else 12.dp
    val shape = RoundedCornerShape(radius)

    Row(
        modifier = modifier
            .height(height)
            .clip(shape)
            .background(if (enabled) bg else bg.copy(alpha = 0.48f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = padH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (leadingIcon != null) {
            leadingIcon()
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = text,
            color = if (enabled) fg else fg.copy(alpha = 0.5f),
            fontSize = if (small) fonts.secondary else fonts.control,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun MesoPowerButton(
    connected: Boolean,
    connecting: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val size = MesoTheme.dimens.powerSize
    val outerRing = if (connected) size + 12.dp else size
    val fill by animateColorAsState(
        targetValue = if (connected || connecting) colors.blue else colors.blue.copy(alpha = 0.12f).compositeOver(colors.card),
        label = "powerFill",
    )
    val glyphColor by animateColorAsState(
        targetValue = if (connected || connecting) Color.White else colors.blue,
        label = "powerGlyph",
    )

    Box(
        modifier = modifier.size(outerRing),
        contentAlignment = Alignment.Center,
    ) {
        if (connected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.blue.copy(alpha = 0.10f), CircleShape)
            )
        }
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(fill, CircleShape)
                .semantics {
                    contentDescription = when {
                        connecting -> "取消连接"
                        connected -> "断开连接"
                        else -> "开启连接"
                    }
                }
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(24.dp)) {
                val stroke = 2.2.dp.toPx()
                val r = this.size.minDimension * 0.38f
                val c = Offset(this.size.width / 2f, this.size.height / 2f)
                drawArc(
                    color = glyphColor,
                    startAngle = -55f,
                    sweepAngle = 290f,
                    useCenter = false,
                    topLeft = Offset(c.x - r, c.y - r),
                    size = Size(r * 2f, r * 2f),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                drawLine(
                    color = glyphColor,
                    start = Offset(c.x, c.y - r * 1.18f),
                    end = Offset(c.x, c.y - r * 0.12f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
fun <T> MesoSegmentedControl(
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    val outerShape = RoundedCornerShape(9.dp)
    val innerShape = RoundedCornerShape(7.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(31.dp)
            .selectableGroup()
            .background(colors.field, outerShape)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (option in options) {
            val active = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(innerShape)
                    .background(if (active) colors.raised else Color.Transparent, innerShape)
                    .selectable(selected = active, role = Role.Tab) { onSelect(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = labelOf(option),
                    color = if (active) colors.ink else colors.sub,
                    fontSize = fonts.secondary,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun MesoFlatSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val trackColor by animateColorAsState(
        targetValue = if (checked) colors.blue else colors.muted.copy(alpha = 0.28f).compositeOver(colors.field),
        label = "switchTrack",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 18.5.dp else 2.5.dp,
        label = "switchThumb",
    )

    Box(
        modifier = modifier
            .size(width = 38.dp, height = 22.dp)
            .clip(CircleShape)
            .background(trackColor, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch,
            ) { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(17.dp)
                .background(Color.White, CircleShape)
        )
    }
}

@Composable
fun MesoSearchBox(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val bg = if (focused) colors.card else colors.field
    val borderCol = if (focused) colors.blue.copy(alpha = 0.42f) else Color.Transparent

    Row(
        modifier = modifier
            .height(35.dp)
            .clip(shape)
            .background(bg, shape)
            .border(BorderStroke(MesoTheme.dimens.hairline, borderCol), shape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        MesoSearchGlyph(tint = colors.muted, size = 15.dp)
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = colors.muted,
                    fontSize = fonts.control,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = colors.ink, fontSize = fonts.control),
                cursorBrush = SolidColor(colors.blue),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused },
            )
        }
        if (value.isNotEmpty()) {
            Text(
                text = "清除",
                color = colors.blueInk,
                fontSize = fonts.small,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable { onValueChange("") },
            )
        }
    }
}

@Composable
fun MesoPillTab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tonalSelected: Boolean = false,
) {
    val colors = MesoTheme.colors
    val shape = RoundedCornerShape(15.dp)
    val (bg, fg) = when {
        selected && tonalSelected -> colors.tint to colors.blueInk
        selected -> colors.blue to Color.White
        else -> colors.field to colors.sub
    }
    Box(
        modifier = modifier
            .height(29.dp)
            .clip(shape)
            .background(bg, shape)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = MesoTheme.fonts.secondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
fun MesoTagChip(
    text: String,
    modifier: Modifier = Modifier,
    tintBg: Color = MesoTheme.colors.field,
    tintFg: Color = MesoTheme.colors.sub,
) {
    Box(
        modifier = modifier
            .background(tintBg, RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = tintFg,
            fontSize = MesoTheme.fonts.micro,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
fun MesoBrandLogo(modifier: Modifier = Modifier, size: Dp = 26.dp) {
    Canvas(modifier = modifier.size(size)) {
        val sx = this.size.width / 1024f
        val sy = this.size.height / 1024f
        fun p(vararg pts: Float): Path = Path().apply {
            moveTo(pts[0] * sx, pts[1] * sy)
            var i = 2
            while (i < pts.size) {
                lineTo(pts[i] * sx, pts[i + 1] * sy)
                i += 2
            }
            close()
        }
        drawPath(
            p(741f, 244f, 192f, 378f, 442f, 546f),
            color = Color(0xFF1379FF),
        )
        drawPath(
            p(780f, 290f, 478f, 580f, 642f, 830f),
            color = Color(0xFF1248B8),
        )
        drawPath(
            p(424f, 600f, 274f, 542f, 302f, 720f, 480f, 750f),
            color = Color(0xFF45B0FF),
        )
    }
}

private val flagPrefix = Regex("""^\s*[\x{1F1E6}-\x{1F1FF}]{2}""")

@Composable
fun CountryFlagBadge(node: ProxyNodeModel?, modifier: Modifier = Modifier) {
    // Subscription names often already include a flag. Preserve the original
    // name and its emoji instead of drawing a second flag beside it.
    if (node != null && flagPrefix.containsMatchIn(node.name)) return
    val code = node?.regionCode?.uppercase()
    val shape = RoundedCornerShape(3.dp)
    Canvas(
        modifier = modifier
            .size(width = 22.dp, height = 15.dp)
            .clip(shape)
            .border(BorderStroke(0.5.dp, Color(0x1A111927)), shape)
    ) {
        val w = size.width
        val h = size.height
        when (code) {
            "HK" -> {
                drawRect(Color(0xFFDE2910))
                drawCircle(Color.White, radius = h * 0.24f, center = Offset(w * 0.5f, h * 0.5f))
            }
            "JP" -> {
                drawRect(Color.White)
                drawCircle(Color(0xFFBC002D), radius = h * 0.28f, center = Offset(w * 0.5f, h * 0.5f))
            }
            "SG" -> {
                drawRect(Color(0xFFEF3340), size = Size(w, h * 0.5f))
                drawRect(Color.White, topLeft = Offset(0f, h * 0.5f), size = Size(w, h * 0.5f))
                drawCircle(Color.White, radius = h * 0.16f, center = Offset(w * 0.26f, h * 0.25f))
            }
            "US" -> {
                drawRect(Color(0xFFB22234))
                for (row in listOf(1, 3, 5)) {
                    drawRect(Color.White, topLeft = Offset(0f, h * row / 7f), size = Size(w, h / 7f))
                }
                drawRect(Color(0xFF3C3B6E), size = Size(w * 0.45f, h * 0.54f))
            }
            "TW" -> {
                drawRect(Color(0xFFFE0000))
                drawRect(Color(0xFF000095), size = Size(w * 0.5f, h * 0.5f))
                drawCircle(Color.White, radius = h * 0.14f, center = Offset(w * 0.25f, h * 0.25f))
            }
            "KR" -> {
                drawRect(Color.White)
                drawCircle(Color(0xFFCD2E3A), radius = h * 0.24f, center = Offset(w * 0.5f, h * 0.5f))
                drawArc(
                    color = Color(0xFF0047A0),
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = Offset(w * 0.5f - h * 0.24f, h * 0.26f),
                    size = Size(h * 0.48f, h * 0.48f),
                )
            }
            "DE" -> {
                drawRect(Color(0xFF1A1A1A), size = Size(w, h / 3f))
                drawRect(Color(0xFFDD0000), topLeft = Offset(0f, h / 3f), size = Size(w, h / 3f))
                drawRect(Color(0xFFFFCE00), topLeft = Offset(0f, h * 2f / 3f), size = Size(w, h / 3f))
            }
            "GB" -> {
                drawRect(Color(0xFF012169))
                drawRect(Color.White, topLeft = Offset(w * 0.4f, 0f), size = Size(w * 0.2f, h))
                drawRect(Color.White, topLeft = Offset(0f, h * 0.36f), size = Size(w, h * 0.28f))
                drawRect(Color(0xFFC8102E), topLeft = Offset(w * 0.44f, 0f), size = Size(w * 0.12f, h))
                drawRect(Color(0xFFC8102E), topLeft = Offset(0f, h * 0.42f), size = Size(w, h * 0.16f))
            }
            "FR" -> {
                drawRect(Color(0xFF0055A4), size = Size(w / 3f, h))
                drawRect(Color.White, topLeft = Offset(w / 3f, 0f), size = Size(w / 3f, h))
                drawRect(Color(0xFFEF4135), topLeft = Offset(w * 2f / 3f, 0f), size = Size(w / 3f, h))
            }
            else -> {
                drawRect(Color(0xFF3B82F6))
                drawCircle(Color.White.copy(alpha = 0.85f), radius = h * 0.25f, center = Offset(w * 0.5f, h * 0.5f), style = Stroke(width = 1.2.dp.toPx()))
            }
        }
    }
}

@Composable
fun SignalLatencyBadge(delayMs: Int, modifier: Modifier = Modifier) {
    val colors = MesoTheme.colors
    val fonts = MesoTheme.fonts
    val (tint, label, activeBars) = when {
        delayMs == ProxyNodeModel.DELAY_RETRYING -> Triple(colors.blueInk, "重试中", 0)
        delayMs == ProxyNodeModel.DELAY_PENDING -> Triple(colors.blueInk, "测速中", 0)
        delayMs == ProxyNodeModel.DELAY_TIMED_OUT -> Triple(colors.red, "超时", 0)
        delayMs == ProxyNodeModel.DELAY_FAILED -> Triple(colors.red, "失败", 0)
        delayMs < 0 -> Triple(colors.muted, "未测", 0)
        delayMs <= 120 -> Triple(colors.greenInk, "$delayMs ms", 3)
        delayMs <= 260 -> Triple(colors.amber, "$delayMs ms", 2)
        else -> Triple(colors.amber, "$delayMs ms", 1)
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Canvas(modifier = Modifier.size(width = 10.dp, height = 10.dp)) {
            val barW = 2.3.dp.toPx()
            val gap = 1.5.dp.toPx()
            val heights = floatArrayOf(size.height * 0.4f, size.height * 0.7f, size.height)
            for (i in 0..2) {
                val h = heights[i]
                val col = if (i < activeBars) tint else tint.copy(alpha = 0.28f)
                drawRoundRect(
                    color = col,
                    topLeft = Offset(i * (barW + gap), size.height - h),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
                )
            }
        }
        Text(
            text = label,
            color = tint,
            fontSize = fonts.small,
            fontWeight = FontWeight.Medium,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
        )
    }
}

@Composable
fun MesoSearchGlyph(tint: Color, size: Dp = 17.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val sw = 1.8.dp.toPx()
        val r = this.size.minDimension * 0.34f
        val c = Offset(this.size.width * 0.44f, this.size.height * 0.44f)
        drawCircle(tint, radius = r, center = c, style = Stroke(width = sw))
        drawLine(
            color = tint,
            start = Offset(c.x + r * 0.72f, c.y + r * 0.72f),
            end = Offset(this.size.width * 0.88f, this.size.height * 0.88f),
            strokeWidth = sw,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
fun MesoChevronRight(tint: Color = MesoTheme.colors.muted, size: Dp = 15.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val sw = 1.7.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.36f, h * 0.22f)
            lineTo(w * 0.66f, h * 0.50f)
            lineTo(w * 0.36f, h * 0.78f)
        }
        drawPath(path, color = tint, style = Stroke(width = sw, cap = StrokeCap.Round))
    }
}

internal fun Color.compositeOver(background: Color): Color {
    val fgA = this.alpha
    val inv = 1f - fgA
    return Color(
        red = this.red * fgA + background.red * inv,
        green = this.green * fgA + background.green * inv,
        blue = this.blue * fgA + background.blue * inv,
        alpha = 1f,
    )
}
