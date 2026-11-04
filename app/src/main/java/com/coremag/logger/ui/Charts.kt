package com.coremag.logger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.coremag.logger.export.niceStep
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/** Vertical well-log style profile: depth down the y axis, value along x. */
@Composable
fun ProfileChart(
    depths: List<Double>, values: List<Float>, color: Color, unit: String,
    depthTop: Double, depthBottom: Double, modifier: Modifier = Modifier,
    markers: List<Double> = emptyList()
) {
    val tm = rememberTextMeasurer()
    val axisColor = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val style = TextStyle(fontSize = 10.sp, color = axisColor)
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val left = 50.dp.toPx(); val right = size.width - 12.dp.toPx()
        val top = 30.dp.toPx(); val bottom = size.height - 6.dp.toPx()
        val dMin = min(depthTop, depthBottom); val dMax = max(depthTop, depthBottom)
        val dSpan = (dMax - dMin).takeIf { it > 0 } ?: 1.0
        var lo = values.filter { it.isFinite() }.minOrNull()?.toDouble() ?: 0.0
        var hi = values.filter { it.isFinite() }.maxOrNull()?.toDouble() ?: 1.0
        if (hi - lo < 0.2) { val c = (hi + lo) / 2; lo = c - 0.1; hi = c + 0.1 }
        val vStep = niceStep(hi - lo, 4); lo = floor(lo / vStep) * vStep; hi = ceil(hi / vStep) * vStep
        fun y(d: Double) = top + ((d - dMin) / dSpan).toFloat() * (bottom - top)
        fun x(v: Float) = left + ((v - lo) / (hi - lo)).toFloat() * (right - left)

        val dStep = niceStep(dSpan, 8)
        var d = ceil(dMin / dStep) * dStep
        while (d <= dMax + 1e-9) {
            drawLine(grid, Offset(left, y(d)), Offset(right, y(d)), 1f)
            val t = tm.measure(fmt(d, dStep), style)
            drawText(t, topLeft = Offset(left - t.size.width - 6f, y(d) - t.size.height / 2))
            d += dStep
        }
        var g = lo
        while (g <= hi + 1e-9) {
            drawLine(grid, Offset(x(g.toFloat()), top), Offset(x(g.toFloat()), bottom), 1f)
            val t = tm.measure(fmt(g, vStep), style)
            drawText(t, topLeft = Offset(x(g.toFloat()) - t.size.width / 2, top - t.size.height - 4f))
            g += vStep
        }
        markers.forEach { m -> drawLine(Amber.copy(alpha = 0.8f), Offset(left - 5f, y(m)), Offset(left, y(m)), 4f) }
        val idx = depths.indices.sortedBy { depths[it] }
        val path = Path()
        var first = true
        idx.forEach { i ->
            val v = values[i]; if (!v.isFinite()) return@forEach
            val p = Offset(x(v), y(depths[i]))
            if (first) { path.moveTo(p.x, p.y); first = false } else path.lineTo(p.x, p.y)
        }
        drawPath(path, color, style = Stroke(width = 2.2f * density / 1.5f, join = StrokeJoin.Round, cap = StrokeCap.Round))
        drawRect(axisColor.copy(alpha = 0.5f), Offset(left, top), androidx.compose.ui.geometry.Size(right - left, bottom - top), style = Stroke(1.5f))
        val u = tm.measure("m  /  $unit", style)
        drawText(u, topLeft = Offset(4f, 2f))
    }
}

@Composable
fun Sparkline(values: List<Float>, color: Color, modifier: Modifier = Modifier, fill: Boolean = true) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val lo = values.min(); val hi = values.max()
        val span = (hi - lo).takeIf { it > 0.05f } ?: 0.05f
        val dx = size.width / (values.size - 1)
        val path = Path()
        values.forEachIndexed { i, v ->
            val px = i * dx; val py = size.height - (v - lo) / span * size.height * 0.86f - size.height * 0.07f
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        if (fill) {
            val area = Path().apply { addPath(path); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
            drawPath(area, color.copy(alpha = 0.16f))
        }
        drawPath(path, color, style = Stroke(width = 2f * density / 1.5f, join = StrokeJoin.Round))
    }
}

/** Bubble level: the bubble moves away from the low side; centred = phone level. */
@Composable
fun BubbleLevel(pitch: Float, roll: Float, modifier: Modifier = Modifier) {
    val ring = MaterialTheme.colorScheme.outline
    Canvas(modifier) {
        val r = min(size.width, size.height) / 2 - 4f
        val c = center
        val tilt = kotlin.math.sqrt(pitch * pitch + roll * roll)
        val col = if (tilt < 2f) Ok else if (tilt < 10f) Amber else Danger
        drawCircle(ring, r, c, style = Stroke(2f))
        drawCircle(ring.copy(alpha = 0.6f), r * 0.25f, c, style = Stroke(1.5f))
        drawLine(ring.copy(alpha = 0.4f), Offset(c.x - r, c.y), Offset(c.x + r, c.y), 1f)
        drawLine(ring.copy(alpha = 0.4f), Offset(c.x, c.y - r), Offset(c.x, c.y + r), 1f)
        val k = r / 25f
        val bx = (-roll).coerceIn(-25f, 25f) * k
        val bubbleY = pitch.coerceIn(-25f, 25f) * k
        drawCircle(col.copy(alpha = 0.85f), r * 0.2f, Offset(c.x + bx, c.y - bubbleY))
    }
}

/** Compass rose turned so the needle points to north relative to the phone's top edge. */
@Composable
fun CompassDial(azimuth: Float, modifier: Modifier = Modifier) {
    val ring = MaterialTheme.colorScheme.outline
    val tm = rememberTextMeasurer()
    val st = remember { TextStyle(fontSize = 10.sp, color = Danger) }
    Canvas(modifier) {
        val r = min(size.width, size.height) / 2 - 4f
        drawCircle(ring, r, center, style = Stroke(2f))
        rotate(-azimuth, center) {
            for (a in 0 until 360 step 30) rotate(a.toFloat(), center) {
                drawLine(ring, Offset(center.x, center.y - r), Offset(center.x, center.y - r + if (a % 90 == 0) 10f else 5f), 2f)
            }
            val n = Path().apply { moveTo(center.x, center.y - r * 0.78f); lineTo(center.x - r * 0.16f, center.y); lineTo(center.x + r * 0.16f, center.y); close() }
            val s = Path().apply { moveTo(center.x, center.y + r * 0.78f); lineTo(center.x - r * 0.16f, center.y); lineTo(center.x + r * 0.16f, center.y); close() }
            drawPath(n, Danger); drawPath(s, ring)
            val t = tm.measure("N", st)
            drawText(t, topLeft = Offset(center.x - t.size.width / 2, center.y - r * 0.78f - t.size.height - 1f))
        }
        drawLine(Teal, Offset(center.x, 0f), Offset(center.x, 10f), 4f)
    }
}

private fun fmt(v: Double, step: Double): String {
    val dec = max(0, -floor(log10(step)).toInt())
    return String.format(Locale.US, "%.${dec}f", v)
}
