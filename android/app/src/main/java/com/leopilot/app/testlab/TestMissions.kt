package com.leopilot.app.testlab

import com.leopilot.app.model.Geo
import com.leopilot.app.model.LatLon
import com.leopilot.app.model.Mission
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/**
 * Missões sintéticas da bateria de testes, com geometria e relevo conhecidos:
 * linhas leste-oeste ao norte da casa, sobre uma RAMPA (o solo sobe 25 cm por metro para leste),
 * para medir se a altitude acompanha o terreno.
 */
object TestMissions {
    const val AGL = 25.0
    const val SPEED = 5.0
    const val PHOTO_SPACING = 10.0
    const val LINE_LEN = 80.0

    /** Elevação do solo (m) a `east` metros a leste da casa: rampa de 25% entre −100 e +100 m. */
    fun ground(east: Double): Double = 10.0 + 0.25 * (east.coerceIn(-100.0, 100.0) + 100.0)

    private fun terrain(home: LatLon): JSONObject {
        val step = 10.0
        val n = 121 // ±600 m
        val sw = Geo.offset(home, -600.0, -600.0)
        val dLat = Geo.offset(home, 0.0, step).lat - home.lat
        val dLon = Geo.offset(home, step, 0.0).lon - home.lon
        val bytes = ByteArray(n * n * 2)
        for (r in 0 until n) for (c in 0 until n) {
            val east = -600.0 + c * step
            val v = (ground(east) * 10).toInt()
            val i = (r * n + c) * 2
            bytes[i] = (v and 0xff).toByte(); bytes[i + 1] = ((v shr 8) and 0xff).toByte()
        }
        return JSONObject().put("source", "teste").put("south", sw.lat).put("west", sw.lon).put("dLat", dLat).put("dLon", dLon)
            .put("rows", n).put("cols", n).put("encoding", "int16-dm-base64-le").put("data", Base64.getEncoder().encodeToString(bytes))
    }

    private fun wp(home: LatLon, east: Double, north: Double, kind: String, photo: Boolean, heading: Double): JSONObject {
        val p = Geo.offset(home, east, north)
        val g = ground(east)
        return JSONObject().put("lat", p.lat).put("lon", p.lon).put("ground", g).put("agl", AGL).put("alt", g + AGL - ground(0.0))
            .put("kind", kind).put("heading", heading).put("gimbal", -90.0).put("speed", SPEED).put("photo", photo).put("curve", 0.0)
            .put("actions", JSONArray())
    }

    /** Uma linha de `LINE_LEN` m na latitude `north`, com waypoints de terreno a cada 20 m. */
    private fun line(home: LatLon, north: Double, westToEast: Boolean, out: JSONArray, lastOfMission: Boolean) {
        val xs = (0..4).map { -LINE_LEN / 2 + it * LINE_LEN / 4 }.let { if (westToEast) it else it.reversed() }
        xs.forEachIndexed { i, x ->
            val kind = when (i) { 0 -> "start"; xs.size - 1 -> "line-end"; else -> "terrain" }
            out.put(wp(home, x, north, kind, photo = i < xs.size - 1, heading = 90.0))
        }
    }

    private fun stageJson(name: String, home: LatLon, norths: List<Double>): JSONObject {
        val wps = JSONArray()
        norths.forEachIndexed { k, n -> line(home, n, k % 2 == 0, wps, k == norths.size - 1) }
        val seg = JSONObject().put("name", "Grade de teste").put("heading", 90.0).put("gimbal", -90.0)
            .put("photo", JSONObject().put("trigger", "distance").put("distance", PHOTO_SPACING).put("interval", PHOTO_SPACING / SPEED).put("resolution", "12MP"))
            .put("waypoints", wps)
        return JSONObject().put("name", name).put("segments", JSONArray().put(seg))
    }

    private fun mission(id: String, name: String, home: LatLon, stages: List<JSONObject>, finalAction: String): Mission {
        val photos = stages.sumOf { st -> st.getJSONArray("segments").getJSONObject(0).getJSONArray("waypoints").length() } * 2
        val j = JSONObject()
            .put("format", Mission.FORMAT).put("version", 1).put("id", id).put("name", name).put("type", "area").put("updatedAt", "teste")
            .put("settings", JSONObject().put("altitudeMode", "agl").put("altitude", AGL).put("captureMode", "photo").put("resolution", "12MP")
                .put("finalAction", finalAction).put("headingMode", "locked").put("trajectory", "straight").put("batteryReservePct", 30))
            .put("plan", JSONObject()
                .put("refTakeoff", JSONObject().put("lat", home.lat).put("lon", home.lon).put("ground", ground(0.0)))
                .put("safety", JSONObject().put("rthAltitudeRef", 60).put("maxGround", ground(LINE_LEN)))
                .put("crs", JSONObject().put("name", "SIRGAS 2000 / UTM").put("epsg", JSONObject.NULL))
                .put("stats", JSONObject().put("time", 240).put("photos", photos).put("usableMinPerBattery", 24))
                .put("stages", JSONArray(stages)))
            .put("terrain", terrain(home))
        return Mission.parse(j)
    }

    /** M1: 3 linhas (uma etapa), termina voltando para casa. */
    fun m1(home: LatLon) = mission("teste-claude-m1", "Teste Claude M1", home, listOf(stageJson("Etapa 1", home, listOf(30.0, 45.0, 60.0))), "rth")

    /** M2: 2 etapas de 1 linha cada (testa troca de etapa e checkpoint após pousar). */
    fun m2(home: LatLon) = mission("teste-claude-m2", "Teste Claude M2", home,
        listOf(stageJson("Etapa 1", home, listOf(80.0)), stageJson("Etapa 2", home, listOf(95.0))), "rth")
}
