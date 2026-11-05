package com.coremag.logger.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** How the phone's orientation (tilt + north) is obtained for the frame correction. */
enum class OrientationMode(val label: String, val description: String) {
    MAGNETIC(
        "Gravity + magnetometer",
        "Tilt from gravity, north from the magnetometer itself (classic compass). Simple, but north follows the local field."
    ),
    FUSED(
        "Fused rotation vector",
        "Android sensor fusion of gyro, gravity and magnetometer. Smoother; north is still magnetic."
    ),
    GYRO_LOCKED(
        "Gyro-locked north",
        "Gyro + gravity only. Point the phone's top edge to north once and tap 'Zero north'. Heading then stays fixed even over strongly magnetic core."
    )
}

/** Where the along-core position (and so the depth) comes from. */
enum class DepthSource(val label: String) {
    CAMERA("Camera motion"),
    TIME("Time (uniform speed)")
}

/** Direction on the portrait screen toward which depth increases along the core. */
enum class CoreAxis(val label: String, val sx: Float, val sy: Float) {
    UP("Top edge", 0f, -1f),
    DOWN("Bottom edge", 0f, 1f),
    LEFT("Left edge", -1f, 0f),
    RIGHT("Right edge", 1f, 0f);

    val vertical get() = this == UP || this == DOWN
}

/**
 * One logged sample. Magnetic values in microtesla (µT).
 * x, y, z are the tilt- and heading-corrected components in a level, north-up frame:
 * X = north, Y = east, Z = down (geomagnetic NED convention).
 */
data class Sample(
    val t: Double,          // seconds since start
    val pos: Double,        // along-core camera position, in frame widths
    val mx: Float, val my: Float, val mz: Float,   // raw device-frame field
    val x: Float, val y: Float, val z: Float,      // corrected field
    val f: Float,           // total field |B|
    val h: Float,           // horizontal intensity
    val inc: Float,         // inclination, degrees (positive down)
    val dec: Float,         // declination of the measured field, degrees
    val pitch: Float, val roll: Float, val azimuth: Float,
    val moveDir: Float,     // direction of phone motion on screen, deg clockwise from top edge (NaN = still)
    val accuracy: Int       // Android magnetometer accuracy 0..3
) {
    val tilt: Float
        get() {
            val p = Math.toRadians(pitch.toDouble()); val r = Math.toRadians(roll.toDouble())
            return Math.toDegrees(kotlin.math.acos((kotlin.math.cos(p) * kotlin.math.cos(r)).coerceIn(-1.0, 1.0))).toFloat()
        }
    /** Compass bearing of the motion (valid when the phone is near level, screen up). */
    val moveBearing: Float get() = if (moveDir.isNaN()) Float.NaN else (azimuth + moveDir + 720f) % 360f
}

data class Snapshot(
    val file: String,
    val t: Double,
    val pos: Double,
    val f: Float,
    val w: Int,
    val h: Int
)

data class Session(
    val id: String,
    val holeId: String,
    val project: String = "",
    val boxId: String = "",
    val operator: String = "",
    val notes: String = "",
    val startDepth: Double,
    val endDepth: Double,
    val mode: OrientationMode = OrientationMode.MAGNETIC,
    val declination: Double = 0.0,
    val depthSource: DepthSource = DepthSource.CAMERA,
    val axis: CoreAxis = CoreAxis.UP,
    val sampleHz: Int = 10,
    val snapStep: Double = 0.5,
    val createdAt: Long = System.currentTimeMillis(),
    val durationS: Double = 0.0,
    val samples: List<Sample> = emptyList(),
    val snapshots: List<Snapshot> = emptyList(),
    val lithology: List<LithInterval> = emptyList(),
    val calibration: Calibration? = null
)

/** Rock description for one depth interval, printed in the strip log. */
data class LithInterval(val from: Double, val to: Double, val text: String)

/** One reference sample of known FeO content measured with the phone. */
data class Standard(val name: String, val feo: Double, val f: Double)

/** Linear calibration FeO (wt%) = a + b * F (µT), fitted by least squares to the standards. */
data class Calibration(val standards: List<Standard>, val a: Double, val b: Double, val r2: Double) {
    fun feo(f: Float): Float = if (f.isFinite()) (a + b * f).toFloat() else Float.NaN
    val equation: String
        get() = String.format(java.util.Locale.US, "FeO = %.4f %s %.5f × F", a, if (b < 0) "−" else "+", abs(b))

    companion object {
        fun fit(stds: List<Standard>): Calibration? {
            val pts = stds.filter { it.f.isFinite() && it.feo.isFinite() }
            if (pts.size < 2) return null
            val n = pts.size.toDouble()
            val mx = pts.sumOf { it.f } / n; val my = pts.sumOf { it.feo } / n
            var sxx = 0.0; var sxy = 0.0; var syy = 0.0
            for (p in pts) { sxx += (p.f - mx) * (p.f - mx); sxy += (p.f - mx) * (p.feo - my); syy += (p.feo - my) * (p.feo - my) }
            if (sxx < 1e-9) return null
            val b = sxy / sxx; val a = my - b * mx
            val r2 = if (syy < 1e-12) 1.0 else (sxy * sxy) / (sxx * syy)
            return Calibration(pts, a, b, r2)
        }
    }
}

/**
 * Fits the logged data onto the start and end meterage.
 * Camera mode: depth is linear in the along-core camera position, so the first sample sits at the
 * start depth and the last sample at the end depth; back-and-forth movement is honoured.
 * Time mode (or when the camera registered almost no motion): depth is linear in time.
 */
class DepthFit(private val s: Session) {
    private val p0 = s.samples.firstOrNull()?.pos ?: 0.0
    private val p1 = s.samples.lastOrNull()?.pos ?: 0.0
    private val t0 = s.samples.firstOrNull()?.t ?: 0.0
    private val t1 = s.samples.lastOrNull()?.t ?: 0.0
    val usesCamera: Boolean = s.depthSource == DepthSource.CAMERA && abs(p1 - p0) > 0.05
    val cameraFallback: Boolean = s.depthSource == DepthSource.CAMERA && !usesCamera

    fun depth(t: Double, pos: Double): Double {
        val span = s.endDepth - s.startDepth
        val u = if (usesCamera) (pos - p0) / (p1 - p0)
        else if (t1 > t0) (t - t0) / (t1 - t0) else 0.0
        return s.startDepth + u * span
    }

    fun depth(sample: Sample) = depth(sample.t, sample.pos)
    fun depth(snap: Snapshot) = depth(snap.t, snap.pos)

    /** Key + argument for the translated UI text. */
    val methodKey: Pair<String, String>
        get() = when {
            usesCamera -> "fit_camera" to "%.2f".format(java.util.Locale.US, abs(p1 - p0))
            cameraFallback -> "fit_fallback" to ""
            else -> "fit_time" to ""
        }

    val method: String
        get() = when {
            usesCamera -> "camera motion (%.2f frame widths travelled)".format(java.util.Locale.US, abs(p1 - p0))
            cameraFallback -> "time (camera saw too little motion)"
            else -> "time (uniform speed)"
        }
}

data class Stats(val n: Int, val min: Float, val max: Float, val mean: Float, val std: Float)

fun List<Float>.stats(): Stats {
    if (isEmpty()) return Stats(0, 0f, 0f, 0f, 0f)
    var mn = Float.MAX_VALUE; var mx = -Float.MAX_VALUE; var sum = 0.0
    for (v in this) { mn = min(mn, v); mx = max(mx, v); sum += v }
    val mean = sum / size
    var ss = 0.0
    for (v in this) ss += (v - mean) * (v - mean)
    return Stats(size, mn, mx, mean.toFloat(), sqrt(ss / max(1, size - 1)).toFloat())
}

/** Selectable data channels for plots and overlays. Label is a translation key: "ch_" + name. */
enum class Channel(val label: String, val unit: String, val color: Long) {
    F("Total F", "µT", 0xFFFF8F3D),
    X("X north", "µT", 0xFF4F9DFF),
    Y("Y east", "µT", 0xFF3CCB7F),
    Z("Z down", "µT", 0xFFB57BFF),
    H("Horizontal H", "µT", 0xFF4FD8C4),
    INC("Inclination", "°", 0xFFFFD54F),
    FEO("FeO", "wt%", 0xFFE5534B);

    fun value(x: Sample, cal: Calibration?): Float = when (this) {
        F -> x.f; X -> x.x; Y -> x.y; Z -> x.z; H -> x.h; INC -> x.inc
        FEO -> cal?.feo(x.f) ?: Float.NaN
    }

    companion object {
        fun available(cal: Calibration?) = entries.filter { it != FEO || cal != null }
    }
}

/** Curve of a channel drawn over a core photo, in normalized image coordinates (0..1). */
data class OverlayCurve(
    val points: List<Pair<Float, Float>>,
    val depthCenter: Double,
    val depthA: Double,
    val depthB: Double
)

object Overlay {
    fun curve(
        s: Session, fit: DepthFit, snap: Snapshot,
        channel: Channel, vMin: Float, vMax: Float
    ): OverlayCurve {
        val span = (vMax - vMin).takeIf { it > 1e-6f } ?: 1f
        val aspect = if (snap.w > 0) snap.h.toDouble() / snap.w else 4.0 / 3.0
        val uv: List<Pair<Float, Float>>
        val dA: Double; val dB: Double
        if (fit.usesCamera) {
            // The photo covers 'ext' frame widths of core along the axis, centred on the capture position.
            val ext = if (s.axis.vertical) aspect else 1.0
            val lo = snap.pos - ext / 2
            uv = s.samples.filter { it.pos >= lo && it.pos <= lo + ext }
                .map { ((it.pos - lo) / ext).toFloat() to (channel.value(it, s.calibration) - vMin) / span }
            dA = fit.depth(snap.t, lo); dB = fit.depth(snap.t, lo + ext)
        } else {
            val sorted = s.snapshots.sortedBy { it.t }
            val i = sorted.indexOf(snap)
            val tFirst = s.samples.firstOrNull()?.t ?: 0.0
            val tLast = s.samples.lastOrNull()?.t ?: 0.0
            val lo = if (i > 0) (sorted[i - 1].t + snap.t) / 2 else tFirst
            val hi = if (i in 0 until sorted.size - 1) (snap.t + sorted[i + 1].t) / 2 else tLast
            val w = (hi - lo).takeIf { it > 1e-6 } ?: 1.0
            uv = s.samples.filter { it.t in lo..hi }
                .map { ((it.t - lo) / w).toFloat() to (channel.value(it, s.calibration) - vMin) / span }
            dA = fit.depth(lo, 0.0); dB = fit.depth(hi, 0.0)
        }
        val pts = uv.sortedBy { it.first }.map { (u, v0) ->
            val v = v0.coerceIn(0f, 1f)
            when (s.axis) {
                CoreAxis.UP -> (0.08f + 0.84f * v) to (1f - u)
                CoreAxis.DOWN -> (0.08f + 0.84f * v) to u
                CoreAxis.RIGHT -> u to (0.92f - 0.84f * v)
                CoreAxis.LEFT -> (1f - u) to (0.92f - 0.84f * v)
            }
        }
        return OverlayCurve(pts, fit.depth(snap), dA, dB)
    }
}
