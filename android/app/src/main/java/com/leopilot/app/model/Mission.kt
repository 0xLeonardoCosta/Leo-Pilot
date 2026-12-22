package com.leopilot.app.model

import org.json.JSONArray
import org.json.JSONObject

/** Leitura do arquivo `*.leopilot.json` gerado pelo planejador web (formato versão 1). */

data class WpAction(val type: String, val seconds: Double = 0.0)

data class Waypoint(
    val lat: Double,
    val lon: Double,
    /** Elevação do solo (m, EGM96). */
    val ground: Double,
    /** Altura desejada acima do solo (m). */
    val agl: Double,
    /** Altitude relativa à decolagem de referência do planejamento (m). */
    val altRef: Double,
    val kind: String,
    val heading: Double?,
    val gimbal: Double,
    val speed: Double,
    /** Fotografa no trecho que sai deste waypoint. */
    val photo: Boolean,
    val curve: Double,
    val actions: List<WpAction>,
) {
    val pos get() = LatLon(lat, lon)
}

data class PhotoSettings(val trigger: String, val distance: Double, val interval: Double, val resolution: String)

data class Segment(
    val name: String,
    val heading: Double?,
    val gimbal: Double,
    val photo: PhotoSettings?,
    val waypoints: List<Waypoint>,
)

data class Stage(val name: String, val segments: List<Segment>) {
    val waypoints: List<Waypoint> get() = segments.flatMap { it.waypoints }
}

data class MissionSettings(
    val altitudeMode: String,
    val altitude: Double,
    val captureMode: String,
    val resolution: String,
    val finalAction: String,
    val headingMode: String,
    val trajectory: String,
    val batteryReservePct: Double,
)

/** Drone para o qual a missão foi planejada (câmera em mm). Missões antigas eram todas do Mini 3 Pro. */
data class MissionDrone(
    val name: String = "DJI Mini 3 Pro",
    val products: List<String> = listOf("DJI_MINI_3_PRO"),
    val validated: Boolean = true,
    val sensorW: Double = 9.65,
    val sensorH: Double = 7.24,
    val focal: Double = 6.72,
)

data class Mission(
    val id: String,
    val name: String,
    val type: String,
    val updatedAt: String,
    val settings: MissionSettings,
    val refTakeoff: LatLon,
    val refGround: Double,
    val rthAltitudeRef: Double,
    val maxGround: Double,
    val stages: List<Stage>,
    val terrain: ElevationGrid?,
    val drone: MissionDrone,
    val crsName: String,
    val epsg: Int?,
    val stats: JSONObject,
    val raw: JSONObject,
) {
    val agl get() = settings.altitudeMode == "agl"
    val allWaypoints: List<Waypoint> get() = stages.flatMap { it.waypoints }

    /**
     * Altitude que o drone deve voar, relativa ao ponto REAL de decolagem.
     * @param takeoffGround elevação do solo no ponto real de decolagem (m, EGM96)
     */
    fun targetAlt(w: Waypoint, takeoffGround: Double): Double =
        if (agl) w.ground + w.agl - takeoffGround else w.altRef

    /** Elevação do solo num ponto, pelo terreno embutido; null se fora da grade. */
    fun groundAt(p: LatLon): Double? = terrain?.takeIf { it.contains(p.lat, p.lon) }?.sample(p.lat, p.lon)

    companion object {
        const val FORMAT = "leo-pilot-mission"

        fun parse(text: String): Mission = parse(JSONObject(text))

        fun parse(j: JSONObject): Mission {
            require(j.optString("format") == FORMAT) { "Arquivo não é uma missão Leo Pilot." }
            require(j.optInt("version") == 1) { "Versão de missão não suportada: ${j.optInt("version")}" }
            val s = j.getJSONObject("settings")
            val plan = j.getJSONObject("plan")
            val ref = plan.getJSONObject("refTakeoff")
            val safety = plan.optJSONObject("safety") ?: JSONObject()
            val crs = plan.optJSONObject("crs") ?: JSONObject()
            val stages = plan.getJSONArray("stages").objects().map { st ->
                Stage(st.getString("name"), st.getJSONArray("segments").objects().map { sg ->
                    val ph = sg.optJSONObject("photo")
                    Segment(
                        name = sg.getString("name"),
                        heading = sg.optDoubleOrNull("heading"),
                        gimbal = sg.optDouble("gimbal", -90.0),
                        photo = ph?.let { PhotoSettings(it.optString("trigger", "auto"), it.getDouble("distance"), it.optDouble("interval", 2.0), it.optString("resolution", "12MP")) },
                        waypoints = sg.getJSONArray("waypoints").objects().map { w ->
                            Waypoint(
                                lat = w.getDouble("lat"), lon = w.getDouble("lon"),
                                ground = w.getDouble("ground"), agl = w.getDouble("agl"), altRef = w.getDouble("alt"),
                                kind = w.optString("kind", ""),
                                heading = w.optDoubleOrNull("heading"),
                                gimbal = w.optDouble("gimbal", sg.optDouble("gimbal", -90.0)),
                                speed = w.optDouble("speed", 5.0),
                                photo = w.optBoolean("photo", false),
                                curve = w.optDouble("curve", 0.0),
                                actions = (w.optJSONArray("actions") ?: JSONArray()).objects().map { a ->
                                    WpAction(a.getString("type"), a.optDouble("seconds", 0.0))
                                },
                            )
                        },
                    )
                })
            }
            return Mission(
                id = j.getString("id"),
                name = j.optString("name", "Missão"),
                type = j.optString("type", "area"),
                updatedAt = j.optString("updatedAt", ""),
                settings = MissionSettings(
                    altitudeMode = s.optString("altitudeMode", "agl"),
                    altitude = s.optDouble("altitude", 70.0),
                    captureMode = s.optString("captureMode", "photo"),
                    resolution = s.optString("resolution", "12MP"),
                    finalAction = s.optString("finalAction", "rth"),
                    headingMode = s.optString("headingMode", "locked"),
                    trajectory = s.optString("trajectory", "straight"),
                    batteryReservePct = s.optDouble("batteryReservePct", 30.0),
                ),
                refTakeoff = LatLon(ref.getDouble("lat"), ref.getDouble("lon")),
                refGround = ref.optDouble("ground", 0.0),
                rthAltitudeRef = safety.optDouble("rthAltitudeRef", s.optDouble("altitude", 70.0) + 20),
                maxGround = safety.optDouble("maxGround", ref.optDouble("ground", 0.0)),
                stages = stages,
                terrain = j.optJSONObject("terrain")?.let { ElevationGrid.fromJson(it) },
                drone = plan.optJSONObject("drone")?.let { d ->
                    val p = d.getJSONArray("products")
                    MissionDrone(d.getString("name"), (0 until p.length()).map { p.getString(it) }, d.optBoolean("validated", false),
                        d.getDouble("sensorW"), d.getDouble("sensorH"), d.getDouble("focal"))
                } ?: MissionDrone(),
                crsName = crs.optString("name", ""),
                epsg = if (crs.has("epsg") && !crs.isNull("epsg")) crs.getInt("epsg") else null,
                stats = plan.optJSONObject("stats") ?: JSONObject(),
                raw = j,
            )
        }
    }
}

/** Posição dentro da missão: etapa, segmento e índice do waypoint (para retomar). */
data class MissionCursor(val stage: Int = 0, val segment: Int = 0, val wp: Int = 0) {
    fun toJson() = JSONObject().put("stage", stage).put("segment", segment).put("wp", wp)

    companion object {
        fun fromJson(j: JSONObject) = MissionCursor(j.optInt("stage"), j.optInt("segment"), j.optInt("wp"))
    }
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
fun JSONObject.optDoubleOrNull(k: String): Double? = if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() } else null
