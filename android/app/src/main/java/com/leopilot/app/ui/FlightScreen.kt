package com.leopilot.app.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leopilot.app.drone.Drone
import com.leopilot.app.drone.Telemetry
import com.leopilot.app.mission.EngineState
import com.leopilot.app.mission.MissionEngine
import com.leopilot.app.mission.Phase
import com.leopilot.app.mission.Prompt
import com.leopilot.app.model.Geo
import com.leopilot.app.model.Mission
import kotlinx.coroutines.launch
import kotlin.math.hypot

/**
 * Tela de voo: vídeo ao vivo (ou mapa) em tela cheia, com tudo que o piloto precisa ver e
 * cada botão explicado ao lado (as legendas podem ser escondidas no botão "?").
 */
@Composable
fun FlightScreen(mission: Mission, tel: Telemetry, es: EngineState, engine: MissionEngine, onBack: () -> Unit, onDark: () -> Unit) {
    val ctx = LocalContext.current
    val sp = remember { ctx.getSharedPreferences("leopilot", Context.MODE_PRIVATE) }
    var help by remember { mutableStateOf(sp.getBoolean("flightHelp", true)) }
    var videoMain by remember { mutableStateOf(true) }
    var ar by remember { mutableStateOf(true) }
    var grid by remember { mutableStateOf(true) }
    var mapHandle by remember { mutableStateOf<MapHandle?>(null) }
    var confirmCancel by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val target = mission.stages.getOrNull(es.stage)?.waypoints?.getOrNull(es.target)
    // no chão, retomar passa pela tela de preparação: checklist, bateria e cartão de memória
    fun inAir(action: () -> Unit) { if (tel.isFlying) action() else onBack() }
    fun toggleHelp() { help = !help; sp.edit().putBoolean("flightHelp", help).apply() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // ---------------- vista principal (tela cheia, inclusive atrás do notch)
        val video: @Composable (Modifier, Boolean) -> Unit = { mod, main ->
            Box(mod) {
                VideoWithAr(mission, tel, es.takeoffGround, es.stage, es.target, ar && main, Modifier.fillMaxSize())
                if (grid && main) GridOverlay()
            }
        }
        val map: @Composable (Modifier) -> Unit = { mod -> MissionMap(mod) { h -> mapHandle = h; h.showMission(mission, fit = true) } }
        if (videoMain) video(Modifier.fillMaxSize(), true) else map(Modifier.fillMaxSize())
        LaunchedEffect(tel.position, tel.yaw, es.target, es.checkpoint, mapHandle) { mapHandle?.update(tel.position, tel.yaw, tel.home, target?.pos, follow = !videoMain, checkpoint = es.checkpoint?.pos) }

        // ---------------- controles (fora do notch e das barras)
        Box(Modifier.fillMaxSize().safeArea().padding(10.dp)) {

            // ===== barra superior
            Row(Modifier.fillMaxWidth().aeroGlass(RoundedCornerShape(20.dp), dark = true).padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = Aero.OnDark) }
                Column(Modifier.weight(1f)) {
                    Text(es.phase.label.uppercase(), color = phaseColor(es.phase), fontWeight = FontWeight.Bold, fontSize = 15.sp, style = Aero.onVideo)
                    Text(if (es.message.isNotBlank()) es.message else mission.name, fontSize = 11.sp, maxLines = 1, style = Aero.onVideo)
                }
                if (tel.simulator) Pill("SIMULADOR", Aero.Sun)
                TopChip("Modo", "${tel.rcMode.ifBlank { "—" }} · ${modeName(tel.flightMode)}", help, "seletor C/N/S · modo do drone")
                TopChip("GPS", "${tel.gpsSatellites}", help, "satélites (≥10 p/ voar)", if (tel.gpsSatellites in 1..9) Aero.Sun else Aero.OnDark)
                SignalChip(tel, help)
                TopChip("Bateria", "${tel.battery}%", help, if (tel.remainingFlightS > 0) "~${tel.remainingFlightS / 60} min de voo" else "carga do drone", if (tel.battery in 0..35) Color(0xFFFF8A80) else Aero.OnDark)
                TopChip("Voo", fmtClock(tel.flightTimeS), help, "tempo no ar")
                TopChip("Vento", if (tel.windSpeed >= 0) "%.1f m/s".format(tel.windSpeed) else "—", help, if (tel.windWarning.isNotBlank() && tel.windWarning != "LEVEL_0") "alerta de vento!" else "medido pelo drone")
                IconButton(onClick = onDark) { Icon(if (Aero.dark) Icons.Default.LightMode else Icons.Default.DarkMode, "Modo claro/escuro", tint = Aero.OnDark) }
                IconButton(onClick = { toggleHelp() }) {
                    Icon(if (help) Icons.Default.HelpCenter else Icons.Default.HelpOutline, "Mostrar/esconder explicações", tint = if (help) Aero.SkyLight else Aero.OnDark)
                }
            }

            // ===== faixa 2, à esquerda: progresso da missão
            MissionProgress(mission, es, help, ar && videoMain, Modifier.align(Alignment.TopStart).padding(top = 58.dp))

            // ===== faixa 2, à direita: leitura da câmera
            Row(Modifier.align(Alignment.TopEnd).padding(top = 58.dp).aeroGlass(RoundedCornerShape(16.dp), dark = true).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                CamItem("ISO", tel.iso); CamItem("Obturador", tel.shutter); CamItem("EV", tel.ev); CamItem("WB", tel.whiteBalance)
                CamItem("Cartão", if (tel.photosLeft >= 0) "${tel.photosLeft}" else tel.sdState.ifBlank { "—" }); CamItem("Gimbal", "%.0f°".format(tel.gimbalPitch))
            }

            // ===== trilho esquerdo: comandos da missão em posições FIXAS (nada muda de lugar)
            //  1 pausar/retomar · 2 checkpoint (roxo) · 3 manual · 4 cancelar (separado, embaixo)
            val off = Color(0xFF6B7B8C)
            Column(Modifier.align(Alignment.TopStart).padding(top = 104.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val canPause = es.phase in MissionEngine.ACTIVE - Phase.HOLD
                val canResume = es.phase in setOf(Phase.HOLD, Phase.MANUAL, Phase.ERROR, Phase.RTH)
                when {
                    canPause -> Labeled(help, "Pausar", "Para no ar e salva o ponto") { AeroBubble(Icons.Default.Pause, Aero.Aqua, "Pausar", 46.dp) { engine.pause() } }
                    canResume -> Labeled(help, "Retomar missão", "Continua de onde parou") { AeroBubble(Icons.Default.PlayArrow, Aero.LeafDark, "Retomar missão", 46.dp) { inAir { engine.resume() } } }
                    else -> Labeled(help, "Pausar", "Disponível com a missão em andamento") { AeroBubble(Icons.Default.Pause, off, "Pausar (indisponível)", 46.dp) {} }
                }
                // Botão roxo: 1º toque cria o checkpoint (salva a posição e paira); com checkpoint salvo, volta a ele e continua
                val cpSaved = es.checkpoint != null && es.phase in setOf(Phase.HOLD, Phase.MANUAL, Phase.RTH, Phase.ERROR)
                when {
                    cpSaved -> Labeled(help, "Voltar ao checkpoint", "Vai ao ponto roxo e continua a linha") {
                        AeroBubble(Icons.Default.Flag, Color(0xFF7E57C2), "Voltar ao checkpoint e continuar", 46.dp) { inAir { engine.resume() } }
                    }
                    tel.isFlying -> Labeled(help, "Criar checkpoint", "Salva este ponto e paira") {
                        AeroBubble(Icons.Default.Flag, Color(0xFF7E57C2), "Criar checkpoint", 46.dp) { engine.holdHere("Checkpoint criado pelo piloto") }
                    }
                    else -> Labeled(help, "Checkpoint", "Disponível com o drone no ar") { AeroBubble(Icons.Default.Flag, off, "Checkpoint (indisponível)", 46.dp) {} }
                }
                Labeled(help, "Controle manual", "Devolve os sticks (mexer neles também)") {
                    AeroBubble(Icons.Default.PanTool, if (tel.isFlying) Aero.Sun else off, "Controle manual", 46.dp) { if (tel.isFlying) engine.takeManual() }
                }
                Spacer(Modifier.height(6.dp))
                Labeled(help, "Cancelar e voltar para casa", "Para a missão, salva o ponto e faz RTH") {
                    AeroBubble(Icons.Default.Stop, Aero.Ruby, "Cancelar e voltar para casa", 46.dp) { confirmCancel = true }
                }
            }

            // ===== telemetria (canto inferior esquerdo)
            // fica à direita do trilho de botões, para não cobrir nenhum deles
            Row(Modifier.align(Alignment.BottomStart).padding(start = 64.dp).aeroGlass(RoundedCornerShape(18.dp), dark = true).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val dist = if (tel.position != null && tel.home != null) Geo.distance(tel.position, tel.home) else 0.0
                val agl = tel.position?.let { p -> mission.groundAt(p)?.let { g -> (es.takeoffGround ?: mission.refGround) + tel.altitude - g } }
                Tele("Altura (decolagem)", "%.1f m".format(tel.altitude), "alvo %.0f m".format(es.targetAlt))
                Tele("Sobre o solo", agl?.let { "%.0f m".format(it) } ?: "—", "plano ${mission.settings.altitude.toInt()} m")
                Tele("Dist. da casa", "%.0f m".format(dist), "")
                Tele("Vel. horizontal", "%.1f".format(hypot(tel.vNorth, tel.vEast)), "m/s")
                Tele("Vel. vertical", "%+.1f".format(-tel.vDown), "m/s")
                Tele("Rumo", "%.0f°".format((tel.yaw + 360) % 360), headingName(tel.yaw))
            }

            // ===== miniatura (toque troca com a tela principal) e botões de câmera acima dela
            Column(Modifier.align(Alignment.BottomEnd), horizontalAlignment = Alignment.End) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                    Captioned(help, "Grade") { AeroBubble(Icons.Default.Grid3x3, if (grid) Aero.AquaDark else Color(0xFF6B7B8C), "Grade", 42.dp) { grid = !grid } }
                    Captioned(help, "RA") { AeroBubble(Icons.Default.ViewInAr, if (ar) Aero.AquaDark else Color(0xFF6B7B8C), "Realidade aumentada", 42.dp) { ar = !ar } }
                    Captioned(help, "Câmera\n0°/−45°/−90°") {
                        AeroBubble(Icons.Default.Videocam, Aero.AquaDark, "Inclinação da câmera", 42.dp) {
                            val next = when { tel.gimbalPitch < -67 -> -45.0; tel.gimbalPitch < -22 -> 0.0; else -> -90.0 }
                            scope.launch { Drone.gimbalPitch(next) }
                        }
                    }
                    Captioned(help, if (tel.isRecording) "Parar\nvídeo" else "Gravar\nvídeo") {
                        AeroBubble(if (tel.isRecording) Icons.Default.StopCircle else Icons.Default.FiberManualRecord, if (tel.isRecording) Aero.Ruby else Color(0xFF6B7B8C), "Vídeo", 42.dp) {
                            scope.launch { if (tel.isRecording) Drone.stopRecord() else { Drone.setVideoMode(); Drone.startRecord() } }
                        }
                    }
                    Captioned(help, "Foto") { ShutterButton { scope.launch { Drone.shootPhoto() } } }
                }
                Spacer(Modifier.height(6.dp))
                if (help) Text(if (videoMain) "Mapa · toque para trocar" else "Vídeo · toque para trocar", fontSize = 10.sp, style = Aero.onVideo, modifier = Modifier.padding(end = 6.dp, bottom = 2.dp))
                Box(Modifier.size(220.dp, 124.dp).shadow(12.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                    .border(2.dp, Brush.verticalGradient(listOf(Aero.OnDark, Color(0x66FFFFFF))), RoundedCornerShape(16.dp))) {
                    if (videoMain) map(Modifier.fillMaxSize()) else video(Modifier.fillMaxSize(), false)
                    Box(Modifier.matchParentSize().clickable { videoMain = !videoMain })
                }
            }
        }
    }

    // ---------------- confirmações e perguntas
    if (confirmCancel) {
        AlertDialog(onDismissRequest = { confirmCancel = false }, containerColor = Aero.Surface, shape = RoundedCornerShape(26.dp),
            title = { Text("Cancelar e voltar para casa?", fontWeight = FontWeight.Bold) },
            text = { Text("O drone para a missão e faz RTH. O ponto fica salvo para retomar depois.") },
            confirmButton = { AeroButton("Voltar para casa", color = Color(0xFFFF6B6B), dark = Aero.Ruby) { confirmCancel = false; engine.returnHome() } },
            dismissButton = { TextButton(onClick = { confirmCancel = false }) { Text("Continuar voando") } })
    }
    es.prompt?.let { p ->
        AlertDialog(
            onDismissRequest = {}, containerColor = Aero.Surface, shape = RoundedCornerShape(26.dp),
            title = { Text(p.title, fontWeight = FontWeight.Bold, color = Aero.Ink) },
            text = { Text(p.message, color = Aero.InkSoft) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (p) {
                        is Prompt.SignalBack -> {
                            AeroButton("Continuar a missão", Modifier.fillMaxWidth(), color = Aero.Leaf, dark = Aero.LeafDark) { engine.signalContinue() }
                            AeroButton("Pausar aqui (checkpoint)", Modifier.fillMaxWidth(), color = Color(0xFF9575CD), dark = Color(0xFF5E35B1)) { engine.signalCheckpoint() }
                            AeroButton("Cancelar e voltar (RTH)", Modifier.fillMaxWidth(), color = Color(0xFFFF6B6B), dark = Aero.Ruby) { engine.signalRth() }
                            AeroButton("Cancelar e pilotar manual", Modifier.fillMaxWidth(), color = Aero.Sun, dark = Aero.Ember) { engine.signalManual() }
                        }
                        is Prompt.StageDone -> {
                            AeroButton("Voltar para casa (trocar bateria)", Modifier.fillMaxWidth()) { engine.answerStageDone(goHome = true) }
                            AeroButton("Seguir para a próxima etapa", Modifier.fillMaxWidth(), color = Aero.Leaf, dark = Aero.LeafDark) { engine.answerStageDone(goHome = false) }
                        }
                        is Prompt.Obstacle -> {
                            AeroButton("Cancelar o voo (RTH)", Modifier.fillMaxWidth(), color = Color(0xFFFF6B6B), dark = Aero.Ruby) { engine.returnHome("Cancelado por obstáculo") }
                            AeroButton("Assumir manual", Modifier.fillMaxWidth(), color = Aero.Sun, dark = Aero.Ember) { engine.takeManual("Contornando obstáculo") }
                        }
                        is Prompt.BatteryLow -> {
                            AeroButton("Cancelar retorno e pilotar", Modifier.fillMaxWidth(), color = Aero.Sun, dark = Aero.Ember) { engine.cancelRthToManual() }
                            AeroButton("OK", Modifier.fillMaxWidth()) { engine.dismissPrompt() }
                        }
                        is Prompt.Terrain, is Prompt.Direction -> {
                            if (p is Prompt.Direction) AeroButton("Tentar de novo (volta ao checkpoint)", Modifier.fillMaxWidth(), color = Color(0xFF9575CD), dark = Color(0xFF5E35B1)) { inAir { engine.resume() } }
                            AeroButton("Assumir manual", Modifier.fillMaxWidth(), color = Aero.Sun, dark = Aero.Ember) { engine.takeManual() }
                            AeroButton("Voltar para casa", Modifier.fillMaxWidth(), color = Color(0xFFFF6B6B), dark = Aero.Ruby) { engine.returnHome() }
                        }
                        is Prompt.Wind, is Prompt.Gps, is Prompt.Distance, is Prompt.PhotoFail -> {
                            AeroButton("Voltar para casa (RTH)", Modifier.fillMaxWidth(), color = Color(0xFFFF6B6B), dark = Aero.Ruby) { engine.returnHome() }
                            AeroButton("Pairar aqui (checkpoint)", Modifier.fillMaxWidth(), color = Color(0xFF9575CD), dark = Color(0xFF5E35B1)) { engine.holdHere("Checkpoint após alerta") }
                            AeroButton("Assumir manual", Modifier.fillMaxWidth(), color = Aero.Sun, dark = Aero.Ember) { engine.takeManual() }
                            AeroButton("Continuar mesmo assim", Modifier.fillMaxWidth(), color = Color(0xFF8FA3B8), dark = Color(0xFF5B6F86)) { engine.continueAnyway(p) }
                        }
                        is Prompt.DroneTookOver -> {
                            AeroButton(if (p.landing) "Deixar pousar (checkpoint salvo)" else "Deixar voltar (checkpoint salvo)", Modifier.fillMaxWidth(), color = Aero.Leaf, dark = Aero.LeafDark) { engine.dismissPrompt() }
                            AeroButton(if (p.landing) "Cancelar pouso e voltar ao checkpoint" else "Cancelar retorno e voltar ao checkpoint", Modifier.fillMaxWidth(), color = Color(0xFF9575CD), dark = Color(0xFF5E35B1)) { engine.cancelTakeoverAndResume() }
                            AeroButton(if (p.landing) "Cancelar pouso e pilotar" else "Cancelar retorno e pilotar", Modifier.fillMaxWidth(), color = Aero.Sun, dark = Aero.Ember) { engine.cancelTakeoverToManual() }
                        }
                        is Prompt.LandingConfirm -> {
                            AeroButton("Confirmar pouso", Modifier.fillMaxWidth(), color = Aero.Leaf, dark = Aero.LeafDark) { engine.confirmLanding() }
                            AeroButton("Continuar pairando", Modifier.fillMaxWidth(), color = Color(0xFF8FA3B8), dark = Color(0xFF5B6F86)) { engine.dismissPrompt() }
                        }
                        is Prompt.OutsideTerrain -> AeroButton("Entendi") { engine.dismissPrompt() }
                        is Prompt.ControlLost -> AeroButton("OK") { engine.dismissPrompt() }
                    }
                }
            },
        )
    }
    // Missão interrompida (manual, pausada, voltando): como continuar
    if (es.phase in setOf(Phase.MANUAL, Phase.HOLD, Phase.RTH) && es.prompt == null && es.resume != null) {
        Box(Modifier.fillMaxSize().safeArea(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.padding(top = 112.dp).aeroGlass(RoundedCornerShape(22.dp), dark = true).padding(horizontal = 14.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val cp = es.checkpoint
                Text(if (cp != null) "🟣 Checkpoint salvo · etapa ${es.resume.stage + 1}, rumo ao WP ${es.resume.wp + 1}" else "Ponto salvo · etapa ${es.resume.stage + 1}, trecho até o WP ${es.resume.wp + 1}",
                    fontWeight = FontWeight.Bold, style = Aero.onVideo)
                if (help) Text(if (cp != null) "Voe livre se quiser. Ao continuar, o drone vai ao ponto roxo e segue a linha de onde parou." else "Ao continuar, o drone volta ao início do trecho e refaz a linha.",
                    fontSize = 11.sp, style = Aero.onVideo.copy(color = Aero.OnDarkSoft))
                Row {
                    TextButton(onClick = { inAir { engine.resume() } }) { Text(if (cp != null) "VOLTAR AO CHECKPOINT E CONTINUAR" else "CONTINUAR A MISSÃO", color = Color(0xFF9DFF7A), fontWeight = FontWeight.Bold) }
                    TextButton(onClick = { inAir { engine.resumeFromNext() } }) { Text("PULAR P/ O PRÓXIMO WP", color = Aero.Sun, fontWeight = FontWeight.Bold) }
                    if (es.phase != Phase.RTH) TextButton(onClick = { engine.returnHome("RTH com checkpoint salvo") }) { Text("VOLTAR P/ CASA", color = Color(0xFFFF8A80), fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ peças

@Composable
private fun Labeled(help: Boolean, title: String, detail: String, right: Boolean = false, button: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (right && help) HelpTag(title, detail, Alignment.End)
        if (right && help) Spacer(Modifier.width(8.dp))
        button()
        if (!right && help) Spacer(Modifier.width(8.dp))
        if (!right && help) HelpTag(title, detail, Alignment.Start)
    }
}

@Composable
private fun HelpTag(title: String, detail: String, align: Alignment.Horizontal) {
    Column(Modifier.widthIn(max = 190.dp).aeroGlass(RoundedCornerShape(12.dp), dark = true).padding(horizontal = 10.dp, vertical = 5.dp), horizontalAlignment = align) {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, style = Aero.onVideo)
        Text(detail, fontSize = 10.sp, style = Aero.onVideo.copy(color = Aero.OnDarkSoft))
    }
}

@Composable
private fun TopChip(label: String, value: String, help: Boolean, hint: String, color: Color = Aero.OnDark) {
    Column(Modifier.padding(horizontal = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Aero.OnDarkSoft, fontSize = 10.sp)
        Text(value, color = color, fontWeight = FontWeight.Bold, fontSize = 15.sp, style = TextStyle(shadow = Aero.textShadow))
        if (help) Text(hint, color = Color(0xFFAFC8E0), fontSize = 8.sp, maxLines = 1)
    }
}

@Composable
internal fun Pill(text: String, color: Color) {
    Text(text, color = Aero.OnDark, fontWeight = FontWeight.Bold, fontSize = 11.sp,
        modifier = Modifier.padding(horizontal = 4.dp).clip(RoundedCornerShape(50)).background(color).padding(horizontal = 8.dp, vertical = 3.dp))
}

@Composable
private fun CamItem(label: String, value: String) {
    Column(Modifier.padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Aero.OnDarkSoft, fontSize = 9.sp)
        Text(value.ifBlank { "—" }, color = Aero.OnDark, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, style = TextStyle(shadow = Aero.textShadow))
    }
}

@Composable
private fun Tele(label: String, main: String, sub: String) {
    Column {
        Text(label, color = Aero.OnDarkSoft, fontSize = 10.sp)
        Text(main, fontSize = 19.sp, fontWeight = FontWeight.Bold, style = Aero.onVideo)
        if (sub.isNotBlank()) Text(sub, fontSize = 10.sp, style = Aero.onVideo.copy(color = Aero.OnDarkSoft))
    }
}

/** Botão com legenda curta embaixo (quando as explicações estão ligadas). */
@Composable
private fun Captioned(help: Boolean, caption: String, button: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        button()
        if (help) Text(caption, fontSize = 9.sp, lineHeight = 10.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = Aero.onVideo)
    }
}

@Composable
private fun Legend(c: Color, t: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(14.dp, 4.dp).background(c)); Spacer(Modifier.width(4.dp)); Text(t, fontSize = 10.sp, style = Aero.onVideo)
}

@Composable
private fun ShutterButton(onClick: () -> Unit) {
    Box(Modifier.size(54.dp).shadow(8.dp, CircleShape).clip(CircleShape)
        .background(Brush.radialGradient(listOf(Aero.OnDark, Color(0xFFDDE7F0))))
        .border(4.dp, Color(0xCCFFFFFF), CircleShape).glossTop(0.4f).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.PhotoCamera, "Tirar foto", tint = Aero.Ink, modifier = Modifier.size(24.dp))
    }
}

/** Barra de progresso da missão: waypoints, fotos e tempo restante. */
@Composable
private fun MissionProgress(mission: Mission, es: EngineState, help: Boolean, arLegend: Boolean, modifier: Modifier) {
    val total = mission.allWaypoints.size.coerceAtLeast(1)
    val before = mission.stages.take(es.stage).sumOf { it.waypoints.size }
    val done = (before + es.target).coerceIn(0, total)
    val frac = done.toFloat() / total
    val remaining = mission.stats.optDouble("time", 0.0) * (1 - frac)
    val photosPlanned = mission.stats.optInt("photos")
    Column(modifier.width(330.dp).aeroGlass(RoundedCornerShape(16.dp), dark = true).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${(frac * 100).toInt()}%", fontWeight = FontWeight.Bold, fontSize = 14.sp, style = Aero.onVideo)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(50)).background(Color(0x33FFFFFF))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(frac).clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(Aero.Aqua, Aero.Leaf))).glossTop(0.4f))
            }
            Spacer(Modifier.width(8.dp))
            Text("~${fmtClock(remaining.toInt())}", fontSize = 12.sp, style = Aero.onVideo)
        }
        Text("WP $done/$total · etapa ${es.stage + 1}/${mission.stages.size} · 📷 ${es.photos}/$photosPlanned" + if (help) " · ~ tempo restante" else "",
            fontSize = 11.sp, style = Aero.onVideo.copy(color = Aero.OnDarkSoft))
        if (help && arLegend) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Legend(Color(0xFF00E5FF), "tubulação: caminho agora"); Legend(Color(0xFFFFE600), "próximos"); Legend(Color(0x99FFFFFF), "voado"); Legend(Aero.Ember, "WPs")
        }
    }
}

/** Linhas-guia (terços) e mira central sobre o vídeo. */
@Composable
private fun GridOverlay() {
    Canvas(Modifier.fillMaxSize()) {
        val c = Color(0x55FFFFFF)
        for (i in 1..2) {
            drawLine(c, Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height), 1.5f)
            drawLine(c, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), 1.5f)
        }
        val m = Offset(size.width / 2, size.height / 2)
        drawCircle(Color(0xCCFFFFFF), 6f, m, style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
        drawLine(Color(0xCCFFFFFF), Offset(m.x - 34, m.y), Offset(m.x - 12, m.y), 2f)
        drawLine(Color(0xCCFFFFFF), Offset(m.x + 12, m.y), Offset(m.x + 34, m.y), 2f)
        drawLine(Color(0xCCFFFFFF), Offset(m.x, m.y - 34), Offset(m.x, m.y - 12), 2f)
        drawLine(Color(0xCCFFFFFF), Offset(m.x, m.y + 12), Offset(m.x, m.y + 34), 2f)
    }
}

private fun phaseColor(p: Phase) = when (p) {
    Phase.RUNNING -> Color(0xFF9DFF7A)
    Phase.HOLD, Phase.STAGE_DONE -> Color(0xFFFFE600)
    Phase.MANUAL, Phase.RTH -> Aero.Sun
    Phase.ERROR -> Color(0xFFFF6B6B)
    else -> Aero.OnDark
}

private fun modeName(m: String) = when (m) {
    "VIRTUAL_STICK" -> "Missão"; "GO_HOME" -> "RTH"; "GPS_NORMAL" -> "GPS"; "GPS_SPORT" -> "Sport"; "GPS_TRIPOD" -> "Cine"
    "AUTO_TAKE_OFF" -> "Decolando"; "AUTO_LANDING" -> "Pousando"; "ATTI" -> "ATTI!"; "" -> "—"; else -> m.lowercase().replace('_', ' ')
}

private fun headingName(yaw: Double): String {
    val d = ((yaw + 360) % 360)
    return listOf("N", "NE", "L", "SE", "S", "SO", "O", "NO")[(((d + 22.5) % 360) / 45).toInt()]
}

private fun fmtClock(s: Int) = if (s <= 0) "0:00" else "%d:%02d".format(s / 60, s % 60)

