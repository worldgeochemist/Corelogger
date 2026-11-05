package com.coremag.logger.data

import android.content.Context
import com.coremag.logger.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Stores each logging session as sessions/<id>/session.json plus JPEG photos in sessions/<id>/images/ */
class SessionRepository(context: Context) {
    private val root = File(context.filesDir, "sessions").apply { mkdirs() }

    fun dir(id: String) = File(root, id).apply { mkdirs() }
    fun imagesDir(id: String) = File(dir(id), "images").apply { mkdirs() }
    fun image(id: String, name: String) = File(File(root, id), "images/$name")
    fun jsonFile(id: String) = File(File(root, id), "session.json")

    @Synchronized
    fun save(s: Session) {
        val tmp = File(dir(s.id), "session.json.tmp")
        tmp.writeText(toJson(s).toString())
        tmp.renameTo(jsonFile(s.id))
    }

    fun list(): List<Session> =
        root.listFiles()?.filter { it.isDirectory }?.mapNotNull { load(it.name) }
            ?.sortedByDescending { it.createdAt } ?: emptyList()

    fun load(id: String): Session? = runCatching {
        fromJson(JSONObject(jsonFile(id).readText()))
    }.getOrNull()

    fun delete(id: String) { File(root, id).deleteRecursively() }

    companion object {
        fun toJson(s: Session): JSONObject = JSONObject().apply {
            put("format", "coremag-session-1")
            put("id", s.id); put("holeId", s.holeId); put("project", s.project); put("boxId", s.boxId)
            put("operator", s.operator); put("notes", s.notes)
            put("startDepth", s.startDepth); put("endDepth", s.endDepth)
            put("mode", s.mode.name); put("declination", s.declination)
            put("depthSource", s.depthSource.name); put("axis", s.axis.name)
            put("sampleHz", s.sampleHz); put("snapStep", s.snapStep)
            put("createdAt", s.createdAt); put("durationS", s.durationS)
            put("sampleFields", JSONArray(SAMPLE_FIELDS))
            put("samples", JSONArray().apply {
                s.samples.forEach { x ->
                    put(JSONArray().apply {
                        put(x.t); put(x.pos)
                        put(x.mx.d()); put(x.my.d()); put(x.mz.d())
                        put(x.x.d()); put(x.y.d()); put(x.z.d())
                        put(x.f.d()); put(x.h.d()); put(x.inc.d()); put(x.dec.d())
                        put(x.pitch.d()); put(x.roll.d()); put(x.azimuth.d())
                        put(if (x.moveDir.isNaN()) JSONObject.NULL else x.moveDir.d())
                        put(x.accuracy)
                    })
                }
            })
            put("lithology", JSONArray().apply {
                s.lithology.forEach { l -> put(JSONObject().put("from", l.from).put("to", l.to).put("text", l.text)) }
            })
            s.calibration?.let { put("calibration", calToJson(it)) }
            put("snapshots", JSONArray().apply {
                s.snapshots.forEach { p ->
                    put(JSONObject().apply {
                        put("file", p.file); put("t", p.t); put("pos", p.pos)
                        put("f", p.f.d()); put("w", p.w); put("h", p.h)
                    })
                }
            })
        }

        fun fromJson(o: JSONObject): Session {
            val sa = o.getJSONArray("samples")
            val samples = ArrayList<Sample>(sa.length())
            for (i in 0 until sa.length()) {
                val a = sa.getJSONArray(i)
                fun f(k: Int) = a.optDouble(k, Double.NaN).toFloat()
                samples += Sample(
                    a.getDouble(0), a.getDouble(1),
                    f(2), f(3), f(4), f(5), f(6), f(7), f(8), f(9), f(10), f(11),
                    f(12), f(13), f(14), f(15), a.optInt(16, 0)
                )
            }
            val pa = o.optJSONArray("snapshots") ?: JSONArray()
            val snaps = (0 until pa.length()).map { i ->
                val p = pa.getJSONObject(i)
                Snapshot(p.getString("file"), p.getDouble("t"), p.getDouble("pos"),
                    p.getDouble("f").toFloat(), p.optInt("w"), p.optInt("h"))
            }
            val la = o.optJSONArray("lithology") ?: JSONArray()
            val lith = (0 until la.length()).map { i ->
                val l = la.getJSONObject(i)
                LithInterval(l.getDouble("from"), l.getDouble("to"), l.optString("text"))
            }
            return Session(
                id = o.getString("id"), holeId = o.optString("holeId"), project = o.optString("project"),
                boxId = o.optString("boxId"),
                lithology = lith, calibration = o.optJSONObject("calibration")?.let { calFromJson(it) },
                operator = o.optString("operator"), notes = o.optString("notes"),
                startDepth = o.getDouble("startDepth"), endDepth = o.getDouble("endDepth"),
                mode = enumValueOrDefault(o.optString("mode"), OrientationMode.MAGNETIC),
                declination = o.optDouble("declination", 0.0),
                depthSource = enumValueOrDefault(o.optString("depthSource"), DepthSource.CAMERA),
                axis = enumValueOrDefault(o.optString("axis"), CoreAxis.UP),
                sampleHz = o.optInt("sampleHz", 10), snapStep = o.optDouble("snapStep", 0.5),
                createdAt = o.optLong("createdAt"), durationS = o.optDouble("durationS", 0.0),
                samples = samples, snapshots = snaps
            )
        }

        fun calToJson(c: Calibration): JSONObject = JSONObject().apply {
            put("a", c.a); put("b", c.b); put("r2", c.r2)
            put("standards", JSONArray().apply {
                c.standards.forEach { put(JSONObject().put("name", it.name).put("feo", it.feo).put("f", it.f)) }
            })
        }

        fun calFromJson(o: JSONObject): Calibration? = runCatching {
            val a = o.getJSONArray("standards")
            val stds = (0 until a.length()).map { i ->
                val j = a.getJSONObject(i); Standard(j.optString("name"), j.getDouble("feo"), j.getDouble("f"))
            }
            Calibration(stds, o.getDouble("a"), o.getDouble("b"), o.optDouble("r2", 0.0))
        }.getOrNull()

        val SAMPLE_FIELDS = listOf(
            "t_s", "pos_frames", "Bx_dev_uT", "By_dev_uT", "Bz_dev_uT",
            "X_north_uT", "Y_east_uT", "Z_down_uT", "F_uT", "H_uT", "incl_deg", "decl_deg",
            "pitch_deg", "roll_deg", "azimuth_deg", "move_dir_deg", "mag_accuracy"
        )

        private fun Float.d(): Double = if (isNaN() || isInfinite()) 0.0 else Math.round(this * 10000.0) / 10000.0

        private inline fun <reified T : Enum<T>> enumValueOrDefault(name: String, def: T): T =
            runCatching { enumValueOf<T>(name) }.getOrDefault(def)
    }
}
