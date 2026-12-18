package com.leopilot.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leopilot.app.drone.Telemetry
import com.leopilot.app.mission.EngineState
import com.leopilot.app.mission.MissionProgress
import com.leopilot.app.mission.localTime
import com.leopilot.app.model.MissionCursor
import dji.sdk.keyvalue.value.flightcontroller.FailsafeAction

@Composable
fun PreflightScreen(
    item: MissionItem, tel: Telemetry, prefs: PilotPrefs, es: EngineState, progress: MissionProgress?, analysis: Pair<String, List<String>>?,
    onBack: () -> Unit, onStart: (MissionCursor, FailsafeAction) -> Unit, onReset: () -> Unit,
    onOfflineMap: (MapHandle) -> Unit, onReport: () -> Unit, onFlightView: () -> Unit,
) {
    val m = item.mission
    var mapHandle by remember { mutableStateOf<MapHandle?>(null) }
    var askFailsafe by remember { mutableStateOf<MissionCursor?>(null) }
    var stageChoice by remember { mutableStateOf(0) }
    val resume = progress?.resume

    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(380.dp).fillMaxHeight().background(Color.White).verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
                Text(m.name, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
            }
            Text("${typeName(m.type)} · ${m.settings.altitude.toInt()} m ${if (m.agl) "acima do solo" else "acima da decolagem"} · ${m.crsName}", color = Color.Gray, fontSize = 13.sp)
            Row(Modifier.fillMaxWidth().background(Color(0xFFFDEEDF)).padding(8.dp), horizontalArrangement = Arrangement.SpaceAround) {
                Stat("⏱", fmtMin(m.stats.optDouble("time"))); Stat("📍", "${m.allWaypoints.size}"); Stat("📷", "${m.stats.optInt("photos")}"); Stat("🔋", "${m.stats.optInt("batteries", 1)}")
            }

            Text("Checklist", fontWeight = FontWeight.Bold)
            val inGrid = (tel.home ?: tel.position)?.let { m.groundAt(it) != null }
            Check("Drone conectado", tel.connected)
            Check("GPS: ${tel.gpsSatellites} satélites", tel.gpsSatellites >= 10 || tel.simulator)
            Check("Bateria ${tel.battery}%", tel.battery >= prefs.batteryMin + 20)
            Check(if (inGrid == null) "Posição do drone desconhecida" else if (inGrid) "Decolagem dentro do terreno da missão" else "Decolagem FORA do terreno da missão", inGrid == true)
            Check("Dados de obstáculo ${if (tel.obstacle != null) "recebidos" else "não recebidos (sem parada por obstáculo)"}", tel.obstacle != null)
            if (tel.simulator) Text("⚠ Simulador ligado", color = Danger, fontWeight = FontWeight.Bold)

            HorizontalDivider()
            if (resume != null) {
                Text("Ponto salvo: etapa ${resume.stage + 1}, waypoint ${resume.wp + 1}", fontWeight = FontWeight.Medium, color = Blue)
                Button(onClick = { askFailsafe = resume }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Text("RETOMAR DO PONTO SALVO") }
            }
            if (m.stages.size > 1) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Começar na etapa", Modifier.weight(1f))
                    TextButton(onClick = { stageChoice = (stageChoice - 1).coerceAtLeast(0) }) { Text("−") }
                    Text("${stageChoice + 1} de ${m.stages.size}", fontWeight = FontWeight.Bold)
                    TextButton(onClick = { stageChoice = (stageChoice + 1).coerceAtMost(m.stages.size - 1) }) { Text("+") }
                }
                Text(m.stages[stageChoice].segments.joinToString { it.name }, fontSize = 12.sp, color = Color.Gray)
            }
            Button(onClick = { askFailsafe = MissionCursor(stageChoice, 0, 0) }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Orange)) {
                Text(if (resume != null) "INICIAR DO COMEÇO DA ETAPA" else "INICIAR MISSÃO")
            }
            OutlinedButton(onClick = onFlightView, Modifier.fillMaxWidth()) { Text("Abrir tela de voo (vídeo e controle)") }
            OutlinedButton(onClick = { mapHandle?.let(onOfflineMap) }, Modifier.fillMaxWidth()) { Text("Baixar mapa offline da área") }

            HorizontalDivider()
            Text("Histórico", fontWeight = FontWeight.Bold)
            val swaps = progress?.batterySwaps().orEmpty()
            if (swaps.isEmpty()) Text("Nenhuma troca de bateria registrada.", color = Color.Gray, fontSize = 13.sp)
            swaps.forEachIndexed { i, (before, after) ->
                Text("Troca ${i + 1}: ${localTime(after.time)} — parou na etapa ${(before?.cursor?.stage ?: 0) + 1}, WP ${(before?.cursor?.wp ?: 0) + 1} com ${before?.battery ?: "?"}%; voltou com ${after.battery ?: "?"}%", fontSize = 13.sp)
            }
            progress?.events?.takeLast(8)?.reversed()?.forEach { e ->
                Text("${localTime(e.time)} · ${e.type} · ${e.note}", fontSize = 12.sp, color = Color.DarkGray)
            }
            Text("${progress?.photos?.size ?: 0} fotos registradas", fontSize = 13.sp)
            if (analysis != null) {
                HorizontalDivider()
                Text("Caixa preta — última análise", fontWeight = FontWeight.Bold)
                Text(analysis.first, fontSize = 12.sp, color = Color.Gray)
                analysis.second.forEach { Text("• $it", fontSize = 13.sp) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onReport) { Text("Enviar relatório ao Drive") }
                TextButton(onClick = onReset) { Text("Zerar progresso", color = Danger) }
            }
            if (es.message.isNotBlank()) Text(es.message, color = Color.Gray, fontSize = 12.sp)
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            MissionMap(Modifier.fillMaxSize()) { h -> mapHandle = h; h.showMission(m, fit = true) }
            LaunchedEffect(tel.position, tel.home, mapHandle) { mapHandle?.update(tel.position, tel.yaw, tel.home, null, follow = false) }
        }
    }

    askFailsafe?.let { cursor ->
        AlertDialog(
            onDismissRequest = { askFailsafe = null },
            title = { Text("Se o sinal do controle cair...") },
            text = { Text("Sem sinal, o celular não comanda mais o drone. O que ele deve fazer sozinho?") },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = { askFailsafe = null; onStart(cursor, FailsafeAction.GOHOME) }) { Text("VOLTAR PARA CASA (recomendado)") }
                    TextButton(onClick = { askFailsafe = null; onStart(cursor, FailsafeAction.HOVER) }) { Text("PAIRAR NO LUGAR") }
                    TextButton(onClick = { askFailsafe = null; onStart(cursor, FailsafeAction.LANDING) }) { Text("POUSAR NO LUGAR") }
                }
            },
            dismissButton = { TextButton(onClick = { askFailsafe = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun Stat(icon: String, v: String) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text(icon); Text(v, color = Color(0xFF8A4A12), fontSize = 13.sp)
}

@Composable
private fun Check(text: String, ok: Boolean) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(if (ok) "✅" else "⚠️"); Spacer(Modifier.width(8.dp)); Text(text, fontSize = 14.sp)
}
