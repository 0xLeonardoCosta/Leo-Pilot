package com.leopilot.app.testlab

import android.os.Build
import com.leopilot.app.BuildConfig
import com.leopilot.app.drone.Drone
import com.leopilot.app.drone.Telemetry
import com.leopilot.app.mission.BlackBox
import com.leopilot.app.mission.FlightOptions
import com.leopilot.app.mission.MissionEngine
import com.leopilot.app.mission.MissionProgress
import com.leopilot.app.mission.Phase
import com.leopilot.app.mission.Prompt
import com.leopilot.app.mission.iso
import com.leopilot.app.model.Geo
import com.leopilot.app.model.LatLon
import com.leopilot.app.model.Mission
import com.leopilot.app.model.MissionCursor
import dji.sdk.keyvalue.key.FlightControllerKey
import dji.sdk.keyvalue.value.flightcontroller.FailsafeAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

enum class TStatus { PENDING, RUNNING, PASS, FAIL, SKIP }

data class TCase(
    val id: String, val name: String, val what: String,
    val status: TStatus = TStatus.PENDING, val detail: String = "", val seconds: Double = 0.0,
    val metrics: Map<String, Any?> = emptyMap(),
)

data class LabState(
    val running: Boolean = false,
    val finished: Boolean = false,
    val aborted: Boolean = false,
    val current: String? = null,
    val cases: List<TCase> = emptyList(),
    val log: List<String> = emptyList(),
    val tempC: Double = Double.NaN,
    val reportName: String? = null,
)

private class TestFail(msg: String) : Exception(msg)
private class CriticalFail(msg: String) : Exception(msg)
private class TestSkip(msg: String) : Exception(msg)

/**
 * "Simulador Claude": bateria de testes automática no simulador da DJI.
 * Só roda com o simulador ligado (o drone não sai do chão). Gera relatório + caixa preta para o Drive.
 */
class ClaudeTestLab(private val filesDir: File, private val baseOptions: FlightOptions, private val upload: suspend (List<File>) -> Unit) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val _s = MutableStateFlow(LabState(cases = CASES.map { TCase(it.first, it.second, it.third) }))
    val state = _s.asStateFlow()

    private val progressDir = File(filesDir, "progress").apply { mkdirs() }
    private val outDir = File(filesDir, "testlab").apply { mkdirs() }
    private val boxes = mutableListOf<BlackBox>()
    private val _engine = kotlinx.coroutines.flow.MutableStateFlow<MissionEngine?>(null)
    /** Missão que a simulação está executando agora (para a tela mostrar a rota em realidade aumentada). */
    val engine = _engine.asStateFlow()
    private var eng: MissionEngine? = null
        set(v) { field = v; _engine.value = v }
    private var home: LatLon = LatLon(-2.5, -48.3) // área rural; na prática usa o local da missão aberta
    private val tel: Telemetry get() = Drone.telemetry.value
    private val es get() = eng!!.state.value
    private var criticalBroken = false
    private var startedAt = 0L

    fun start(at: LatLon?) {
        if (job?.isActive == true) return
        at?.let { home = it }
        _s.value = LabState(running = true, cases = CASES.map { TCase(it.first, it.second, it.third) })
        job = scope.launch { runAll() }
    }

    fun stop() {
        log("⛔ Interrompido pelo piloto")
        _s.update { it.copy(aborted = true) }
        job?.cancel()
    }

    // ------------------------------------------------------------------ execução

    private suspend fun runAll() {
        startedAt = System.currentTimeMillis()
        TestHooks.clear()
        val temps = launchTempMonitor()
        try {
            for ((id, _, _) in CASES) {
                if (criticalBroken && id !in SAFE_AFTER_CRITICAL) { mark(id, TStatus.SKIP, "Pulado: um teste crítico falhou antes"); continue }
                runCase(id)
            }
        } catch (_: CancellationException) {
        } finally {
            withContext(NonCancellable) {
                temps.cancel()
                TestHooks.clear()
                log("Encerrando: deixando o drone em segurança…")
                safeEnd()
                restoreSettings()
                val files = writeReport()
                runCatching { upload(files) }.onSuccess { log("☁ Relatório enviado ao Google Drive") }.onFailure { log("Relatório não enviado: ${it.message}") }
                _s.update { it.copy(running = false, finished = true, current = null) }
            }
        }
    }

    private suspend fun runCase(id: String) {
        val t0 = System.currentTimeMillis()
        _s.update { s -> s.copy(current = id, cases = s.cases.map { if (it.id == id) it.copy(status = TStatus.RUNNING) else it }) }
        val metrics = linkedMapOf<String, Any?>()
        val result = runCatching { body(id, metrics) }
        val secs = (System.currentTimeMillis() - t0) / 1000.0
        result.onSuccess { detail -> mark(id, TStatus.PASS, detail, secs, metrics) }
            .onFailure { e ->
                if (e is CancellationException) { mark(id, TStatus.FAIL, "Interrompido", secs, metrics); throw e }
                if (e is TestSkip) { mark(id, TStatus.SKIP, e.message ?: "", secs, metrics); return }
                if (e is CriticalFail) criticalBroken = true
                mark(id, TStatus.FAIL, e.message ?: e.toString(), secs, metrics)
                recover(id)
            }
    }

    private fun mark(id: String, st: TStatus, detail: String, secs: Double = 0.0, metrics: Map<String, Any?> = emptyMap()) {
        val icon = when (st) { TStatus.PASS -> "✅"; TStatus.FAIL -> "❌"; TStatus.SKIP -> "⏭"; else -> "•" }
        val c = CASES.first { it.first == id }
        log("$icon ${c.second}: $detail")
        _s.update { s -> s.copy(cases = s.cases.map { if (it.id == id) it.copy(status = st, detail = detail, seconds = secs, metrics = metrics) else it }) }
    }

    private fun log(msg: String) {
        val line = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + "  " + msg
        _s.update { it.copy(log = (it.log + line).takeLast(400)) }
    }

    // ------------------------------------------------------------------ os testes

    private suspend fun body(id: String, m: MutableMap<String, Any?>): String = when (id) {
        "pre" -> {
            check(tel.connected, "Drone não conectado")
            check(!tel.isFlying, "O drone já está no ar — pouse antes de iniciar a bateria")
            m["bateria"] = tel.battery; m["temp_bat"] = tel.batteryTemp
            check(tel.battery >= 40, "Bateria em ${tel.battery}% — use uma bateria com pelo menos 40%")
            if (!tel.simulator) {
                log("Ligando o simulador da DJI no local de teste…")
                Drone.startSimulator(home).getOrElse { throw CriticalFail("Não foi possível ligar o simulador: ${it.message}") }
            }
            if (!waitFor(15_000) { tel.simulator && tel.gpsSatellites >= 10 && tel.position != null }) throw CriticalFail("Simulador não ficou pronto (GPS ${tel.gpsSatellites})")
            home = tel.position ?: home
            m["gps"] = tel.gpsSatellites
            "Simulador ligado · bateria ${tel.battery}% · GPS ${tel.gpsSatellites} · ${"%.1f".format(tel.batteryTemp)} °C"
        }
        "limits" -> {
            Drone.setHeightLimit(100).getOrThrow(); Drone.setGoHomeHeight(45).getOrThrow()
            Drone.setDistanceLimit(true, 800).getOrThrow(); Drone.setFailsafe(FailsafeAction.HOVER).getOrThrow(); Drone.setLowBatteryRth(true).getOrThrow()
            delay(500)
            val h = Drone.read(FlightControllerKey.KeyHeightLimit); val g = Drone.read(FlightControllerKey.KeyGoHomeHeight)
            val d = Drone.read(FlightControllerKey.KeyDistanceLimit); val de = Drone.read(FlightControllerKey.KeyDistanceLimitEnabled)
            val f = Drone.read(FlightControllerKey.KeyFailsafeAction)
            m.putAll(mapOf("altura_max" to h, "altura_rth" to g, "raio" to d, "raio_ligado" to de, "perda_sinal" to f?.name))
            check(h == 100 && g == 45 && d == 800 && de == true && f == FailsafeAction.HOVER, "Leitura diferente do gravado: altura $h, RTH $g, raio $d ($de), sinal ${f?.name}")
            "Gravados e conferidos: altura 100 m, RTH 45 m, raio 800 m, perda de sinal = pairar"
        }
        "takeoff" -> {
            Drone.takeoff().getOrElse { throw CriticalFail("Decolagem recusada: ${it.message}") }
            if (!waitFor(25_000) { tel.isFlying && tel.altitude > 0.8 }) throw CriticalFail("Não decolou em 25 s")
            val t0 = System.currentTimeMillis()
            if (!waitFor(15_000) { tel.flightMode != "AUTO_TAKE_OFF" }) throw CriticalFail("A decolagem automática não terminou em 15 s")
            m["alt"] = tel.altitude; m["fim_decolagem_s"] = (System.currentTimeMillis() - t0) / 1000.0
            "Decolou e terminou a decolagem automática (${"%.1f".format(tel.altitude)} m)"
        }
        "vs" -> {
            Drone.enableVirtualStickWhenReady().getOrElse { throw CriticalFail("Virtual Stick recusado: ${it.message}") }
            if (!waitFor(3000) { tel.virtualStick }) throw CriticalFail("Virtual Stick não ficou ativo")
            "Controle pelo app ativo"
        }
        "climb" -> {
            val t0 = System.currentTimeMillis()
            val ok = drive(20_000) { Drone.sendControl(0.0, 0.0, 20.0, tel.yaw); abs(tel.altitude - 20) < 1.0 }
            m["alt"] = tel.altitude; m["s"] = (System.currentTimeMillis() - t0) / 1000.0
            if (!ok) throw CriticalFail("Não chegou a 20 m (${"%.1f".format(tel.altitude)} m)")
            hold(2000, 20.0)
            "Subiu a 20 m em ${"%.1f".format(m["s"] as Double)} s (comando de altitude POSITION)"
        }
        "axisN" -> axis(3.0, 0.0, "norte", m)
        "axisE" -> axis(0.0, 3.0, "leste", m)
        "axisS" -> axis(-3.0, 0.0, "sul", m)
        "axisW" -> axis(0.0, -3.0, "oeste", m)
        "yaw" -> {
            for (target in listOf(90.0, -90.0, 0.0)) {
                val ok = drive(10_000) { Drone.sendControl(0.0, 0.0, 20.0, target); abs(Geo.wrap180(tel.yaw - target)) < 5 }
                m["rumo_$target"] = tel.yaw
                check(ok, "Rumo não chegou a ${target.toInt()}° (está em ${tel.yaw.toInt()}°)")
            }
            "Girou para 90°, −90° e 0° (erro < 5°)"
        }
        "hold" -> {
            val p0 = tel.position!!; val a0 = tel.altitude
            hold(6000, 20.0)
            val drift = Geo.distance(p0, tel.position!!); val da = abs(tel.altitude - a0)
            m["deriva_m"] = drift; m["deriva_alt_m"] = da
            check(drift < 1.5 && da < 0.8, "Deriva de ${"%.2f".format(drift)} m / ${"%.2f".format(da)} m em 6 s")
            "Parado no ar: deriva ${"%.2f".format(drift)} m, altura ${"%.2f".format(da)} m em 6 s"
        }
        "gimbal" -> {
            for (g in listOf(-45.0, -90.0)) {
                Drone.gimbalPitch(g)
                val ok = drive(5000) { Drone.sendControl(0.0, 0.0, 20.0, tel.yaw); abs(tel.gimbalPitch - g) < 3 }
                m["gimbal_$g"] = tel.gimbalPitch
                check(ok, "Gimbal não chegou a ${g.toInt()}° (está em ${"%.1f".format(tel.gimbalPitch)}°)")
            }
            "Câmera inclinou para −45° e −90°"
        }
        "photo" -> {
            var ok = 0; val errs = mutableListOf<String>()
            repeat(3) {
                Drone.shootPhoto().onSuccess { ok++ }.onFailure { e -> errs += (e.message ?: "?") }
                hold(2500, 20.0)
            }
            m["ok"] = ok; m["erros"] = errs.joinToString(" | ")
            check(ok >= 2, "Só $ok de 3 fotos. Erros: ${errs.distinct().joinToString()}")
            "$ok de 3 fotos tiradas"
        }
        "vs_off" -> {
            Drone.disableVirtualStick()
            if (!waitFor(3000) { !tel.virtualStick }) throw TestFail("Virtual Stick continuou ativo")
            "Controle devolvido ao controle remoto"
        }

        // ---------------- missão M1 pelo motor
        "m1_start" -> {
            newEngine(TestMissions.m1(home))
            eng!!.start(MissionCursor(0, 0, 0), opts())
            if (!waitFor(90_000) { es.phase == Phase.RUNNING }) throw CriticalFail("A missão não começou (fase ${es.phase}: ${es.message})")
            m["solo_decolagem"] = es.takeoffGround
            "Missão começou (solo da decolagem ${"%.1f".format(es.takeoffGround ?: 0.0)} m pelo relevo de teste)"
        }
        "m1_track" -> {
            val cross = mutableListOf<Double>(); val altErr = mutableListOf<Double>(); val spd = mutableListOf<Double>(); val agl = mutableListOf<Double>()
            val ok = waitFor(70_000) {
                if (es.phase == Phase.RUNNING) {
                    eng!!.debug.cross.takeIf { !it.isNaN() }?.let { cross += it }
                    // erro que importa: altura real sobre a rampa × planejada (o comando tem antecipação de propósito)
                    tel.position?.let { p -> val e = Geo.enu(home, p).first; val h = (es.takeoffGround ?: 0.0) + tel.altitude - TestMissions.ground(e); agl += h; altErr += h - TestMissions.AGL }
                    if (hypot(eng!!.debug.cmdN, eng!!.debug.cmdE) > 2) spd += hypot(tel.vNorth, tel.vEast)
                }
                es.target >= 5 // terminou a 1ª linha (com a rampa de 20 m de desnível)
            }
            val rc = rms(cross); val ra = rms(altErr); val sm = spd.average().nz(); val aglMin = agl.minOrNull() ?: Double.NaN; val aglMax = agl.maxOrNull() ?: Double.NaN
            m.putAll(mapOf("desvio_rms_m" to rc, "desvio_max_m" to cross.maxOfOrNull { abs(it) }, "erro_alt_rms_m" to ra, "vel_media" to sm, "agl_min" to aglMin, "agl_max" to aglMax))
            check(ok, "A 1ª linha não terminou em 70 s (alvo ${es.target}, fase ${es.phase})")
            check(rc < 1.5, "Desvio lateral RMS ${f(rc)} m (limite 1,5)")
            check(ra < 1.5, "Altura sobre a rampa: erro RMS ${f(ra)} m (limite 1,5)")
            check(aglMin > TestMissions.AGL - 4 && aglMax < TestMissions.AGL + 4, "Altura sobre a rampa variou de ${f(aglMin)} a ${f(aglMax)} m (planejado ${TestMissions.AGL.toInt()})")
            check(sm < 5.3, "Velocidade média ${f(sm)} m/s acima do limite das fotos (4,9)")
            "Linha seguida: desvio RMS ${f(rc)} m, altitude RMS ${f(ra)} m, altura sobre a rampa ${f(aglMin)}–${f(aglMax)} m, ${f(sm)} m/s"
        }
        "pause" -> {
            eng!!.pause()
            if (!waitFor(4000) { hypot(tel.vNorth, tel.vEast) < 0.5 }) throw TestFail("Não parou em 4 s (${f(hypot(tel.vNorth, tel.vEast))} m/s)")
            val p0 = tel.position!!; delay(4000)
            val drift = Geo.distance(p0, tel.position!!)
            val cp = es.checkpoint
            m["deriva"] = drift; m["checkpoint"] = cp != null
            check(drift < 1.5, "Pausado mas derivou ${f(drift)} m")
            check(cp != null, "Checkpoint não foi salvo na pausa")
            check(Geo.distance(cp!!.pos, p0) < 6, "Checkpoint a ${f(Geo.distance(cp.pos, p0))} m de onde parou")
            "Parou e ficou parado (deriva ${f(drift)} m); checkpoint salvo na linha"
        }
        "resume_cp" -> {
            val cp = es.checkpoint ?: throw TestFail("Sem checkpoint para retomar")
            eng!!.resume()
            val d = untilRunningDistTo(cp.pos, 60_000)
            m["dist_checkpoint_m"] = d
            check(d < 3, "Retomou a ${f(d)} m do checkpoint")
            "Retomou exatamente do checkpoint (${f(d)} m)"
        }
        "cp_excursion" -> {
            delay(3000)
            eng!!.holdHere("Teste: checkpoint do piloto")
            if (!waitFor(6000) { es.phase == Phase.HOLD && es.checkpoint != null }) throw TestFail("Checkpoint não criado (fase ${es.phase})")
            val cp = es.checkpoint!!
            eng!!.takeManual("Teste: piloto assume")
            if (!waitFor(5000) { es.phase == Phase.MANUAL && !tel.virtualStick }) throw TestFail("Não passou para manual")
            // simula o piloto voando livre: 25 m para leste e 5 m para cima
            Drone.enableVirtualStickWhenReady().getOrThrow()
            val away = Geo.offset(tel.position!!, 25.0, 0.0); val altAway = tel.altitude + 5
            drive(25_000) { val (vn, ve) = goTo(away, 4.0); Drone.sendControl(vn, ve, altAway, tel.yaw); Geo.distance(tel.position!!, away) < 1.5 }
            Drone.disableVirtualStick(); delay(1500)
            m["afastou_m"] = Geo.distance(tel.position!!, cp.pos)
            // botão roxo de novo = voltar ao checkpoint e continuar
            eng!!.resume()
            val d = untilRunningDistTo(cp.pos, 60_000)
            m["dist_checkpoint_m"] = d
            check(d < 3, "Voltou a ${f(d)} m do checkpoint")
            if (!waitFor(60_000) { es.checkpoint == null }) throw TestFail("Checkpoint não foi concluído (não chegou ao waypoint)")
            "Voou ${f(m["afastou_m"] as Double)} m para longe, voltou ao ponto roxo (${f(d)} m) e seguiu a linha até o waypoint"
        }
        "next_wp" -> {
            delay(2000)
            eng!!.holdHere("Teste: pular waypoint")
            if (!waitFor(6000) { es.phase == Phase.HOLD }) throw TestFail("Não pausou")
            val t0 = es.target
            val wps = eng!!.let { TestMissions.m1(home) }.stages[es.stage].waypoints
            val wpT = wps[t0].pos
            eng!!.resumeFromNext()
            val d = untilRunningDistTo(wpT, 60_000)
            m["alvo_antes"] = t0; m["alvo_depois"] = es.target; m["dist_wp"] = d
            check(es.target == t0 + 1, "Alvo foi de $t0 para ${es.target} (esperado ${t0 + 1})")
            check(d < 3, "Começou a ${f(d)} m do waypoint")
            "Pulou para o waypoint seguinte (${f(d)} m)"
        }
        "takeover" -> {
            delay(3000)
            Drone.goHome().getOrElse { throw TestFail("RTH recusado: ${it.message}") }
            if (!waitFor(6000) { es.prompt is Prompt.DroneTookOver }) throw TestFail("O app não percebeu o RTH do drone (fase ${es.phase}, modo ${tel.flightMode})")
            val cp = es.checkpoint ?: throw TestFail("Checkpoint não salvo quando o drone assumiu")
            m["fase"] = es.phase.name
            eng!!.cancelTakeoverAndResume()
            val d = untilRunningDistTo(cp.pos, 90_000)
            m["dist_checkpoint_m"] = d
            check(tel.flightMode != "GO_HOME", "Continuou em RTH")
            check(d < 3, "Retomou a ${f(d)} m do checkpoint")
            "Detectou o RTH do drone, avisou, cancelou e voltou ao checkpoint (${f(d)} m)"
        }
        "battery" -> {
            val o = eng!!.options
            eng!!.updateOptions(o.copy(batteryMin = (tel.battery + 3).coerceAtMost(99)))
            val okPrompt = waitFor(5000) { es.prompt is Prompt.BatteryLow }
            val okRth = waitFor(6000) { tel.flightMode == "GO_HOME" }
            eng!!.updateOptions(o)
            m["prompt"] = okPrompt; m["rth"] = okRth
            check(okPrompt, "Sem aviso de bateria baixa"); check(okRth, "Não iniciou o retorno (modo ${tel.flightMode})")
            eng!!.cancelRthToManual()
            if (!waitFor(8000) { tel.flightMode != "GO_HOME" }) throw TestFail("Não cancelou o retorno")
            delay(3000)
            if (tel.flightMode == "GO_HOME") throw TestFail("O retorno voltou sozinho depois de cancelado")
            eng!!.dismissPrompt(); eng!!.resume()
            if (!waitFor(90_000) { es.phase == Phase.RUNNING }) throw TestFail("Não retomou depois do teste de bateria")
            "Na reserva: avisou, voltou para casa sozinho; cancelamento e retomada funcionaram"
        }
        "wind" -> injected("vento", { TestHooks.wind = 14.0 }, { it is Prompt.Wind }, m)
        "gps" -> injected("GPS fraco", { TestHooks.gps = 5 }, { it is Prompt.Gps }, m)
        "distance" -> {
            val o = eng!!.options
            val dHome = Geo.distance(tel.position!!, tel.home ?: home)
            eng!!.updateOptions(o.copy(distanceLimit = max(15, dHome.toInt() - 5)))
            val ok = waitFor(5000) { es.prompt is Prompt.Distance }
            eng!!.updateOptions(o)
            check(ok, "Não parou no raio máximo")
            val p = es.prompt!!; eng!!.continueAnyway(p)
            if (!waitFor(60_000) { es.phase == Phase.RUNNING }) throw TestFail("Não continuou")
            "Parou ao passar do raio, perguntou e continuou"
        }
        "obstacle" -> injected("obstáculo a 2 m", { TestHooks.obstacle = 2.0 }, { it is Prompt.Obstacle }, m, resumeVia = "resume")
        "terrain" -> injected("morro 20 m mais alto", { TestHooks.groundBias = 20.0 }, { it is Prompt.Terrain }, m, resumeVia = "resume")
        "direction" -> injected("direção trocada", { TestHooks.flipVelocity = true }, { it is Prompt.Direction }, m, resumeVia = "resume")
        "signal" -> {
            delay(2000)
            eng!!.testSignalLoss()
            if (!waitFor(3000) { es.phase == Phase.MANUAL && es.checkpoint != null }) throw TestFail("Perda de sinal não salvou o checkpoint")
            val cp = es.checkpoint!!
            delay(3000)
            eng!!.testSignalBack()
            if (!waitFor(4000) { es.prompt is Prompt.SignalBack }) throw TestFail("Não perguntou quando o sinal voltou")
            eng!!.signalCheckpoint()
            if (!waitFor(8000) { es.phase == Phase.HOLD }) throw TestFail("\"Pausar aqui\" não pairou")
            eng!!.resume()
            val d = untilRunningDistTo(cp.pos, 60_000)
            m["dist_checkpoint_m"] = d
            check(d < 3, "Retomou a ${f(d)} m do checkpoint")
            "Perda de sinal → ponto salvo → sinal voltou → pergunta → checkpoint → retomada (${f(d)} m)"
        }
        "m1_complete" -> {
            if (!waitFor(300_000) { es.phase == Phase.COMPLETE }) throw TestFail("Não concluiu (fase ${es.phase}, WP ${es.target})")
            m["fotos"] = es.photos
            check(es.photos >= 15, "Poucas fotos: ${es.photos}")
            if (!waitLanded(180_000)) throw TestFail("Não pousou após o RTH final (modo ${tel.flightMode}, ${f(tel.altitude)} m)")
            "Missão concluída com ${es.photos} fotos, voltou para casa e pousou"
        }

        // ---------------- M2: checkpoint sobrevive a pousar/fechar o app; troca de etapa
        "m2_cp_land" -> {
            stopBoxes()
            newEngine(TestMissions.m2(home))
            eng!!.start(MissionCursor(0, 0, 0), opts())
            if (!waitFor(90_000) { es.phase == Phase.RUNNING }) throw TestFail("M2 não começou (${es.phase}: ${es.message})")
            delay(5000)
            eng!!.holdHere("Teste: checkpoint antes de pousar")
            if (!waitFor(6000) { es.checkpoint != null }) throw TestFail("Checkpoint não criado")
            eng!!.returnHome("Teste: voltar com checkpoint")
            if (!waitLanded(180_000)) throw TestFail("Não pousou (modo ${tel.flightMode}, ${f(tel.altitude)} m)")
            "Checkpoint criado, voltou para casa e pousou"
        }
        "restart_resume" -> {
            val old = eng!!; val cp = old.state.value.checkpoint ?: throw TestFail("Sem checkpoint")
            old.destroy()
            val m2 = TestMissions.m2(home)
            val pr = MissionProgress(m2.id, progressDir) // relê do arquivo, como se o app tivesse sido reaberto
            check(pr.point != null && pr.resume != null, "Checkpoint não ficou salvo no arquivo")
            eng = MissionEngine(m2, pr); boxes += BlackBox(m2, eng!!, pr, filesDir).also { it.start() }
            eng!!.start(pr.resume!!, opts())
            val d = untilRunningDistTo(cp.pos, 120_000)
            val dAlt = abs((es.takeoffGround ?: 0.0) + tel.altitude - cp.altAbs)
            m["dist_checkpoint_m"] = d; m["dif_alt_m"] = dAlt
            check(d < 3, "Retomou a ${f(d)} m do checkpoint"); check(dAlt < 2.5, "Altitude ${f(dAlt)} m diferente do checkpoint")
            "Reaberto do arquivo: decolou, foi ao checkpoint (${f(d)} m, altura ±${f(dAlt)} m) e continuou"
        }
        "stage_change" -> {
            if (!waitFor(150_000) { es.prompt is Prompt.StageDone }) throw TestFail("Não chegou ao fim da etapa 1 (${es.phase})")
            eng!!.answerStageDone(goHome = false)
            if (!waitFor(90_000) { es.phase == Phase.RUNNING && es.stage == 1 }) throw TestFail("Não começou a etapa 2")
            "Fim da etapa 1 → pergunta → seguiu para a etapa 2"
        }
        "m2_complete" -> {
            if (!waitFor(200_000) { es.phase == Phase.COMPLETE }) throw TestFail("M2 não concluiu (${es.phase})")
            if (!waitLanded(180_000)) throw TestFail("Não pousou (modo ${tel.flightMode}, ${f(tel.altitude)} m)")
            "Missão de 2 etapas concluída e pousada"
        }
        "blackbox" -> {
            if (boxes.isEmpty()) throw TestSkip("Nenhuma missão rodou — nada para gravar")
            stopBoxes()
            delay(3000)
            val files = boxes.flatMap { listOfNotNull(it.csvFile, it.reportFile, it.reportJsonFile) }.filter { it.exists() }
            m["arquivos"] = files.map { it.name }
            check(files.count { it.name.endsWith(".csv") } >= 1 && files.any { it.name.endsWith(".json") }, "Caixa preta incompleta: ${files.map { it.name }}")
            "Caixa preta gravada (${files.size} arquivos)"
        }
        else -> throw TestFail("Teste desconhecido")
    }

    // ------------------------------------------------------------------ peças dos testes

    private suspend fun axis(vn: Double, ve: Double, name: String, m: MutableMap<String, Any?>): String {
        val sN = mutableListOf<Double>(); val sE = mutableListOf<Double>()
        val t0 = System.currentTimeMillis()
        drive(4000) {
            Drone.sendControl(vn, ve, 20.0, 0.0)
            if (System.currentTimeMillis() - t0 > 2000) { sN += tel.vNorth; sE += tel.vEast }
            false
        }
        hold(2500, 20.0)
        val mn = sN.average().nz(); val me = sE.average().nz()
        m["vN"] = mn; m["vE"] = me
        val along = if (vn != 0.0) mn * Math.signum(vn) else me * Math.signum(ve)
        val cross = if (vn != 0.0) me else mn
        if (along < 2.0 || abs(cross) > 0.8) throw CriticalFail("Mandou ${f(hypot(vn, ve))} m/s para o $name e o drone foi a vN=${f(mn)} vE=${f(me)} m/s — eixos do Virtual Stick NÃO conferem")
        return "Mandou 3 m/s para o $name → mediu ${f(along)} m/s (lateral ${f(cross)})"
    }

    /** Injeta uma falha, espera a pergunta certa e continua. */
    private suspend fun injected(name: String, inject: () -> Unit, isPrompt: (Prompt?) -> Boolean, m: MutableMap<String, Any?>, resumeVia: String = "continue"): String {
        if (!waitFor(60_000) { es.phase == Phase.RUNNING }) throw TestFail("Missão não estava rodando")
        delay(2000)
        inject()
        val ok = waitFor(6000) { isPrompt(es.prompt) }
        val stopped = waitFor(4000) { hypot(tel.vNorth, tel.vEast) < 0.6 }
        TestHooks.clear()
        m["perguntou"] = ok; m["parou"] = stopped
        check(ok, "Com $name não apareceu a pergunta esperada (fase ${es.phase})")
        check(stopped, "Com $name o drone não parou")
        val p = es.prompt!!
        if (resumeVia == "continue") eng!!.continueAnyway(p) else { eng!!.dismissPrompt(); eng!!.resume() }
        if (!waitFor(60_000) { es.phase == Phase.RUNNING }) throw TestFail("Não voltou a rodar depois de $name")
        return "Com $name: parou, perguntou e retomou"
    }

    /** Espera pousar; confirma o pouso quando o drone pedir (só no simulador). */
    private suspend fun waitLanded(ms: Long): Boolean = waitFor(ms) {
        if (tel.landingConfirmationNeeded && tel.simulator) scope.launch { Drone.confirmLanding() }
        !tel.isFlying
    }

    private suspend fun untilRunningDistTo(p: LatLon, timeout: Long): Double {
        if (!waitFor(timeout) { es.phase == Phase.RUNNING }) throw TestFail("Não retomou (fase ${es.phase}: ${es.message})")
        return tel.position?.let { Geo.distance(it, p) } ?: Double.NaN
    }

    private fun newEngine(m: Mission) {
        eng?.destroy()
        val pr = MissionProgress(m.id, progressDir).also { it.clear() }
        eng = MissionEngine(m, pr)
        boxes += BlackBox(m, eng!!, pr, filesDir).also { it.start() }
    }

    private fun opts() = baseOptions.copy(batteryMin = 15, autoRthOnBattery = true, distanceLimit = 1500, heightLimit = 120, rthFixed = null)

    private suspend fun hold(ms: Long, alt: Double) = drive(ms) { Drone.sendControl(0.0, 0.0, alt, tel.yaw); false }

    /** Repete `step` a 10 Hz até ele devolver true ou acabar o tempo. */
    private suspend fun drive(ms: Long, step: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (step()) return true; delay(100) }
        return false
    }

    private suspend fun waitFor(ms: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (runCatching(cond).getOrDefault(false)) return true; delay(200) }
        return runCatching(cond).getOrDefault(false)
    }

    private fun goTo(target: LatLon, speed: Double): Pair<Double, Double> {
        val p = tel.position ?: return 0.0 to 0.0
        val (e, n) = Geo.enu(p, target); val d = hypot(e, n)
        if (d < 0.1) return 0.0 to 0.0
        val v = minOf(speed, d * 0.6)
        return n / d * v to e / d * v
    }

    private fun check(c: Boolean, msg: String) { if (!c) throw TestFail(msg) }

    private suspend fun recover(id: String) {
        // depois de uma falha: deixa o motor parado no lugar para o próximo teste conseguir seguir
        val e = eng ?: return
        if (e.state.value.prompt != null) e.dismissPrompt()
        TestHooks.clear()
        if (tel.isFlying && e.state.value.phase in MissionEngine.ACTIVE + Phase.MANUAL + Phase.ERROR + Phase.RTH) {
            log("Recuperando após falha em $id: retomando a missão")
            e.resume()
            waitFor(60_000) { e.state.value.phase == Phase.RUNNING }
        }
    }

    private fun launchTempMonitor(): Job = scope.launch {
        var warned = false
        while (true) {
            val tc = tel.batteryTemp
            _s.update { it.copy(tempC = tc) }
            if (!tc.isNaN() && tc > 50 && !warned) { warned = true; log("🌡 Bateria a ${"%.1f".format(tc)} °C — mantenha o ventilador ligado") }
            if (!tc.isNaN() && tc > 60) { log("🌡 Bateria a ${"%.1f".format(tc)} °C: encerrando por segurança"); job?.cancel() }
            delay(2000)
        }
    }

    private suspend fun safeEnd() {
        if (tel.isFlying) {
            eng?.let { if (it.state.value.phase in MissionEngine.ACTIVE) it.returnHome("Fim da bateria de testes") }
            if (tel.flightMode != "GO_HOME" && tel.flightMode != "AUTO_LANDING") { Drone.disableVirtualStick(); Drone.goHome() }
            waitLanded(180_000)
        }
        stopBoxes()
    }

    private suspend fun restoreSettings() {
        Drone.setHeightLimit(baseOptions.heightLimit); Drone.setFailsafe(baseOptions.failsafe)
        Drone.setDistanceLimit(baseOptions.distanceLimit > 0, baseOptions.distanceLimit.coerceIn(15, 8000))
        Drone.stopSimulator()
        log("Configurações do piloto restauradas e simulador desligado — reinicie o drone antes de voar")
    }

    private fun stopBoxes() { boxes.forEach { if (it.recording) it.stop() } }

    private suspend fun writeReport(): List<File> {
        delay(12_000) // espera as caixas-pretas fecharem
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startedAt))
        val cases = _s.value.cases
        val pass = cases.count { it.status == TStatus.PASS }; val fail = cases.count { it.status == TStatus.FAIL }; val skip = cases.count { it.status == TStatus.SKIP || it.status == TStatus.PENDING }
        val j = JSONObject().put("app_version", BuildConfig.VERSION_NAME).put("aparelho", "${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE}")
            .put("inicio", iso(startedAt)).put("duracao_s", (System.currentTimeMillis() - startedAt) / 1000.0)
            .put("aprovados", pass).put("falhas", fail).put("pulados", skip).put("interrompido", _s.value.aborted)
            .put("testes", JSONArray(cases.map { c -> JSONObject().put("id", c.id).put("nome", c.name).put("status", c.status.name).put("detalhe", c.detail).put("s", c.seconds).put("medidas", JSONObject(c.metrics.mapValues { (_, v) -> if (v is Double && (v.isNaN() || v.isInfinite())) JSONObject.NULL else v })) }))
            .put("registro", JSONArray(_s.value.log))
        val json = File(outDir, "LeoPilot_TesteClaude_$stamp.json").apply { writeText(j.toString(2)) }
        val md = StringBuilder("# Simulação de voo — bateria de testes\n\n")
            .append("- App ${BuildConfig.VERSION_NAME} · ${Build.MANUFACTURER} ${Build.MODEL} · início ${iso(startedAt)}\n")
            .append("- **$pass aprovados · $fail falhas · $skip pulados**${if (_s.value.aborted) " · interrompido" else ""}\n\n| | Teste | Resultado |\n|---|---|---|\n")
        cases.forEach { c -> md.append("| ${when (c.status) { TStatus.PASS -> "✅"; TStatus.FAIL -> "❌"; else -> "⏭" }} | ${c.name} | ${c.detail.replace("|", "/")} |\n") }
        md.append("\n## Registro\n\n```\n").append(_s.value.log.joinToString("\n")).append("\n```\n")
        val mdFile = File(outDir, "LeoPilot_TesteClaude_$stamp.md").apply { writeText(md.toString()) }
        _s.update { it.copy(reportName = mdFile.name) }
        val bb = boxes.flatMap { listOfNotNull(it.csvFile, it.reportFile, it.reportJsonFile) }.filter { it.exists() }
        return listOf(mdFile, json) + bb
    }

    companion object {
        /** id, nome, o que verifica. */
        val CASES = listOf(
            Triple("pre", "Preparação", "Drone conectado, no chão, bateria ≥ 40%, simulador ligado"),
            Triple("limits", "Limites gravados no drone", "Grava e relê altura máxima, altura de RTH, raio e ação de perda de sinal"),
            Triple("takeoff", "Decolagem", "Decola pelo app"),
            Triple("vs", "Controle pelo app", "Ativa o Virtual Stick"),
            Triple("climb", "Controle de altitude", "Sobe a 20 m pelo comando de altitude"),
            Triple("axisN", "Eixo norte", "Manda ir para o norte e mede para onde foi"),
            Triple("axisE", "Eixo leste", "Manda ir para o leste e mede"),
            Triple("axisS", "Eixo sul", "Manda ir para o sul e mede"),
            Triple("axisW", "Eixo oeste", "Manda ir para o oeste e mede"),
            Triple("yaw", "Rumo", "Gira para 90°, −90° e 0°"),
            Triple("hold", "Parado no ar", "Mede a deriva pairando por 6 s"),
            Triple("gimbal", "Gimbal", "Inclina a câmera para −45° e −90°"),
            Triple("photo", "Câmera", "Tira 3 fotos"),
            Triple("vs_off", "Devolver o controle", "Desativa o Virtual Stick"),
            Triple("m1_start", "Missão: início", "Começa uma missão de 3 linhas sobre uma rampa"),
            Triple("m1_track", "Missão: seguir linha e relevo", "Desvio lateral, erro de altitude, altura sobre a rampa e velocidade"),
            Triple("pause", "Pausar", "Para, fica parado e salva o checkpoint"),
            Triple("resume_cp", "Retomar do checkpoint", "Volta exatamente ao ponto salvo"),
            Triple("cp_excursion", "Checkpoint + voo livre", "Cria checkpoint, voa 25 m para longe, volta ao ponto roxo e segue a linha"),
            Triple("next_wp", "Pular para o próximo WP", "Retoma a partir do waypoint seguinte"),
            Triple("takeover", "Drone assume (RTH)", "O drone inicia RTH sozinho: o app percebe, salva, cancela e volta ao checkpoint"),
            Triple("battery", "Reserva de bateria", "Ao atingir a reserva: aviso e RTH; cancelar e retomar"),
            Triple("wind", "Vento forte", "Vento injetado: para e pergunta"),
            Triple("gps", "GPS fraco", "Poucos satélites injetados: para e pergunta"),
            Triple("distance", "Raio máximo", "Passa do raio: para e pergunta"),
            Triple("obstacle", "Obstáculo", "Obstáculo injetado a 2 m: para e pergunta"),
            Triple("terrain", "Terreno mais alto", "Morro mais alto que o modelo: para e pergunta"),
            Triple("direction", "Direção trocada", "Drone indo para o lado errado: para e avisa"),
            Triple("signal", "Perda e volta do sinal", "Salva o ponto; quando volta, pergunta; checkpoint; retoma"),
            Triple("m1_complete", "Missão: conclusão", "Termina, conta as fotos, volta para casa e pousa"),
            Triple("m2_cp_land", "Checkpoint e pouso", "Nova missão: checkpoint, volta para casa e pousa"),
            Triple("restart_resume", "Reabrir e retomar", "Relê o checkpoint do arquivo (como app reaberto), decola e retoma do ponto"),
            Triple("stage_change", "Troca de etapa", "Fim da etapa 1 → pergunta → etapa 2"),
            Triple("m2_complete", "Missão de 2 etapas: conclusão", "Termina e pousa"),
            Triple("blackbox", "Caixa preta", "Arquivos de telemetria e análise gravados"),
        )
        private val SAFE_AFTER_CRITICAL = setOf("blackbox")
    }
}

private fun f(x: Double?) = if (x == null || x.isNaN()) "—" else "%.2f".format(Locale("pt", "BR"), x)
private fun rms(v: List<Double>) = if (v.isEmpty()) Double.NaN else sqrt(v.sumOf { it * it } / v.size)
private fun Double.nz() = if (isNaN()) 0.0 else this
