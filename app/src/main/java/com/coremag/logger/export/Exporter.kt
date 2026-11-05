package com.coremag.logger.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.coremag.logger.data.SessionRepository
import com.coremag.logger.model.*
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

enum class ExportFormat(val suffix: String, val label: String, val mime: String, val group: String) {
    CSV("data.csv", "CSV table", "text/csv", "grp_text"),
    TXT("data.txt", "Tab-delimited text with header", "text/plain", "grp_text"),
    JSON("data.json", "JSON (metadata + samples)", "application/json", "grp_text"),
    LAS("log.las", "LAS 2.0 well-log", "text/plain", "grp_text"),
    PDF("striplog.pdf", "PDF strip log + data table", "application/pdf", "grp_vector"),
    SVG("log.svg", "SVG log plot", "image/svg+xml", "grp_vector"),
    DXF("log.dxf", "DXF for CAD (plot + real-unit curves)", "application/dxf", "grp_vector"),
    PNG("striplog.png", "PNG strip log", "image/png", "grp_raster"),
    JPG("striplog.jpg", "JPEG strip log", "image/jpeg", "grp_raster"),
    ZIP("bundle.zip", "ZIP bundle (all formats + original photos)", "application/zip", "grp_archive")
}

class Exporter(private val ctx: Context, private val repo: SessionRepository) {

    fun export(s: Session, formats: Set<ExportFormat>): List<File> {
        val dir = File(ctx.cacheDir, "exports/${s.id}").apply { deleteRecursively(); mkdirs() }
        val base = baseName(s)
        val fit = DepthFit(s)
        val plot = buildLogPlot(s, fit)
        val singles = formats - ExportFormat.ZIP
        val toBuild = if (ExportFormat.ZIP in formats && singles.isEmpty()) ExportFormat.entries - ExportFormat.ZIP else singles
        val built = toBuild.map { f -> File(dir, "${base}_${f.suffix}").also { write(f, it, s, fit, plot) } }
        if (ExportFormat.ZIP in formats) {
            val zip = File(dir, "${base}_${ExportFormat.ZIP.suffix}")
            ZipOutputStream(FileOutputStream(zip)).use { z ->
                built.forEach { f -> z.putNextEntry(ZipEntry(f.name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
                s.snapshots.forEach { sn ->
                    val img = repo.image(s.id, sn.file)
                    if (img.exists()) {
                        z.putNextEntry(ZipEntry("photos/" + photoName(s, fit, sn)))
                        img.inputStream().use { it.copyTo(z) }; z.closeEntry()
                    }
                }
                repo.jsonFile(s.id).takeIf { it.exists() }?.let { j ->
                    z.putNextEntry(ZipEntry("session_raw.json")); j.inputStream().use { it.copyTo(z) }; z.closeEntry()
                }
            }
            return if (singles.isEmpty()) listOf(zip) else built + zip
        }
        return built
    }

    private fun write(f: ExportFormat, out: File, s: Session, fit: DepthFit, plot: Plot) {
        when (f) {
            ExportFormat.CSV -> out.writeText(table(s, fit, ",", header = false))
            ExportFormat.TXT -> out.writeText(table(s, fit, "\t", header = true))
            ExportFormat.JSON -> out.writeText(json(s, fit))
            ExportFormat.LAS -> out.writeText(las(s, fit))
            ExportFormat.SVG -> out.writeText(plot.toSvg())
            ExportFormat.DXF -> out.writeText(plot.toDxf(s, fit))
            ExportFormat.PDF -> pdf(out, s, fit)
            ExportFormat.PNG -> raster(out, s, fit, Bitmap.CompressFormat.PNG)
            ExportFormat.JPG -> raster(out, s, fit, Bitmap.CompressFormat.JPEG)
            ExportFormat.ZIP -> Unit
        }
    }

    // ---------- text ----------

    private val columns = listOf(
        "depth_m", "time_s", "pos_frames", "F_uT", "F_nT", "F_gauss", "X_north_uT", "Y_east_uT", "Z_down_uT",
        "H_uT", "incl_deg", "decl_deg", "Bx_device_uT", "By_device_uT", "Bz_device_uT",
        "pitch_deg", "roll_deg", "tilt_deg", "azimuth_deg", "move_dir_screen_deg", "move_bearing_deg", "mag_accuracy", "FeO_wt_pct"
    )

    private fun values(d: Double, x: Sample, cal: Calibration?): List<String> = listOf(
        n(d, 4), n(x.t, 3), n(x.pos, 4), n(x.f, 3), n(x.f * 1000.0, 1), n(x.f / 100.0, 6),
        n(x.x, 3), n(x.y, 3), n(x.z, 3), n(x.h, 3), n(x.inc, 2), n(x.dec, 2),
        n(x.mx, 3), n(x.my, 3), n(x.mz, 3), n(x.pitch, 2), n(x.roll, 2), n(x.tilt, 2), n(x.azimuth, 2),
        n(x.moveDir, 1), n(x.moveBearing, 1), x.accuracy.toString(), n(cal?.feo(x.f) ?: Float.NaN, 3)
    )

    private fun sorted(s: Session, fit: DepthFit) = s.samples.map { fit.depth(it) to it }.sortedBy { it.first }

    fun table(s: Session, fit: DepthFit, sep: String, header: Boolean): String = buildString {
        if (header) meta(s, fit).forEach { append("# ").append(it).append('\n') }
        append(columns.joinToString(sep)).append('\n')
        sorted(s, fit).forEach { (d, x) -> append(values(d, x, s.calibration).joinToString(sep)).append('\n') }
    }

    private fun meta(s: Session, fit: DepthFit) = listOf(
        "CoreMag Logger export", "project=${s.project}", "hole=${s.holeId}", "box_run=${s.boxId}", "operator=${s.operator}",
        "start_depth_m=${s.startDepth}", "end_depth_m=${s.endDepth}", "logged=${date(s.createdAt)}",
        "duration_s=${n(s.durationS, 1)}", "orientation_mode=${s.mode.name}", "declination_deg=${s.declination}",
        "depth_fit=${fit.method}", "frame=X north, Y east, Z down (level, north-up); F = total field",
        "notes=${s.notes.replace('\n', ' ')}",
        "feo_calibration=" + (s.calibration?.let { it.equation + " R2=" + it.r2 + " n=" + it.standards.size } ?: "none")
    ) + s.lithology.map { "lithology=" + String.format(Locale.US, "%.2f-%.2f m: ", it.from, it.to) + it.text.replace('\n', ' ') }

    private fun json(s: Session, fit: DepthFit): String {
        val o = org.json.JSONObject()
        o.put("project", s.project); o.put("holeId", s.holeId); o.put("boxRun", s.boxId); o.put("operator", s.operator); o.put("notes", s.notes)
        o.put("startDepth_m", s.startDepth); o.put("endDepth_m", s.endDepth); o.put("logged", date(s.createdAt))
        o.put("orientationMode", s.mode.name); o.put("declination_deg", s.declination); o.put("depthFit", fit.method)
        o.put("units", "microtesla; angles in degrees")
        val st = s.samples.map { it.f }.stats()
        o.put("F_stats_uT", org.json.JSONObject().put("min", st.min.toDouble()).put("max", st.max.toDouble())
            .put("mean", st.mean.toDouble()).put("std", st.std.toDouble()))
        val arr = org.json.JSONArray()
        sorted(s, fit).forEach { (d, x) ->
            val r = org.json.JSONObject()
            columns.zip(values(d, x, s.calibration)).forEach { (k, v) -> r.put(k, v.toDoubleOrNull() ?: org.json.JSONObject.NULL) }
            arr.put(r)
        }
        o.put("samples", arr)
        o.put("lithology", org.json.JSONArray().apply {
            s.lithology.forEach { put(org.json.JSONObject().put("from_m", it.from).put("to_m", it.to).put("text", it.text)) }
        })
        s.calibration?.let { o.put("feoCalibration", com.coremag.logger.data.SessionRepository.calToJson(it)) }
        o.put("photos", org.json.JSONArray().apply {
            s.snapshots.forEach { sn ->
                put(org.json.JSONObject().put("file", photoName(s, fit, sn)).put("depth_m", fit.depth(sn)).put("F_uT", sn.f.toDouble()))
            }
        })
        return o.toString(2)
    }

    private fun las(s: Session, fit: DepthFit): String = buildString {
        val rows = sorted(s, fit)
        val strt = rows.firstOrNull()?.first ?: s.startDepth
        val stop = rows.lastOrNull()?.first ?: s.endDepth
        fun line(mn: String, unit: String, value: String, desc: String) =
            append(String.format(Locale.US, " %-5s.%-6s %-24s: %s\n", mn, unit, value, desc))
        append("~VERSION INFORMATION\n")
        line("VERS", "", "2.0", "CWLS LOG ASCII STANDARD - VERSION 2.0")
        line("WRAP", "", "NO", "ONE LINE PER DEPTH STEP")
        append("~WELL INFORMATION\n")
        line("STRT", "M", n(strt, 4), "START DEPTH")
        line("STOP", "M", n(stop, 4), "STOP DEPTH")
        line("STEP", "M", "0.0000", "STEP (0 = IRREGULAR SAMPLING)")
        line("NULL", "", "-999.25", "NULL VALUE")
        line("COMP", "", "", "COMPANY")
        line("WELL", "", s.holeId, "WELL / HOLE")
        line("FLD", "", "", "FIELD")
        line("LOC", "", "", "LOCATION")
        line("SRVC", "", "CoreMag Logger", "SERVICE")
        line("DATE", "", date(s.createdAt), "LOG DATE")
        append("~CURVE INFORMATION\n")
        line("DEPT", "M", "", "Depth (fitted to start/end meterage)")
        line("MAGF", "UT", "", "Total magnetic field F")
        line("MAGX", "UT", "", "North component X (level frame)")
        line("MAGY", "UT", "", "East component Y (level frame)")
        line("MAGZ", "UT", "", "Down component Z (level frame)")
        line("MAGH", "UT", "", "Horizontal intensity H")
        line("INCL", "DEG", "", "Field inclination")
        line("TILT", "DEG", "", "Phone tilt from level")
        if (s.calibration != null) line("FEO", "PCT", "", "FeO wt% from user calibration")
        append("~PARAMETER INFORMATION\n")
        line("BOX", "", s.boxId.ifBlank { "-" }, "Core box / run")
        line("MODE", "", s.mode.name, "Orientation source")
        line("DECL", "DEG", s.declination.toString(), "Declination applied")
        line("PROJ", "", s.project.ifBlank { "-" }, "Project")
        append("~OTHER\n Depth fit: ${fit.method}. ${s.notes.replace('\n', ' ')}\n")
        append("~A  DEPT        MAGF        MAGX        MAGY        MAGZ        MAGH        INCL        TILT" +
            (if (s.calibration != null) "         FEO" else "") + "\n")
        rows.forEach { (d, x) ->
            val vals = listOf<Number>(d, x.f, x.x, x.y, x.z, x.h, x.inc, x.tilt) +
                (s.calibration?.let { listOf<Number>(it.feo(x.f)) } ?: emptyList())
            append(vals.joinToString("") {
                val v = it.toDouble()
                String.format(Locale.US, "%12.4f", if (v.isFinite()) v else -999.25)
            }).append('\n')
        }
    }

    // ---------- graphics ----------

    /** One tall strip-log image (log plot) of the whole run. */
    private fun raster(out: File, s: Session, fit: DepthFit, fmt: Bitmap.CompressFormat) {
        val log = StripLog(s, fit, { repo.image(s.id, it.file) }, StripLog.rasterScale(s, 6000f))
        val sc = 1.5f
        val bmp = Bitmap.createBitmap((log.width * sc).toInt(), ceil(log.totalHeight() * sc).toInt(), Bitmap.Config.RGB_565)
        val c = Canvas(bmp)
        c.scale(sc, sc)
        log.render(c, log.topDepth, log.bottomDepth, withHeader = true)
        FileOutputStream(out).use { bmp.compress(fmt, 92, it) }
        bmp.recycle()
    }

    /** Strip log on A4 pages (header on page 1, column titles on every page), then the data table. */
    private fun pdf(out: File, s: Session, fit: DepthFit) {
        val doc = PdfDocument()
        val pw = 595; val ph = 842
        val log = StripLog(s, fit, { repo.image(s.id, it.file) }, 1000f)
        val sc = pw / log.width
        val pageUnits = ph / sc
        // depth windows per page
        val windows = ArrayList<Pair<Double, Double>>()
        var d = log.topDepth
        var first = true
        while (d < log.bottomDepth - 1e-6 || windows.isEmpty()) {
            val body = pageUnits - log.titleH - log.footerH - (if (first) log.headerH else 0f)
            val e = min(log.bottomDepth, d + body / log.pxPerM)
            windows += d to e
            d = e; first = false
            if (windows.size > 500) break
        }
        var pageNo = 1
        windows.forEachIndexed { i, (a, b) ->
            val pg = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, pageNo++).create())
            pg.canvas.scale(sc, sc)
            log.render(pg.canvas, a, b, withHeader = i == 0, pageNo = i + 1, pages = windows.size)
            doc.finishPage(pg)
        }
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; color = Plot.INK }
        // table pages (decimated to ≤ 300 rows; full data in CSV/TXT/LAS)
        val rows = sorted(s, fit)
        val every = max(1, (rows.size + 299) / 300)
        val dec = rows.filterIndexed { i, _ -> i % every == 0 }
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8.5f; typeface = Typeface.MONOSPACE; color = Plot.INK }
        val cal = s.calibration
        val hdr = String.format(Locale.US, "%9s %9s %9s %9s %9s %8s %7s %7s", "Depth m", "F µT", "X µT", "Y µT", "Z µT", "Incl°", "Tilt°", "Az°") +
            if (cal != null) String.format(Locale.US, " %8s", "FeO %") else ""
        val st = s.samples.map { it.f }.stats()
        dec.chunked(70).forEachIndexed { pi, chunk ->
            val pg = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, pageNo++).create())
            var y = 34f
            pg.canvas.drawText("Data table — hole ${s.holeId}" + if (every > 1) " (every ${every}th sample)" else "", 30f, y, title)
            if (pi == 0) {
                y += 16f
                pg.canvas.drawText(String.format(Locale.US, "F: min %.2f  max %.2f  mean %.2f  std %.3f µT  ·  n = %d  ·  depth fit: %s",
                    st.min, st.max, st.mean, st.std, st.n, fit.method), 30f, y, txt)
            }
            y += 18f; pg.canvas.drawText(hdr, 30f, y, txt); y += 4f
            chunk.forEach { (d, x) ->
                y += 10.5f
                pg.canvas.drawText(String.format(Locale.US, "%9.3f %9.3f %9.3f %9.3f %9.3f %8.2f %7.2f %7.1f",
                    d, x.f, x.x, x.y, x.z, x.inc, x.tilt, x.azimuth) +
                    (cal?.let { String.format(Locale.US, " %8.2f", it.feo(x.f)) } ?: ""), 30f, y, txt)
            }
            doc.finishPage(pg)
        }
        FileOutputStream(out).use { doc.writeTo(it) }
        doc.close()
    }

    /** All photos stacked in depth order, each with the F curve drawn over the core it shows. */
    private fun strip(out: File, s: Session, fit: DepthFit) {
        val snaps = s.snapshots.sortedBy { fit.depth(it) }
        if (snaps.isEmpty()) {
            val b = Bitmap.createBitmap(600, 200, Bitmap.Config.ARGB_8888)
            Canvas(b).apply { drawColor(Color.WHITE); drawText("No photos were captured in this log.", 20f, 100f, Paint().apply { textSize = 24f }) }
            FileOutputStream(out).use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }; b.recycle(); return
        }
        val aspects = snaps.map { if (it.w > 0) it.h.toFloat() / it.w else 4f / 3f }
        val width = min(640f, 12000f / aspects.sum()).toInt().coerceAtLeast(120)
        val heights = aspects.map { (it * width).toInt() }
        val bmp = Bitmap.createBitmap(width, heights.sum(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); c.drawColor(Color.BLACK)
        val (vMin, vMax) = range(s)
        var y = 0f
        snaps.forEachIndexed { i, sn ->
            val cell = RectF(0f, y, width.toFloat(), y + heights[i])
            decode(repo.image(s.id, sn.file), width)?.let { b -> drawSnapshot(c, b, cell, s, fit, sn, vMin, vMax); b.recycle() }
            y += heights[i]
        }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        bmp.recycle()
    }

    private fun drawSnapshot(c: Canvas, bmp: Bitmap, cell: RectF, s: Session, fit: DepthFit, sn: Snapshot, vMin: Float, vMax: Float) {
        val sc = min(cell.width() / bmp.width, cell.height() / bmp.height)
        val w = bmp.width * sc; val h = bmp.height * sc
        val dst = RectF(cell.centerX() - w / 2, cell.centerY() - h / 2, cell.centerX() + w / 2, cell.centerY() + h / 2)
        c.drawBitmap(bmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
        val curve = Overlay.curve(s, fit, sn, Channel.F, vMin, vMax)
        if (curve.points.size > 1) {
            val path = Path()
            curve.points.forEachIndexed { i, (x, y) ->
                val px = dst.left + x * dst.width(); val py = dst.top + y * dst.height()
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            val k = dst.width() / 400f
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 6f * k; color = 0xAA000000.toInt(); strokeJoin = Paint.Join.ROUND })
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * k; color = 0xFFFF8F3D.toInt(); strokeJoin = Paint.Join.ROUND })
        }
        val label = String.format(Locale.US, "%.2f m   F %.2f µT", curve.depthCenter, sn.f)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = max(10f, dst.width() / 22f); color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD }
        val pad = tp.textSize * 0.4f
        val tw = tp.measureText(label)
        c.drawRoundRect(RectF(dst.left + pad, dst.top + pad, dst.left + 3 * pad + tw, dst.top + 2.6f * pad + tp.textSize), pad, pad,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB0000000.toInt() })
        c.drawText(label, dst.left + 2 * pad, dst.top + 1.6f * pad + tp.textSize * 0.9f, tp)
    }

    private fun range(s: Session): Pair<Float, Float> {
        val st = s.samples.map { it.f }.stats()
        val pad = max(0.2f, (st.max - st.min) * 0.05f)
        return (st.min - pad) to (st.max + pad)
    }

    private fun decode(f: File, maxW: Int): Bitmap? {
        if (!f.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= maxW) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun photoName(s: Session, fit: DepthFit, sn: Snapshot) =
        String.format(Locale.US, "%s_%09.3fm_F%.2fuT.jpg", s.holeId.safe(), fit.depth(sn), sn.f)

    // ---------- delivery ----------

    fun share(files: List<File>) {
        if (files.isEmpty()) return
        val auth = ctx.packageName + ".fileprovider"
        val uris = ArrayList(files.map { FileProvider.getUriForFile(ctx, auth, it) })
        val intent = if (uris.size == 1) Intent(Intent.ACTION_SEND).apply {
            type = mimeOf(files[0]); putExtra(Intent.EXTRA_STREAM, uris[0])
        } else Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"; putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(intent, "Export core log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Copies files to Downloads/CoreMag/<hole>; returns the folder shown to the user. */
    fun saveToDownloads(files: List<File>, s: Session): String {
        val sub = "CoreMag/${s.holeId.safe()}"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cr = ctx.contentResolver
            files.forEach { f ->
                val cv = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(f))
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + sub)
                }
                cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)?.let { uri ->
                    cr.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } }
                }
            }
            return "Download/$sub"
        }
        val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), sub).apply { mkdirs() }
        files.forEach { it.copyTo(File(dir, it.name), overwrite = true) }
        return dir.path
    }

    private fun mimeOf(f: File) = ExportFormat.entries.firstOrNull { f.name.endsWith(it.suffix) }?.mime ?: "application/octet-stream"

    companion object {
        fun baseName(s: Session) = "${s.holeId.safe()}_${n(s.startDepth, 2)}-${n(s.endDepth, 2)}m"
        private fun String.safe() = replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "core" }
        private fun date(t: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(t))
        private fun n(v: Number, d: Int): String {
            val x = v.toDouble()
            return if (x.isFinite()) String.format(Locale.US, "%.${d}f", x) else ""
        }
    }
}
