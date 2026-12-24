package pt.fullsix.btcwhale.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Palette ported 1:1 from public/dashboard.html CSS variables. */
data class WhaleColors(
    val page: Color,
    val surface: Color,
    val ink: Color,
    val ink2: Color,
    val muted: Color,
    val grid: Color,
    val border: Color,
    val bull: Color,     // diverging cool pole = bullish
    val bear: Color,     // diverging warm pole = bearish
    val mid: Color,      // diverging neutral midpoint
    val goodText: Color,
    val badText: Color,
)

val LightWhaleColors = WhaleColors(
    page = Color(0xFFF9F9F7),
    surface = Color(0xFFFCFCFB),
    ink = Color(0xFF0B0B0B),
    ink2 = Color(0xFF52514E),
    muted = Color(0xFF898781),
    grid = Color(0xFFE1E0D9),
    border = Color(0x1A0B0B0B),
    bull = Color(0xFF2A78D6),
    bear = Color(0xFFE34948),
    mid = Color(0xFFF0EFEC),
    goodText = Color(0xFF006300),
    badText = Color(0xFFD03B3B),
)

val DarkWhaleColors = WhaleColors(
    page = Color(0xFF0D0D0D),
    surface = Color(0xFF1A1A19),
    ink = Color(0xFFFFFFFF),
    ink2 = Color(0xFFC3C2B7),
    muted = Color(0xFF898781),
    grid = Color(0xFF2C2C2A),
    border = Color(0x1AFFFFFF),
    bull = Color(0xFF3987E5),
    bear = Color(0xFFE66767),
    mid = Color(0xFF383835),
    goodText = Color(0xFF0CA30C),
    badText = Color(0xFFD03B3B),
)

val LocalWhale = staticCompositionLocalOf { LightWhaleColors }

@Composable
fun WhaleTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val whale = if (dark) DarkWhaleColors else LightWhaleColors
    val scheme = if (dark) {
        darkColorScheme(
            background = whale.page,
            surface = whale.surface,
            onBackground = whale.ink,
            onSurface = whale.ink,
            primary = whale.bull,
        )
    } else {
        lightColorScheme(
            background = whale.page,
            surface = whale.surface,
            onBackground = whale.ink,
            onSurface = whale.ink,
            primary = whale.bull,
        )
    }
    CompositionLocalProvider(LocalWhale provides whale) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
