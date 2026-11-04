package com.coremag.logger.camera

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.coremag.logger.model.CoreAxis
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Optical-flow movement detector for sliding the phone along a core.
 *
 * Each camera frame is reduced to a row profile and a column profile of brightness; the shift
 * between consecutive profiles (normalised cross-correlation, sub-pixel peak) gives the scene
 * motion in x and y. Phone motion is the opposite of scene motion. Displacements are expressed
 * in "frame widths" (fraction of the portrait image width), so no lens calibration is needed:
 * the depth fit later scales the travelled distance onto the start/end meterage.
 */
class MotionAnalyzer(
    private val axisProvider: () -> CoreAxis,
    private val onSnapshot: (Bitmap, Double) -> Unit
) : ImageAnalysis.Analyzer {

    @Volatile var position = 0.0; private set         // along-core, frame widths
    @Volatile var direction = Float.NaN; private set  // deg clockwise from top edge
    @Volatile var speed = 0.0; private set            // frame widths per second (along axis)
    @Volatile var quality = 0f; private set           // 0..1 tracking confidence
    @Volatile var motionX = 0f; private set           // last phone motion vector on screen (frames/s)
    @Volatile var motionY = 0f; private set

    @Volatile var snapshotStep = 0.5       // take a photo every this many frame widths
    @Volatile var snapshotEveryS = 0.0     // optional time-based photo interval (0 = off)
    @Volatile private var active = false
    @Volatile private var snapRequested = false

    private var prevCol: FloatArray? = null
    private var prevRow: FloatArray? = null
    private var lastNs = 0L
    private var lastSnapPos = Double.NaN
    private var lastSnapNs = 0L

    fun begin() { position = 0.0; lastSnapPos = Double.NaN; lastSnapNs = 0L; active = true }
    fun end() { active = false }
    fun requestSnapshot() { snapRequested = true }

    override fun analyze(image: ImageProxy) {
        try {
            track(image)
            maybeSnapshot(image)
        } catch (_: Throwable) {
        } finally {
            image.close()
        }
    }

    private fun track(image: ImageProxy) {
        val plane = image.planes[0]
        val buf = plane.buffer
        val rs = plane.rowStride; val ps = plane.pixelStride
        val w = image.width; val h = image.height
        val step = 4
        val cw = w / step; val ch = h / step
        val col = FloatArray(cw); val row = FloatArray(ch)
        for (j in 0 until ch) {
            val base = j * step * rs
            var rsum = 0f
            for (i in 0 until cw) {
                val v = (buf.get(base + i * step * ps).toInt() and 0xFF).toFloat()
                col[i] += v; rsum += v
            }
            row[j] = rsum
        }
        val okC = normalize(col); val okR = normalize(row)
        val now = SystemClock.elapsedRealtimeNanos()
        val pc = prevCol; val pr = prevRow
        if (pc != null && pr != null && pc.size == cw && pr.size == ch && okC && okR) {
            val (sx, qx) = bestShift(pc, col, cw / 5)
            val (sy, qy) = bestShift(pr, row, ch / 5)
            quality = min(qx, qy).coerceIn(0f, 1f)
            if (quality > 0.55f) {
                val dxImg = sx * step; val dyImg = sy * step
                val rot = image.imageInfo.rotationDegrees
                val (dxS, dyS) = when (rot) {           // sensor image -> portrait screen
                    90 -> -dyImg to dxImg
                    180 -> -dxImg to -dyImg
                    270 -> dyImg to -dxImg
                    else -> dxImg to dyImg
                }
                val screenW = if (rot == 90 || rot == 270) h else w
                val px = -dxS / screenW        // phone motion = - scene motion
                val py = -dyS / screenW
                val ax = axisProvider()
                val along = px * ax.sx + py * ax.sy
                if (active) position += along
                val dt = ((now - lastNs) / 1e9).coerceAtLeast(1e-3)
                speed = along / dt
                motionX = (px / dt).toFloat(); motionY = (py / dt).toFloat()
                direction = if (hypot(px, py) > 0.0015f)
                    ((Math.toDegrees(atan2(px.toDouble(), -py.toDouble())) + 360.0) % 360.0).toFloat()
                else Float.NaN
            } else {
                speed = 0.0; motionX = 0f; motionY = 0f
            }
        }
        prevCol = col; prevRow = row; lastNs = now
    }

    private fun maybeSnapshot(image: ImageProxy) {
        if (!active && !snapRequested) return
        val now = SystemClock.elapsedRealtimeNanos()
        val byDistance = active && (lastSnapPos.isNaN() || abs(position - lastSnapPos) >= snapshotStep)
        val byTime = active && snapshotEveryS > 0 && (now - lastSnapNs) / 1e9 >= snapshotEveryS
        if (!(byDistance || byTime || snapRequested)) return
        snapRequested = false
        lastSnapPos = position; lastSnapNs = now
        val src = image.toBitmap()
        val m = Matrix()
        val scale = min(1f, 1080f / max(src.width, src.height))
        m.postScale(scale, scale)
        m.postRotate(image.imageInfo.rotationDegrees.toFloat())
        val bmp = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (bmp != src) src.recycle()
        onSnapshot(bmp, position)
    }

    /** Zero-mean, unit-variance in place. Returns false for texture-less frames. */
    private fun normalize(a: FloatArray): Boolean {
        var mean = 0.0
        for (v in a) mean += v
        mean /= a.size
        var ss = 0.0
        for (i in a.indices) { val d = a[i] - mean; a[i] = d.toFloat(); ss += d * d }
        val sd = sqrt(ss / a.size)
        if (sd < 1e-6) return false
        for (i in a.indices) a[i] = (a[i] / sd).toFloat()
        // Profiles are sums of ~100 pixels; below this spread the frame is too uniform to track.
        return sd > 20.0
    }

    /** Shift s such that cur[i + s] ≈ prev[i]; returns (sub-pixel shift, correlation peak). */
    private fun bestShift(prev: FloatArray, cur: FloatArray, maxS: Int): Pair<Float, Float> {
        val n = prev.size
        val corr = FloatArray(2 * maxS + 1)
        var best = 0; var bestV = -2f
        for (k in 0..2 * maxS) {
            val s = k - maxS
            val i0 = max(0, -s); val i1 = min(n, n - s)
            var acc = 0f
            for (i in i0 until i1) acc += prev[i] * cur[i + s]
            val c = acc / max(1, i1 - i0)
            corr[k] = c
            if (c > bestV) { bestV = c; best = k }
        }
        var sub = 0f
        if (best in 1 until corr.size - 1) {
            val a = corr[best - 1]; val b = corr[best]; val c = corr[best + 1]
            val den = a - 2 * b + c
            if (abs(den) > 1e-6f) sub = (0.5f * (a - c) / den).coerceIn(-0.5f, 0.5f)
        }
        return (best - maxS + sub) to bestV
    }
}
