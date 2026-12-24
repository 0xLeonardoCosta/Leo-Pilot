package com.leopilot.app.drone

import android.content.Context
import android.util.Log
import android.view.Surface
import com.leopilot.app.model.LatLon
import dji.open.pilot.client.manager.ServerState
import dji.sdk.keyvalue.key.BatteryKey
import dji.sdk.keyvalue.key.CameraKey
import dji.sdk.keyvalue.key.DJIKey
import dji.sdk.keyvalue.key.DJIKeyInfo
import dji.sdk.keyvalue.key.FlightControllerKey
import dji.sdk.keyvalue.key.GimbalKey
import dji.sdk.keyvalue.key.KeyTools
import dji.sdk.keyvalue.key.ProductKey
import dji.sdk.keyvalue.key.RemoteControllerKey
import dji.sdk.keyvalue.value.camera.CameraMode
import dji.sdk.keyvalue.value.camera.PhotoFileFormat
import dji.sdk.keyvalue.value.common.ComponentIndexType
import dji.sdk.keyvalue.value.common.EmptyMsg
import dji.sdk.keyvalue.value.common.LocationCoordinate2D
import dji.sdk.keyvalue.value.flightcontroller.FailsafeAction
import dji.sdk.keyvalue.value.flightcontroller.FlightControlAuthorityChangeReason
import dji.sdk.keyvalue.value.flightcontroller.FlightCoordinateSystem
import dji.sdk.keyvalue.value.flightcontroller.RollPitchControlMode
import dji.sdk.keyvalue.value.flightcontroller.VerticalControlMode
import dji.sdk.keyvalue.value.flightcontroller.VirtualStickFlightControlParam
import dji.sdk.keyvalue.value.flightcontroller.YawControlMode
import dji.sdk.keyvalue.value.gimbal.GimbalAngleRotation
import dji.sdk.keyvalue.value.gimbal.GimbalAngleRotationMode
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.common.register.DJISDKInitEvent
import dji.v5.manager.KeyManager
import dji.v5.manager.SDKManager
import dji.v5.manager.aircraft.perception.PerceptionManager
import dji.v5.manager.aircraft.perception.data.ObstacleData
import dji.v5.manager.aircraft.perception.listener.ObstacleDataListener
import dji.v5.manager.aircraft.simulator.InitializationSettings
import dji.v5.manager.aircraft.simulator.SimulatorManager
import dji.v5.manager.aircraft.virtualstick.VirtualStickManager
import dji.v5.manager.aircraft.virtualstick.VirtualStickState
import dji.v5.manager.aircraft.virtualstick.VirtualStickStateListener
import dji.v5.manager.datacenter.MediaDataCenter
import dji.v5.manager.interfaces.ICameraStreamManager
import dji.v5.manager.interfaces.SDKManagerCallback
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Estado do drone em tempo real. */
data class Telemetry(
    val sdkRegistered: Boolean = false,
    val sdkMessage: String = "Iniciando SDK da DJI...",
    val connected: Boolean = false,
    val productType: String = "",
    val position: LatLon? = null,
    /** Altitude relativa ao ponto de decolagem (barômetro), m. */
    val altitude: Double = 0.0,
    val yaw: Double = 0.0,
    val pitch: Double = 0.0,
    val roll: Double = 0.0,
    /** Velocidades em m/s (norte, leste, baixo). */
    val vNorth: Double = 0.0,
    val vEast: Double = 0.0,
    val vDown: Double = 0.0,
    val gimbalPitch: Double = 0.0,
    val battery: Int = -1,
    val batteryNeededToGoHome: Int = -1,
    val gpsSatellites: Int = 0,
    val gpsLevel: String = "",
    val isFlying: Boolean = false,
    val motorsOn: Boolean = false,
    val flightMode: String = "",
    val home: LatLon? = null,
    val homeSet: Boolean = false,
    val goHomeState: String = "",
    val ultrasonicHeight: Int = -1,
    val windWarning: String = "",
    val rcConnected: Boolean = false,
    /** Sticks do controle (-660..660). */
    val stickLH: Int = 0, val stickLV: Int = 0, val stickRH: Int = 0, val stickRV: Int = 0,
    val virtualStick: Boolean = false,
    val simulator: Boolean = false,
    val cameraMode: String = "",
    val isRecording: Boolean = false,
    val obstacle: ObstacleInfo? = null,
    val failsafeAction: String = "",
    /** Qualidade do sinal do rádio (0–100). */
    val signal: Int = -1,
    val flightTimeS: Int = 0,
    /** Tempo de voo restante estimado pelo drone (s). */
    val remainingFlightS: Int = -1,
    val windSpeed: Double = -1.0,
    /** Seletor do RC-N1: C, N ou S (no SDK: P = Normal). */
    val rcMode: String = "",
    val iso: String = "",
    val shutter: String = "",
    val ev: String = "",
    val whiteBalance: String = "",
    val photosLeft: Int = -1,
    val sdState: String = "",
    /** Há cartão na câmera? null = o drone não informou. */
    val sdInserted: Boolean? = null,
    /** Tensão total (mV), menor tensão de célula (mV) e temperatura da bateria (°C). */
    val voltage: Int = -1,
    val cellMin: Int = -1,
    val batteryTemp: Double = Double.NaN,
    val lowBatteryWarning: Boolean = false,
    val seriousLowBatteryWarning: Boolean = false,
    /** Contagem/execução do retorno inteligente por bateria (IDLE, COUNTING_DOWN, EXECUTED...). */
    val smartRthState: String = "",
    val isFailSafe: Boolean = false,
    /** O drone parou a ~0,5 m do chão e espera confirmação para pousar (proteção de pouso da DJI). */
    val landingConfirmationNeeded: Boolean = false,
)

/** Distâncias a obstáculos (m). Setores horizontais em sentido horário a partir da frente do drone. */
data class ObstacleInfo(val horizontal: List<Double>, val sectorDeg: Int, val up: Double, val down: Double, val time: Long)

sealed class DroneEvent {
    data class ControlLost(val reason: String) : DroneEvent()
    data class PhotoTaken(val index: Int?, val time: Long) : DroneEvent()
    data class PauseButton(val pressed: Boolean) : DroneEvent()
}

/** Camada única sobre o DJI Mobile SDK v5. */
object Drone {
    private const val TAG = "LeoPilotDrone"
    private val km get() = KeyManager.getInstance()
    private val holder = Any()

    /** Último comando enviado e último dado recebido do drone (para o ícone de sinal). */
    @Volatile var lastSentAt = 0L; private set
    @Volatile var lastReceivedAt = 0L; private set

    private val _t = MutableStateFlow(Telemetry())
    val telemetry: StateFlow<Telemetry> = _t.asStateFlow()
    val events = MutableSharedFlow<DroneEvent>(extraBufferCapacity = 32)

    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        SDKManager.getInstance().init(context, object : SDKManagerCallback {
            override fun onRegisterSuccess() {
                _t.update { it.copy(sdkRegistered = true, sdkMessage = "SDK registrado. Conecte o RC-N1.") }
                runCatching { startListening() }.onFailure { e -> _t.update { it.copy(sdkMessage = "Erro ao ler o drone: ${e.message}") } }
            }
            override fun onRegisterFailure(error: IDJIError) {
                _t.update { it.copy(sdkRegistered = false, sdkMessage = "Falha no registro DJI: ${error.description()} (${error.errorCode()})") }
            }
            override fun onProductDisconnect(productId: Int) { _t.update { it.copy(connected = false) } }
            override fun onProductConnect(productId: Int) { _t.update { it.copy(connected = true) } }
            override fun onProductChanged(productId: Int) {}
            override fun onInitProcess(event: DJISDKInitEvent, totalProcess: Int) {
                if (event == DJISDKInitEvent.INITIALIZE_COMPLETE) SDKManager.getInstance().registerApp()
            }
            override fun onDatabaseDownloadProgress(current: Long, total: Long) {}
            override fun onRemoteServerStateUpdated(state: ServerState?) {}
            override fun onRemoteServerCompatibleError(error: IDJIError?) {}
        })
    }

    // ---------------- Leitura de dados ----------------

    private fun <T> listen(info: DJIKeyInfo<T>, index: ComponentIndexType? = null, onValue: (T?) -> Unit) {
        // cada leitura isolada: uma chave não suportada não derruba as outras nem o app
        runCatching {
            val key: DJIKey<T> = if (index != null) KeyTools.createKey(info, index) else KeyTools.createKey(info)
            km.listen(key, holder, true) { _, v -> lastReceivedAt = System.currentTimeMillis(); runCatching { onValue(v) } }
        }.onFailure { Log.w(TAG, "Chave indisponível: ${it.message}") }
    }

    private fun startListening() {
        listen(ProductKey.KeyConnection) { v -> _t.update { it.copy(connected = v == true) } }
        listen(ProductKey.KeyProductType) { v -> _t.update { it.copy(productType = v?.name ?: "") } }
        listen(FlightControllerKey.KeyAircraftLocation3D) { v ->
            if (v?.latitude != null && v.longitude != null && !(v.latitude == 0.0 && v.longitude == 0.0))
                _t.update { it.copy(position = LatLon(v.latitude, v.longitude), altitude = v.altitude ?: it.altitude) }
            else if (v?.altitude != null) _t.update { it.copy(altitude = v.altitude) }
        }
        listen(FlightControllerKey.KeyAircraftAttitude) { v ->
            if (v != null) _t.update { it.copy(yaw = v.yaw ?: 0.0, pitch = v.pitch ?: 0.0, roll = v.roll ?: 0.0) }
        }
        listen(FlightControllerKey.KeyAircraftVelocity) { v ->
            // Velocity3D do SDK: x = norte, y = leste, z = baixo (NED)
            if (v != null) _t.update { it.copy(vNorth = v.x ?: 0.0, vEast = v.y ?: 0.0, vDown = v.z ?: 0.0) }
        }
        listen(FlightControllerKey.KeyGPSSatelliteCount) { v -> _t.update { it.copy(gpsSatellites = v ?: 0) } }
        listen(FlightControllerKey.KeyGPSSignalLevel) { v -> _t.update { it.copy(gpsLevel = v?.name ?: "") } }
        listen(FlightControllerKey.KeyIsFlying) { v -> _t.update { it.copy(isFlying = v == true) } }
        listen(FlightControllerKey.KeyAreMotorsOn) { v -> _t.update { it.copy(motorsOn = v == true) } }
        listen(FlightControllerKey.KeyFlightMode) { v -> _t.update { it.copy(flightMode = v?.name ?: "") } }
        listen(FlightControllerKey.KeyHomeLocation) { v ->
            if (v?.latitude != null && v.longitude != null) _t.update { it.copy(home = LatLon(v.latitude, v.longitude)) }
        }
        listen(FlightControllerKey.KeyIsHomeLocationSet) { v -> _t.update { it.copy(homeSet = v == true) } }
        listen(FlightControllerKey.KeyGoHomeStatus) { v -> _t.update { it.copy(goHomeState = v?.name ?: "") } }
        listen(FlightControllerKey.KeyUltrasonicHeight) { v -> _t.update { it.copy(ultrasonicHeight = v ?: -1) } }
        listen(FlightControllerKey.KeyWindWarning) { v -> _t.update { it.copy(windWarning = v?.name ?: "") } }
        listen(FlightControllerKey.KeyFailsafeAction) { v -> _t.update { it.copy(failsafeAction = v?.name ?: "") } }
        listen(FlightControllerKey.KeyLowBatteryRTHInfo) { v ->
            _t.update { it.copy(batteryNeededToGoHome = v?.batteryPercentNeededToGoHome ?: -1, remainingFlightS = v?.remainingFlightTime ?: -1, smartRthState = v?.lowBatteryRTHStatus?.name ?: "") }
        }
        listen(BatteryKey.KeyVoltage) { v -> _t.update { it.copy(voltage = v ?: -1) } }
        listen(BatteryKey.KeyCellVoltages) { v -> _t.update { it.copy(cellMin = v?.filter { c -> c > 0 }?.minOrNull() ?: -1) } }
        listen(BatteryKey.KeyBatteryTemperature) { v -> _t.update { it.copy(batteryTemp = v ?: Double.NaN) } }
        listen(FlightControllerKey.KeyIsLowBatteryWarning) { v -> _t.update { it.copy(lowBatteryWarning = v == true) } }
        listen(FlightControllerKey.KeyIsSeriousLowBatteryWarning) { v -> _t.update { it.copy(seriousLowBatteryWarning = v == true) } }
        listen(FlightControllerKey.KeyIsLandingConfirmationNeeded) { v -> _t.update { it.copy(landingConfirmationNeeded = v == true) } }
        listen(FlightControllerKey.KeyIsFailSafe) { v -> _t.update { it.copy(isFailSafe = v == true) } }
        listen(FlightControllerKey.KeyFlightTimeInSeconds) { v -> _t.update { it.copy(flightTimeS = v ?: 0) } }
        listen(FlightControllerKey.KeyWindSpeed) { v -> _t.update { it.copy(windSpeed = (v ?: -10) / 10.0) } } // dm/s
        listen(FlightControllerKey.KeyRemoteControllerFlightMode) { v ->
            _t.update { it.copy(rcMode = when (v?.name) { "P" -> "N"; "S" -> "S"; "T", "F" -> "C"; null -> ""; else -> v.name }) }
        }
        listen(dji.sdk.keyvalue.key.AirLinkKey.KeySignalQuality) { v -> _t.update { it.copy(signal = v ?: -1) } }
        listen(CameraKey.KeyISO, ComponentIndexType.LEFT_OR_MAIN) { v -> _t.update { it.copy(iso = v?.name?.removePrefix("ISO_")?.replace("AUTO_HIGH_SENSE", "AUTO") ?: "") } }
        listen(CameraKey.KeyShutterSpeed, ComponentIndexType.LEFT_OR_MAIN) { v ->
            _t.update { it.copy(shutter = v?.name?.let { fmtShutter(it) } ?: "") }
        }
        listen(CameraKey.KeyExposureCompensation, ComponentIndexType.LEFT_OR_MAIN) { v ->
            _t.update { it.copy(ev = v?.name?.let { fmtEv(it) } ?: "") }
        }
        listen(CameraKey.KeyWhiteBalance, ComponentIndexType.LEFT_OR_MAIN) { v ->
            _t.update { it.copy(whiteBalance = v?.let { w -> if (w.whiteBalanceMode?.name == "AUTO") "AUTO" else "${w.colorTemperature ?: ""}K" } ?: "") }
        }
        listen(CameraKey.KeyCameraStorageInfos, ComponentIndexType.LEFT_OR_MAIN) { v ->
            val cur = v?.currentCameraStorageInfo
            _t.update { it.copy(photosLeft = cur?.availablePhotoCount ?: -1, sdState = cur?.storageState?.name ?: "") }
        }
        listen(CameraKey.KeyCameraSDCardInserted, ComponentIndexType.LEFT_OR_MAIN) { v -> _t.update { it.copy(sdInserted = v) } }
        listen(BatteryKey.KeyChargeRemainingInPercent) { v -> _t.update { it.copy(battery = v ?: -1) } }
        listen(GimbalKey.KeyGimbalAttitude, ComponentIndexType.LEFT_OR_MAIN) { v -> _t.update { it.copy(gimbalPitch = v?.pitch ?: it.gimbalPitch) } }
        listen(CameraKey.KeyCameraMode, ComponentIndexType.LEFT_OR_MAIN) { v -> _t.update { it.copy(cameraMode = v?.name ?: "") } }
        listen(CameraKey.KeyIsRecording, ComponentIndexType.LEFT_OR_MAIN) { v -> _t.update { it.copy(isRecording = v == true) } }
        listen(CameraKey.KeyNewlyGeneratedMediaFile, ComponentIndexType.LEFT_OR_MAIN) { v ->
            if (v != null) events.tryEmit(DroneEvent.PhotoTaken(v.index, System.currentTimeMillis()))
        }
        listen(RemoteControllerKey.KeyConnection) { v -> _t.update { it.copy(rcConnected = v == true) } }
        listen(RemoteControllerKey.KeyStickLeftHorizontal) { v -> _t.update { it.copy(stickLH = v ?: 0) } }
        listen(RemoteControllerKey.KeyStickLeftVertical) { v -> _t.update { it.copy(stickLV = v ?: 0) } }
        listen(RemoteControllerKey.KeyStickRightHorizontal) { v -> _t.update { it.copy(stickRH = v ?: 0) } }
        listen(RemoteControllerKey.KeyStickRightVertical) { v -> _t.update { it.copy(stickRV = v ?: 0) } }
        listen(RemoteControllerKey.KeyPauseButtonDown) { v -> events.tryEmit(DroneEvent.PauseButton(v == true)) }

        VirtualStickManager.getInstance().setVirtualStickStateListener(object : VirtualStickStateListener {
            override fun onVirtualStickStateUpdate(state: VirtualStickState) {
                _t.update { it.copy(virtualStick = state.isVirtualStickEnable) }
            }
            override fun onChangeReasonUpdate(reason: FlightControlAuthorityChangeReason) {
                if (reason != FlightControlAuthorityChangeReason.MSDK_REQUEST) events.tryEmit(DroneEvent.ControlLost(reason.name))
            }
        })

        try {
            PerceptionManager.getInstance().addObstacleDataListener(ObstacleDataListener { d: ObstacleData? ->
                if (d == null) return@ObstacleDataListener
                lastReceivedAt = System.currentTimeMillis()
                // O SDK entrega em milímetros; 0 ou valores enormes = sem leitura
                fun mm(v: Int) = if (v <= 0 || v >= 60000) Double.POSITIVE_INFINITY else v / 1000.0
                val hor = d.horizontalObstacleDistance?.map { mm(it) } ?: emptyList()
                _t.update { it.copy(obstacle = ObstacleInfo(hor, d.horizontalAngleInterval, mm(d.upwardObstacleDistance), mm(d.downwardObstacleDistance), System.currentTimeMillis())) }
            })
        } catch (e: Throwable) {
            Log.w(TAG, "Dados de obstáculo indisponíveis: ${e.message}")
        }
    }

    // ---------------- Comandos ----------------

    private suspend fun <R> action(info: dji.sdk.keyvalue.key.DJIActionKeyInfo<EmptyMsg, R>, index: ComponentIndexType? = null): Result<Unit> =
        suspendCancellableCoroutine { c ->
            val key = if (index != null) KeyTools.createKey(info, index) else KeyTools.createKey(info)
            km.performAction(key, object : CommonCallbacks.CompletionCallbackWithParam<R> {
                override fun onSuccess(r: R) { if (c.isActive) c.resume(Result.success(Unit)) }
                override fun onFailure(e: IDJIError) { if (c.isActive) c.resume(Result.failure(DjiException(e))) }
            })
        }

    private suspend fun <P> set(info: DJIKeyInfo<P>, value: P, index: ComponentIndexType? = null): Result<Unit> =
        suspendCancellableCoroutine { c ->
            val key = if (index != null) KeyTools.createKey(info, index) else KeyTools.createKey(info)
            km.setValue(key, value, completion(c))
        }

    private fun completion(c: kotlinx.coroutines.CancellableContinuation<Result<Unit>>) = object : CommonCallbacks.CompletionCallback {
        override fun onSuccess() { if (c.isActive) c.resume(Result.success(Unit)) }
        override fun onFailure(e: IDJIError) { if (c.isActive) c.resume(Result.failure(DjiException(e))) }
    }

    /** Lê um valor do drone (null se falhar). */
    suspend fun <T> read(info: DJIKeyInfo<T>, index: ComponentIndexType? = null): T? = suspendCancellableCoroutine { c ->
        runCatching {
            km.getValue(if (index != null) KeyTools.createKey(info, index) else KeyTools.createKey(info), object : CommonCallbacks.CompletionCallbackWithParam<T> {
                override fun onSuccess(v: T) { if (c.isActive) c.resume(v) }
                override fun onFailure(e: IDJIError) { if (c.isActive) c.resume(null) }
            })
        }.onFailure { if (c.isActive) c.resume(null) }
    }

    suspend fun takeoff() = action(FlightControllerKey.KeyStartTakeoff)
    suspend fun land() = action(FlightControllerKey.KeyStartAutoLanding)
    suspend fun stopLanding() = action(FlightControllerKey.KeyStopAutoLanding)
    suspend fun confirmLanding() = action(FlightControllerKey.KeyConfirmLanding)
    suspend fun goHome() = action(FlightControllerKey.KeyStartGoHome)
    suspend fun stopGoHome() = action(FlightControllerKey.KeyStopGoHome)
    suspend fun shootPhoto() = action(CameraKey.KeyStartShootPhoto, ComponentIndexType.LEFT_OR_MAIN)
    suspend fun startRecord() = action(CameraKey.KeyStartRecord, ComponentIndexType.LEFT_OR_MAIN)
    suspend fun stopRecord() = action(CameraKey.KeyStopRecord, ComponentIndexType.LEFT_OR_MAIN)

    suspend fun setFailsafe(a: FailsafeAction) = set(FlightControllerKey.KeyFailsafeAction, a)
    suspend fun setGoHomeHeight(m: Int) = set(FlightControllerKey.KeyGoHomeHeight, m)
    suspend fun setLowBatteryRth(enabled: Boolean) = set(FlightControllerKey.KeyLowBatteryRTHEnabled, enabled)
    suspend fun setHeightLimit(m: Int) = set(FlightControllerKey.KeyHeightLimit, m)
    suspend fun setDistanceLimit(enabled: Boolean, m: Int): Result<Unit> {
        val r = set(FlightControllerKey.KeyDistanceLimitEnabled, enabled)
        return if (enabled) set(FlightControllerKey.KeyDistanceLimit, m) else r
    }
    suspend fun setLowBatteryWarning(pct: Int) = set(FlightControllerKey.KeyLowBatteryWarningThreshold, pct)

    /** 12 MP = PHOTO_NORMAL; 48 MP = PHOTO_HIGH_RESOLUTION (quando o drone aceitar). */
    suspend fun setPhotoResolution(res: String): Result<Unit> =
        set(CameraKey.KeyCameraMode, if (res == "48MP") CameraMode.PHOTO_HIGH_RESOLUTION else CameraMode.PHOTO_NORMAL, ComponentIndexType.LEFT_OR_MAIN)

    /** Formato das fotos (JPEG, RAW_JPEG…); null se não conseguir ler. */
    suspend fun photoFormat(): PhotoFileFormat? = read(CameraKey.KeyPhotoFileFormat, ComponentIndexType.LEFT_OR_MAIN)
    suspend fun setPhotoFormat(f: PhotoFileFormat) = set(CameraKey.KeyPhotoFileFormat, f, ComponentIndexType.LEFT_OR_MAIN)

    suspend fun setVideoMode() = set(CameraKey.KeyCameraMode, CameraMode.VIDEO_NORMAL, ComponentIndexType.LEFT_OR_MAIN)

    suspend fun gimbalPitch(deg: Double, durationS: Double = 1.0): Result<Unit> = suspendCancellableCoroutine { c ->
        val rot = GimbalAngleRotation().apply {
            mode = GimbalAngleRotationMode.ABSOLUTE_ANGLE
            pitch = deg.coerceIn(-90.0, 0.0)
            yaw = 0.0; roll = 0.0
            pitchIgnored = false; yawIgnored = true; rollIgnored = true
            duration = durationS
        }
        km.performAction(KeyTools.createKey(GimbalKey.KeyRotateByAngle, ComponentIndexType.LEFT_OR_MAIN), rot,
            object : CommonCallbacks.CompletionCallbackWithParam<EmptyMsg> {
                override fun onSuccess(r: EmptyMsg?) { if (c.isActive) c.resume(Result.success(Unit)) }
                override fun onFailure(e: IDJIError) { if (c.isActive) c.resume(Result.failure(DjiException(e))) }
            })
    }

    // ---------------- Virtual Stick ----------------

    private val vs get() = VirtualStickManager.getInstance()

    suspend fun enableVirtualStick(): Result<Unit> {
        val r = suspendCancellableCoroutine<Result<Unit>> { c -> vs.enableVirtualStick(completion(c)) }
        if (r.isSuccess) vs.setVirtualStickAdvancedModeEnabled(true)
        return r
    }

    /**
     * Ativa o Virtual Stick só quando o drone aceita: espera a decolagem/partida automática terminar
     * e tenta de novo enquanto ele responder "ocupado" (CONTROL_AUTH_*), até `timeoutMs`.
     */
    suspend fun enableVirtualStickWhenReady(timeoutMs: Long = 15_000): Result<Unit> {
        val end = System.currentTimeMillis() + timeoutMs
        val busy = setOf("AUTO_TAKE_OFF", "MOTOR_START", "TAKE_OFF_READY")
        while (System.currentTimeMillis() < end && _t.value.flightMode in busy) kotlinx.coroutines.delay(200)
        var last: Result<Unit> = Result.failure(IllegalStateException("tempo esgotado esperando o drone"))
        while (System.currentTimeMillis() < end) {
            last = enableVirtualStick()
            if (last.isSuccess) return last
            val code = (last.exceptionOrNull() as? DjiException)?.error?.errorCode() ?: ""
            if (!code.startsWith("CONTROL_AUTH")) return last // outro motivo: não adianta insistir
            kotlinx.coroutines.delay(700)
        }
        return last
    }

    suspend fun disableVirtualStick(): Result<Unit> {
        vs.setVirtualStickAdvancedModeEnabled(false)
        return suspendCancellableCoroutine { c -> vs.disableVirtualStick(completion(c)) }
    }

    /**
     * Envia um comando no modo avançado, referencial do solo:
     * velocidades norte/leste (m/s), altitude alvo relativa à decolagem (m) e rumo absoluto (graus, -180..180).
     *
     * No referencial GROUND do SDK, `roll` é a velocidade para o NORTE (eixo X) e `pitch` para o LESTE (eixo Y).
     */
    fun sendControl(vNorth: Double, vEast: Double, altitude: Double, yawDeg: Double) {
        val p = VirtualStickFlightControlParam().apply {
            rollPitchCoordinateSystem = FlightCoordinateSystem.GROUND
            rollPitchControlMode = RollPitchControlMode.VELOCITY
            verticalControlMode = VerticalControlMode.POSITION
            yawControlMode = YawControlMode.ANGLE
            roll = vNorth.coerceIn(-15.0, 15.0)
            pitch = vEast.coerceIn(-15.0, 15.0)
            verticalThrottle = altitude.coerceIn(0.0, 500.0)
            yaw = yawDeg
        }
        vs.sendVirtualStickAdvancedParam(p)
        lastSentAt = System.currentTimeMillis()
    }

    // ---------------- Vídeo ----------------

    fun attachVideo(surface: Surface, w: Int, h: Int) {
        MediaDataCenter.getInstance().cameraStreamManager.putCameraStreamSurface(
            ComponentIndexType.LEFT_OR_MAIN, surface, w, h, ICameraStreamManager.ScaleType.CENTER_INSIDE,
        )
    }

    fun detachVideo(surface: Surface) {
        MediaDataCenter.getInstance().cameraStreamManager.removeCameraStreamSurface(surface)
    }

    // ---------------- Simulador ----------------

    suspend fun startSimulator(at: LatLon): Result<Unit> = suspendCancellableCoroutine { c ->
        SimulatorManager.getInstance().enableSimulator(
            InitializationSettings.createInstance(LocationCoordinate2D(at.lat, at.lon), 15), completion(c),
        )
    }.also { if (it.isSuccess) _t.update { t -> t.copy(simulator = true) } }

    suspend fun stopSimulator(): Result<Unit> = suspendCancellableCoroutine { c ->
        SimulatorManager.getInstance().disableSimulator(completion(c))
    }.also { if (it.isSuccess) _t.update { t -> t.copy(simulator = false) } }

    fun isSimulatorOn(): Boolean = try { SimulatorManager.getInstance().isSimulatorEnabled } catch (e: Throwable) { false }
}

/** "SHUTTER_SPEED1_50" / "SHUTTER_SPEED_1_50" → "1/50"; "SHUTTER_SPEED_2_DOT_5" → "2.5s". */
internal fun fmtShutter(name: String): String {
    val raw = name.replace(Regex("^SHUTTER_SPEED_?"), "")
    if (raw.isBlank() || raw == "AUTO" || raw == "UNKNOWN") return "AUTO"
    val v = raw.replace("_DOT_", ".")
    return if (v.startsWith("1_")) "1/" + v.removePrefix("1_") else v.replace('_', '.') + "s"
}

/** "NEG_0P7EV" → "−0,7"; "POS_1P0EV" → "+1,0"; zero → "0". */
internal fun fmtEv(name: String): String {
    val num = Regex("(\\d+)P?(\\d*)").find(name)?.let { m -> m.groupValues[1] + if (m.groupValues[2].isNotEmpty()) "," + m.groupValues[2] else "" } ?: return name
    if (num.trimEnd('0', ',').isEmpty() || num == "0" || num == "0,0") return "0"
    return (if (name.startsWith("NEG")) "−" else "+") + num
}

class DjiException(val error: IDJIError) : Exception(
    listOfNotNull(error.description()?.takeIf { it.isNotBlank() && it != "null" }, error.hint()?.takeIf { it.isNotBlank() && it != "null" }).firstOrNull()
        ?.let { "$it (${error.errorCode()})" } ?: djiErrorText(error.errorCode())
)

/** Tradução dos códigos de erro da DJI que já apareceram nos testes. */
fun djiErrorText(code: String?): String = when (code) {
    "CANNOT_START_TASK_VLOTAGE_ALARM", "CANNOT_START_TASK_VOLTAGE_ALARM" -> "a câmera recusou o disparo, provavelmente ocupada ($code)"
    "CANNOT_START_TASK_ON_WEAK_GPS" -> "a câmera recusou o disparo: confira o cartão de memória ($code)"
    "CONTROL_AUTH_LANDING" -> "o drone está pousando e não aceita comandos ($code)"
    "SYSTEM_ERROR" -> "o drone recusou o comando agora ($code) — veja os avisos no DJI Fly"
    else -> code ?: "erro desconhecido"
}
