package com.leopilot.app.mission

import com.leopilot.app.model.LatLon
import com.leopilot.app.model.MissionCursor
import com.leopilot.app.model.Utm
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Evento do histórico do voo (vai para o arquivo da missão no Drive, campo `flightLog`). */
data class LogEvent(
    val time: Long,
    val type: String,
    val cursor: MissionCursor?,
    val pos: LatLon?,
    val altRel: Double?,
    val battery: Int?,
    val note: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("time", iso(time)).put("type", type)
        .put("stage", cursor?.stage?.plus(1)).put("segment", cursor?.segment?.plus(1)).put("wp", cursor?.wp?.plus(1))
        .put("lat", pos?.lat).put("lon", pos?.lon).put("alt_rel", altRel).put("battery", battery).put("note", note)

    companion object {
        fun fromJson(j: JSONObject) = LogEvent(
            time = parseIso(j.optString("time")),
            type = j.optString("type"),
            cursor = if (j.has("stage") && !j.isNull("stage")) MissionCursor(j.optInt("stage") - 1, j.optInt("segment") - 1, j.optInt("wp") - 1) else null,
            pos = if (j.has("lat") && !j.isNull("lat")) LatLon(j.getDouble("lat"), j.getDouble("lon")) else null,
            altRel = if (j.has("alt_rel") && !j.isNull("alt_rel")) j.getDouble("alt_rel") else null,
            battery = if (j.has("battery") && !j.isNull("battery")) j.getInt("battery") else null,
            note = j.optString("note"),
        )
    }
}

/** Foto disparada pelo app, com a posição do drone no momento. */
data class PhotoRecord(
    val seq: Int, val time: Long, val pos: LatLon, val altRel: Double,
    /** Altitude ortométrica estimada = solo na decolagem (modelo de terreno) + altitude relativa. */
    val altAbs: Double, val yaw: Double, val gimbal: Double, var cameraIndex: Int? = null,
)

/**
 * Checkpoint: posição exata onde a missão foi interrompida, no meio da linha.
 * A altitude é guardada como ortométrica (solo + altura), para valer mesmo decolando de outro lugar.
 */
data class ResumePoint(val lat: Double, val lon: Double, val altAbs: Double, val byPilot: Boolean, val time: Long) {
    val pos get() = LatLon(lat, lon)
    fun toJson(): JSONObject = JSONObject().put("lat", lat).put("lon", lon).put("altAbs", altAbs).put("byPilot", byPilot).put("time", time)
    companion object {
        fun fromJson(j: JSONObject) = ResumePoint(j.getDouble("lat"), j.getDouble("lon"), j.getDouble("altAbs"), j.optBoolean("byPilot"), j.optLong("time"))
    }
}

/** Progresso salvo de uma missão: ponto para retomar + histórico. Fica no armazenamento do app. */
class MissionProgress(val missionId: String, dir: File) {
    private val file = File(dir, "progress_$missionId.json")
    var resume: MissionCursor? = null
    /** Checkpoint dentro do trecho `resume` (null = retomar do início do trecho). */
    var point: ResumePoint? = null
    val events = mutableListOf<LogEvent>()
    val photos = mutableListOf<PhotoRecord>()

    init { load() }

    private fun load() {
        if (!file.exists()) return
        runCatching {
            val j = JSONObject(file.readText())
            resume = j.optJSONObject("resume")?.let { MissionCursor.fromJson(it) }
            point = j.optJSONObject("point")?.let { ResumePoint.fromJson(it) }
            j.optJSONArray("events")?.let { a -> for (i in 0 until a.length()) events += LogEvent.fromJson(a.getJSONObject(i)) }
            j.optJSONArray("photos")?.let { a ->
                for (i in 0 until a.length()) {
                    val p = a.getJSONObject(i)
                    photos += PhotoRecord(p.getInt("seq"), p.getLong("time"), LatLon(p.getDouble("lat"), p.getDouble("lon")), p.getDouble("altRel"), p.getDouble("altAbs"), p.optDouble("yaw"), p.optDouble("gimbal"), if (p.has("cameraIndex")) p.getInt("cameraIndex") else null)
                }
            }
        }
    }

    @Synchronized
    fun save() {
        val j = JSONObject()
        resume?.let { j.put("resume", it.toJson()) }
        point?.let { j.put("point", it.toJson()) }
        j.put("events", JSONArray(events.map { it.toJson() }))
        j.put("photos", JSONArray(photos.map {
            JSONObject().put("seq", it.seq).put("time", it.time).put("lat", it.pos.lat).put("lon", it.pos.lon)
                .put("altRel", it.altRel).put("altAbs", it.altAbs).put("yaw", it.yaw).put("gimbal", it.gimbal).put("cameraIndex", it.cameraIndex)
        }))
        file.writeText(j.toString())
    }

    fun clear() { resume = null; point = null; events.clear(); photos.clear(); file.delete() }

    /** Trocas de bateria: cada novo início depois do primeiro, com a carga antes e depois. */
    fun batterySwaps(): List<Pair<LogEvent?, LogEvent>> {
        val out = mutableListOf<Pair<LogEvent?, LogEvent>>()
        var lastBefore: LogEvent? = null
        var started = false
        for (e in events) {
            when (e.type) {
                "inicio", "retomada" -> { if (started) out += lastBefore to e; started = true }
                "bateria_baixa", "pausa", "manual", "fim_etapa", "rth" -> lastBefore = e
            }
        }
        return out
    }

    /** CSV das fotos em SIRGAS 2000 / UTM, para importar no Agisoft Metashape (Reference → Import). */
    fun photosCsv(): String {
        val sb = StringBuilder()
        val first = photos.firstOrNull()
        val zone = first?.let { Utm.zoneFor(it.pos.lon) }
        val crs = first?.let { Utm.from(it.pos.lat, it.pos.lon) }
        sb.append("# ${crs?.crsName ?: "SIRGAS 2000 / UTM"} (EPSG:${crs?.epsg ?: "?"}) — altitude ortométrica estimada (terreno + barômetro)\n")
        sb.append("label,easting,northing,altitude,lat,lon,alt_rel,yaw,gimbal_pitch,time\n")
        for (p in photos) {
            val u = Utm.from(p.pos.lat, p.pos.lon, zone)
            val label = p.cameraIndex?.let { djiFileName(it) } ?: "foto_seq_${p.seq}"
            sb.append(String.format(Locale.US, "%s,%.3f,%.3f,%.2f,%.8f,%.8f,%.2f,%.1f,%.1f,%s\n",
                label, u.easting, u.northing, p.altAbs, p.pos.lat, p.pos.lon, p.altRel, p.yaw, p.gimbal, iso(p.time)))
        }
        return sb.toString()
    }

    fun eventsJson(): JSONArray = JSONArray(events.map { it.toJson() })
}

private val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)
fun iso(t: Long): String = synchronized(isoFmt) { isoFmt.format(Date(t)) }
fun parseIso(s: String): Long = runCatching { synchronized(isoFmt) { isoFmt.parse(s)!!.time } }.getOrDefault(0L)
fun localTime(t: Long): String = SimpleDateFormat("HH:mm:ss", Locale("pt", "BR")).apply { timeZone = TimeZone.getDefault() }.format(Date(t))

/**
 * Nome do arquivo na câmera a partir do índice do SDK: os 16 bits de baixo são o número do arquivo
 * (6619902 = 0x6502FE → DJI_0766). O Metashape casa a referência pelo nome da foto sem extensão.
 */
fun djiFileName(index: Int): String = String.format(Locale.US, "DJI_%04d", index and 0xFFFF)
