package com.myclash.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myclash.android.common.model.ThemeMode
import com.myclash.android.common.model.UiDensity

@Immutable
data class MesoColors(
    val isDark: Boolean,
    val sheet: Color,
    val surface: Color,
    val card: Color,
    val group: Color,
    val field: Color,
    val raised: Color,
    val hover: Color,
    val ink: Color,
    val sub: Color,
    val muted: Color,
    val line: Color,
    val divider: Color,
    val blue: Color,
    val blueInk: Color,
    val tint: Color,
    val selected: Color,
    val sky: Color,
    val heroStart: Color,
    val heroEnd: Color,
    val heroBorder: Color,
    val green: Color,
    val greenInk: Color,
    val greenBg: Color,
    val amber: Color,
    val amberBg: Color,
    val red: Color,
    val redBg: Color,
    val scrim: Color,
    val mapDot: Color,
    val routeLine: Color,
    val chartDown: Color,
    val chartUp: Color,
)

val LightMesoColors = MesoColors(
    isDark = false,
    sheet = Color(0xFFF3F5F9),
    surface = Color(0xFFFFFFFF),
    card = Color(0xFFFFFFFF),
    group = Color(0xFFF6F8FB),
    field = Color(0xFFEEF1F6),
    raised = Color(0xFFFFFFFF),
    hover = Color(0xFFE5EAF2),
    ink = Color(0xFF1E222A),
    sub = Color(0xFF5A6372),
    muted = Color(0xFF788396),
    line = Color(0x10162440),
    divider = Color(0x0C162440),
    blue = Color(0xFF0878F8),
    blueInk = Color(0xFF056BE1),
    tint = Color(0xFFEBF4FF),
    selected = Color(0xFFDBEAFF),
    sky = Color(0xFFEFF6FF),
    heroStart = Color(0xFFEEF5FF),
    heroEnd = Color(0xFFE7F1FF),
    heroBorder = Color(0x1C1873F0),
    green = Color(0xFF15AB77),
    greenInk = Color(0xFF067C53),
    greenBg = Color(0xFFE6F8EF),
    amber = Color(0xFFA66B0F),
    amberBg = Color(0xFFFEF4E4),
    red = Color(0xFFDC4842),
    redBg = Color(0xFFFDECEC),
    scrim = Color(0x610F192C),
    mapDot = Color(0xFF79ACFB),
    routeLine = Color(0xFF2380FA),
    chartDown = Color(0xFF2582FF),
    chartUp = Color(0xFF14B5A2),
)

val DarkMesoColors = MesoColors(
    isDark = true,
    sheet = Color(0xFF16181D),
    surface = Color(0xFF1E2127),
    card = Color(0xFF20232A),
    group = Color(0xFF252932),
    field = Color(0xFF2A2E38),
    raised = Color(0xFF343945),
    hover = Color(0xFF303541),
    ink = Color(0xFFF1F4FA),
    sub = Color(0xFFB2BAC6),
    muted = Color(0xFF8791A2),
    line = Color(0x0FFFFFFF),
    divider = Color(0x0CFFFFFF),
    blue = Color(0xFF4D94FF),
    blueInk = Color(0xFF78B4FF),
    tint = Color(0xFF21334B),
    selected = Color(0xFF29405E),
    sky = Color(0xFF202F44),
    heroStart = Color(0xFF1F293A),
    heroEnd = Color(0xFF1D2E47),
    heroBorder = Color(0x1F6EA8FF),
    green = Color(0xFF40D7A0),
    greenInk = Color(0xFF5DE0AE),
    greenBg = Color(0xFF1E3932),
    amber = Color(0xFFEBB257),
    amberBg = Color(0xFF382E1E),
    red = Color(0xFFFF837E),
    redBg = Color(0xFF3B2325),
    scrim = Color(0x9403060F),
    mapDot = Color(0xFF5D84C2),
    routeLine = Color(0xFF5CABFF),
    chartDown = Color(0xFF60A5FF),
    chartUp = Color(0xFF37D4BE),
)

@Immutable
data class MesoDimens(
    val density: UiDensity,
    val hairline: Dp = 0.5.dp,
    val screenPad: Dp,
    val gap: Dp,
    val cardRadius: Dp,
    val cardPadH: Dp,
    val cardPadV: Dp,
    val rowMinHeight: Dp,
    val powerSize: Dp,
    val miniChartHeight: Dp,
)

val ComfortableMesoDimens = MesoDimens(
    density = UiDensity.COMFORTABLE,
    screenPad = 15.dp,
    gap = 10.dp,
    cardRadius = 14.dp,
    cardPadH = 14.dp,
    cardPadV = 13.dp,
    rowMinHeight = 48.dp,
    powerSize = 58.dp,
    miniChartHeight = 74.dp,
)

val CompactMesoDimens = MesoDimens(
    density = UiDensity.COMPACT,
    screenPad = 12.dp,
    gap = 8.dp,
    cardRadius = 12.dp,
    cardPadH = 12.dp,
    cardPadV = 9.dp,
    rowMinHeight = 40.dp,
    powerSize = 50.dp,
    miniChartHeight = 60.dp,
)

@Immutable
data class MesoFontScale(
    val baseSp: Int = 14,
) {
    val heroState: TextUnit get() = (baseSp + 7.5f).sp
    val metricValue: TextUnit get() = (baseSp + 4.5f).sp
    val h1: TextUnit get() = (baseSp + 3.5f).sp
    val h2: TextUnit get() = (baseSp + 0.5f).sp
    val body: TextUnit get() = baseSp.sp
    val control: TextUnit get() = (baseSp - 1f).sp
    val secondary: TextUnit get() = (baseSp - 1.5f).sp
    val small: TextUnit get() = (baseSp - 2f).sp
    val micro: TextUnit get() = (baseSp - 3.5f).coerceAtLeast(10f).sp
}

private val LocalMesoColors = staticCompositionLocalOf { LightMesoColors }
private val LocalMesoDimens = staticCompositionLocalOf { ComfortableMesoDimens }
private val LocalMesoFonts = staticCompositionLocalOf { MesoFontScale(14) }

object MesoTheme {
    val colors: MesoColors
        @Composable
        @ReadOnlyComposable
        get() = LocalMesoColors.current

    val dimens: MesoDimens
        @Composable
        @ReadOnlyComposable
        get() = LocalMesoDimens.current

    val fonts: MesoFontScale
        @Composable
        @ReadOnlyComposable
        get() = LocalMesoFonts.current
}

@Composable
fun MyClashMesoTheme(
    themeMode: ThemeMode = ThemeMode.LIGHT,
    uiDensity: UiDensity = UiDensity.COMFORTABLE,
    baseFontSp: Int = 14,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val palette = if (dark) DarkMesoColors else LightMesoColors
    val dimens = if (uiDensity == UiDensity.COMPACT) CompactMesoDimens else ComfortableMesoDimens
    val clampedSp = baseFontSp.coerceIn(12, 18)
    val fontScale = MesoFontScale(clampedSp)

    val m3Colors = if (dark) {
        darkColorScheme(
            primary = palette.blue,
            onPrimary = Color.White,
            background = palette.sheet,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.field,
            onSurfaceVariant = palette.sub,
            error = palette.red,
        )
    } else {
        lightColorScheme(
            primary = palette.blue,
            onPrimary = Color.White,
            background = palette.sheet,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.field,
            onSurfaceVariant = palette.sub,
            error = palette.red,
        )
    }

    val typography = Typography(
        titleLarge = TextStyle(fontSize = fontScale.h1, fontWeight = FontWeight.SemiBold, color = palette.ink),
        titleMedium = TextStyle(fontSize = fontScale.h2, fontWeight = FontWeight.SemiBold, color = palette.ink),
        bodyMedium = TextStyle(fontSize = fontScale.body, fontWeight = FontWeight.Normal, color = palette.ink),
        bodySmall = TextStyle(fontSize = fontScale.small, fontWeight = FontWeight.Normal, color = palette.muted),
        labelMedium = TextStyle(fontSize = fontScale.secondary, fontWeight = FontWeight.Medium, color = palette.sub),
    )

    CompositionLocalProvider(
        LocalMesoColors provides palette,
        LocalMesoDimens provides dimens,
        LocalMesoFonts provides fontScale,
    ) {
        MaterialTheme(
            colorScheme = m3Colors,
            typography = typography,
            content = content,
        )
    }
}
