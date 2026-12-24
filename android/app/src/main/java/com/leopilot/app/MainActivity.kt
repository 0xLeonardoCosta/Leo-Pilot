package com.leopilot.app

import android.Manifest
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.leopilot.app.drive.DriveRepo
import com.leopilot.app.drone.Drone
import com.leopilot.app.mission.EngineState
import com.leopilot.app.ui.AppViewModel
import com.leopilot.app.ui.Blue
import com.leopilot.app.ui.FlightScreen
import com.leopilot.app.ui.HomeScreen
import com.leopilot.app.ui.PreflightScreen
import com.leopilot.app.ui.Screen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private val NO_ENGINE = MutableStateFlow(EngineState())

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    private val consent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (vm.drive.handleConsentResult(this, r.data)) vm.onDriveAuthorized() else vm.toast("Google Drive não autorizado.")
    }

    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Tela inteira: desenha também na área do notch; cada tela afasta os controles dele (safeArea)
        enableEdgeToEdge()
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (android.os.Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        hideSystemBars()
        perms.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS))

        // Reconecta o Drive sozinho se já foi autorizado antes
        if (vm.driveWasConnected) connectDrive(silent = true)

        val crash = runCatching { com.leopilot.app.util.CrashReport.collectNew(this) }.getOrNull()

        // antes do primeiro quadro: à noite a tela não pode abrir clara
        com.leopilot.app.ui.Aero.dark = vm.theme.value.isDark(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))

        setContent {
            val theme by vm.theme.collectAsState()
            // no automático, confere a hora a cada minuto (muda sozinho às 18h e às 6h)
            LaunchedEffect(theme) {
                while (true) {
                    com.leopilot.app.ui.Aero.dark = theme.isDark(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
                    kotlinx.coroutines.delay(60_000)
                }
            }
            val aero = com.leopilot.app.ui.Aero
            val scheme = if (aero.dark) androidx.compose.material3.darkColorScheme(primary = aero.AquaDark, secondary = aero.Leaf, surface = aero.Surface, surfaceContainerHigh = aero.Surface, onSurface = aero.Ink, onSurfaceVariant = aero.InkSoft)
                else lightColorScheme(primary = aero.AquaDark, secondary = aero.Leaf, surface = aero.Surface)
            MaterialTheme(colorScheme = scheme) { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides aero.Ink) {
                var crashText by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(crash) }
                crashText?.let { txt -> com.leopilot.app.ui.CrashDialog(txt) { crashText = null; com.leopilot.app.util.CrashReport.markSeen(this@MainActivity) } }
                val ui by vm.ui.collectAsState()
                val tel by Drone.telemetry.collectAsState()
                val prefs by vm.prefs.collectAsState()
                val engine = vm.engine
                val es by (engine?.state ?: NO_ENGINE).collectAsState()

                LaunchedEffect(ui.toast) { ui.toast?.let { Toast.makeText(this@MainActivity, it, Toast.LENGTH_LONG).show(); vm.toast(null) } }

                // Botão Voltar do celular: volta para a tela anterior (na tela inicial, pede confirmação para sair)
                var confirmExit by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                val labRunning = vm.labState.collectAsState().value.running
                androidx.activity.compose.BackHandler(enabled = true) {
                    when (ui.screen) {
                        Screen.FLIGHT -> vm.go(Screen.PREFLIGHT)
                        Screen.PREFLIGHT, Screen.SAFETY -> vm.go(Screen.HOME)
                        Screen.TESTLAB -> if (labRunning) vm.toast("Simulação em andamento — use \"Parar\" antes de sair") else vm.go(Screen.SAFETY)
                        Screen.HOME -> confirmExit = true
                        Screen.PLANNER -> vm.closePlanner()
                    }
                }
                var terms by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(!vm.termsAccepted) }
                if (terms) com.leopilot.app.ui.TermsDialog(onAccept = { vm.acceptTerms(); terms = false }, onExit = { finish() })
                if (confirmExit) androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirmExit = false },
                    title = { androidx.compose.material3.Text("Sair do Leo Pilot?") },
                    text = { androidx.compose.material3.Text(if (tel.isFlying) "O drone está NO AR. Sair do app tira o controle da missão." else "O app será fechado.") },
                    confirmButton = { androidx.compose.material3.TextButton(onClick = { confirmExit = false; finish() }) { androidx.compose.material3.Text("Sair") } },
                    dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmExit = false }) { androidx.compose.material3.Text("Ficar") } },
                )
                when (ui.screen) {
                    Screen.HOME -> HomeScreen(ui, tel,
                        onConnectDrive = { connectDrive(silent = false) },
                        onSignOut = { vm.signOut() },
                        onSync = { if (vm.drive.signedIn) vm.sync(this) else connectDrive(silent = false) },
                        onOpen = { vm.open(it) },
                        onSafety = { vm.go(Screen.SAFETY) },
                        onPlanner = { vm.openPlanner(it) },
                        theme = theme, onTheme = { vm.setTheme(theme.next()) })
                    Screen.PLANNER -> com.leopilot.app.ui.PlannerScreen(vm, vm.plannerOpenId, onExit = { vm.closePlanner() })
                    Screen.SAFETY -> com.leopilot.app.ui.SafetyScreen(prefs, tel, ui.missions, ui.selected,
                        onChange = { vm.updatePrefs(it) },
                        onBack = { vm.go(Screen.HOME) },
                        onTestLab = { vm.go(Screen.TESTLAB) })
                    Screen.TESTLAB -> {
                        val lab by vm.labState.collectAsState()
                        com.leopilot.app.ui.TestLabScreen(lab, tel, vm.labEngine, onStart = { vm.startTestLab() }, onStop = { vm.stopTestLab() }, onBack = { vm.go(Screen.SAFETY) },
                            onResend = { vm.resendLabReports(this@MainActivity) },
                            onShare = {
                                val txt = vm.latestLabReport()
                                if (txt == null) vm.toast("Nenhum relatório ainda") else startActivity(android.content.Intent.createChooser(
                                    android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, txt)
                                        .putExtra(android.content.Intent.EXTRA_SUBJECT, "Leo Pilot — relatório da simulação de voo"), "Enviar relatório"))
                            })
                    }
                    Screen.PREFLIGHT -> ui.selected?.let { item ->
                        val analysis = androidx.compose.runtime.remember(item.mission.id, es.phase) { vm.latestAnalysis(item) }
                        PreflightScreen(item, tel, prefs, es, vm.progress, analysis, vm.simulationPassed(tel.productType),
                            onBack = { vm.go(Screen.HOME) },
                            onStart = { cursor, fs, noStorage ->
                                vm.updatePrefs(prefs.copy(failsafe = fs.name))
                                engine?.start(cursor, vm.flightOptions().copy(photosOptional = noStorage))
                                vm.go(Screen.FLIGHT)
                            },
                            onReset = { engine?.resetProgress() },
                            onOfflineMap = { h -> vm.toast("Baixando mapa offline..."); h.downloadOffline(item.mission) { msg -> vm.toast(msg) } },
                            onReport = { vm.uploadReport(this) },
                            onFlightView = { vm.go(Screen.FLIGHT) },
                            onLastReport = { vm.showLatestReport(item) })
                    }
                    Screen.FLIGHT -> ui.selected?.let { item ->
                        if (engine != null) FlightScreen(item.mission, tel, es, engine, onBack = { vm.go(Screen.PREFLIGHT) },
                            onDark = { vm.setTheme(if (com.leopilot.app.ui.Aero.dark) com.leopilot.app.ui.ThemeMode.LIGHT else com.leopilot.app.ui.ThemeMode.DARK) })
                    }
                }

                ui.flightReport?.let { com.leopilot.app.ui.FlightReportDialog(it) { vm.closeFlightReport() } }

                // Ao terminar ou voltar para casa, envia o relatório automaticamente
                LaunchedEffect(es.phase) {
                    if (es.phase == com.leopilot.app.mission.Phase.COMPLETE || es.phase == com.leopilot.app.mission.Phase.RTH) vm.uploadReport(this@MainActivity)
                }
            } }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    /** Esconde as barras do sistema; deslizar da borda mostra de novo por alguns segundos. */
    private fun hideSystemBars() {
        val c = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
    }

    private fun connectDrive(silent: Boolean) {
        lifecycleScope.launch {
            runCatching { vm.drive.authorize(this@MainActivity) }
                .onSuccess { r ->
                    when (r) {
                        is DriveRepo.AuthOutcome.Ok -> vm.onDriveAuthorized()
                        is DriveRepo.AuthOutcome.NeedsConsent -> if (!silent) consent.launch(IntentSenderRequest.Builder(r.intentSender).build())
                    }
                }
                .onFailure { if (!silent) vm.toast("Login Google: ${it.message}") }
        }
    }
}
