package com.coremag.logger.export

import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.coremag.logger.model.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.*

/**
 * Classic strip log ("log plot") of one core run, drawn in design units 1000 wide:
 *
 *   HEADER   project · hole ID · operator · box/run · from–to (m) · date · method · calibration
 *   COLUMNS  depth scale (1 m major, 0.1 m minor) | core photo | lithology | magnetic digits | magnetic graph
 *
 * [render] draws any depth window, so the same code makes one tall raster image or a multi-page PDF.
 */
class StripLog(
    private val s: Session,
    private val fit: DepthFit,
    private val imageLoader: (Snapshot) -> File,
    /** Design units per metre of core. */
    val pxPerM: Float
) {
    val width = 1000f
    val headerH = 230f
    val titleH = 64f
    val footerH = 36f

    private val dTop = min(s.startDepth, s.endDepth)
    private val dBot = max(s.startDepth, s.endDepth)
    private val cal = s.calibration

    // column x positions
    private val cDepth = 0f to 90f
    private val cPhoto = 90f to 330f
    private val cLith = 330f to 520f
    private val cDigit = 520f to (if (cal != null) 700f else 640f)
    private val cGraph = cDigit.second to 1000f

    private val rows: List<Pair<Double, Sample>> = s.samples.map { fit.depth(it) to it }.sortedBy { it.first }

    // value range of F for the graph
    private val fLo: Double; private val fHi: Double; private val fStep: Double
    init {
        val st = s.samples.map { it.f }.filter { it.isFinite() }.stats()
        var lo = st.min.toDouble(); var hi = st.max.toDouble()
        if (hi - lo < 0.5) { val c = (hi + lo) / 2; lo = c - 0.25; hi = c + 0.25 }
        fStep = niceStep(hi - lo, 4)
        fLo = floor(lo / fStep) * fStep; fHi = ceil(hi / fStep) * fStep
    }

    fun bodyHeight(d0: Double, d1: Double) = ((d1 - d0) * pxPerM).toFloat()
    fun totalHeight() = headerH + titleH + bodyHeight(dTop, dBot) + footerH
    val topDepth get() = dTop
    val bottomDepth get() = dBot

    private val ink = Plot.INK; private val grid = Plot.GRID; private val frame = Plot.FRAME
    private fun paint(size: Float, bold: Boolean = false, color: Int = ink, align: Paint.Align = Paint.Align.LEFT) =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; this.color = color; textAlign = align
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    private fun stroke(color: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; this.color = color; strokeWidth = w }
    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }

    /**
     * Draws depths [d0, d1] starting at y = 0 of the canvas (design units).
     * With [withHeader] the header block is drawn first; column titles are always drawn.
     * Returns the height used.
     */
    fun render(c: Canvas, d0: Double, d1: Double, withHeader: Boolean, pageNo: Int = 0, pages: Int = 0): Float {
        c.drawColor(Color.WHITE)
        var y = 0f
        if (withHeader) { drawHeader(c); y += headerH }
        drawTitles(c, y); y += titleH
        val bodyTop = y
        val bodyH = bodyHeight(d0, d1)
        fun yOf(d: Double) = bodyTop + ((d - d0) * pxPerM).toFloat()

        c.save()
        c.clipRect(0f, bodyTop, width, bodyTop + bodyH)
        drawPhotos(c, d0, d1, ::yOf)
        drawGrid(c, d0, d1, ::yOf, bodyTop, bodyH)
        drawLithology(c, d0, d1, ::yOf)
        drawDigits(c, d0, d1, ::yOf)
        drawGraph(c, d0, d1, ::yOf)
        c.restore()
        drawDepthScale(c, d0, d1, ::yOf)

        // column frames
        val fr = stroke(frame, 1.6f)
        for ((a, b) in listOf(cDepth, cPhoto, cLith, cDigit, cGraph)) c.drawRect(a, bodyTop, b, bodyTop + bodyH, fr)
        y = bodyTop + bodyH
        val foot = paint(11f, color = frame)
        c.drawText("CoreMag Logger · ${s.holeId} · " + String.format(Locale.US, "%.2f–%.2f m", d0, d1) +
            if (pages > 1) "  ·  page $pageNo / $pages" else "", 8f, y + 22f, foot)
        return y + footerH
    }

    private fun drawHeader(c: Canvas) {
        c.drawRect(0f, 0f, width, headerH, fill(0xFFF3F6F6.toInt()))
        c.drawText("MAGNETIC CORE LOG", 16f, 40f, paint(26f, bold = true))
        c.drawText("CoreMag Logger", width - 16f, 40f, paint(14f, color = frame, align = Paint.Align.RIGHT))
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(s.createdAt))
        val cells = listOf(
            "Project" to s.project.ifBlank { "—" }, "Hole ID" to s.holeId.ifBlank { "—" },
            "Operator" to s.operator.ifBlank { "—" }, "Box / run" to s.boxId.ifBlank { "—" },
            "From – To (m)" to String.format(Locale.US, "%.2f – %.2f", s.startDepth, s.endDepth),
            "Logged" to date,
            "Orientation" to s.mode.label, "Depth fit" to fit.method,
            "FeO calibration" to (cal?.let { it.equation + String.format(Locale.US, "  (R² %.3f, n %d)", it.r2, it.standards.size) } ?: "none")
        )
        val colW = width / 3; val rowH = 52f; val top = 58f
        val lab = paint(11f, color = frame); val v = paint(17f, bold = true)
        cells.forEachIndexed { i, (k, value) ->
            val cx = (i % 3) * colW; val cy = top + (i / 3) * rowH
            c.drawRect(cx + 4f, cy, cx + colW - 4f, cy + rowH - 6f, stroke(grid, 1.2f))
            c.drawText(k.uppercase(Locale.US), cx + 12f, cy + 16f, lab)
            c.drawText(ellipsize(value, v, colW - 24f), cx + 12f, cy + 38f, v)
        }
        c.drawLine(0f, headerH - 1f, width, headerH - 1f, stroke(frame, 2f))
    }

    private fun drawTitles(c: Canvas, y: Float) {
        c.drawRect(0f, y, width, y + titleH, fill(0xFFE6ECEC.toInt()))
        val t = paint(13f, bold = true, align = Paint.Align.CENTER)
        val sub = paint(10f, color = frame, align = Paint.Align.CENTER)
        fun title(col: Pair<Float, Float>, a: String, b: String) {
            val mid = (col.first + col.second) / 2
            c.drawText(a, mid, y + 24f, t); c.drawText(b, mid, y + 42f, sub)
        }
        title(cDepth, "DEPTH", "m")
        title(cPhoto, "CORE PHOTO", "")
        title(cLith, "LITHOLOGY", "notes")
        title(cDigit, "MAGNETICS", if (cal != null) "F µT   FeO %" else "F µT")
        // graph title + value scale
        val g0 = cGraph.first + 14f; val g1 = cGraph.second - 14f
        c.drawText("TOTAL FIELD F (µT)" + if (cal != null) " / FeO (wt%)" else "", (g0 + g1) / 2, y + 18f, t)
        val ax = paint(10f, align = Paint.Align.CENTER)
        val axF = paint(10f, color = 0xFFC0392B.toInt(), align = Paint.Align.CENTER)
        var v = fLo
        while (v <= fHi + 1e-9) {
            val x = gx(v.toFloat())
            c.drawText(fmt(v, fStep), x, y + 36f, ax)
            cal?.let { c.drawText(String.format(Locale.US, "%.1f", it.feo(v.toFloat())), x, y + 52f, axF) }
            v += fStep
        }
        c.drawLine(0f, y + titleH, width, y + titleH, stroke(frame, 1.6f))
    }

    private fun gx(v: Float): Float {
        val g0 = cGraph.first + 14f; val g1 = cGraph.second - 14f
        return g0 + ((v - fLo) / (fHi - fLo)).toFloat() * (g1 - g0)
    }

    private fun drawGrid(c: Canvas, d0: Double, d1: Double, yOf: (Double) -> Float, top: Float, h: Float) {
        val minor = stroke(0xFFEDF0F0.toInt(), 0.8f); val major = stroke(grid, 1.2f); val metre = stroke(0xFF9AA5A8.toInt(), 1.6f)
        var d = ceil(d0 * 10 - 1e-9) / 10
        while (d <= d1 + 1e-9) {
            val y = yOf(d)
            val k = (d * 10).roundToLong()
            val p = when { k % 10 == 0L -> metre; k % 5 == 0L -> major; else -> minor }
            for (col in listOf(cLith, cDigit, cGraph)) c.drawLine(col.first, y, col.second, y, p)
            d += 0.1
        }
        var v = fLo
        while (v <= fHi + 1e-9) { val x = gx(v.toFloat()); c.drawLine(x, top, x, top + h, minor); v += fStep }
    }

    private fun drawDepthScale(c: Canvas, d0: Double, d1: Double, yOf: (Double) -> Float) {
        val x1 = cDepth.second
        val big = paint(16f, bold = true, align = Paint.Align.RIGHT)
        val small = paint(10f, color = frame, align = Paint.Align.RIGHT)
        val tick = stroke(ink, 1.2f); val tickBig = stroke(ink, 2.2f)
        var d = ceil(d0 * 10 - 1e-9) / 10
        while (d <= d1 + 1e-9) {
            val y = yOf(d)
            val k = (d * 10).roundToLong()
            when {
                k % 10 == 0L -> { c.drawLine(x1 - 26f, y, x1, y, tickBig); c.drawText(String.format(Locale.US, "%.0f", d), x1 - 30f, y + 6f, big) }
                k % 5 == 0L -> { c.drawLine(x1 - 16f, y, x1, y, tick); if (pxPerM >= 300) c.drawText(String.format(Locale.US, "%.1f", d), x1 - 20f, y + 4f, small) }
                else -> { c.drawLine(x1 - 9f, y, x1, y, tick); if (pxPerM >= 700) c.drawText(String.format(Locale.US, "%.1f", d), x1 - 13f, y + 4f, small) }
            }
            d += 0.1
        }
        // exact run limits
        val lim = paint(10f, bold = true, color = 0xFF006B5F.toInt(), align = Paint.Align.LEFT)
        for (e in listOf(s.startDepth, s.endDepth)) if (e in d0..d1) {
            val y = yOf(e); c.drawLine(0f, y, cGraph.second, y, stroke(0xFF006B5F.toInt(), 1.4f))
            c.drawText(String.format(Locale.US, "%.2f", e), 4f, y - 3f, lim)
        }
    }

    /** Photos placed over the depth interval each one covers, rotated so depth runs downward. */
    private fun drawPhotos(c: Canvas, d0: Double, d1: Double, yOf: (Double) -> Float) {
        c.drawRect(cPhoto.first, yOf(d0), cPhoto.second, yOf(d1), fill(0xFF2A3133.toInt()))
        val snaps = s.snapshots.sortedBy { fit.depth(it) }
        val pfill = Paint(Paint.FILTER_BITMAP_FLAG)
        for (sn in snaps) {
            val oc = Overlay.curve(s, fit, sn, Channel.F, 0f, 1f)
            val a = min(oc.depthA, oc.depthB); val b = max(oc.depthA, oc.depthB)
            if (b < d0 || a > d1) continue
            val file = imageLoader(sn)
            val bmp = decode(file, 480) ?: continue
            val rot = when (s.axis) {        // make "depth increases" point down the page
                CoreAxis.DOWN -> 0f; CoreAxis.UP -> 180f; CoreAxis.RIGHT -> 90f; CoreAxis.LEFT -> 270f
            }
            val r = if (rot == 0f) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot) }, true)
            val top = yOf(a); val bottom = max(yOf(b), top + 4f)
            c.drawBitmap(r, null, RectF(cPhoto.first + 2f, top, cPhoto.second - 2f, bottom), pfill)
            c.drawLine(cPhoto.first, top, cPhoto.second, top, stroke(0x88FFFFFF.toInt(), 1f))
            if (r != bmp) r.recycle()
            bmp.recycle()
        }
    }

    private fun drawLithology(c: Canvas, d0: Double, d1: Double, yOf: (Double) -> Float) {
        val tp = paint(13f)
        val w = (cLith.second - cLith.first - 16f).toInt()
        val intervals = s.lithology.sortedBy { it.from }
        val box = stroke(frame, 1.2f)
        if (intervals.isEmpty() && s.notes.isNotBlank()) {
            drawWrapped(c, s.notes, tp, cLith.first + 8f, yOf(d0) + 8f, w, (yOf(d1) - yOf(d0) - 16f).toInt())
            return
        }
        for (l in intervals) {
            if (l.to < d0 || l.from > d1) continue
            val top = yOf(max(l.from, d0)); val bot = yOf(min(l.to, d1))
            c.drawLine(cLith.first, yOf(l.from), cLith.second, yOf(l.from), box)
            c.drawLine(cLith.first, yOf(l.to), cLith.second, yOf(l.to), box)
            drawWrapped(c, String.format(Locale.US, "%.2f–%.2f m\n", l.from, l.to) + l.text, tp,
                cLith.first + 8f, top + 6f, w, (bot - top - 10f).toInt())
        }
    }

    private fun drawWrapped(c: Canvas, text: String, tp: TextPaint, x: Float, y: Float, w: Int, maxH: Int) {
        if (maxH < 10 || w < 20) return
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, tp, w)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
        c.save(); c.translate(x, y); c.clipRect(0, 0, w, maxH); layout.draw(c); c.restore()
    }

    /** Mean F (and FeO) per depth bin, as numbers. */
    private fun drawDigits(c: Canvas, d0: Double, d1: Double, yOf: (Double) -> Float) {
        val rowH = 20f
        val step = listOf(0.01, 0.02, 0.025, 0.05, 0.1, 0.2, 0.25, 0.5, 1.0).first { it * pxPerM >= rowH }
        val pf = paint(12f, align = Paint.Align.RIGHT); pf.typeface = Typeface.MONOSPACE
        val pfe = paint(12f, color = 0xFFC0392B.toInt(), align = Paint.Align.RIGHT); pfe.typeface = Typeface.MONOSPACE
        val xF = if (cal != null) cDigit.first + 82f else cDigit.second - 12f
        val xFe = cDigit.second - 10f
        var b = floor(d0 / step) * step
        var i = 0
        while (b < d1 - 1e-9) {
            val e = b + step
            val vals = rows.filter { it.first >= b && it.first < e }.map { it.second.f }
            if (vals.isNotEmpty()) {
                val m = vals.average().toFloat()
                val y = yOf(b + step / 2) + 4f
                if (i % 2 == 0) c.drawRect(cDigit.first, yOf(b), cDigit.second, yOf(e), fill(0xFFF6F8F8.toInt()))
                c.drawText(String.format(Locale.US, "%.2f", m), xF, y, pf)
                cal?.let { c.drawText(String.format(Locale.US, "%.2f", it.feo(m)), xFe, y, pfe) }
            }
            b = e; i++
        }
    }

    private fun drawGraph(c: Canvas, d0: Double, d1: Double, yOf: (Double) -> Float) {
        val sel = rows.filter { it.first >= d0 - 0.05 && it.first <= d1 + 0.05 }
        if (sel.size < 2) return
        val path = Path()
        sel.forEachIndexed { i, (d, x) ->
            val px = gx(x.f); val py = yOf(d)
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        c.drawPath(path, stroke(0xFFFF8F3D.toInt(), 2.4f).apply { strokeJoin = Paint.Join.ROUND })
    }

    private fun decode(f: File, maxW: Int): Bitmap? {
        if (!f.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var sample = 1
        while (max(o.outWidth, o.outHeight) / (sample * 2) >= maxW) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun ellipsize(t: String, p: Paint, w: Float): String {
        if (p.measureText(t) <= w) return t
        var s2 = t
        while (s2.isNotEmpty() && p.measureText("$s2…") > w) s2 = s2.dropLast(1)
        return "$s2…"
    }

    private fun fmt(v: Double, step: Double): String {
        val dec = max(0, -floor(log10(step)).toInt())
        return String.format(Locale.US, "%.${dec}f", v)
    }

    companion object {
        /** Scale for a single raster image: as detailed as possible within [maxHeight] pixels. */
        fun rasterScale(s: Session, maxHeight: Float = 9000f): Float {
            val len = abs(s.endDepth - s.startDepth).coerceAtLeast(0.1)
            return (((maxHeight - 330f) / len).toFloat()).coerceIn(150f, 1500f)
        }
    }
}
