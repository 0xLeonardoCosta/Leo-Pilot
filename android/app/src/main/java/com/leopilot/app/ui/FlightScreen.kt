package com.leopilot.app.ui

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leopilot.app.drone.Telemetry
import com.leopilot.app.mission.EngineState
import com.leopilot.app.mission.MissionEngine
import com.leopilot.app.mission.Phase
import com.leopilot.app.mission.Prompt
import com.leopilot.app.model.Geo
import com.leopilot.app.model.Mission
import kotlin.math.hypot

@Composable
fun FlightScreen(mission: Mission, tel: Telemetry, es: EngineState, engine: MissionEngine, onBack: () -> Unit) {
    var videoMain by remember { mutableStateOf(true) }
    var ar by remember { mutableStateOf(true) }
    var mapHandle by remember { mutableStateOf<MapHandle?>(null) }
    val target = mission.stages.getOrNull(es.stage)?.waypoints?.getOrNull(es.target)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Vista principal e miniatura (toque na miniatura troca as duas, como no DJI Fly)
        val video: @Composable (Modifier) -> Unit = { mod -> VideoWithAr(mission, tel, es.takeoffGround, es.stage, es.target, ar && videoMain, mod) }
        val map: @Composable (Modifier) -> Unit = { mod ->
            MissionMap(mod) { h -> mapHandle = h; h.showMission(mission, fit = true) }
        }
        if (videoMain) video(Modifier.fillMaxSize()) else map(Modifier.fillMaxSize())
        Box(Modifier.align(Alignment.BottomEnd).padding(12.dp).size(260.dp, 160.dp).clip(RoundedCornerShape(10.dp)).border(2.dp, Color.White, RoundedCornerShape(10.dp))) {
            if (videoMain) map(Modifier.fillMaxSize()) else video(Modifier.fillMaxSize())
            Box(Modifier.matchParentSize().clickable { videoMain = !videoMain })
        }
        LaunchedEffect(tel.position, tel.yaw, es.target, mapHandle) { mapHandle?.update(tel.position, tel.yaw, tel.home, target?.pos, follow = !videoMain) }

        // Barra superior
        Row(Modifier.fillMaxWidth().background(Color(0x99000000)).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text(es.phase.label.uppercase(), color = phaseColor(es.phase), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(es.message, color = Color.White, fontSize = 12.sp, maxLines = 1)
            }
            if (tel.simulator) Text("SIMULADOR  ", color = Orange, fontWeight = FontWeight.Bold)
            Chip("GPS", "${tel.gpsSatellites}")
            Chip("🔋", "${tel.battery}%", if (tel.battery in 0..35) Danger else Color.White)
            Chip("WP", "${es.target + 1}/${es.stageWaypoints}")
            Chip("Etapa", "${es.stage + 1}/${mission.stages.size}")
            Chip("📷", "${es.photos}")
        }

        // Telemetria (canto inferior esquerdo)
        Column(Modifier.align(Alignment.BottomStart).padding(start = 110.dp, bottom = 16.dp)) {
            val dist = if (tel.position != null && tel.home != null) Geo.distance(tel.position, tel.home) else 0.0
            Row {
                TelemetryItem("↑", "%.1f m".format(tel.altitude), "alvo %.0f m".format(es.targetAlt))
                Spacer(Modifier.width(18.dp))
                TelemetryItem("→", "%.0f m".format(dist), "%.1f m/s".format(hypot(tel.vNorth, tel.vEast)))
                Spacer(Modifier.width(18.dp))
                TelemetryItem("↕", "%.1f m/s".format(-tel.vDown), "rumo %.0f°".format((tel.yaw + 360) % 360))
            }
        }

        // Botões (esquerda)
        Column(Modifier.align(Alignment.CenterStart).padding(start = 16.dp, top = 40.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            RoundButton(Icons.Default.Stop, Danger, "Parar e voltar para casa") { engine.returnHome() }
            when (es.phase) {
                in MissionEngine.ACTIVE - Phase.HOLD -> RoundButton(Icons.Default.Pause, Color(0xFF424A5C), "Pausar") { engine.pause() }
                Phase.HOLD, Phase.MANUAL, Phase.ERROR -> RoundButton(Icons.Default.PlayArrow, OkGreen, "Retomar missão") { engine.resume() }
                else -> {}
            }
            RoundButton(Icons.Default.PanTool, Color(0xFF424A5C), "Controle manual") { engine.takeManual() }
            RoundButton(Icons.Default.ViewInAr, if (ar) Blue else Color(0xFF424A5C), "Realidade aumentada") { ar = !ar }
        }
    }

    // Perguntas ao piloto
    es.prompt?.let { p ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(p.title, fontWeight = FontWeight.Bold) },
            text = { Text(p.message) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    when (p) {
                        is Prompt.StageDone -> {
                            TextButton(onClick = { engine.answerStageDone(goHome = true) }) { Text("VOLTAR PARA CASA (trocar bateria)") }
                            TextButton(onClick = { engine.answerStageDone(goHome = false) }) { Text("SEGUIR PARA A PRÓXIMA ETAPA") }
                        }
                        is Prompt.Obstacle -> {
                            TextButton(onClick = { engine.returnHome("Cancelado por obstáculo") }) { Text("CANCELAR O VOO (RTH)") }
                            TextButton(onClick = { engine.takeManual("Contornando obstáculo") }) { Text("ASSUMIR MANUAL") }
                        }
                        is Prompt.BatteryLow -> {
                            TextButton(onClick = { engine.cancelRthToManual() }) { Text("CANCELAR RETORNO E PILOTAR") }
                            TextButton(onClick = { engine.dismissPrompt() }) { Text("OK") }
                        }
                        is Prompt.Terrain, is Prompt.Direction -> {
                            TextButton(onClick = { engine.takeManual() }) { Text("ASSUMIR MANUAL") }
                            TextButton(onClick = { engine.returnHome() }) { Text("VOLTAR PARA CASA") }
                        }
                        is Prompt.OutsideTerrain -> TextButton(onClick = { engine.dismissPrompt() }) { Text("ENTENDI") }
                        is Prompt.ControlLost -> TextButton(onClick = { engine.dismissPrompt() }) { Text("OK") }
                    }
                }
            },
        )
    }
    // Depois do manual: retomar da posição salva ou do próximo waypoint
    if (es.phase == Phase.MANUAL && es.prompt == null && es.resume != null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Row(Modifier.padding(top = 70.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xCC000000)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Manual · ponto salvo: WP ${es.resume.wp + 1}  ", color = Color.White)
                TextButton(onClick = { engine.resume() }) { Text("RETOMAR DAQUI", color = OkGreen) }
                TextButton(onClick = { engine.resumeFromNext() }) { Text("RETOMAR DO PRÓXIMO WP", color = Orange) }
            }
        }
    }
}

private fun phaseColor(p: Phase) = when (p) {
    Phase.RUNNING -> Color(0xFF7CFF6B)
    Phase.HOLD, Phase.STAGE_DONE -> Color(0xFFFFE600)
    Phase.MANUAL, Phase.RTH -> Orange
    Phase.ERROR -> Color(0xFFFF6B6B)
    else -> Color.White
}

@Composable
private fun Chip(label: String, value: String, color: Color = Color.White) {
    Column(Modifier.padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Color.LightGray, fontSize = 10.sp)
        Text(value, color = color, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@Composable
private fun TelemetryItem(icon: String, main: String, sub: String) {
    Column {
        Text("$icon $main", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(sub, color = Color.White, fontSize = 14.sp)
    }
}

@Composable
private fun RoundButton(icon: ImageVector, bg: Color, desc: String, onClick: () -> Unit) {
    Box(Modifier.size(64.dp).clip(CircleShape).background(bg).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, desc, tint = Color.White, modifier = Modifier.size(30.dp))
    }
}
