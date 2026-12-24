package com.leopilot.app.mission

import android.util.Log
import com.leopilot.app.drone.Drone
import com.leopilot.app.drone.DroneEvent
import com.leopilot.app.drone.Telemetry
import com.leopilot.app.model.Geo
import com.leopilot.app.model.LatLon
import com.leopilot.app.model.Mission
import com.leopilot.app.model.MissionCursor
import com.leopilot.app.model.Waypoint
import com.leopilot.app.util.Alarm
import dji.sdk.keyvalue.value.camera.PhotoFileFormat
import dji.sdk.keyvalue.value.flightcontroller.FailsafeAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class Phase(val label: String) {
    IDLE("Pronto"),
    PREPARING("Preparando"),
    TAKING_OFF("Decolando"),
    CLIMBING("Subindo para a altitude de transporte"),
    TRANSIT("Indo para o ponto de início"),
    DESCENDING("Ajustando altitude"),
    RUNNING("Missão em andamento"),
    HOLD("Pausado (pairando)"),
    MANUAL("Controle manual"),
    RTH("Retornando para casa"),
    STAGE_DONE("Etapa concluída"),
    COMPLETE("Missão concluída"),
    ERROR("Erro"),
}

/** Pergunta que o app precisa fazer ao piloto. */
sealed class Prompt(val title: String, val message: String) {
    class StageDone(val next: Int, total: Int) : Prompt("Etapa ${next} de $total concluída", "Voltar para casa para trocar a bateria, ou seguir para a próxima etapa?")
    class Obstacle(distance: Double) : Prompt("Obstáculo a ${"%.1f".format(distance)} m", "O drone parou. Cancelar o voo (voltar para casa) ou assumir o controle manual para contornar e depois retomar do próximo waypoint?")
    class BatteryLow(pct: Int, auto: Boolean) : Prompt("Bateria baixa: $pct%", if (auto) "Retornando para casa agora. O ponto da missão foi salvo. Você pode cancelar o retorno e pilotar manualmente." else "Volte para casa agora.")
    class ControlLost(reason: String) : Prompt("Missão interrompida", reason)
    class Direction(err: Double) : Prompt("Direção não confere", "O drone não se moveu na direção comandada (erro de ${err.toInt()}°). A missão foi parada por segurança e o ponto foi salvo. Se o drone estiver parado e o local livre, tente de novo; se repetir, assuma o controle.")
    class Terrain(clear: Double) : Prompt("Perto do terreno", "Altura estimada acima do solo: ${clear.toInt()} m. O drone parou. Assuma o controle ou retome se for seguro.")
    class SignalBack(failsafe: String) : Prompt("Sinal do controle voltou", "Durante a falta de sinal o drone executou: $failsafe. O ponto da missão foi salvo. O que fazer agora?")
    class Wind(v: Double, max: Double) : Prompt("Vento forte: ${"%.1f".format(v)} m/s", "O limite configurado é ${max.toInt()} m/s. O drone parou e está pairando. Com vento forte as fotos borram, a bateria acaba mais rápido e o retorno fica mais difícil.")
    class Gps(n: Int, min: Int) : Prompt("GPS fraco: $n satélites", "O mínimo configurado é $min. Com poucos satélites a posição fica imprecisa e o drone pode derivar. O drone parou e está pairando.")
    class Distance(d: Double, max: Int) : Prompt("Limite de distância: ${d.toInt()} m da casa", "O raio máximo configurado é $max m. O drone parou antes de ir mais longe.")
    class DroneTookOver(val landing: Boolean, reason: String) : Prompt(
        if (landing) "O drone começou a pousar sozinho" else "O drone começou a voltar para casa sozinho",
        "$reason O checkpoint da missão foi salvo no ponto onde ele parou.",
    )
    class LandingConfirm : Prompt("Confirmar pouso?", "O drone parou a cerca de 0,5 m do que está embaixo dele (chão ou a sua mão) e espera confirmação. Confira se o local está livre e confirme, ou segure o stick esquerdo todo para baixo até os motores pararem.\n\nNão agarre o drone antes disso: ele entende como uma queda e acelera os motores para manter a altura.")
    class PhotoFail(why: String) : Prompt("As fotos não estão sendo gravadas", "A câmera recusou 3 fotos seguidas ($why). Confira o cartão de memória. O drone parou e está pairando; o ponto foi salvo.")
    class OutsideTerrain : Prompt("Decolagem fora do terreno da missão", "O ponto de decolagem está fora da área de terreno baixada no planejamento. As altitudes vão usar o solo da decolagem planejada, o que pode estar errado. Continue só se o relevo for parecido.")
}

data class EngineState(
    val phase: Phase = Phase.IDLE,
    val message: String = "",
    val stage: Int = 0,
    /** Índice do próximo waypoint (alvo) dentro da etapa. */
    val target: Int = 0,
    val stageWaypoints: Int = 0,
    val doneWaypoints: Int = 0,
    val totalWaypoints: Int = 0,
    val photos: Int = 0,
    val takeoffGround: Double? = null,
    val targetAlt: Double = 0.0,
    val prompt: Prompt? = null,
    val resume: MissionCursor? = null,
    /** Checkpoint: posição exata para retomar dentro do trecho (persistente). */
    val checkpoint: ResumePoint? = null,
)

/** Opções escolhidas pelo piloto antes de cada voo. */
data class FlightOptions(
    val failsafe: FailsafeAction = FailsafeAction.GOHOME,
    /** Reserva de bateria (%): ao chegar nela a missão para e o drone volta. */
    val batteryMin: Int = 30,
    val autoRthOnBattery: Boolean = true,
    /** Aviso sonoro quando faltar esta margem (%) para a reserva. */
    val batteryWarnMargin: Int = 10,
    val obstacleStop: Boolean = true,
    /** Distância mínima de parada por obstáculo (m); cresce com a velocidade. */
    val obstacleDistance: Double = 6.0,
    val terrainCheck: Boolean = true,
    val terrainMinClearance: Double = 15.0,
    /** Altura de retorno fixa (m) ou null = automática (acima do terreno da missão). */
    val rthFixed: Int? = null,
    val heightLimit: Int = 120,
    /** Raio máximo a partir da casa (m); 0 = sem limite. */
    val distanceLimit: Int = 1500,
    val windMax: Double = 10.0,
    val gpsMin: Int = 10,
    val signalWarn: Int = 40,
    /** O piloto confirmou voar sem cartão de memória: falha de foto não para a missão. */
    val photosOptional: Boolean = false,
)

/** Valores internos do controle, lidos pela caixa preta. */
class LiveDebug {
    @Volatile var cmdN = 0.0
    @Volatile var cmdE = 0.0
    @Volatile var altCmd = Double.NaN
    @Volatile var yawCmd = Double.NaN
    @Volatile var cross = Double.NaN
    @Volatile var remaining = Double.NaN
    @Volatile var dirErr = Double.NaN
    @Volatile var obstacleAhead = Double.POSITIVE_INFINITY
    @Volatile var plannedAgl = Double.NaN
    @Volatile var plannedSpeed = Double.NaN
    @Volatile var photoSpacing = Double.NaN
    @Volatile var loopDtMs = 0L
}

/** Executa a missão pelo Virtual Stick, a 10 Hz. */
class MissionEngine(val mission: Mission, private val progress: MissionProgress) {
    val debug = LiveDebug()
    private var lastTick = 0L
    /** Solo da decolagem desta sessão de voo (mantido entre pausas no ar). */
    private var flightTakeoffGround: Double? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null
    private val _s = MutableStateFlow(EngineState(totalWaypoints = mission.allWaypoints.size, resume = progress.resume, checkpoint = progress.point))
    val state: StateFlow<EngineState> = _s.asStateFlow()

    private var opts = FlightOptions()
    private var takeoffGround = mission.refGround
    private var transitAlt = 30.0
    private var legStart: RoutePoint? = null
    private var photoAccum = 0.0
    private var lastPhotoAt = 0L
    private val photoBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private var photoFails = 0
    @Volatile private var photoStop: String? = null
    private var ignorePhotoFail = false
    private var photoSeq = progress.photos.size
    private var holdUntil = 0L
    private var dirErrSince = 0L
    private var lastCmdN = 0.0
    private var lastCmdE = 0.0

    /** Telemetria vista pelo motor. Com o simulador ligado, aplica as falhas injetadas pela bateria de testes. */
    private val t: Telemetry get() {
        val x = Drone.telemetry.value
        if (!x.simulator) return x
        val h = com.leopilot.app.testlab.TestHooks
        return x.copy(
            windSpeed = h.wind ?: x.windSpeed,
            gpsSatellites = h.gps ?: x.gpsSatellites,
            vNorth = if (h.flipVelocity) -x.vNorth else x.vNorth,
            vEast = if (h.flipVelocity) -x.vEast else x.vEast,
        )
    }
    private fun stage(i: Int = _s.value.stage) = mission.stages[i]
    private fun stageWps(i: Int = _s.value.stage): List<Pair<Int, Waypoint>> =
        stage(i).segments.flatMapIndexed { si, sg -> sg.waypoints.map { si to it } }

    private var signalLost = false
    private var lastRthCancelAt = 0L
    /** true enquanto o drone segue um trecho da missão (só aí o checkpoint é recalculado). */
    private var onLeg = false
    private var legTarget: RoutePoint? = null
    private var ignoreWind = false
    private var ignoreGps = false
    private var ignoreDistance = false
    private var batteryWarned = false
    private var signalWarnedAt = 0L

    /** "Continuar mesmo assim" depois de um alerta de vento, GPS ou distância: desliga só aquele alerta neste voo. */
    fun continueAnyway(p: Prompt) {
        when (p) { is Prompt.Wind -> ignoreWind = true; is Prompt.Gps -> ignoreGps = true; is Prompt.Distance -> ignoreDistance = true; is Prompt.PhotoFail -> ignorePhotoFail = true; else -> {} }
        _s.update { it.copy(prompt = null) }
        resume()
    }

    init {
        // Perda e volta do sinal do controle (o enlace com o drone cai e volta)
        scope.launch {
            var prev = true
            var prevMode = ""
            Drone.telemetry.collect { tel ->
                val mode = tel.flightMode
                if (tel.landingConfirmationNeeded && _s.value.prompt !is Prompt.LandingConfirm) {
                    Alarm.beep(2); _s.update { it.copy(prompt = Prompt.LandingConfirm()) }
                }
                if (!tel.landingConfirmationNeeded && _s.value.prompt is Prompt.LandingConfirm) _s.update { it.copy(prompt = null) }
                // RTH que reaparece logo depois de um cancelamento (sem alarme de bateria): cancela de novo
                // (só com a missão rodando: um RTH pedido pelo próprio app — bateria, botão — põe a fase em RTH antes)
                if (mode != prevMode && mode == "GO_HOME" && _s.value.phase in ACTIVE && System.currentTimeMillis() - lastRthCancelAt < 5000 &&
                    !tel.lowBatteryWarning && !tel.seriousLowBatteryWarning) {
                    scope.launch { Drone.stopGoHome() }
                    log("rth_residual", "Retorno reapareceu logo após ser cancelado — cancelado de novo")
                    prevMode = mode
                    return@collect
                }
                if (mode != prevMode && (mode == "GO_HOME" || mode == "AUTO_LANDING") &&
                    (_s.value.phase in ACTIVE || _s.value.prompt is Prompt.ControlLost)) onDroneTookOver(mode == "AUTO_LANDING", t)
                prevMode = mode
                val conn = tel.connected
                if (prev && !conn && (_s.value.phase in ACTIVE || _s.value.phase == Phase.STAGE_DONE)) onSignalLost()
                if (!prev && conn && signalLost) {
                    delay(1500) // espera a telemetria estabilizar
                    if (t.isFlying) {
                        Alarm.beep(2)
                        _s.update { it.copy(prompt = Prompt.SignalBack(failsafeName())) }
                    } else signalLost = false
                }
                prev = conn
            }
        }
        scope.launch {
            Drone.events.collect { e ->
                when (e) {
                    is DroneEvent.ControlLost -> onControlLost(e.reason)
                    is DroneEvent.PhotoTaken -> progress.photos.lastOrNull()?.let { if (it.cameraIndex == null && e.time - it.time < 4000) { it.cameraIndex = e.index; progress.save() } }
                    is DroneEvent.PauseButton -> if (e.pressed && _s.value.phase in ACTIVE) pause("Botão de pausa do controle")
                }
            }
        }
    }

    // ------------------------------------------------------------------ comandos públicos

    /** Inicia (ou retoma) a missão a partir de `from`. */
    fun start(from: MissionCursor, options: FlightOptions) {
        if (loop?.isActive == true) return
        opts = options
        ignoreWind = false; ignoreGps = false; ignoreDistance = false; batteryWarned = false
        ignorePhotoFail = options.photosOptional; photoFails = 0; photoStop = null
        loop = scope.launch { runCatching { runMission(from) }.onFailure { fail(it) } }
    }

    fun pause(reason: String = "Pausado pelo piloto") {
        if (_s.value.phase !in ACTIVE) return
        saveResume()
        log("pausa", reason)
        _s.update { it.copy(phase = Phase.HOLD, message = reason) }
    }

    /** Continua de onde parou (pairando ou depois do manual). */
    fun resume() {
        val cur = progress.resume ?: MissionCursor(_s.value.stage, 0, _s.value.target)
        loop?.cancel()
        _s.update { it.copy(prompt = null) }
        loop = scope.launch { runCatching { runMission(cur, resuming = true) }.onFailure { fail(it) } }
    }

    /** Pula para o próximo waypoint e retoma (usado depois de contornar um obstáculo). */
    fun resumeFromNext() {
        val c = progress.resume ?: MissionCursor(_s.value.stage, 0, _s.value.target)
        val n = min(c.wp + 1, stageWps(c.stage).size - 1)
        progress.resume = c.copy(wp = n); progress.point = null; progress.save()
        _s.update { it.copy(checkpoint = null) }
        resume()
    }

    /** Devolve o controle aos sticks do RC-N1. A missão fica salva para retomar. */
    fun takeManual(reason: String = "Controle manual pelo piloto") {
        loop?.cancel()
        saveResume(); onLeg = false
        log("manual", reason)
        scope.launch { Drone.disableVirtualStick() }
        _s.update { it.copy(phase = Phase.MANUAL, message = reason, prompt = null) }
    }

    fun returnHome(reason: String = "RTH pelo piloto") {
        loop?.cancel()
        saveResume(); onLeg = false
        log("rth", reason)
        scope.launch { Drone.disableVirtualStick(); Drone.goHome() }
        _s.update { it.copy(phase = Phase.RTH, message = reason, prompt = null) }
    }

    fun cancelRthToManual() {
        lastRthCancelAt = System.currentTimeMillis()
        scope.launch { Drone.stopGoHome() }
        _s.update { it.copy(phase = Phase.MANUAL, message = "Retorno cancelado — pilote manualmente", prompt = null) }
    }

    fun answerStageDone(goHome: Boolean) {
        val next = _s.value.stage + 1
        progress.resume = MissionCursor(next, 0, 0); progress.save()
        if (goHome) returnHome("Fim da etapa — troca de bateria") else resume()
    }

    fun dismissPrompt() = _s.update { it.copy(prompt = null) }

    /** Confirma o pouso pedido pelo drone a ~0,5 m do chão. */
    fun confirmLanding() { scope.launch { Drone.confirmLanding() }; _s.update { it.copy(prompt = null) } }

    // ---------- respostas quando o sinal volta ----------

    /** Continuar a missão de onde parou. */
    fun signalContinue() { signalLost = false; scope.launch { stopRthIfRunning(); resume() } }

    /** Parar ali mesmo, pairando, com o ponto salvo (checkpoint). */
    fun signalCheckpoint() { signalLost = false; scope.launch { stopRthIfRunning(); holdHere("Checkpoint criado após a volta do sinal") } }

    fun signalRth() { signalLost = false; returnHome("RTH após a volta do sinal") }

    fun signalManual() {
        signalLost = false
        scope.launch { stopRthIfRunning() }
        log("manual", "Manual após a volta do sinal")
        _s.update { it.copy(phase = Phase.MANUAL, message = "Controle manual — ponto da missão salvo", prompt = null) }
    }

    private suspend fun stopRthIfRunning() {
        if (t.goHomeState == "RETURNING_TO_HOME" || t.flightMode == "GO_HOME") { lastRthCancelAt = System.currentTimeMillis(); Drone.stopGoHome() }
        if (t.flightMode == "AUTO_LANDING") Drone.stopLanding()
    }

    /** Assume o controle e paira no lugar até o piloto decidir (com a segurança ligada). */
    fun holdHere(reason: String = "Pairando no checkpoint") {
        loop?.cancel()
        saveResume(byPilot = true)
        log("checkpoint", reason)
        loop = scope.launch {
            runCatching {
                Drone.enableVirtualStickWhenReady().getOrElse { throw IllegalStateException("Virtual Stick não habilitado: ${it.message}. Coloque o seletor do RC-N1 em N.") }
                _s.update { it.copy(phase = Phase.HOLD, message = reason, prompt = null) }
                while (true) { if (!safetyChecks(t)) hold(); delay(100) }
            }.onFailure { fail(it) }
        }
    }

    private fun onSignalLost() {
        loop?.cancel()
        signalLost = true
        saveResume(); onLeg = false
        log("sinal_perdido", "Sinal do controle perdido — ${failsafeName()}")
        Alarm.alarm()
        _s.update { it.copy(phase = Phase.MANUAL, message = "Sinal perdido — o drone executa: ${failsafeName()}", prompt = null) }
    }

    /** O drone entrou em RTH ou pouso por conta própria (bateria, sinal, botão do controle...). */
    private fun onDroneTookOver(landing: Boolean, tel: Telemetry, sdkReason: String = "") {
        if (_s.value.prompt is Prompt.DroneTookOver) return // já tratado
        loop?.cancel()
        saveResume(); onLeg = false
        val reason = when {
            sdkReason == "RC_ONE_KEY_GO_HOME" -> "Motivo: botão RTH do controle pressionado."
            sdkReason == "BATTERY_SUPER_LOW_LANDING" -> "Motivo: bateria CRÍTICA do drone (${tel.battery}%). Não cancele: deixe pousar."
            sdkReason == "BATTERY_LOW_GO_HOME" -> "Motivo: retorno por bateria baixa do próprio drone (${tel.battery}%, ${tel.voltage} mV)."
            tel.seriousLowBatteryWarning -> "Motivo: alerta de bateria CRÍTICA do drone (${tel.battery}%, célula mais fraca ${tel.cellMin} mV). Não cancele: deixe pousar."
            tel.lowBatteryWarning || tel.smartRthState == "EXECUTED" -> "Motivo: proteção de bateria do próprio drone (${tel.battery}%, ${tel.voltage} mV). A DJI considera a TENSÃO das células, não só a porcentagem."
            signalLost || tel.isFailSafe -> "Motivo: perda de sinal (ação de segurança do drone)."
            else -> "O motivo não veio do drone (pode ter sido o botão RTH do controle ou uma proteção interna da DJI)."
        }
        log(if (landing) "pouso_do_drone" else "rth_do_drone", reason)
        Alarm.alarm()
        _s.update { it.copy(phase = if (landing) Phase.MANUAL else Phase.RTH, message = if (landing) "Pouso iniciado pelo drone" else "Retorno iniciado pelo drone",
            prompt = Prompt.DroneTookOver(landing, reason)) }
    }

    /** Cancela o RTH/pouso do drone e volta ao checkpoint para continuar. */
    fun cancelTakeoverAndResume() { scope.launch { stopRthIfRunning(); delay(800); resume() } }

    /** Cancela o RTH/pouso do drone e entrega o controle ao piloto. */
    fun cancelTakeoverToManual() {
        scope.launch { stopRthIfRunning() }
        log("manual", "Retorno/pouso do drone cancelado pelo piloto")
        _s.update { it.copy(phase = Phase.MANUAL, message = "Controle manual — checkpoint salvo", prompt = null) }
    }

    private fun failsafeName() = when (opts.failsafe) {
        FailsafeAction.HOVER -> "pairar no lugar"
        FailsafeAction.LANDING -> "pousar no lugar"
        else -> "voltar para casa"
    }

    // ---------- usados pela bateria de testes (Simulador Claude) ----------
    val options: FlightOptions get() = opts
    fun updateOptions(o: FlightOptions) { opts = o }
    /** Simula a queda do sinal (só no simulador). */
    fun testSignalLoss() { if (Drone.telemetry.value.simulator) onSignalLost() }
    /** Simula a volta do sinal (só no simulador). */
    fun testSignalBack() {
        if (Drone.telemetry.value.simulator && signalLost && t.isFlying) _s.update { it.copy(prompt = Prompt.SignalBack(failsafeName())) }
    }

    fun resetProgress() { progress.clear(); _s.update { it.copy(resume = null, checkpoint = null, photos = 0, doneWaypoints = 0) } }

    fun destroy() { loop?.cancel(); scope.coroutineContext[Job]?.cancel() }

    // ------------------------------------------------------------------ execução

    private suspend fun runMission(from: MissionCursor, resuming: Boolean = false) {
        _s.update { it.copy(phase = Phase.PREPARING, message = "Configurando o drone...", prompt = null) }
        val firstStart = progress.events.none { it.type == "inicio" }
        log(if (firstStart) "inicio" else "retomada", "Etapa ${from.stage + 1}, waypoint ${from.wp + 1}", MissionCursor(from.stage, 0, from.wp))
        if (!resuming && opts.photosOptional) log("sem_cartao", "Piloto confirmou voar sem lugar para gravar as fotos")

        // 1) Segurança e câmera
        Drone.setFailsafe(opts.failsafe)
        Drone.setLowBatteryRth(true)
        Drone.setHeightLimit(opts.heightLimit).onFailure { notify("Limite de altura não gravado: ${it.message}") }
        Drone.setDistanceLimit(opts.distanceLimit > 0, opts.distanceLimit.coerceIn(15, 8000)).onFailure { notify("Limite de distância não gravado: ${it.message}") }
        when (mission.settings.captureMode) {
            "photo" -> {
                Drone.setPhotoResolution(stage(from.stage).segments.firstOrNull()?.photo?.resolution ?: mission.settings.resolution)
                    .onFailure { notify("Não foi possível ajustar a resolução: ${it.message}") }
                // missões só em JPEG: o DNG (25 MB por foto) enche o cartão e atrasa a câmera.
                // O formato do piloto volta ao terminar a missão.
                val fmt = Drone.photoFormat()
                if (fmt != null && fmt != PhotoFileFormat.JPEG) {
                    if (pilotPhotoFormat == null) pilotPhotoFormat = fmt
                    Drone.setPhotoFormat(PhotoFileFormat.JPEG)
                        .onSuccess { log("camera", "Fotos em JPEG durante a missão (antes: ${fmt.name})") }
                        .onFailure { notify("Não foi possível pôr a câmera em JPEG: ${it.message}") }
                }
            }
            "video" -> Drone.setVideoMode()
        }

        // 2) Decolagem (se ainda no chão)
        var takeoffPoint: LatLon? = null
        if (!t.isFlying) {
            _s.update { it.copy(phase = Phase.TAKING_OFF, message = "Decolando...") }
            takeoffPoint = t.position // o drone ainda está no chão: esta é a decolagem real
            Drone.takeoff().getOrElse { throw IllegalStateException("Falha na decolagem: ${it.message}") }
            withTimeoutOrNull(25_000) { while (!(t.isFlying && t.altitude > 0.8)) delay(200) }
                ?: throw IllegalStateException("O drone não decolou em 25 s.")
            // espera a decolagem automática terminar (o drone recusa comandos enquanto sobe sozinho)
            withTimeoutOrNull(15_000) { while (t.flightMode == "AUTO_TAKE_OFF") delay(200) }
            if (takeoffPoint == null) takeoffPoint = t.position
            flightTakeoffGround = null
            delay(1500)
        }

        // 3) Solo no ponto REAL de decolagem
        val known = flightTakeoffGround
        if (takeoffPoint == null && known != null) {
            takeoffGround = known // retomada no ar: mesma decolagem
        } else {
            val ref = takeoffPoint ?: t.home ?: t.position
            val g = ref?.let { mission.groundAt(it) }
            if (g == null) {
                takeoffGround = mission.refGround
                _s.update { it.copy(prompt = Prompt.OutsideTerrain()) }
            } else takeoffGround = g
            flightTakeoffGround = takeoffGround
        }
        _s.update { it.copy(takeoffGround = takeoffGround) }

        // Altitude de transporte e de retorno: acima de todo o terreno da missão + altura de voo + folga
        val maxTarget = mission.allWaypoints.maxOf { mission.targetAlt(it, takeoffGround) }
        transitAlt = ceil(max(maxTarget, mission.maxGround - takeoffGround + mission.settings.altitude) + 10).coerceIn(20.0, 120.0)
        val rthH = (opts.rthFixed?.toDouble() ?: transitAlt).coerceIn(20.0, opts.heightLimit.toDouble())
        Drone.setGoHomeHeight(rthH.toInt()).onFailure { notify("Altura de RTH não ajustada: ${it.message}") }

        // 4) Se o drone estiver voltando/pousando sozinho, cancela antes de assumir
        if (t.flightMode == "GO_HOME" || t.flightMode == "AUTO_LANDING") { stopRthIfRunning(); delay(1000) }
        // 5) Assume o controle
        Drone.enableVirtualStickWhenReady().getOrElse { throw IllegalStateException("Virtual Stick não habilitado: ${it.message}. Coloque o seletor do RC-N1 em N.") }
        delay(300)

        val cursor = from
        while (cursor.stage < mission.stages.size) {
            runStage(cursor)
            val next = cursor.stage + 1
            if (next >= mission.stages.size) break
            // fim de etapa: pergunta ao piloto
            hover()
            progress.resume = MissionCursor(next, 0, 0); progress.save()
            log("fim_etapa", "Etapa ${cursor.stage + 1} concluída")
            Alarm.beep(2)
            _s.update { it.copy(phase = Phase.STAGE_DONE, prompt = Prompt.StageDone(cursor.stage + 1, mission.stages.size), resume = progress.resume) }
            // mantém pairando até a resposta (answerStageDone cancela este loop), sempre vigiando a bateria
            while (true) { if (!safetyChecks(t)) hold(); delay(100) }
        }
        finish()
    }

    private suspend fun runStage(from: MissionCursor) {
        val wps = stageWps(from.stage)
        if (wps.size < 2) return
        val cp = progress.point
        val useCp = cp != null && from.wp in 1 until wps.size
        // Com checkpoint: volta à posição exata e segue dela até o waypoint do trecho.
        // Sem checkpoint: volta ao INÍCIO do trecho interrompido, para não deixar buraco nas fotos.
        val startIdx = if (useCp) from.wp - 1 else (from.wp - 1).coerceIn(0, wps.size - 2)
        _s.update { it.copy(stage = from.stage, target = startIdx + 1, stageWaypoints = wps.size) }

        val startWp = wps[startIdx].second
        val startPos = if (useCp) cp!!.pos else startWp.pos
        val startAlt = if (useCp) (cp!!.altAbs - takeoffGround).coerceIn(2.0, 120.0) else alt(startWp)
        flyTransit(startPos, startAlt)
        setGimbalFor(wps[startIdx].first, startWp)
        alignHeading(legHeading(wps[startIdx].first, startWp, wps[startIdx + 1].second), startPos, startAlt)
        if (useCp) log("checkpoint_retomado", "Retomando do checkpoint (etapa ${from.stage + 1}, rumo ao WP ${from.wp + 1})")

        legStart = RoutePoint(startPos, startAlt)
        legTarget = RoutePoint(wps[startIdx + 1].second.pos, alt(wps[startIdx + 1].second))
        photoAccum = if (startWp.photo) Double.MAX_VALUE else 0.0 // foto logo no ponto de partida
        var idx = startIdx + 1
        progress.resume = MissionCursor(from.stage, wps[idx].first, idx); progress.save()
        _s.update { it.copy(phase = Phase.RUNNING, message = if (useCp) "Retomado do checkpoint" else "Missão em andamento", target = idx, resume = progress.resume) }
        onLeg = true

        var lastAlong = 0.0
        var turnSince = 0L // girando parado para o rumo do trecho
        var turnedFor = -1
        var modeLostAt = 0L
        var modeRetryAt = 0L
        while (idx < wps.size && scopeActive()) {
            val now = System.currentTimeMillis()
            tick(now)
            val tel = t
            if (safetyChecks(tel)) { delay(100); continue }
            if (_s.value.phase == Phase.HOLD || now < holdUntil) { hold(); delay(100); continue }
            val pos = tel.position
            if (pos == null) { hold(); delay(100); continue }

            // o drone saiu do modo de comando do app sem avisar (23/12: 2,4 s no meio da missão):
            // registra, para de pedir velocidade e volta a pedir o controle
            if (tel.flightMode.isNotBlank() && tel.flightMode != "VIRTUAL_STICK") {
                if (modeLostAt == 0L) { modeLostAt = now; modeRetryAt = now + 1500 }
                if (now - modeLostAt > 10_000) throw IllegalStateException("O drone parou de aceitar comandos (modo ${tel.flightMode}). Coloque o seletor do RC-N1 em N e retome.")
                if (now >= modeRetryAt) { modeRetryAt = now + 3000; Drone.enableVirtualStick() }
                hold(); delay(100); continue
            }
            if (modeLostAt != 0L) {
                if (now - modeLostAt > 700) log("controle_perdido", "Ficou %.1f s fora do comando do app; seletor do controle: ${tel.rcMode.ifBlank { "não informado" }}. A missão continuou sozinha.".format((now - modeLostAt) / 1000.0))
                modeLostAt = 0L
            }

            val (segIdx, wp) = wps[idx]
            val prevWp = wps[idx - 1].second
            val target = RoutePoint(wp.pos, alt(wp))
            val start = legStart ?: RoutePoint(pos, tel.altitude)
            val stop = isStopPoint(wp, wps.getOrNull(idx + 1)?.second)
            var speed = prevWp.speed.coerceIn(1.0, 15.0)
            // garante a sobreposição: não passa da distância entre fotos / 2 s (intervalo mínimo da câmera)
            if (prevWp.photo) stage().segments[segIdx].photo?.let { ph -> speed = min(speed, max(1.0, ph.distance / 2.2)) }
            val raw = Guidance.follow(start, target, pos, speed, stop)
            val cmd = raw.copy(alt = leadAlt(raw, start, target, wps.getOrNull(idx + 1)?.second, stop, tel))
            val legYaw = legHeading(segIdx, prevWp, wp)
            val yawErr = Geo.wrap180(legYaw - tel.yaw)
            val gs = hypot(tel.vNorth, tel.vEast)
            // começando um trecho com o nariz em outra direção: gira parado antes de acelerar
            if (turnSince == 0L && turnedFor != idx && abs(yawErr) > 15 && gs < 1.5) turnSince = now
            if (turnSince != 0L) {
                if (abs(yawErr) > 5 && now - turnSince < 8000) { send(0.0, 0.0, cmd.alt, legYaw); delay(100); continue }
                turnSince = 0L; turnedFor = idx
            }
            // em movimento, vira aos poucos: girando rápido o drone não segue a velocidade comandada
            val yaw = if (gs >= 1.5 && abs(yawErr) > 15) Geo.wrap180(tel.yaw + (if (yawErr > 0) 15 else -15)) else legYaw

            // fotos por distância ao longo de trechos com foto
            if (prevWp.photo) {
                photoAccum += max(0.0, cmd.along - lastAlong)
                val sp = stage().segments[segIdx].photo
                if (sp != null && photoAccum >= sp.distance - 0.2) {
                    if (now - lastPhotoAt >= 2100 && !photoBusy.get()) {
                        photoAccum = 0.0
                        lastPhotoAt = now
                        scope.launch { takePhoto(tel, wp.gimbal) } // não trava o controle
                        if (sp.trigger == "stop") holdUntil = now + 1500
                    }
                }
            }
            lastAlong = cmd.along

            send(cmd.vNorth, cmd.vEast, cmd.alt, yaw)
            legTarget = target
            debug.cross = cmd.cross; debug.remaining = cmd.remaining
            debug.plannedAgl = wp.agl; debug.plannedSpeed = speed
            debug.photoSpacing = stage().segments[segIdx].photo?.distance ?: Double.NaN
            _s.update { it.copy(target = idx, targetAlt = cmd.alt) }

            val reached = if (stop) cmd.remaining < 1.2 && hypot(tel.vNorth, tel.vEast) < 0.8 else cmd.remaining < max(1.5, speed * 0.4)
            if (reached) {
                runActions(wp)
                legStart = target
                lastAlong = 0.0
                if (idx + 1 < wps.size && wps[idx + 1].first != segIdx) setGimbalFor(wps[idx + 1].first, wps[idx + 1].second)
                if (wp.photo && !prevWp.photo) photoAccum = Double.MAX_VALUE // começo de linha: foto imediata
                idx = advance(wps, idx)
            }
            delay(100)
        }
    }

    /**
     * Rumo do nariz no trecho: sempre para onde o drone vai (voa de frente, com os sensores
     * dianteiros olhando o caminho). Exceções: rumo escolhido num waypoint livre e as passadas
     * inclinadas do smart oblíquo, em que a câmera precisa olhar de lado. Missões antigas, salvas
     * com direção "bloqueada", também passam a voar de frente.
     */
    private fun legHeading(segIdx: Int, a: Waypoint, b: Waypoint): Double {
        val inclined = mission.type == "oblique" && (stage().segments.getOrNull(segIdx)?.gimbal ?: -90.0) > -85
        val fixed = if (inclined || mission.type == "waypoint") a.heading else null
        return Geo.wrap180(fixed ?: Geo.bearing(a.pos, b.pos))
    }

    private fun advance(wps: List<Pair<Int, Waypoint>>, idx: Int): Int {
        val n = idx + 1
        if (progress.point != null) { progress.point = null; _s.update { it.copy(checkpoint = null) } }
        progress.resume = MissionCursor(_s.value.stage, wps.getOrNull(n)?.first ?: 0, n); progress.save()
        _s.update { it.copy(target = n, doneWaypoints = it.doneWaypoints + 1, resume = progress.resume) }
        return n
    }

    private fun isStopPoint(wp: Waypoint, next: Waypoint?): Boolean {
        if (next == null) return true
        if (wp.actions.isNotEmpty()) return true
        if (mission.settings.trajectory == "curved") return false
        if (wp.kind == "terrain") return false
        // muda de direção mais de 20°: para no ponto (modo reto)
        val inB = Geo.bearing(legStart?.pos ?: wp.pos, wp.pos)
        val outB = Geo.bearing(wp.pos, next.pos)
        return abs(Geo.wrap180(outB - inB)) > 20
    }

    private suspend fun runActions(wp: Waypoint) {
        for (a in wp.actions) when (a.type) {
            "photo" -> { hover(); delay(500); takePhoto(t, wp.gimbal) }
            "startVideo" -> Drone.startRecord()
            "stopVideo" -> Drone.stopRecord()
            "hover" -> { val end = System.currentTimeMillis() + (a.seconds * 1000).toLong(); while (System.currentTimeMillis() < end) { hold(); delay(100) } }
        }
        if (wp.kind == "user") Drone.gimbalPitch(wp.gimbal)
    }

    private suspend fun setGimbalFor(segIdx: Int, wp: Waypoint) {
        val g = stage().segments.getOrNull(segIdx)?.gimbal ?: wp.gimbal
        Drone.gimbalPitch(g).onFailure { notify("Gimbal: ${it.message}") }
    }

    /**
     * Gira parado até o rumo da linha (até 8 s) e depois recentra no ponto sem girar.
     * Girando rápido, o drone não segue a velocidade comandada (3ª bateria: girou 170° com
     * correção de posição ativa e saiu a 3 m/s, 4 m fora da linha). Por isso, durante o giro,
     * velocidade zero; e só libera com o drone parado e a menos de 1 m do ponto.
     */
    private suspend fun alignHeading(heading: Double, at: LatLon, alt: Double) {
        val h = Geo.wrap180(heading)
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end && scopeActive()) {
            tick(System.currentTimeMillis())
            if (safetyChecks(t)) { delay(100); continue }
            val tel = t
            val yawErr = abs(Geo.wrap180(tel.yaw - h))
            val spd = hypot(tel.vNorth, tel.vEast)
            val d = tel.position?.let { Geo.distance(it, at) } ?: 0.0
            if (yawErr <= 8 && spd < 0.5 && d < 1.0) break
            if (yawErr > 8) {
                // freia e gira, sem correção horizontal
                send(0.0, 0.0, alt, h)
            } else {
                val (vn, ve) = tel.position?.let { Guidance.goTo(it, at, 1.5) } ?: (0.0 to 0.0)
                send(vn, ve, alt, h)
            }
            delay(100)
        }
    }

    private suspend fun flyTransit(dest: LatLon, destAlt: Double) {
        onLeg = false
        // sobe parado até a altitude de transporte
        _s.update { it.copy(phase = Phase.CLIMBING, message = "Subindo para ${transitAlt.toInt()} m") }
        // perto do destino (retomada logo ali): não precisa subir até a altitude de transporte
        val near = t.position?.let { Geo.distance(it, dest) < 60 } == true
        val climbTo = if (near) max(t.altitude, destAlt) else max(transitAlt, t.altitude)
        val pos0 = t.position
        while (abs(t.altitude - climbTo) > 1.5 && scopeActive()) {
            tick(System.currentTimeMillis())
            if (safetyChecks(t)) { delay(100); continue }
            if (_s.value.phase == Phase.HOLD) { hold(); delay(100); continue }
            val (vn, ve) = if (pos0 != null && t.position != null) Guidance.goTo(t.position!!, pos0, 2.0) else 0.0 to 0.0
            send(vn, ve, climbTo, t.yaw); delay(100)
        }
        // vai horizontalmente
        if (_s.value.phase != Phase.HOLD) _s.update { it.copy(phase = Phase.TRANSIT, message = "Indo para o início") }
        var turnUntil = 0L // 0 = ainda não girou; −1 = já girou
        while (scopeActive()) {
            tick(System.currentTimeMillis())
            if (safetyChecks(t)) { delay(100); continue }
            if (_s.value.phase == Phase.HOLD) { hold(); delay(100); continue }
            val p = t.position ?: break
            val d = Geo.distance(p, dest)
            if (d < 1.5 && hypot(t.vNorth, t.vEast) < 0.8) break
            // gira primeiro, acelera depois: em 23/12 o drone virou 150° acelerando, saiu para o lado
            // errado e a proteção "direção não confere" parou a missão
            if (d > 5 && turnUntil != -1L) {
                val h = Geo.wrap180(Geo.bearing(p, dest))
                val now = System.currentTimeMillis()
                if (turnUntil == 0L) turnUntil = now + 8000
                if (abs(Geo.wrap180(t.yaw - h)) > 8 && now < turnUntil) { send(0.0, 0.0, climbTo, h); delay(100); continue }
                turnUntil = -1L
            }
            val (vn, ve) = Guidance.goTo(p, dest, 10.0)
            send(vn, ve, climbTo, Geo.wrap180(if (d > 5) Geo.bearing(p, dest) else t.yaw)); delay(100)
        }
        // ajusta a altitude no ponto
        if (_s.value.phase != Phase.HOLD) _s.update { it.copy(phase = Phase.DESCENDING, message = "Ajustando para ${destAlt.toInt()} m") }
        while (abs(t.altitude - destAlt) > 1.0 && scopeActive()) {
            tick(System.currentTimeMillis())
            if (safetyChecks(t)) { delay(100); continue }
            if (_s.value.phase == Phase.HOLD) { hold(); delay(100); continue }
            val (vn, ve) = t.position?.let { Guidance.goTo(it, dest, 2.0) } ?: (0.0 to 0.0)
            send(vn, ve, destAlt, t.yaw); delay(100)
        }
    }

    /** Formato de foto que o piloto usava antes da missão (devolvido ao terminar). */
    private var pilotPhotoFormat: PhotoFileFormat? = null

    private suspend fun restorePhotoFormat() {
        val f = pilotPhotoFormat ?: return
        pilotPhotoFormat = null
        Drone.setPhotoFormat(f)
    }

    private suspend fun finish() {
        hover()
        restorePhotoFormat()
        onLeg = false
        progress.resume = null; progress.point = null; progress.save()
        _s.update { it.copy(checkpoint = null) }
        log("fim", "Missão concluída")
        Alarm.beep(3)
        _s.update { it.copy(phase = Phase.COMPLETE, message = "Missão concluída", resume = null) }
        when (mission.settings.finalAction) {
            "rth" -> { Drone.disableVirtualStick(); Drone.goHome() }
            "land" -> { Drone.disableVirtualStick(); Drone.land() }
            "first" -> { val f = mission.stages.first().waypoints.first(); flyTransit(f.pos, alt(f)); hover(); Drone.disableVirtualStick() }
            else -> Drone.disableVirtualStick()
        }
    }

    // ------------------------------------------------------------------ segurança

    /** Retorna true se algo exigiu parar (e já tratou). */
    private suspend fun safetyChecks(tel: Telemetry): Boolean {
        // 1) Piloto mexeu nos sticks: devolve o controle na hora
        if (listOf(tel.stickLH, tel.stickLV, tel.stickRH, tel.stickRV).any { abs(it) > 120 }) {
            takeManual("Sticks acionados — controle manual"); Alarm.beep(1); return true
        }
        // 2) Bateria
        val limit = max(opts.batteryMin, if (tel.batteryNeededToGoHome > 0) tel.batteryNeededToGoHome + 10 else 0)
        if (!batteryWarned && tel.battery in 0..(limit + opts.batteryWarnMargin)) {
            batteryWarned = true; Alarm.beep(3); notify("Bateria em ${tel.battery}% — a missão para em $limit%")
        }
        // sinal fraco: só avisa (no máximo a cada 20 s)
        if (tel.signal in 0 until opts.signalWarn && System.currentTimeMillis() - signalWarnedAt > 20_000) {
            signalWarnedAt = System.currentTimeMillis(); Alarm.beep(2); notify("Sinal do rádio fraco: ${tel.signal}% — aproxime-se ou suba")
        }
        if (tel.battery in 0..limit) {
            saveResume(); log("bateria_baixa", "Bateria ${tel.battery}% (limite $limit%)")
            Alarm.alarm()
            if (opts.autoRthOnBattery) returnHome("Bateria baixa (${tel.battery}%)") else pause("Bateria baixa")
            _s.update { it.copy(prompt = Prompt.BatteryLow(tel.battery, opts.autoRthOnBattery)) }
            loop?.cancel(); return true
        }
        // Daqui para baixo: só quando o drone está se movendo pela missão (não redispara enquanto pausado)
        if (_s.value.phase == Phase.HOLD || _s.value.phase == Phase.STAGE_DONE) return false
        photoStop?.let { why ->
            photoStop = null; photoFails = 0
            hover(); saveResume(); log("fotos_paradas", "3 fotos seguidas recusadas: $why"); Alarm.alarm()
            _s.update { it.copy(phase = Phase.HOLD, message = "Fotos não gravadas", prompt = Prompt.PhotoFail(why)) }
            return true
        }
        // Vento, GPS e distância: param e perguntam
        if (!ignoreWind && tel.windSpeed > opts.windMax) {
            hover(); saveResume(); log("vento", "Vento %.1f m/s".format(tel.windSpeed)); Alarm.alarm()
            _s.update { it.copy(phase = Phase.HOLD, message = "Vento forte", prompt = Prompt.Wind(tel.windSpeed, opts.windMax)) }
            return true
        }
        if (!ignoreGps && (!tel.simulator || com.leopilot.app.testlab.TestHooks.gps != null) && tel.gpsSatellites in 1 until opts.gpsMin) {
            hover(); saveResume(); log("gps", "GPS ${tel.gpsSatellites} satélites"); Alarm.alarm()
            _s.update { it.copy(phase = Phase.HOLD, message = "GPS fraco", prompt = Prompt.Gps(tel.gpsSatellites, opts.gpsMin)) }
            return true
        }
        val homeD = if (tel.position != null && tel.home != null) Geo.distance(tel.position, tel.home) else 0.0
        if (!ignoreDistance && opts.distanceLimit > 0 && homeD > opts.distanceLimit) {
            hover(); saveResume(); log("distancia", "%.0f m da casa".format(homeD)); Alarm.alarm()
            _s.update { it.copy(phase = Phase.HOLD, message = "Limite de distância", prompt = Prompt.Distance(homeD, opts.distanceLimit)) }
            return true
        }
        // 3) Obstáculo à frente do movimento
        val ob = tel.obstacle
        val sp = hypot(lastCmdN, lastCmdE)
        val fakeOb = if (tel.simulator) com.leopilot.app.testlab.TestHooks.obstacle else null
        debug.obstacleAhead = fakeOb ?: if (ob != null) Guidance.obstacleAhead(ob.horizontal, ob.sectorDeg, tel.yaw, lastCmdN, lastCmdE) else Double.POSITIVE_INFINITY
        // No simulador os sensores enxergam o ambiente real (mesa, parede): só registra, não para (exceto obstáculo injetado pelo teste)
        if (opts.obstacleStop && (fakeOb != null || (!tel.simulator && ob != null && System.currentTimeMillis() - ob.time < 1500))) {
            val d = debug.obstacleAhead
            if (d < max(opts.obstacleDistance, sp * 1.5 + 3)) {
                hover(); saveResume(); log("obstaculo", "Obstáculo a %.1f m".format(d))
                Alarm.alarm()
                _s.update { it.copy(phase = Phase.HOLD, message = "Obstáculo detectado", prompt = Prompt.Obstacle(d)) }
                return true
            }
        }
        // 4) Direção comandada × medida (protege contra eixo trocado ou vento forte)
        val err = Guidance.directionError(lastCmdN, lastCmdE, tel.vNorth, tel.vEast)
        debug.dirErr = err ?: Double.NaN
        val now = System.currentTimeMillis()
        if (err != null && err > 70) {
            if (dirErrSince == 0L) dirErrSince = now
            if (now - dirErrSince > 2000) {
                hover(); saveResume(); log("direcao", "Erro de direção ${err.toInt()}°")
                Alarm.alarm()
                _s.update { it.copy(phase = Phase.HOLD, message = "Direção não confere", prompt = Prompt.Direction(err)) }
                dirErrSince = 0L
                return true
            }
        } else dirErrSince = 0L
        // 5) Folga sobre o terreno (proteção extra pelo modelo de elevação)
        val p = tel.position
        if (opts.terrainCheck && p != null && mission.agl && _s.value.phase == Phase.RUNNING) {
            mission.groundAt(p)?.let { g0 ->
                val g = g0 + if (tel.simulator) com.leopilot.app.testlab.TestHooks.groundBias else 0.0
                val clear = takeoffGround + tel.altitude - g
                if (clear < opts.terrainMinClearance) {
                    hover(); saveResume(); log("terreno", "Folga %.1f m".format(clear))
                    Alarm.alarm()
                    _s.update { it.copy(phase = Phase.HOLD, message = "Perto do terreno", prompt = Prompt.Terrain(clear)) }
                    return true
                }
            }
        }
        return false
    }

    private fun onControlLost(reason: String) {
        if (_s.value.phase !in ACTIVE && _s.value.phase != Phase.STAGE_DONE) return
        loop?.cancel()
        saveResume()
        // O drone tirou o controle para voltar ou pousar: trata como "drone assumiu" (com o motivo)
        if (reason in setOf("RC_ONE_KEY_GO_HOME", "BATTERY_LOW_GO_HOME", "BATTERY_SUPER_LOW_LANDING") || t.flightMode == "GO_HOME" || t.flightMode == "AUTO_LANDING") {
            onLeg = false
            onDroneTookOver(reason == "BATTERY_SUPER_LOW_LANDING" || t.flightMode == "AUTO_LANDING", t, reason)
            return
        }
        val text = when (reason) {
            "RC_PAUSE_STOP" -> "Botão de pausa do RC-N1 pressionado."
            "RC_SWITCH" -> "Seletor de modo do RC-N1 mudou."
            "RC_LOST" -> "Sinal do controle perdido — o drone executa a ação de perda de sinal."
            "RC_ONE_KEY_GO_HOME" -> "Botão RTH do controle pressionado."
            "BATTERY_LOW_GO_HOME" -> "O drone iniciou o retorno por bateria baixa."
            "BATTERY_SUPER_LOW_LANDING" -> "Bateria criticamente baixa — pouso automático."
            else -> "O drone retomou o controle ($reason)."
        }
        if (reason == "RC_LOST") signalLost = true
        onLeg = false
        log("manual", text)
        Alarm.beep(2)
        _s.update { it.copy(phase = Phase.MANUAL, message = text, prompt = Prompt.ControlLost("$text O ponto da missão foi salvo.")) }
    }

    // ------------------------------------------------------------------ utilidades

    private fun alt(w: Waypoint) = mission.targetAlt(w, takeoffGround).coerceIn(2.0, 120.0)

    private fun tick(now: Long) {
        if (lastTick != 0L && now - lastTick < 3000) debug.loopDtMs = now - lastTick
        lastTick = now
    }

    /**
     * Altitude comandada com antecipação pelo atraso do drone: no modo POSITION ele segue a altitude
     * com constante de tempo ≈ 2,5 s (medido na 3ª bateria: subia 1,1 m/s com 2,7 m de erro).
     * Mira a altitude planejada [ALT_LAG_S] à frente (pela velocidade medida), passando para o
     * trecho seguinte quando não há parada. Na descida a antecipação é menor: fica do lado seguro.
     */
    private fun leadAlt(cmd: GuidanceCmd, start: RoutePoint, target: RoutePoint, next: Waypoint?, stop: Boolean, tel: Telemetry): Double {
        val gs = hypot(tel.vNorth, tel.vEast)
        val full = (gs * ALT_LAG_S).coerceIn(0.0, 20.0)
        fun at(lead: Double): Double {
            if (cmd.legLength < 0.5) return target.alt
            val over = cmd.along + lead - cmd.legLength
            if (over <= 0 || stop) {
                val f = ((cmd.along + lead) / cmd.legLength).coerceIn(0.0, 1.0)
                return start.alt + (target.alt - start.alt) * f
            }
            if (next == null) return target.alt
            val nAlt = alt(next)
            val nLen = Geo.distance(target.pos, next.pos)
            if (nLen < 0.5) return target.alt
            return target.alt + (nAlt - target.alt) * (over / nLen).coerceIn(0.0, 1.0)
        }
        val here = at(0.0)
        val up = at(full)
        return if (up >= here) up else at(full * 0.6)
    }

    private fun send(vN: Double, vE: Double, alt: Double, yaw: Double) {
        lastCmdN = vN; lastCmdE = vE
        debug.cmdN = vN; debug.cmdE = vE; debug.altCmd = alt; debug.yawCmd = yaw
        Drone.sendControl(vN, vE, alt, yaw)
    }

    private fun hold() = send(0.0, 0.0, if (t.altitude > 1) t.altitude else _s.value.targetAlt, t.yaw)

    private suspend fun hover() { repeat(10) { tick(System.currentTimeMillis()); hold(); delay(100) } }

    private suspend fun takePhoto(tel: Telemetry, gimbal: Double) {
        if (!photoBusy.compareAndSet(false, true)) return
        try { shoot(tel, gimbal) } finally { photoBusy.set(false) }
    }

    private suspend fun shoot(tel: Telemetry, gimbal: Double) {
        lastPhotoAt = System.currentTimeMillis()
        // a câmera às vezes recusa por estar ocupada; em 23/12 uma única nova tentativa não bastou em
        // metade dos casos e ficou um buraco de 13 m
        var r = Drone.shootPhoto()
        var tries = 1
        val why = r.exceptionOrNull()?.message ?: ""
        while (r.isFailure && tries < 5) { delay(300); r = Drone.shootPhoto(); tries++ }
        if (r.isSuccess && tries > 1) log("foto", "Saiu na tentativa $tries ($why)")
        r.onFailure {
            photoFails++
            if (!ignorePhotoFail || photoFails == 1) log("foto_perdida", "Foto perdida ($why)")
            notify("Foto falhou: ${it.message}")
            // no simulador o drone pode estar sem cartão: não para os testes
            if (photoFails >= 3 && !ignorePhotoFail && !t.simulator) photoStop = why
        }.onSuccess {
            photoFails = 0
            // posição no momento em que a câmera confirmou o disparo: gravando antes do comando, o CSV
            // ficava 1,7 m atrás do GPS das fotos (1º voo real, 3,9 m/s ⇒ ~0,45 s de atraso do disparo)
            val now = t
            val p = now.position ?: tel.position ?: return@onSuccess
            progress.photos += PhotoRecord(++photoSeq, System.currentTimeMillis(), p, now.altitude, takeoffGround + now.altitude, now.yaw, gimbal)
            if (photoSeq % 10 == 0) progress.save()
            _s.update { it.copy(photos = photoSeq) }
        }
    }

    /**
     * Salva onde a missão está. Se o drone estiver num trecho, grava também o checkpoint: o ponto
     * da linha onde ele está (projetado na rota, com a altitude planejada). Pelo piloto fora da rota,
     * grava a posição real.
     */
    private fun saveResume(byPilot: Boolean = false) {
        val s = _s.value
        val wps = runCatching { stageWps(s.stage) }.getOrNull() ?: return
        val idx = s.target.coerceIn(0, wps.size - 1)
        progress.resume = MissionCursor(s.stage, wps[idx].first, idx)
        val pos = t.position
        val a = legStart; val b = legTarget
        if (onLeg && pos != null && a != null && b != null && idx >= 1) {
            val c = Guidance.follow(a, b, pos, 1.0, false)
            val f = if (c.legLength > 0.5) (c.along / c.legLength).coerceIn(0.0, 1.0) else 1.0
            val (e, n) = Geo.enu(a.pos, b.pos)
            val p = Geo.offset(a.pos, e * f, n * f)
            val altRel = a.alt + (b.alt - a.alt) * f
            progress.point = ResumePoint(p.lat, p.lon, takeoffGround + altRel, byPilot, System.currentTimeMillis())
        } else if (byPilot && pos != null && progress.point == null) {
            // fora da rota e sem checkpoint anterior: guarda a posição real (não sobrescreve um checkpoint da rota)
            progress.point = ResumePoint(pos.lat, pos.lon, takeoffGround + t.altitude, true, System.currentTimeMillis())
        }
        progress.save()
        _s.update { it.copy(resume = progress.resume, checkpoint = progress.point) }
    }

    private fun log(type: String, note: String, cursor: MissionCursor? = progress.resume) {
        val tel = t
        progress.events += LogEvent(System.currentTimeMillis(), type, cursor, tel.position, tel.altitude, tel.battery.takeIf { it >= 0 }, note)
        progress.save()
    }

    private fun notify(msg: String) { Log.w("LeoPilotEngine", msg); _s.update { it.copy(message = msg) } }

    private fun fail(e: Throwable) {
        if (e is kotlinx.coroutines.CancellationException) return
        Log.e("LeoPilotEngine", "Erro na missão", e)
        saveResume(); onLeg = false
        log("erro", e.message ?: e.toString())
        scope.launch { repeat(5) { hold(); delay(100) } }
        Alarm.alarm()
        _s.update { it.copy(phase = Phase.ERROR, message = e.message ?: "Erro", prompt = Prompt.ControlLost(e.message ?: "Erro")) }
    }

    private fun scopeActive() = loop?.isActive != false

    companion object {
        /** Constante de tempo da altitude do Mini 3 Pro em POSITION (s), medida no simulador. */
        const val ALT_LAG_S = 2.5
        val ACTIVE = setOf(Phase.PREPARING, Phase.TAKING_OFF, Phase.CLIMBING, Phase.TRANSIT, Phase.DESCENDING, Phase.RUNNING, Phase.HOLD)
    }
}
