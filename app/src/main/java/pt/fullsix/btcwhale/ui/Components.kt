package pt.fullsix.btcwhale.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.min

/** Surface card matching the dashboard's .card style. */
@Composable
fun WhaleCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val w = LocalWhale.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(w.surface)
            .border(1.dp, w.border, RoundedCornerShape(10.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        content = content,
    )
}

/** Uppercase small card heading (.card h3). */
@Composable
fun CardTitle(text: String) {
    val w = LocalWhale.current
    Text(
        text.uppercase(),
        color = w.muted,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.7.sp,
    )
}

/** Section heading inside a card (.card h2). */
@Composable
fun SectionTitle(text: String, sub: String? = null) {
    val w = LocalWhale.current
    Column {
        Text(text, color = w.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        if (sub != null) Text(sub, color = w.muted, fontSize = 11.sp)
    }
}

/**
 * Diverging bar from the center of the track: bar left = bearish, right = bullish.
 * Port of the dashboard's divergingBar().
 */
@Composable
fun DivergingBar(value: Double, max: Double, modifier: Modifier = Modifier, height: Dp = 10.dp) {
    val w = LocalWhale.current
    Canvas(modifier.fillMaxWidth().height(height)) {
        val r = CornerRadius(size.height / 2, size.height / 2)
        drawRoundRect(color = w.mid, cornerRadius = r)
        drawLine(w.grid, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height))
        if (max > 0 && value != 0.0) {
            val frac = (min(abs(value) / max, 1.0) * 0.5).toFloat()
            val fillW = size.width * frac
            val color = if (value > 0) w.bull else w.bear
            val left = if (value >= 0) size.width / 2 else size.width / 2 - fillW
            drawRoundRect(
                color = color,
                topLeft = Offset(left, 1f),
                size = Size(fillW, size.height - 2f),
                cornerRadius = CornerRadius(size.height / 2 - 1, size.height / 2 - 1),
            )
        }
    }
}

/**
 * Fear & Greed half-circle gauge: red (fear) → yellow → green (greed) with a needle.
 * Port of the dashboard's .gauge CSS component.
 */
@Composable
fun FearGreedGauge(value: Int, modifier: Modifier = Modifier) {
    val w = LocalWhale.current
    val red = Color(0xFFD03B3B)
    val yellow = Color(0xFFFAB219)
    val green = Color(0xFF0CA30C)
    Canvas(modifier) {
        val cx = size.width / 2
        val cy = size.height - 4.dp.toPx()
        val outerR = min(size.width / 2, cy)
        val thickness = outerR / 3f
        val arcR = outerR - thickness / 2

        // Arc from 180° (left) to 360° (right), drawn as colored segments.
        val segments = 60
        val sweep = 180f / segments
        for (i in 0 until segments) {
            val t = i / (segments - 1f)
            val color = if (t < 0.5f) lerp(red, yellow, t * 2) else lerp(yellow, green, (t - 0.5f) * 2)
            drawArc(
                color = color,
                startAngle = 180f + i * sweep,
                sweepAngle = sweep + 0.6f,
                useCenter = false,
                topLeft = Offset(cx - arcR, cy - arcR),
                size = Size(arcR * 2, arcR * 2),
                style = Stroke(width = thickness),
            )
        }

        // Needle: value 0 → pointing left (-90°), 100 → pointing right (+90°).
        val angle = value / 100f * 180f - 90f
        rotate(degrees = angle, pivot = Offset(cx, cy)) {
            drawLine(
                color = w.ink,
                start = Offset(cx, cy),
                end = Offset(cx, cy - (outerR - thickness - 2.dp.toPx())),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        drawCircle(color = w.ink, radius = 5.dp.toPx(), center = Offset(cx, cy))
    }
}

/** Small pill tag (.tag). */
@Composable
fun Tag(text: String, color: Color) {
    val w = LocalWhale.current
    Box(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .border(1.dp, w.border, RoundedCornerShape(9.dp))
            .padding(horizontal = 7.dp, vertical = 1.dp)
    ) {
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}
