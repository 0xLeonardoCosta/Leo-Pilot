package com.leopilot.app.mission

import com.leopilot.app.BuildConfig
import com.leopilot.app.drone.Drone
import com.leopilot.app.model.Geo
import com.leopilot.app.model.Mission
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

/** Uma amostra da caixa preta (5 por segundo). */
data class Sample(
    val t: Long, val phase: String, val stage: Int, val wp: Int,
    val lat: Double, val lon: Double, val altRel: Double, val altCmd: Double,
    val groundDem: Double, val aglEst: Double, val aglPlanned: Double,
    val vN: Double, val vE: Double, val vD: Double, val cmdN: Double, val cmdE: Double,
    val plannedSpeed: Double, val cross: Double, val remaining: Double, val dirErr: Double,
    val yaw: Double, val yawCmd: Double, val gimbal: Double,
    val battery: Int, val batteryNeedHome: Int, val sats: Int, val gpsLevel: String,
    val flightMode: String, val vs: Boolean, val wind: String,
    val obsAhead: Double, val obsMin: Double, val obsRaw: String, val obsAge: Long,
    val stickMax: Int, val ultrasonic: Int, val loopDt: Long, val photoSpacing: Double,
    val voltage: Int, val cellMin: Int, val batTemp: Double, val lowBat: Boolean, val seriousLowBat: Boolean,
    val smartRth: String, val goHome: String, val failSafe: Boolean,
)

/**
 * Caixa preta: grava a telemetria do voo inteiro (do início da missão até pousar) em CSV, e no fim
 * cruza os dados (rota planejada × executada, fotos, bateria, vento, sensores) e escreve um relatório
 * com sugestões de ajuste para a próxima versão.
 */
class BlackBox(private val mission: Mission, private val engine: MissionEngine, private val progress: MissionProgress, dir: File) {
    private val folder = File(dir, "blackbox").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var writer: BufferedWriter? = null
    private val samples = ArrayList<Sample>(20000)
    var csvFile: File? = null; private set
    var reportFile: File? = null; private set
    var reportJsonFile: File? = null; private set
    private var startedAt = 0L
    private var photosAtStart = 0

    val recording get() = job?.isActive == true

    /** Chamado quando o relatório fica pronto (para enviar ao Drive). */
    var onFinished: (() -> Unit)? = null

    /** Começa a gravar (idempotente). Para sozinha 10 s depois que o drone pousar. */
    fun start() {
        if (recording) return
        startedAt = System.currentTimeMillis()
        photosAtStart = progress.photos.size
        samples.clear()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startedAt))
        csvFile = File(folder, "${safe(mission.name)}_caixa-preta_$stamp.csv")
        writer = csvFile!!.bufferedWriter().also { it.write(HEADER); it.newLine() }
        job = scope.launch {
            var landedSince = 0L
            while (isActive) {
                val s = sample()
                samples += s
                writer?.apply { write(s.toCsv()); newLine() }
                if (samples.size % 25 == 0) writer?.flush()
                val tel = Drone.telemetry.value
                landedSince = if (!tel.isFlying && engine.state.value.phase !in MissionEngine.ACTIVE) (if (landedSince == 0L) s.t else landedSince) else 0L
                if (landedSince != 0L && s.t - landedSince > 10_000 && samples.size > 50) break
                delay(200)
            }
            finish()
        }
    }

    /** Encerra a gravação e gera o relatório agora. */
    fun stop() { job?.cancel(); scope.launch { finish() } }

    private fun sample(): Sample {
        val tel = Drone.telemetry.value
        val es = engine.state.value
        val d = engine.debug
        val pos = tel.position
        val ground = pos?.let { mission.groundAt(it) } ?: Double.NaN
        val g0 = es.takeoffGround ?: mission.refGround
        val ob = tel.obstacle
        return Sample(
            t = System.currentTimeMillis(), phase = es.phase.name, stage = es.stage + 1, wp = es.target + 1,
            lat = pos?.lat ?: Double.NaN, lon = pos?.lon ?: Double.NaN, altRel = tel.altitude, altCmd = d.altCmd,
            groundDem = ground, aglEst = g0 + tel.altitude - ground, aglPlanned = d.plannedAgl,
            vN = tel.vNorth, vE = tel.vEast, vD = tel.vDown, cmdN = d.cmdN, cmdE = d.cmdE,
            plannedSpeed = d.plannedSpeed, cross = d.cross, remaining = d.remaining, dirErr = d.dirErr,
            yaw = tel.yaw, yawCmd = d.yawCmd, gimbal = tel.gimbalPitch,
            battery = tel.battery, batteryNeedHome = tel.batteryNeededToGoHome, sats = tel.gpsSatellites, gpsLevel = tel.gpsLevel,
            flightMode = tel.flightMode, vs = tel.virtualStick, wind = tel.windWarning,
            obsAhead = d.obstacleAhead, obsMin = ob?.horizontal?.minOrNull() ?: Double.POSITIVE_INFINITY,
            obsRaw = ob?.horizontal?.joinToString(";") { if (it.isInfinite()) "-" else "%.2f".format(Locale.US, it) } ?: "",
            obsAge = ob?.let { System.currentTimeMillis() - it.time } ?: -1,
            stickMax = listOf(tel.stickLH, tel.stickLV, tel.stickRH, tel.stickRV).maxOf { abs(it) },
            ultrasonic = tel.ultrasonicHeight, loopDt = d.loopDtMs, photoSpacing = d.photoSpacing,
            voltage = tel.voltage, cellMin = tel.cellMin, batTemp = tel.batteryTemp, lowBat = tel.lowBatteryWarning,
            seriousLowBat = tel.seriousLowBatteryWarning, smartRth = tel.smartRthState, goHome = tel.goHomeState, failSafe = tel.isFailSafe,
        )
    }

    @Synchronized
    private fun finish() {
        val w = writer ?: return
        writer = null
        runCatching { w.flush(); w.close() }
        if (samples.isEmpty()) return
        val stamp = csvFile!!.nameWithoutExtension.substringAfterLast("_caixa-preta_")
        val a = analyze()
        reportJsonFile = File(folder, "${safe(mission.name)}_analise_$stamp.json").apply { writeText(a.toString(2)) }
        reportFile = File(folder, "${safe(mission.name)}_analise_$stamp.md").apply { writeText(markdown(a)) }
        onFinished?.invoke()
    }

    // ------------------------------------------------------------------ análise

    private fun analyze(): JSONObject {
        val run = samples.filter { it.phase == "RUNNING" && !it.lat.isNaN() }
        val flying = samples.filter { it.altRel > 1 }
        val j = JSONObject()
        j.put("app_version", BuildConfig.VERSION_NAME)
        j.put("missao", mission.name).put("tipo", mission.type).put("missao_id", mission.id)
        j.put("inicio", iso(startedAt)).put("amostras", samples.size)
        j.put("duracao_s", (samples.last().t - samples.first().t) / 1000.0)
        j.put("tempo_por_fase_s", JSONObject().apply {
            samples.groupBy { it.phase }.forEach { (k, v) -> put(k, v.size * 0.2) }
        })
        j.put("simulador", Drone.telemetry.value.simulator)

        // Seguimento da linha
        val cross = run.mapNotNull { it.cross.takeIf { c -> !c.isNaN() } }
        j.put("desvio_lateral_m", stats(cross.map { abs(it) }).put("rms", rms(cross)))
        // Altitude: drone × comando
        val altErr = run.filter { !it.altCmd.isNaN() }.map { it.altRel - it.altCmd }
        j.put("erro_altitude_m", stats(altErr.map { abs(it) }).put("vies", altErr.average().nz()).put("rms", rms(altErr)))
        // Altura sobre o terreno × planejada (o que importa para o GSD; o comando inclui antecipação)
        val aglErr = run.filter { !it.aglEst.isNaN() && !it.aglPlanned.isNaN() }.map { it.aglEst - it.aglPlanned }
        j.put("erro_agl_m", stats(aglErr.map { abs(it) }).put("vies", aglErr.average().nz()).put("rms", rms(aglErr)))
        // Altura estimada sobre o terreno (modelo de elevação)
        val agl = run.map { it.aglEst }.filter { !it.isNaN() }
        j.put("altura_sobre_terreno_m", stats(agl).put("planejada", mission.settings.altitude))
        // Velocidade real × planejada
        val spd = run.map { hypot(it.vN, it.vE) }
        val plannedSpd = run.map { it.plannedSpeed }.filter { !it.isNaN() }.average().nz()
        j.put("velocidade_m_s", stats(spd).put("planejada", plannedSpd))
        // Vento / deriva: diferença entre velocidade comandada e medida em regime
        val drift = run.filter { hypot(it.cmdN, it.cmdE) > 2 }.map { hypot(it.vN - it.cmdN, it.vE - it.cmdE) }
        j.put("deriva_m_s", stats(drift))
        j.put("avisos_de_vento", samples.count { it.wind.isNotBlank() && it.wind != "LEVEL_0" && it.wind != "UNKNOWN" })
        j.put("erro_direcao_graus", stats(samples.mapNotNull { it.dirErr.takeIf { e -> !e.isNaN() } }))

        // Fotos: espaçamento real × planejado e sobreposição frontal efetiva
        val photos = progress.photos.drop(photosAtStart)
        val gaps = photos.zipWithNext { p, q -> Geo.distance(p.pos, q.pos) to (q.time - p.time) }
            .filter { it.second in 1..8000 } // mesma linha (sem curvas e pausas)
        val plannedSpacing = run.map { it.photoSpacing }.filter { !it.isNaN() }.average().nz()
        val alongFootprint = mission.drone.sensorH * mission.settings.altitude / mission.drone.focal
        val spacings = gaps.map { it.first }
        val ph = JSONObject()
            .put("tiradas", photos.size)
            .put("planejadas_missao", mission.stats.optInt("photos"))
            .put("espacamento_m", stats(spacings).put("planejado", plannedSpacing))
            .put("intervalo_s", stats(gaps.map { it.second / 1000.0 }))
            .put("sobreposicao_frontal_efetiva_pct", stats(spacings.map { (1 - it / alongFootprint) * 100 }))
        j.put("fotos", ph)

        // Bateria
        val bat = flying.filter { it.battery >= 0 }
        if (bat.size > 10) {
            val used = bat.first().battery - bat.last().battery
            val min = (bat.last().t - bat.first().t) / 60000.0
            val rate = if (min > 0.5) used / min else Double.NaN
            j.put("bateria", JSONObject().put("inicio_pct", bat.first().battery).put("fim_pct", bat.last().battery)
                .put("consumo_pct_por_min", rate.nz()).put("autonomia_estimada_min", if (rate > 0) (100 / rate) else JSONObject.NULL)
                .put("planejado_min_por_bateria", mission.stats.optDouble("usableMinPerBattery").nz()))
        }

        // GPS, obstáculos, controle
        j.put("gps_satelites", stats(samples.filter { it.sats > 0 }.map { it.sats.toDouble() }))
        val withObs = samples.count { it.obsRaw.isNotEmpty() }
        val finiteObs = samples.filter { it.obsMin.isFinite() }
        j.put("obstaculos", JSONObject()
            .put("amostras_com_dado_pct", 100.0 * withObs / samples.size)
            .put("amostras_com_leitura_pct", 100.0 * finiteObs.size / samples.size)
            .put("menor_distancia_m", finiteObs.minOfOrNull { it.obsMin } ?: JSONObject.NULL)
            .put("menor_a_frente_m", samples.map { it.obsAhead }.filter { it.isFinite() }.minOrNull() ?: JSONObject.NULL)
            .put("paradas", progress.events.count { it.type == "obstaculo" && it.time >= startedAt }))
        val dts = samples.map { it.loopDt.toDouble() }.filter { it > 0 }
        j.put("ciclo_controle_ms", stats(dts))
        j.put("virtual_stick_perdido", progress.events.count { it.type == "manual" && it.time >= startedAt })
        j.put("eventos", JSONArray(progress.events.filter { it.time >= startedAt }.map { it.toJson() }))
        j.put("sugestoes", JSONArray(suggestions(j)))
        return j
    }

    private fun suggestions(j: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val cross = j.getJSONObject("desvio_lateral_m")
        if (cross.optDouble("rms") > 2) out += "Desvio lateral alto (RMS ${f(cross.optDouble("rms"))} m): aumentar o ganho de correção lateral (Guidance.CROSS_GAIN) ou reduzir a velocidade."
        val alt = j.getJSONObject("erro_altitude_m")
        val ae = j.getJSONObject("erro_agl_m")
        if (abs(ae.optDouble("vies")) > 1.5) out += "Altura sobre o terreno com viés de ${f(ae.optDouble("vies"))} m em relação ao planejado: ajustar a antecipação da altitude (MissionEngine.ALT_LAG_S) ou reduzir a velocidade em rampas."
        if (alt.optDouble("max") > 5) out += "Erro máximo de altitude ${f(alt.optDouble("max"))} m: subidas/descidas mais rápidas que o drone acompanha. Reduzir a velocidade em terreno acidentado."
        val agl = j.getJSONObject("altura_sobre_terreno_m")
        if (agl.optDouble("min") < mission.settings.altitude * 0.7) out += "Altura estimada sobre o terreno chegou a ${f(agl.optDouble("min"))} m (planejado ${mission.settings.altitude.toInt()} m): conferir o modelo de terreno desta área."
        val ph = j.getJSONObject("fotos")
        val sp = ph.getJSONObject("espacamento_m")
        if (sp.optDouble("max") > sp.optDouble("planejado") * 1.25) out += "Espaçamento entre fotos chegou a ${f(sp.optDouble("max"))} m (planejado ${f(sp.optDouble("planejado"))} m): a sobreposição frontal caiu. Reduzir a velocidade ou o intervalo mínimo de disparo."
        val ov = ph.getJSONObject("sobreposicao_frontal_efetiva_pct")
        if (ov.optDouble("min") < 65) out += "Sobreposição frontal mínima efetiva de ${f(ov.optDouble("min"))}%: abaixo do recomendado para o Metashape (≥ 70%)."
        val iv = ph.getJSONObject("intervalo_s")
        if (iv.optDouble("min") < 1.95 && iv.optInt("n") > 0) out += "Fotos com intervalo de ${f(iv.optDouble("min"))} s: abaixo do mínimo da câmera; podem ter sido perdidas."
        j.optJSONObject("bateria")?.let { b ->
            val auto = b.optDouble("autonomia_estimada_min"); val plan = b.optDouble("planejado_min_por_bateria")
            if (!auto.isNaN() && !plan.isNaN() && auto * 0.7 < plan) out += "Autonomia real estimada ${f(auto)} min por bateria (100%): o planejador conta ${f(plan)} min úteis. Aumentar a reserva de bateria no site."
        }
        if (j.getJSONObject("deriva_m_s").optDouble("mean") > 2.5) out += "Deriva média de ${f(j.getJSONObject("deriva_m_s").optDouble("mean"))} m/s (vento): considerar voar com vento lateral menor ou velocidade menor."
        if (j.getJSONObject("erro_direcao_graus").optDouble("max") > 45) out += "Erro de direção de até ${f(j.getJSONObject("erro_direcao_graus").optDouble("max"))}°: verificar eixos do Virtual Stick e vento."
        val obs = j.getJSONObject("obstaculos")
        if (obs.optDouble("amostras_com_dado_pct") < 5) out += "O drone quase não enviou dados de obstáculo: a parada por obstáculo depende só do terreno neste modelo."
        else if (obs.optDouble("amostras_com_leitura_pct") > 50) out += "Muitas leituras de obstáculo (${f(obs.optDouble("amostras_com_leitura_pct"))}% das amostras): conferir a unidade/escala dos sensores (pode haver alarmes falsos)."
        if (j.getJSONObject("ciclo_controle_ms").optDouble("max") > 400) out += "O ciclo de controle chegou a ${f(j.getJSONObject("ciclo_controle_ms").optDouble("max"))} ms (ideal 100 ms): o celular atrasou comandos; fechar outros apps."
        if (j.getJSONObject("gps_satelites").optDouble("min") in 0.1..9.9) out += "GPS caiu para ${f(j.getJSONObject("gps_satelites").optDouble("min"))} satélites: posições das fotos menos precisas."
        if (out.isEmpty()) out += "Nenhum problema detectado nos limites atuais."
        return out
    }

    private fun markdown(j: JSONObject): String {
        val sb = StringBuilder()
        sb.append("# Caixa preta — ${mission.name}\n\n")
        sb.append("- Início: ${j.optString("inicio")} · duração ${f(j.optDouble("duracao_s") / 60)} min · ${j.optInt("amostras")} amostras · app ${j.optString("app_version")}${if (j.optBoolean("simulador")) " · **SIMULADOR**" else ""}\n\n")
        sb.append("## O que aconteceu\n\n")
        FlightReport.from(j).findings.forEach { sb.append("- **${it.title}** (${it.whenText}). ${it.cause} ${it.action}".trim()).append("\n") }
        sb.append("\n## Sugestões\n\n")
        j.getJSONArray("sugestoes").let { a -> for (i in 0 until a.length()) sb.append("- ${a.getString(i)}\n") }
        sb.append("\n## Números\n\n```json\n")
        val copy = JSONObject(j.toString()).apply { remove("eventos"); remove("sugestoes") }
        sb.append(copy.toString(2)).append("\n```\n")
        return sb.toString()
    }

    companion object {
        /** Sugestões da análise mais recente desta missão (para mostrar no app). */
        fun latestSuggestions(dir: File, missionName: String): Pair<String, List<String>>? {
            val f = File(dir, "blackbox").listFiles { x -> x.name.startsWith(safe(missionName) + "_analise_") && x.name.endsWith(".json") }
                ?.maxByOrNull { it.lastModified() } ?: return null
            val j = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return null
            val a = j.optJSONArray("sugestoes") ?: return null
            return j.optString("inicio") to (0 until a.length()).map { a.getString(it) }
        }

        /** Resumo do último voo desta missão, guardado no celular. */
        fun latestReport(dir: File, missionName: String): FlightReport? =
            File(dir, "blackbox").listFiles { x -> x.name.startsWith(safe(missionName) + "_analise_") && x.name.endsWith(".json") }
                ?.maxByOrNull { it.lastModified() }?.let { f -> runCatching { FlightReport.from(JSONObject(f.readText())) }.getOrNull() }

        const val HEADER = "t_ms,fase,etapa,wp,lat,lon,alt_rel,alt_cmd,solo_dem,agl_est,agl_plan,vN,vE,vD,cmdN,cmdE,vel_plan,desvio_lat,falta_m,erro_dir,rumo,rumo_cmd,gimbal,bateria,bat_p_casa,sats,gps,modo,vs,vento,obs_frente,obs_min,obs_setores,obs_idade_ms,stick_max,ultrassom,ciclo_ms,tensao_mv,celula_min_mv,temp_bat,alerta_bat,alerta_bat_critico,rth_inteligente,go_home,failsafe"

        private fun safe(s: String) = s.replace(Regex("[^\\w.-]+"), "_").take(60)
        private fun f(x: Double) = if (x.isNaN()) "—" else "%.1f".format(Locale("pt", "BR"), x)
        private fun Double.nz(): Any = if (isNaN() || isInfinite()) JSONObject.NULL else this
        private fun rms(v: List<Double>) = if (v.isEmpty()) JSONObject.NULL else sqrt(v.sumOf { it * it } / v.size)
        private fun stats(v: List<Double>): JSONObject {
            val x = v.filter { it.isFinite() }
            if (x.isEmpty()) return JSONObject().put("n", 0)
            val sorted = x.sorted()
            return JSONObject().put("n", x.size).put("mean", x.average()).put("min", sorted.first()).put("max", sorted.last())
                .put("p95", sorted[min(sorted.size - 1, (sorted.size * 0.95).toInt())])
        }
    }
}

private fun Double.csv() = if (isNaN()) "" else if (isInfinite()) "inf" else "%.3f".format(Locale.US, this)
private fun Double.ll() = if (isNaN()) "" else "%.8f".format(Locale.US, this)

private fun Sample.toCsv(): String = listOf(
    t.toString(), phase, stage.toString(), wp.toString(), lat.ll(), lon.ll(), altRel.csv(), altCmd.csv(), groundDem.csv(), aglEst.csv(), aglPlanned.csv(),
    vN.csv(), vE.csv(), vD.csv(), cmdN.csv(), cmdE.csv(), plannedSpeed.csv(), cross.csv(), remaining.csv(), dirErr.csv(),
    yaw.csv(), yawCmd.csv(), gimbal.csv(), battery.toString(), batteryNeedHome.toString(), sats.toString(), gpsLevel, flightMode, (if (vs) "1" else "0"), wind,
    obsAhead.csv(), obsMin.csv(), obsRaw, obsAge.toString(), stickMax.toString(), ultrasonic.toString(), loopDt.toString(),
    voltage.toString(), cellMin.toString(), batTemp.csv(), (if (lowBat) "1" else "0"), (if (seriousLowBat) "1" else "0"), smartRth, goHome, (if (failSafe) "1" else "0"),
).joinToString(",")

