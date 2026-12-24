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
import androidx.compose.ui.draw.clip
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
    item: MissionItem, tel: Telemetry, prefs: PilotPrefs, es: EngineState, progress: MissionProgress?, analysis: Pair<String, List<String>>?, simulationPassed: Boolean,
    onBack: () -> Unit, onStart: (MissionCursor, FailsafeAction, Boolean) -> Unit, onReset: () -> Unit,
    onOfflineMap: (MapHandle) -> Unit, onReport: () -> Unit, onFlightView: () -> Unit, onLastReport: () -> Unit,
) {
    val m = item.mission
    var mapHandle by remember { mutableStateOf<MapHandle?>(null) }
    var askFailsafe by remember { mutableStateOf<MissionCursor?>(null) }
    var askStorage by remember { mutableStateOf<MissionCursor?>(null) }
    var withoutStorage by remember { mutableStateOf(false) }
    var stageChoice by remember { mutableStateOf(0) }
    val resume = progress?.resume

    AeroSky {
    Row(Modifier.fillMaxSize().safeArea().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.width(390.dp).fillMaxHeight().aeroGlass().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
                Text(m.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, color = Aero.Ink)
            }
            Text("${typeName(m.type)} · ${m.settings.altitude.toInt()} m ${if (m.agl) "acima do solo" else "acima da decolagem"} · ${m.crsName}", color = Aero.InkSoft, fontSize = 13.sp)
            Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Aero.StatTop, Aero.StatBottom))).glossTop(0.5f).padding(10.dp), horizontalArrangement = Arrangement.SpaceAround) {
                Stat("⏱", fmtMin(m.stats.optDouble("time"))); Stat("📍", "${m.allWaypoints.size}"); Stat("📷", "${m.stats.optInt("photos")}"); Stat("🔋", "${m.stats.optInt("batteries", 1)}")
            }

            Text("Checklist", fontWeight = FontWeight.Bold, color = Aero.Ink)
            val inGrid = (tel.home ?: tel.position)?.let { m.groundAt(it) != null }
            val okConn = tel.connected
            val okGps = tel.gpsSatellites >= prefs.gpsMin || tel.simulator
            val okBat = tel.battery >= prefs.takeoffBatteryMin
            val model = com.leopilot.app.drone.DroneSupport.matches(tel.productType, m.drone.products, m.drone.name)
            val sim = com.leopilot.app.drone.DroneSupport.simulation(tel.productType, m.drone.validated, simulationPassed)
            val blocked = prefs.blockPreflight && !(okConn && okGps && okBat) || !model.ok || sim?.ok == false
            Check("Drone conectado", okConn)
            Check(model.text, model.ok)
            sim?.let { Check(it.text, it.ok) }
            Check("GPS: ${tel.gpsSatellites} satélites (mínimo ${prefs.gpsMin})", okGps)
            Check(if (tel.battery < 0) "Bateria: drone desligado (mínimo para decolar ${prefs.takeoffBatteryMin}%)" else "Bateria ${tel.battery}% (mínimo para decolar ${prefs.takeoffBatteryMin}%)", okBat)
            val storage = com.leopilot.app.mission.StorageCheck.check(tel.sdState, tel.sdInserted, tel.photosLeft, m.stats.optInt("photos"))
            if (okConn) Check(storage.text, storage.level == com.leopilot.app.mission.StorageCheck.Level.OK)
            if (okConn && tel.battery >= 0) {
                val from = resume ?: MissionCursor(stageChoice, 0, 0)
                val minutes = remember(m.id, from) { com.leopilot.app.mission.BatteryEstimate.minutes(m, from.stage, from.wp) }
                com.leopilot.app.mission.BatteryEstimate.check(minutes, tel.battery, prefs.batteryMin).let { Check(it.text, it.enough) }
            }
            // sem cartão (ou cheio): pede confirmação antes de seguir para a decolagem
            fun begin(c: MissionCursor) { if (storage.needsConfirm && m.settings.captureMode != "manual") askStorage = c else { withoutStorage = false; askFailsafe = c } }
            Check(if (inGrid == null) "Posição do drone desconhecida" else if (inGrid) "Decolagem dentro do terreno da missão" else "Decolagem FORA do terreno da missão", inGrid == true)
            Check("Dados de obstáculo ${if (tel.obstacle != null) "recebidos" else "não recebidos (sem parada por obstáculo)"}", tel.obstacle != null)
            if (tel.simulator) Text("⚠ Simulador ligado", color = Danger, fontWeight = FontWeight.Bold)

            HorizontalDivider()
            if (resume != null) {
                val cp = progress?.point
                Text(if (cp != null) "🟣 Checkpoint salvo às ${localTime(cp.time)}: etapa ${resume.stage + 1}, rumo ao WP ${resume.wp + 1}. O drone decola, vai ao ponto roxo e continua a linha."
                    else "Ponto salvo: etapa ${resume.stage + 1}, trecho até o WP ${resume.wp + 1}", fontWeight = FontWeight.Medium, color = Blue, fontSize = 13.sp)
                AeroButton(if (cp != null) "RETOMAR DO CHECKPOINT" else "RETOMAR DO PONTO SALVO", Modifier.fillMaxWidth(), color = Aero.Leaf, dark = Aero.LeafDark, enabled = !blocked) { begin(resume) }
            }
            if (m.stages.size > 1) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Começar na etapa", Modifier.weight(1f))
                    TextButton(onClick = { stageChoice = (stageChoice - 1).coerceAtLeast(0) }) { Text("−") }
                    Text("${stageChoice + 1} de ${m.stages.size}", fontWeight = FontWeight.Bold)
                    TextButton(onClick = { stageChoice = (stageChoice + 1).coerceAtMost(m.stages.size - 1) }) { Text("+") }
                }
                Text(m.stages[stageChoice].segments.joinToString { it.name }, fontSize = 12.sp, color = Aero.InkSoft)
            }
            if (blocked) Text("Início bloqueado: resolva os itens com ⚠ do checklist.", fontSize = 12.sp, color = Danger)
            AeroButton(if (resume != null) "INICIAR DO COMEÇO DA ETAPA" else "INICIAR MISSÃO", Modifier.fillMaxWidth(), color = Color(0xFFFFA24A), dark = Aero.Ember, enabled = !blocked) { begin(MissionCursor(stageChoice, 0, 0)) }
            AeroButton("Tela de voo (vídeo e controle)", Modifier.fillMaxWidth()) { onFlightView() }
            AeroButton("Baixar mapa offline da área", Modifier.fillMaxWidth(), color = Color(0xFF7FA9D1), dark = Color(0xFF4A76A3)) { mapHandle?.let(onOfflineMap) }

            HorizontalDivider()
            Text("Histórico", fontWeight = FontWeight.Bold, color = Aero.Ink)
            val swaps = progress?.batterySwaps().orEmpty()
            if (swaps.isEmpty()) Text("Nenhuma troca de bateria registrada.", color = Aero.InkSoft, fontSize = 13.sp)
            swaps.forEachIndexed { i, (before, after) ->
                Text("Troca ${i + 1}: ${localTime(after.time)} — parou na etapa ${(before?.cursor?.stage ?: 0) + 1}, WP ${(before?.cursor?.wp ?: 0) + 1} com ${before?.battery ?: "?"}%; voltou com ${after.battery ?: "?"}%", fontSize = 13.sp)
            }
            progress?.events?.takeLast(8)?.reversed()?.forEach { e ->
                Text("${localTime(e.time)} · ${e.type} · ${e.note}", fontSize = 12.sp, color = Aero.InkSoft)
            }
            Text("${progress?.photos?.size ?: 0} fotos registradas", fontSize = 13.sp)
            if (analysis != null) {
                HorizontalDivider()
                Text("Caixa preta — última análise", fontWeight = FontWeight.Bold)
                Text(analysis.first, fontSize = 12.sp, color = Aero.InkSoft)
                analysis.second.forEach { Text("• $it", fontSize = 13.sp) }
            }
            AeroButton("Resumo do último voo", Modifier.fillMaxWidth()) { onLastReport() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AeroButton("Enviar relatório", color = Color(0xFF7FA9D1), dark = Color(0xFF4A76A3)) { onReport() }
                TextButton(onClick = onReset) { Text("Zerar progresso", color = Danger) }
            }
            if (es.message.isNotBlank()) Text(es.message, color = Aero.InkSoft, fontSize = 12.sp)
        }
        Box(Modifier.weight(1f).fillMaxHeight().aeroGlass(androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).padding(4.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))) {
            MissionMap(Modifier.fillMaxSize()) { h -> mapHandle = h; h.showMission(m, fit = true) }
            LaunchedEffect(tel.position, tel.home, mapHandle, es.checkpoint) { mapHandle?.update(tel.position, tel.yaw, tel.home, null, follow = false, checkpoint = progress?.point?.pos) }
            // perfil do terreno × altura de voo (como no planejador)
            TerrainProfilePanel(m, null, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
        }
    }
    }

    askStorage?.let { cursor ->
        AlertDialog(
            onDismissRequest = { askStorage = null },
            title = { Text(if (tel.sdState == "INSERTED" || tel.sdInserted == true) "Cartão de memória cheio" else "Drone sem cartão de memória", color = Danger, fontWeight = FontWeight.Bold) },
            text = { Text("Nenhuma foto desta missão vai ser gravada. Coloque um cartão com espaço antes de decolar.\n\nSe continuar, o drone faz a rota inteira sem gravar as fotos.") },
            confirmButton = { AeroButton("Voltar e colocar o cartão") { askStorage = null } },
            dismissButton = { TextButton(onClick = { askStorage = null; withoutStorage = true; askFailsafe = cursor }) { Text("Estou ciente, voar sem gravar", color = Danger) } },
        )
    }
    askFailsafe?.let { cursor ->
        AlertDialog(
            onDismissRequest = { askFailsafe = null },
            title = { Text("Se o sinal do controle cair...") },
            text = { Text("Sem sinal, o celular não comanda mais o drone. O que ele deve fazer sozinho?") },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    val pre = prefs.failsafe
                    TextButton(onClick = { askFailsafe = null; onStart(cursor, FailsafeAction.GOHOME, withoutStorage) }) { Text((if (pre == "GOHOME") "✔ " else "") + "VOLTAR PARA CASA (recomendado)") }
                    TextButton(onClick = { askFailsafe = null; onStart(cursor, FailsafeAction.HOVER, withoutStorage) }) { Text((if (pre == "HOVER") "✔ " else "") + "PAIRAR NO LUGAR") }
                    TextButton(onClick = { askFailsafe = null; onStart(cursor, FailsafeAction.LANDING, withoutStorage) }) { Text((if (pre == "LANDING") "✔ " else "") + "POUSAR NO LUGAR") }
                }
            },
            dismissButton = { TextButton(onClick = { askFailsafe = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun Stat(icon: String, v: String) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text(icon); Text(v, color = Aero.StatInk, fontSize = 13.sp)
}

@Composable
private fun Check(text: String, ok: Boolean) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(if (ok) "✅" else "⚠️"); Spacer(Modifier.width(8.dp)); Text(text, fontSize = 14.sp)
}
