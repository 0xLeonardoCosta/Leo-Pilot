package com.leopilot.app.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.leopilot.app.drive.DriveRepo
import com.leopilot.app.drive.MissionStore
import com.leopilot.app.drone.Drone
import com.leopilot.app.mission.BlackBox
import com.leopilot.app.mission.FlightOptions
import com.leopilot.app.mission.MissionEngine
import com.leopilot.app.mission.MissionProgress
import com.leopilot.app.model.Mission
import dji.sdk.keyvalue.value.flightcontroller.FailsafeAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

data class MissionItem(val mission: Mission, val driveFileId: String?)

enum class Screen { HOME, PREFLIGHT, FLIGHT }

data class UiState(
    val screen: Screen = Screen.HOME,
    val missions: List<MissionItem> = emptyList(),
    val selected: MissionItem? = null,
    val driveStatus: String = "Google Drive: não conectado",
    val driveConnected: Boolean = false,
    val syncing: Boolean = false,
    val toast: String? = null,
)

/** Preferências do piloto. */
data class PilotPrefs(
    val simulator: Boolean = false,
    val batteryMin: Int = 30,
    val obstacleStop: Boolean = true,
    val terrainMinClearance: Int = 15,
    val failsafe: String = "GOHOME",
    val autoRthOnBattery: Boolean = true,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val drive = DriveRepo(app)
    private val store = MissionStore(app)
    private val sp = app.getSharedPreferences("leopilot", Context.MODE_PRIVATE)

    private val _ui = MutableStateFlow(UiState())
    val ui = _ui.asStateFlow()

    private val _prefs = MutableStateFlow(loadPrefs())
    val prefs = _prefs.asStateFlow()

    var engine: MissionEngine? = null
        private set
    var progress: MissionProgress? = null
        private set
    var blackBox: BlackBox? = null
        private set
    private val filesDir = app.filesDir
    private var bbJob: kotlinx.coroutines.Job? = null

    init { loadLocal() }

    private fun loadPrefs() = PilotPrefs(
        simulator = sp.getBoolean("simulator", false),
        batteryMin = sp.getInt("batteryMin", 30),
        obstacleStop = sp.getBoolean("obstacleStop", true),
        terrainMinClearance = sp.getInt("terrainMin", 15),
        failsafe = sp.getString("failsafe", "GOHOME") ?: "GOHOME",
        autoRthOnBattery = sp.getBoolean("autoRth", true),
    )

    fun updatePrefs(p: PilotPrefs) {
        _prefs.value = p
        sp.edit().putBoolean("simulator", p.simulator).putInt("batteryMin", p.batteryMin).putBoolean("obstacleStop", p.obstacleStop)
            .putInt("terrainMin", p.terrainMinClearance).putString("failsafe", p.failsafe).putBoolean("autoRth", p.autoRthOnBattery)
            .putBoolean("driveOn", sp.getBoolean("driveOn", false)).apply()
    }

    val driveWasConnected get() = sp.getBoolean("driveOn", false)

    fun toast(msg: String?) = _ui.update { it.copy(toast = msg) }

    private fun loadLocal() {
        val items = store.list().mapNotNull { txt ->
            runCatching { Mission.parse(txt) }.getOrNull()?.let { MissionItem(it, store.driveId(it.id)) }
        }
        _ui.update { it.copy(missions = items) }
    }

    // ---------------------------------------------------------------- Drive

    fun onDriveAuthorized() {
        sp.edit().putBoolean("driveOn", true).apply()
        _ui.update { it.copy(driveConnected = true, driveStatus = "Google Drive conectado") }
        sync(null)
    }

    /** Baixa todas as missões novas ou alteradas da pasta Leo Pilot. */
    fun sync(activity: Activity?) = viewModelScope.launch {
        _ui.update { it.copy(syncing = true) }
        runCatching {
            val files = drive.listMissions(activity)
            var n = 0
            for (f in files) {
                // só baixa o que mudou desde a última sincronização
                if (sp.getString("mtime_${f.id}", null) == f.modifiedTime) continue
                val txt = drive.download(activity, f.id)
                val m = Mission.parse(txt)
                store.save(m.id, txt, f.id)
                sp.edit().putString("mtime_${f.id}", f.modifiedTime).apply()
                n++
            }
            loadLocal()
            n
        }.onSuccess { n ->
            _ui.update { it.copy(syncing = false, driveConnected = true, driveStatus = "Google Drive sincronizado", toast = if (n > 0) "$n missão(ões) atualizada(s)" else null) }
        }.onFailure { e ->
            _ui.update { it.copy(syncing = false, driveStatus = "Drive: ${e.message}", toast = e.message) }
        }
    }

    /** Envia o histórico (trocas de bateria, pausas) e o CSV das fotos para o Drive. */
    fun uploadReport(activity: Activity?) = viewModelScope.launch {
        val item = _ui.value.selected ?: return@launch
        val pr = progress ?: return@launch
        runCatching {
            val raw = JSONObject(item.mission.raw.toString()).put("flightLog", pr.eventsJson())
            store.save(item.mission.id, raw.toString(), item.driveFileId)
            item.driveFileId?.let { drive.update(activity, it, raw.toString()) }
            if (pr.photos.isNotEmpty()) drive.putFile(activity, "${item.mission.name}_fotos.csv", pr.photosCsv(), "text/csv")
            // caixa preta: telemetria completa + análise
            blackBox?.let { bb ->
                if (!bb.recording) {
                    bb.csvFile?.takeIf { it.exists() }?.let { drive.putLocalFile(activity, it, "text/csv") }
                    bb.reportFile?.takeIf { it.exists() }?.let { drive.putLocalFile(activity, it, "text/markdown") }
                    bb.reportJsonFile?.takeIf { it.exists() }?.let { drive.putLocalFile(activity, it, "application/json") }
                }
            }
        }.onSuccess { toast("Relatório do voo enviado ao Google Drive") }
            .onFailure { toast("Relatório não enviado: ${it.message}") }
    }

    // ---------------------------------------------------------------- navegação e missão

    fun open(item: MissionItem) {
        val running = engine?.state?.value?.phase
        if (running != null && running in MissionEngine.ACTIVE && _ui.value.selected?.mission?.id != item.mission.id) {
            toast("Há uma missão em voo. Pause/termine antes de abrir outra."); return
        }
        if (engine != null && _ui.value.selected?.mission?.id == item.mission.id) { _ui.update { it.copy(screen = Screen.PREFLIGHT) }; return }
        blackBox?.stop()
        engine?.destroy()
        progress = MissionProgress(item.mission.id, store.progressDir)
        engine = MissionEngine(item.mission, progress!!)
        blackBox = BlackBox(item.mission, engine!!, progress!!, filesDir).also { bb ->
            bb.onFinished = { uploadReport(null) }
            // a caixa preta liga sozinha quando a missão começa
            bbJob?.cancel()
            bbJob = viewModelScope.launch { engine!!.state.collect { if (it.phase in MissionEngine.ACTIVE && !bb.recording) bb.start() } }
        }
        _ui.update { it.copy(selected = item, screen = Screen.PREFLIGHT) }
    }

    fun latestAnalysis(item: MissionItem) = BlackBox.latestSuggestions(filesDir, item.mission.name)

    fun go(screen: Screen) = _ui.update { it.copy(screen = screen) }

    fun delete(item: MissionItem) { store.delete(item.mission.id); loadLocal() }

    fun flightOptions(): FlightOptions {
        val p = _prefs.value
        return FlightOptions(
            failsafe = runCatching { FailsafeAction.valueOf(p.failsafe) }.getOrDefault(FailsafeAction.GOHOME),
            batteryMin = p.batteryMin,
            autoRthOnBattery = p.autoRthOnBattery,
            obstacleStop = p.obstacleStop,
            terrainMinClearance = p.terrainMinClearance.toDouble(),
        )
    }

    fun toggleSimulator(on: Boolean) = viewModelScope.launch {
        val m = _ui.value.selected?.mission
        val at = m?.refTakeoff ?: Drone.telemetry.value.position
        val r = if (on) { if (at == null) Result.failure(IllegalStateException("Abra uma missão para simular no local dela")) else Drone.startSimulator(at) } else Drone.stopSimulator()
        r.onSuccess { updatePrefs(_prefs.value.copy(simulator = on)); toast(if (on) "Simulador ligado — tire as hélices!" else "Simulador desligado") }
            .onFailure { toast("Simulador: ${it.message}") }
    }

    override fun onCleared() { engine?.destroy() }
}
