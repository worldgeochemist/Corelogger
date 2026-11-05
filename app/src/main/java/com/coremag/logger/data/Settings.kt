package com.coremag.logger.data

import android.content.Context
import com.coremag.logger.model.Standard
import org.json.JSONArray
import org.json.JSONObject

/** Small app-wide settings: UI language and the FeO calibration standards. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("coremag_settings", Context.MODE_PRIVATE)

    var language: String
        get() = prefs.getString("lang", "") ?: ""
        set(v) { prefs.edit().putString("lang", v).apply() }

    var standards: List<Standard>
        get() = runCatching {
            val a = JSONArray(prefs.getString("standards", "[]"))
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i); Standard(o.optString("name"), o.getDouble("feo"), o.getDouble("f"))
            }
        }.getOrDefault(emptyList())
        set(v) {
            val a = JSONArray()
            v.forEach { a.put(JSONObject().put("name", it.name).put("feo", it.feo).put("f", it.f)) }
            prefs.edit().putString("standards", a.toString()).apply()
        }
}
