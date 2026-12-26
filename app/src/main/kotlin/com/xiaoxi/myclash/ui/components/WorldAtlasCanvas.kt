package com.xiaoxi.myclash.ui.components

import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.xiaoxi.myclash.ui.theme.MesoTheme
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.roundToInt

data class FlightArcGeometry(
    val startX: Float,
    val startY: Float,
    val controlX: Float,
    val controlY: Float,
    val endX: Float,
    val endY: Float,
    val planeX: Float,
    val planeY: Float,
    val planeAngleDeg: Float,
)

object AtlasProjectionMath {
    const val VIEWBOX_LEFT = 30f
    const val VIEWBOX_TOP = -10f
    const val VIEWBOX_WIDTH = 520f
    const val VIEWBOX_HEIGHT = 215f

    fun projectLonLat(lon: Float, lat: Float): Pair<Float, Float> {
        val x = (lon + 179f) * 1.55f
        val y = (80f - lat) * 1.55f
        return x to y
    }

    fun computeFlightArc(destLon: Float, destLat: Float, planeProgress: Float = 0.6f): FlightArcGeometry {
        val west = destLon < -55f
        val (x1, y1) = if (west) projectLonLat(114f, 22f) else projectLonLat(-122f, 38f)
        val (x2, y2) = projectLonLat(destLon, destLat)
        val cx = (x1 + x2) / 2f
        val cy = maxOf(-42f, min(y1, y2) - min(78f, abs(x2 - x1) * 0.38f))

        val t = planeProgress.coerceIn(0f, 1f)
        val u = 1f - t
        val px = u * u * x1 + 2f * u * t * cx + t * t * x2
        val py = u * u * y1 + 2f * u * t * cy + t * t * y2
        val dy = 2f * (cy - y1) * u + 2f * (y2 - cy) * t
        val dx = x2 - x1
        val theta = (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / Math.PI).toFloat()

        return FlightArcGeometry(
            startX = x1,
            startY = y1,
            controlX = cx,
            controlY = cy,
            endX = x2,
            endY = y2,
            planeX = px,
            planeY = py,
            planeAngleDeg = theta,
        )
    }
}

@Composable
fun WorldAtlasCanvas(
    showFlightRoute: Boolean,
    destLon: Float,
    destLat: Float,
    cityLabel: String,
    reduceMotion: Boolean,
    heroBgStart: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MesoTheme.colors

    val landDots = remember(context) {
        runCatching {
            val atlas = context.assets.open("land.txt").bufferedReader().use { it.readText() }
            val points = FloatArray(atlas.count { it == 'o' } * 2)
            var index = 0
            atlas.lineSequence().forEachIndexed { rowIdx, row ->
                row.forEachIndexed { colIdx, ch ->
                    if (ch == 'o') {
                        points[index++] = colIdx * 3.1f + 1f
                        points[index++] = rowIdx * 3.1f + 1f
                    }
                }
            }
            points
        }.getOrElse { FloatArray(0) }
    }

    // Animate a connection or destination change once. The retained layer then
    // stays still, including when the dashboard is underneath another window.
    val dashPhase = remember { Animatable(0f) }
    LaunchedEffect(reduceMotion, showFlightRoute, destLon, destLat) {
        dashPhase.snapTo(0f)
        if (showFlightRoute && !reduceMotion) {
            dashPhase.animateTo(-4f * (1.5f + 5.2f), tween(1400, easing = LinearEasing))
        }
    }

    val arc = remember(destLon, destLat) {
        AtlasProjectionMath.computeFlightArc(destLon = destLon, destLat = destLat)
    }

    Box(modifier = modifier) {
        Box(modifier = Modifier.fillMaxSize().graphicsLayer().drawWithCache {
            val scale = maxOf(
                size.width / AtlasProjectionMath.VIEWBOX_WIDTH,
                size.height / AtlasProjectionMath.VIEWBOX_HEIGHT,
            )
            val offsetX = (size.width - AtlasProjectionMath.VIEWBOX_WIDTH * scale) * 0.5f -
                AtlasProjectionMath.VIEWBOX_LEFT * scale
            val offsetY = (size.height - AtlasProjectionMath.VIEWBOX_HEIGHT * scale) * 0.5f -
                AtlasProjectionMath.VIEWBOX_TOP * scale

            // Submit one Android draw command for the visible dots. Compose's
            // List<Offset> overload records a separate drawPoint for each dot.
            val points = FloatArray(landDots.size)
            var count = 0
            for (i in landDots.indices step 2) {
                val x = landDots[i] * scale + offsetX
                val y = landDots[i + 1] * scale + offsetY
                if (x in -4f..(size.width + 4f) && y in -4f..(size.height + 4f)) {
                    points[count++] = x
                    points[count++] = y
                }
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colors.mapDot.copy(alpha = 0.55f).toArgb()
                strokeWidth = (2.24f * scale).coerceAtLeast(2.2f)
                strokeCap = Paint.Cap.ROUND
            }
            onDrawBehind {
                if (count > 0) drawContext.canvas.nativeCanvas.drawPoints(points, 0, count, paint)
            }
        })
        Canvas(modifier = Modifier.fillMaxSize().graphicsLayer()) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val scale = maxOf(
                size.width / AtlasProjectionMath.VIEWBOX_WIDTH,
                size.height / AtlasProjectionMath.VIEWBOX_HEIGHT,
            )
            val offsetX = (size.width - AtlasProjectionMath.VIEWBOX_WIDTH * scale) * 0.5f -
                AtlasProjectionMath.VIEWBOX_LEFT * scale
            val offsetY = (size.height - AtlasProjectionMath.VIEWBOX_HEIGHT * scale) * 0.5f -
                AtlasProjectionMath.VIEWBOX_TOP * scale

            fun toScreen(vx: Float, vy: Float): Offset = Offset(vx * scale + offsetX, vy * scale + offsetY)

            if (showFlightRoute) {
                val pStart = toScreen(arc.startX, arc.startY)
                val pCtrl = toScreen(arc.controlX, arc.controlY)
                val pEnd = toScreen(arc.endX, arc.endY)

                val flightPath = Path().apply {
                    moveTo(pStart.x, pStart.y)
                    quadraticTo(pCtrl.x, pCtrl.y, pEnd.x, pEnd.y)
                }
                drawPath(
                    path = flightPath,
                    color = colors.routeLine.copy(alpha = 0.12f),
                    style = Stroke(width = 4.5f * scale, cap = StrokeCap.Round),
                )
                drawPath(
                    path = flightPath,
                    color = colors.routeLine,
                    style = Stroke(width = 1.75f * scale, cap = StrokeCap.Round),
                )
                drawPath(
                    path = flightPath,
                    color = colors.surface.copy(alpha = 0.85f),
                    style = Stroke(
                        width = 1.9f * scale,
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(
                            intervals = floatArrayOf(1.5f * scale, 5.2f * scale),
                            phase = dashPhase.value * scale,
                        ),
                    ),
                )

                fun drawPin(center: Offset, pinScale: Float) {
                    val s = scale * pinScale
                    drawCircle(colors.routeLine.copy(alpha = 0.13f), radius = 18f * s, center = center)
                    drawCircle(colors.routeLine.copy(alpha = 0.26f), radius = 10.5f * s, center = center)
                    drawCircle(Color.White, radius = 6.5f * s, center = center)
                    drawCircle(colors.routeLine, radius = 4.8f * s, center = center)
                }

                drawPin(pStart, 0.68f)
                drawPin(pEnd, 0.96f)

                val planePos = toScreen(arc.planeX, arc.planeY)
                val planeUnit = 0.048f * scale
                translate(left = planePos.x, top = planePos.y) {
                    rotate(degrees = arc.planeAngleDeg + 45f, pivot = Offset.Zero) {
                        fun facet(vararg coords: Float): Path = Path().apply {
                            moveTo((coords[0] - 483f) * planeUnit, (coords[1] - 541f) * planeUnit)
                            var k = 2
                            while (k < coords.size) {
                                lineTo((coords[k] - 483f) * planeUnit, (coords[k + 1] - 541f) * planeUnit)
                                k += 2
                            }
                            close()
                        }
                        drawPath(facet(741f, 244f, 192f, 378f, 442f, 546f), Color(0xFF1379FF))
                        drawPath(facet(780f, 290f, 478f, 580f, 642f, 830f), Color(0xFF1248B8))
                        drawPath(facet(424f, 600f, 274f, 542f, 302f, 720f, 480f, 750f), Color(0xFF45B0FF))
                    }
                }
            }

            // Soft left fade mask so Hero status text on the left always stays legible
            drawRect(
                brush = Brush.horizontalGradient(
                    0.0f to heroBgStart,
                    0.34f to heroBgStart.copy(alpha = 0f),
                )
            )
        }

        if (showFlightRoute && cityLabel.isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(androidx.compose.ui.Alignment.BottomEnd)
                    .offset { IntOffset((-10).dp.roundToPx(), (-8).dp.roundToPx()) }
                    .background(colors.surface.copy(alpha = 0.92f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = cityLabel,
                    color = colors.blueInk,
                    fontSize = MesoTheme.fonts.micro,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}
