package com.coremag.logger.export

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import com.coremag.logger.model.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.*

/**
 * Device-independent drawing (lines + text). One description is rendered to SVG, DXF,
 * PDF and PNG/JPEG so every export shows the same log.
 */
class Plot(val w: Float, val h: Float) {
    sealed interface Item
    class Poly(val layer: String, val pts: FloatArray, val color: Int, val width: Float, val dash: Boolean) : Item
    class Label(
        val layer: String, val x: Float, val y: Float, val text: String,
        val size: Float, val color: Int, val anchor: Int, val bold: Boolean
    ) : Item

    val items = mutableListOf<Item>()

    fun line(layer: String, x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float = 1f, dash: Boolean = false) {
        items += Poly(layer, floatArrayOf(x1, y1, x2, y2), color, width, dash)
    }
    fun poly(layer: String, pts: FloatArray, color: Int, width: Float = 1.5f) {
        if (pts.size >= 4) items += Poly(layer, pts, color, width, false)
    }
    fun rect(layer: String, x: Float, y: Float, w: Float, h: Float, color: Int, width: Float = 1f) {
        items += Poly(layer, floatArrayOf(x, y, x + w, y, x + w, y + h, x, y + h, x, y), color, width, false)
    }
    /** anchor: 0 = start, 1 = middle, 2 = end. y is the text baseline. */
    fun text(layer: String, x: Float, y: Float, s: String, size: Float, color: Int = INK, anchor: Int = 0, bold: Boolean = false) {
        items += Label(layer, x, y, s, size, color, anchor, bold)
    }

    companion object {
        const val INK = 0xFF1B2326.toInt()
        const val GRID = 0xFFD5DADC.toInt()
        const val FRAME = 0xFF59666B.toInt()
    }
}

fun niceStep(range: Double, target: Int): Double {
    if (range <= 0 || range.isNaN()) return 1.0
    val raw = range / target
    val mag = 10.0.pow(floor(log10(raw)))
    val r = raw / mag
    val s = when { r < 1.5 -> 1.0; r < 3.0 -> 2.0; r < 7.0 -> 5.0; else -> 10.0 }
    return s * mag
}

private fun fmt(v: Double, step: Double): String {
    val dec = max(0, -floor(log10(step)).toInt())
    return String.format(Locale.US, "%.${dec}f", v)
}

/** Classic vertical log: depth increasing downward, track 1 = total field, track 2 = X/Y/Z. */
fun buildLogPlot(s: Session, fit: DepthFit): Plot {
    val p = Plot(760f, 1100f)
    val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(s.createdAt))
    p.text("TITLE", 40f, 42f, "CoreMag magnetic core log", 22f, bold = true)
    p.text("TITLE", 40f, 68f,
        "Hole ${s.holeId}${if (s.boxId.isNotBlank()) "  ·  Box/Run ${s.boxId}" else ""}  ·  " +
            "${fmtM(s.startDepth)} – ${fmtM(s.endDepth)} m  ·  $date", 13f)
    p.text("TITLE", 40f, 88f,
        "Orientation: ${s.mode.label}  ·  Declination ${"%.1f".format(Locale.US, s.declination)}°  ·  " +
            "${s.samples.size} samples  ·  Depth fit: ${fit.method}", 11f, Plot.FRAME)

    val top = 150f; val bot = p.h - 50f
    val dMin = min(s.startDepth, s.endDepth); val dMax = max(s.startDepth, s.endDepth)
    val dSpan = (dMax - dMin).takeIf { it > 0 } ?: 1.0
    fun yOf(d: Double) = top + ((d - dMin) / dSpan).toFloat() * (bot - top)

    val rows = s.samples.map { fit.depth(it) to it }.sortedBy { it.first }
    val t1x = 100f; val t1w = 300f
    val t2x = 430f; val t2w = 290f

    // depth axis + horizontal grid
    val dStep = niceStep(dSpan, 12)
    var d = ceil(dMin / dStep) * dStep
    while (d <= dMax + 1e-9) {
        val y = yOf(d)
        p.line("GRID", t1x, y, t1x + t1w, y, Plot.GRID, 0.6f)
        p.line("GRID", t2x, y, t2x + t2w, y, Plot.GRID, 0.6f)
        p.text("AXIS", t1x - 8f, y + 4f, fmt(d, dStep), 11f, anchor = 2)
        d += dStep
    }
    p.text("AXIS", t1x - 8f, top - 12f, "Depth (m)", 11f, anchor = 2, bold = true)

    fun track(x0: Float, w: Float, title: String, chans: List<Channel>) {
        val vals = rows.flatMap { r -> chans.map { it.value(r.second, s.calibration) } }.filter { it.isFinite() }
        var lo = vals.minOrNull()?.toDouble() ?: 0.0
        var hi = vals.maxOrNull()?.toDouble() ?: 1.0
        if (hi - lo < 0.5) { val c = (hi + lo) / 2; lo = c - 0.25; hi = c + 0.25 }
        val step = niceStep(hi - lo, 4)
        lo = floor(lo / step) * step; hi = ceil(hi / step) * step
        fun xOf(v: Float) = x0 + ((v - lo) / (hi - lo)).toFloat() * w
        var g = lo
        while (g <= hi + 1e-9) {
            val x = xOf(g.toFloat())
            p.line("GRID", x, top, x, bot, Plot.GRID, 0.6f)
            p.text("AXIS", x, top - 6f, fmt(g, step), 10f, anchor = 1)
            g += step
        }
        p.text("AXIS", x0 + w / 2, top - 26f, title, 12f, anchor = 1, bold = true)
        chans.forEachIndexed { i, c ->
            val pts = FloatArray(rows.size * 2)
            rows.forEachIndexed { k, r -> pts[2 * k] = xOf(c.value(r.second, s.calibration)); pts[2 * k + 1] = yOf(r.first) }
            p.poly("CURVE_${c.name}", pts, c.color.toInt(), if (chans.size == 1) 1.8f else 1.3f)
            if (chans.size > 1) {
                val lx = x0 + i * (w / chans.size)
                p.line("LEGEND", lx, top - 50f, lx + 18f, top - 50f, c.color.toInt(), 3f)
                p.text("LEGEND", lx + 22f, top - 46f, c.label, 10f)
            }
        }
        p.rect("FRAME", x0, top, w, bot - top, Plot.FRAME, 1.2f)
    }
    track(t1x, t1w, "Total field F (µT)", listOf(Channel.F))
    track(t2x, t2w, "Components (µT)", listOf(Channel.X, Channel.Y, Channel.Z))

    // photo positions as ticks on the depth axis
    s.snapshots.forEach { sn ->
        val y = yOf(fit.depth(sn))
        p.line("PHOTOS", t1x - 4f, y, t1x, y, 0xFFFF8F3D.toInt(), 2f)
    }
    p.text("TITLE", 40f, p.h - 18f, "Generated by CoreMag Logger · field in a level, north-up frame (X north, Y east, Z down)", 9f, Plot.FRAME)
    return p
}

private fun fmtM(v: Double) = String.format(Locale.US, "%.2f", v)

// ---------- renderers ----------

fun Plot.toSvg(): String = buildString {
    append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"${w.toInt()}\" height=\"${h.toInt()}\" viewBox=\"0 0 $w $h\">\n")
    append("<rect width=\"100%\" height=\"100%\" fill=\"#ffffff\"/>\n")
    for (it in items) when (it) {
        is Plot.Poly -> {
            append("<polyline fill=\"none\" stroke=\"").append(hex(it.color)).append("\" stroke-width=\"").append(it.width)
            append("\" stroke-linejoin=\"round\"")
            if (it.dash) append(" stroke-dasharray=\"4 4\"")
            append(" points=\"")
            var i = 0
            while (i < it.pts.size) { append(r2(it.pts[i])).append(',').append(r2(it.pts[i + 1])).append(' '); i += 2 }
            append("\"/>\n")
        }
        is Plot.Label -> {
            val anchor = when (it.anchor) { 1 -> "middle"; 2 -> "end"; else -> "start" }
            append("<text x=\"${r2(it.x)}\" y=\"${r2(it.y)}\" font-family=\"Roboto, Arial, sans-serif\" font-size=\"${it.size}\" ")
            append("text-anchor=\"$anchor\" fill=\"${hex(it.color)}\"")
            if (it.bold) append(" font-weight=\"bold\"")
            append(">").append(esc(it.text)).append("</text>\n")
        }
    }
    append("</svg>\n")
}

fun Plot.draw(c: Canvas, scale: Float, dx: Float = 0f, dy: Float = 0f) {
    c.save(); c.translate(dx, dy); c.scale(scale, scale)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val path = Path()
    for (it in items) when (it) {
        is Plot.Poly -> {
            paint.style = Paint.Style.STROKE; paint.color = it.color; paint.strokeWidth = it.width
            paint.strokeJoin = Paint.Join.ROUND
            paint.pathEffect = if (it.dash) DashPathEffect(floatArrayOf(4f, 4f), 0f) else null
            path.reset(); path.moveTo(it.pts[0], it.pts[1])
            var i = 2
            while (i < it.pts.size) { path.lineTo(it.pts[i], it.pts[i + 1]); i += 2 }
            c.drawPath(path, paint)
        }
        is Plot.Label -> {
            paint.style = Paint.Style.FILL; paint.color = it.color; paint.textSize = it.size; paint.pathEffect = null
            paint.typeface = if (it.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            paint.textAlign = when (it.anchor) { 1 -> Paint.Align.CENTER; 2 -> Paint.Align.RIGHT; else -> Paint.Align.LEFT }
            c.drawText(it.text, it.x, it.y, paint)
        }
    }
    c.restore()
}

/** AutoCAD R12 DXF: the drawn log (y flipped) plus real-unit data layers (x = value µT, y = -depth m). */
fun Plot.toDxf(s: Session, fit: DepthFit): String = buildString {
    fun g(code: Int, v: Any) { append(code).append('\n').append(v).append('\n') }
    g(0, "SECTION"); g(2, "HEADER"); g(9, "\$ACADVER"); g(1, "AC1009"); g(0, "ENDSEC")
    g(0, "SECTION"); g(2, "ENTITIES")
    for (it in items) when (it) {
        is Plot.Poly -> {
            g(0, "POLYLINE"); g(8, "PLOT_" + it.layer); g(62, aci(it.color)); g(66, 1); g(70, 0)
            var i = 0
            while (i < it.pts.size) {
                g(0, "VERTEX"); g(8, "PLOT_" + it.layer); g(10, r2(it.pts[i])); g(20, r2(h - it.pts[i + 1])); g(30, 0)
                i += 2
            }
            g(0, "SEQEND"); g(8, "PLOT_" + it.layer)
        }
        is Plot.Label -> {
            g(0, "TEXT"); g(8, "PLOT_" + it.layer); g(62, aci(it.color))
            g(10, r2(it.x)); g(20, r2(h - it.y)); g(30, 0); g(40, r2(it.size * 0.72f))
            g(1, it.text.replace("µ", "u").replace("°", "%%d").replace("–", "-").replace("·", "|"))
            if (it.anchor != 0) { g(72, it.anchor); g(11, r2(it.x)); g(21, r2(h - it.y)); g(31, 0) }
        }
    }
    val rows = s.samples.map { fit.depth(it) to it }.sortedBy { it.first }
    for (c in listOf(Channel.F, Channel.X, Channel.Y, Channel.Z)) {
        if (rows.size < 2) break
        g(0, "POLYLINE"); g(8, "DATA_${c.name}_uT_vs_minus_depth_m"); g(62, aci(c.color.toInt())); g(66, 1); g(70, 0)
        rows.forEach { (d, sm) ->
            g(0, "VERTEX"); g(8, "DATA_${c.name}_uT_vs_minus_depth_m")
            g(10, String.format(Locale.US, "%.4f", c.value(sm, s.calibration))); g(20, String.format(Locale.US, "%.4f", -d)); g(30, 0)
        }
        g(0, "SEQEND")
    }
    g(0, "ENDSEC"); g(0, "EOF")
}

private fun aci(color: Int): Int {
    val r = (color shr 16) and 0xFF; val gg = (color shr 8) and 0xFF; val b = color and 0xFF
    val table = listOf(1 to intArrayOf(255, 0, 0), 2 to intArrayOf(255, 255, 0), 3 to intArrayOf(0, 255, 0),
        4 to intArrayOf(0, 255, 255), 5 to intArrayOf(0, 0, 255), 6 to intArrayOf(255, 0, 255),
        7 to intArrayOf(0, 0, 0), 8 to intArrayOf(128, 128, 128), 9 to intArrayOf(192, 192, 192),
        30 to intArrayOf(255, 127, 0))
    return table.minBy { (_, c) -> (c[0] - r) * (c[0] - r) + (c[1] - gg) * (c[1] - gg) + (c[2] - b) * (c[2] - b) }.first
}

private fun hex(c: Int) = String.format("#%06X", c and 0xFFFFFF)
private fun r2(v: Float) = String.format(Locale.US, "%.2f", v)
private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
