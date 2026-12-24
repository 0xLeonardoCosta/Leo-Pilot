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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

data class MissionItem(val mission: Mission, val driveFileId: String?)

enum class Screen { HOME, PREFLIGHT, FLIGHT, SAFETY, TESTLAB, PLANNER }

data class UiState(
    val screen: Screen = Screen.HOME,
    val missions: List<MissionItem> = emptyList(),
    val selected: MissionItem? = null,
    val driveStatus: String = "Google Drive: não conectado",
    val driveConnected: Boolean = false,
    val syncing: Boolean = false,
    val toast: String? = null,
    /** Resumo a mostrar quando o voo termina. */
    val flightReport: com.leopilot.app.mission.FlightReport? = null,
)

/** Preferências de segurança do piloto (Central de Segurança). */
data class PilotPrefs(
    // antes de decolar
    val takeoffBatteryMin: Int = 60,
    val gpsMin: Int = 10,
    val blockPreflight: Boolean = true,
    // bateria
    val batteryMin: Int = 30,
    val autoRthOnBattery: Boolean = true,
    val batteryWarnMargin: Int = 10,
    // retorno
    val failsafe: String = "GOHOME",
    val rthAuto: Boolean = true,
    val rthHeight: Int = 60,
    // limites
    val heightLimit: Int = 120,
    val distanceLimitOn: Boolean = true,
    val distanceLimit: Int = 1500,
    // obstáculos e terreno
    val obstacleStop: Boolean = true,
    val obstacleDistance: Int = 6,
    val terrainCheck: Boolean = true,
    val terrainMinClearance: Int = 15,
    // clima e sinal
    val windMax: Int = 10,
    val signalWarn: Int = 40,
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

    private fun loadPrefs(): PilotPrefs {
        val j = runCatching { JSONObject(sp.getString("safety", "{}")!!) }.getOrDefault(JSONObject())
        val d = PilotPrefs()
        fun i(k: String, v: Int) = j.optInt(k, v)
        fun b(k: String, v: Boolean) = j.optBoolean(k, v)
        // Itens tirados da Central de Segurança ficam nos valores padrão (seguros)
        return PilotPrefs(
            takeoffBatteryMin = i("takeoffBatteryMin", d.takeoffBatteryMin),
            batteryMin = i("batteryMin", sp.getInt("batteryMin", d.batteryMin)),
            failsafe = j.optString("failsafe", sp.getString("failsafe", d.failsafe) ?: d.failsafe), rthAuto = b("rthAuto", d.rthAuto), rthHeight = i("rthHeight", d.rthHeight),
            heightLimit = i("heightLimit", d.heightLimit), distanceLimitOn = b("distanceLimitOn", d.distanceLimitOn), distanceLimit = i("distanceLimit", d.distanceLimit),
            obstacleStop = b("obstacleStop", sp.getBoolean("obstacleStop", d.obstacleStop)),
            terrainCheck = b("terrainCheck", d.terrainCheck),
            windMax = i("windMax", d.windMax),
        )
    }

    fun updatePrefs(p: PilotPrefs) {
        _prefs.value = p
        val j = JSONObject()
            .put("takeoffBatteryMin", p.takeoffBatteryMin).put("gpsMin", p.gpsMin).put("blockPreflight", p.blockPreflight)
            .put("batteryMin", p.batteryMin).put("autoRth", p.autoRthOnBattery).put("batteryWarnMargin", p.batteryWarnMargin)
            .put("failsafe", p.failsafe).put("rthAuto", p.rthAuto).put("rthHeight", p.rthHeight)
            .put("heightLimit", p.heightLimit).put("distanceLimitOn", p.distanceLimitOn).put("distanceLimit", p.distanceLimit)
            .put("obstacleStop", p.obstacleStop).put("obstacleDistance", p.obstacleDistance)
            .put("terrainCheck", p.terrainCheck).put("terrainMin", p.terrainMinClearance)
            .put("windMax", p.windMax).put("signalWarn", p.signalWarn)
        sp.edit().putString("safety", j.toString()).apply()
    }

    /** Este modelo de drone já passou inteiro na Simulação de voo neste celular? */
    fun simulationPassed(product: String) = sp.getBoolean("sim_ok_$product", false)

    private val _theme = MutableStateFlow(ThemeMode.of(sp.getString("theme", null)))
    val theme = _theme.asStateFlow()
    fun setTheme(m: ThemeMode) { _theme.value = m; sp.edit().putString("theme", m.name).apply() }

    val termsAccepted get() = sp.getBoolean("terms_v1", false)
    fun acceptTerms() = sp.edit().putBoolean("terms_v1", true).apply()

    /** Sai da conta: tira do celular as missões que já estão no Drive. As só locais ficam. */
    fun signOut() = viewModelScope.launch {
        val phase = engine?.state?.value?.phase
        if (phase != null && phase in MissionEngine.ACTIVE) { toast("Há uma missão em voo. Termine antes de sair da conta."); return@launch }
        blackBox?.stop(); engine?.destroy(); engine = null
        drive.signOut()
        _ui.value.missions.filter { it.driveFileId != null }.forEach { store.delete(it.mission.id) }
        sp.edit().apply { sp.all.keys.filter { it.startsWith("mtime_") }.forEach { remove(it) }; putBoolean("driveOn", false) }.apply()
        android.webkit.WebStorage.getInstance().deleteAllData() // cópia das missões no planejador
        _ui.update { it.copy(selected = null, driveConnected = false, driveStatus = "Google Drive: não conectado") }
        loadLocal()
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
            uploadPending(activity)
        }.onFailure { e ->
            _ui.update { it.copy(syncing = false, driveStatus = "Drive: ${e.message}", toast = e.message) }
        }
    }

    /**
     * Caixas-pretas que não subiram na hora (sem internet no local do voo): envia as dos últimos
     * 7 dias que ainda estão só no celular.
     */
    private fun uploadPending(activity: Activity?) = viewModelScope.launch {
        val now = System.currentTimeMillis()
        val all = java.io.File(filesDir, "blackbox").listFiles().orEmpty().filter { now - it.lastModified() < 7 * 24 * 3600_000L }
        val analyses = all.map { it.name }.toSet()
        val files = all.filter { f ->
            // a que está sendo gravada agora ainda não tem análise: espera (ou 1 h, se o app fechou no meio)
            val done = f.extension != "csv" || f.name.replace("_caixa-preta_", "_analise_").replace(".csv", ".json") in analyses || now - f.lastModified() > 3600_000
            done && !sp.getBoolean("sent_${f.name}", false)
        }
        var n = 0
        runCatching { for (f in files) { sendFile(activity, f); n++ } }
        if (n > 0) toast("$n arquivo(s) de voo que faltavam foram enviados ao Google Drive")
    }

    private suspend fun sendFile(activity: Activity?, f: java.io.File) {
        drive.putLocalFile(activity, f, when (f.extension) { "csv" -> "text/csv"; "json" -> "application/json"; else -> "text/markdown" })
        sp.edit().putBoolean("sent_${f.name}", true).apply()
    }

    fun closeFlightReport() = _ui.update { it.copy(flightReport = null) }
    fun showLatestReport(item: MissionItem) {
        val r = BlackBox.latestReport(filesDir, item.mission.name)
        if (r == null) toast("Nenhum voo registrado nesta missão") else _ui.update { it.copy(flightReport = r) }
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
                    listOfNotNull(bb.csvFile, bb.reportFile, bb.reportJsonFile).filter { it.exists() }.forEach { sendFile(activity, it) }
                }
            }
        }.onSuccess { toast("Relatório do voo enviado ao Google Drive") }
            .onFailure { toast("Relatório guardado no celular: sobe ao Drive quando houver internet") }
    }

    // ---------------------------------------------------------------- navegação e missão

    fun open(item: MissionItem) {
        val running = engine?.state?.value?.phase
        if (running != null && running in MissionEngine.ACTIVE && _ui.value.selected?.mission?.id != item.mission.id) {
            toast("Há uma missão em voo. Pause/termine antes de abrir outra."); return
        }
        val edited = item.mission.id in editedMissions
        if (engine != null && _ui.value.selected?.mission?.id == item.mission.id && (!edited || running in MissionEngine.ACTIVE)) { _ui.update { it.copy(screen = Screen.PREFLIGHT) }; return }
        editedMissions -= item.mission.id
        blackBox?.stop()
        engine?.destroy()
        progress = MissionProgress(item.mission.id, store.progressDir)
        engine = MissionEngine(item.mission, progress!!)
        blackBox = BlackBox(item.mission, engine!!, progress!!, filesDir).also { bb ->
            bb.onFinished = {
                if (!Drone.telemetry.value.isFlying) bb.reportJsonFile?.let { f ->
                    runCatching { com.leopilot.app.mission.FlightReport.from(JSONObject(f.readText())) }.onSuccess { r -> _ui.update { it.copy(flightReport = r) } }
                }
                uploadReport(null)
            }
            // a caixa preta liga sozinha quando a missão começa
            bbJob?.cancel()
            bbJob = viewModelScope.launch { engine!!.state.collect { if (it.phase in MissionEngine.ACTIVE && !bb.recording) bb.start() } }
        }
        _ui.update { it.copy(selected = item, screen = Screen.PREFLIGHT) }
    }

    // ---------------------------------------------------------------- planejador dentro do app

    /** Missões alteradas no planejador: na próxima abertura, o motor é recriado com o plano novo. */
    private val editedMissions = mutableSetOf<String>()
    /** Missão a abrir direto no planejador (null = lista). */
    var plannerOpenId: String? = null
        private set

    fun openPlanner(missionId: String? = null) {
        val phase = engine?.state?.value?.phase
        if (phase != null && phase in MissionEngine.ACTIVE) { toast("Há uma missão em voo. Termine antes de planejar."); return }
        plannerOpenId = missionId
        _ui.update { it.copy(screen = Screen.PLANNER) }
    }

    /** Ao sair do planejador: recarrega a lista local e busca o que mudou no Drive. */
    fun closePlanner() {
        plannerOpenId = null
        loadLocal()
        _ui.update { it.copy(screen = Screen.HOME) }
        if (drive.signedIn) sync(null)
    }

    suspend fun plannerList(activity: Activity?): String = drive.listMissionsJson(activity)

    suspend fun plannerDownload(activity: Activity?, fileId: String): String {
        val txt = drive.download(activity, fileId)
        runCatching { Mission.parse(txt) }.getOrNull()?.let { m -> if (!sameRoute(m.id, txt)) markEdited(m.id); store.save(m.id, txt, fileId) }
        return txt
    }

    /** Salva a missão no celular (vale sem internet) e no Drive. Retorna o id do arquivo no Drive. */
    suspend fun plannerSave(activity: Activity?, docText: String, fileId: String?): String {
        val doc = JSONObject(docText)
        val id = doc.getString("id")
        if (!sameRoute(id, docText)) markEdited(id)
        val known = fileId ?: store.driveId(id)
        store.save(id, docText, known)
        loadLocal()
        val newId = drive.saveMissionDoc(activity, doc, known)
        store.save(id, docText, newId)
        sp.edit().remove("mtime_$newId").apply()
        return newId
    }

    suspend fun plannerDelete(activity: Activity?, fileId: String) {
        drive.trash(activity, fileId)
        store.missionIdForDrive(fileId)?.let { id ->
            if (_ui.value.selected?.mission?.id == id) { blackBox?.stop(); engine?.destroy(); engine = null; _ui.update { it.copy(selected = null) } }
            store.delete(id)
        }
        loadLocal()
    }

    /** A rota mudou em relação à cópia do celular? (renomear não conta) */
    private fun sameRoute(id: String, newText: String): Boolean {
        val old = store.list().firstOrNull { runCatching { JSONObject(it).optString("id") }.getOrNull() == id } ?: return true
        fun route(t: String) = runCatching { JSONObject(t).optJSONObject("plan")?.optJSONArray("stages")?.toString() }.getOrNull()
        return route(old) == route(newText)
    }

    /** Rota alterada: o checkpoint antigo não vale mais (o histórico e as fotos ficam). */
    private fun markEdited(id: String) {
        editedMissions += id
        val pr = if (progress?.missionId == id) progress!! else MissionProgress(id, store.progressDir)
        if (pr.resume != null || pr.point != null) { pr.resume = null; pr.point = null; pr.save() }
    }

    // ---------------------------------------------------------------- Simulador Claude
    private val lab by lazy {
        com.leopilot.app.testlab.ClaudeTestLab(filesDir, flightOptions()) { files ->
            for (f in files) drive.putLocalFile(null, f, when (f.extension) { "csv" -> "text/csv"; "json" -> "application/json"; else -> "text/markdown" })
        }
    }
    val labState get() = lab.state
    val labEngine get() = lab.engine

    fun startTestLab() {
        val at = _ui.value.selected?.mission?.refTakeoff ?: _ui.value.missions.firstOrNull()?.mission?.refTakeoff
        val product = Drone.telemetry.value.productType
        lab.start(at)
        // aprovação completa libera as missões neste modelo de drone (exigida nos experimentais)
        viewModelScope.launch {
            val r = lab.state.first { it.finished && !it.running }
            if (!r.aborted && r.cases.isNotEmpty() && r.cases.all { it.status == com.leopilot.app.testlab.TStatus.PASS })
                sp.edit().putBoolean("sim_ok_$product", true).apply()
        }
    }
    fun stopTestLab() = lab.stop()

    /** Arquivos da bateria e caixas-pretas das últimas 24 h, guardados no celular. */
    fun labFiles(): List<java.io.File> {
        val since = System.currentTimeMillis() - 24 * 3600_000L
        return listOf(java.io.File(filesDir, "testlab"), java.io.File(filesDir, "blackbox"))
            .flatMap { it.listFiles()?.toList() ?: emptyList() }.filter { it.lastModified() > since }.sortedBy { it.lastModified() }
    }

    fun latestLabReport(): String? = java.io.File(filesDir, "testlab").listFiles { f -> f.name.endsWith(".md") }?.maxByOrNull { it.lastModified() }?.readText()

    /** Reenvia ao Drive (substitui pelo nome; pode repetir sem duplicar). */
    fun resendLabReports(activity: android.app.Activity) = viewModelScope.launch {
        val files = labFiles()
        if (files.isEmpty()) { toast("Nenhum relatório guardado nas últimas 24 h"); return@launch }
        runCatching {
            for (f in files) drive.putLocalFile(activity, f, when (f.extension) { "csv" -> "text/csv"; "json" -> "application/json"; else -> "text/markdown" })
        }.onSuccess { toast("${files.size} arquivo(s) enviados ao Google Drive") }
            .onFailure { toast("Falha ao enviar: ${it.message} — toque em sincronizar (↻) na tela inicial e tente de novo") }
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
            batteryWarnMargin = p.batteryWarnMargin,
            obstacleStop = p.obstacleStop,
            obstacleDistance = p.obstacleDistance.toDouble(),
            terrainCheck = p.terrainCheck,
            terrainMinClearance = p.terrainMinClearance.toDouble(),
            rthFixed = if (p.rthAuto) null else p.rthHeight,
            heightLimit = p.heightLimit,
            distanceLimit = if (p.distanceLimitOn) p.distanceLimit else 0,
            windMax = p.windMax.toDouble(),
            gpsMin = p.gpsMin,
            signalWarn = p.signalWarn,
        )
    }

    override fun onCleared() { engine?.destroy() }
}
