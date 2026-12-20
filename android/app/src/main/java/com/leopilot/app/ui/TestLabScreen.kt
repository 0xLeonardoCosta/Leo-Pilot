package com.leopilot.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leopilot.app.drone.Telemetry
import com.leopilot.app.mission.EngineState
import com.leopilot.app.mission.MissionEngine
import com.leopilot.app.testlab.LabState
import com.leopilot.app.testlab.TStatus
import com.leopilot.app.testlab.TestHooks
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.hypot

private val NO_ENGINE_STATE = MutableStateFlow(EngineState())

/**
 * Simulação de voo: a bateria de 35 testes que o app executa com o drone no chão (o voo é simulado
 * dentro do drone). Mostra ao mesmo tempo a câmera com a rota em realidade aumentada, o que está
 * sendo simulado, a telemetria, os 35 marcos e o registro.
 */
@Composable
fun TestLabScreen(
    lab: LabState, tel: Telemetry, engineFlow: StateFlow<MissionEngine?>,
    onStart: () -> Unit, onStop: () -> Unit, onBack: () -> Unit, onResend: () -> Unit, onShare: () -> Unit,
) {
    val engine by engineFlow.collectAsState()
    val es by (engine?.state ?: NO_ENGINE_STATE).collectAsState()
    var showIntro by remember { mutableStateOf(!lab.running && !lab.finished) }

    if (showIntro && !lab.running) {
        SimulationIntro(lab.cases.size, tel, onBack = onBack, onStart = { showIntro = false; onStart() })
        return
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxSize().safeArea()) {
            // ---------- câmera + realidade aumentada + o que está sendo simulado
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val m = engine?.mission
                if (m != null) VideoWithAr(m, tel, es.takeoffGround, es.stage, es.target, ar = true, modifier = Modifier.fillMaxSize())
                else DroneVideo(Modifier.fillMaxSize())

                Column(Modifier.align(Alignment.TopStart).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!lab.running) {
                            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = Color.White) }
                        }
                        Pill("SIMULAÇÃO DE VOO", Aero.Sun)
                        Spacer(Modifier.width(6.dp))
                        if (m != null) Pill("Missão: ${m.name}", Color(0xFF4A76A3))
                    }
                    val cur = lab.cases.firstOrNull { it.status == TStatus.RUNNING }
                    if (cur != null) Column(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xB0000000)).padding(10.dp).widthIn(max = 460.dp)) {
                        Text("Agora: ${cur.name}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(cur.what, color = Color(0xFFDDE6F0), fontSize = 12.sp, lineHeight = 15.sp)
                    }
                    InjectedFaults()
                    if (engine != null && es.message.isNotBlank()) Text("${es.phase.label} · ${es.message}", color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0x80000000)).padding(horizontal = 8.dp, vertical = 4.dp))
                }
                // telemetria
                SimTelemetry(tel, lab, es, Modifier.align(Alignment.BottomStart).fillMaxWidth())
            }

            // ---------- marcos e registro
            Column(Modifier.width(360.dp).fillMaxHeight().background(Color(0xFFF4FBFF)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val pass = lab.cases.count { it.status == TStatus.PASS }; val fail = lab.cases.count { it.status == TStatus.FAIL }
                val done = lab.cases.count { it.status != TStatus.PENDING && it.status != TStatus.RUNNING }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$done de ${lab.cases.size}", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Aero.Ink, modifier = Modifier.weight(1f))
                    Text("✅ $pass   ❌ $fail", fontWeight = FontWeight.Bold, color = Aero.Ink)
                }
                LinearProgressIndicator(progress = { if (lab.cases.isEmpty()) 0f else done.toFloat() / lab.cases.size }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)), color = Aero.Aqua)
                if (lab.running) AeroButton("Parar (pousa com segurança)", Modifier.fillMaxWidth(), color = Color(0xFFFF6B6B), dark = Aero.Ruby, icon = Icons.Default.Stop) { onStop() }
                if (lab.finished) {
                    Text(if (fail == 0 && !lab.aborted) "Tudo aprovado. Relatório enviado ao Drive." else "Terminou com falhas — relatório no Drive, avise o Claude.",
                        fontWeight = FontWeight.Bold, fontSize = 13.sp, color = if (fail == 0 && !lab.aborted) Aero.LeafDark else Aero.Ruby)
                    Text("Reinicie o drone antes de voar de verdade.", fontSize = 12.sp, color = Aero.Ember, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AeroButton("Reenviar", Modifier.weight(1f), color = Color(0xFF7FA9D1), dark = Color(0xFF4A76A3), icon = Icons.Default.CloudUpload) { onResend() }
                        AeroButton("Compartilhar", Modifier.weight(1f), color = Color(0xFF7FA9D1), dark = Color(0xFF4A76A3), icon = Icons.Default.Share) { onShare() }
                    }
                    AeroButton("Rodar de novo", Modifier.fillMaxWidth(), enabled = tel.connected && !tel.isFlying) { showIntro = true }
                }
                // os 35 marcos
                val listState = rememberLazyListState()
                val runningIdx = lab.cases.indexOfFirst { it.status == TStatus.RUNNING }
                LaunchedEffect(runningIdx) { if (runningIdx >= 0) listState.animateScrollToItem(maxOf(0, runningIdx - 2)) }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    items(lab.cases, key = { it.id }) { c ->
                        val running = c.status == TStatus.RUNNING
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(if (running) Color(0x3300B4E6) else Color(0x0D0B2240)).padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(when (c.status) { TStatus.PASS -> "✅"; TStatus.FAIL -> "❌"; TStatus.SKIP -> "⏭"; TStatus.RUNNING -> "⏳"; else -> "○" }, fontSize = 14.sp)
                            Spacer(Modifier.width(6.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.name, fontWeight = if (running) FontWeight.Bold else FontWeight.SemiBold, fontSize = 13.sp, color = Aero.Ink)
                                if (c.detail.isNotBlank()) Text(c.detail, fontSize = 11.sp, lineHeight = 13.sp, color = if (c.status == TStatus.FAIL) Aero.Ruby else Aero.InkSoft, maxLines = 2)
                            }
                            if (c.seconds > 0) Text("%.0f s".format(c.seconds), fontSize = 10.sp, color = Aero.InkSoft)
                        }
                    }
                }
                // registro
                Text("Registro", fontWeight = FontWeight.Bold, color = Aero.Ink, fontSize = 12.sp)
                val ls = rememberLazyListState()
                LaunchedEffect(lab.log.size) { if (lab.log.isNotEmpty()) ls.animateScrollToItem(lab.log.size - 1) }
                LazyColumn(Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF101722)).padding(6.dp), state = ls) {
                    items(lab.log) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = Color(0xFFB8F2C8), lineHeight = 12.sp) }
                }
            }
        }
    }
}

/** Explicação e confirmações antes de começar. */
@Composable
private fun SimulationIntro(count: Int, tel: Telemetry, onBack: () -> Unit, onStart: () -> Unit) {
    var props by remember { mutableStateOf(false) }
    var fan by remember { mutableStateOf(false) }
    var ground by remember { mutableStateOf(false) }
    val droneOk = tel.connected && tel.battery >= 40 && !tel.isFlying
    AeroSky {
        Column(Modifier.fillMaxSize().safeArea().padding(16.dp).aeroGlass().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = Aero.Ink) }
                Icon(Icons.Default.Science, null, tint = Aero.Ember, modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(10.dp))
                Text("Simulação de voo", fontWeight = FontWeight.Bold, fontSize = 24.sp, color = Aero.Ink)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1.2f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    InfoBlock("Para que serve", "Testar o comportamento do app com o seu drone — controle, missão sobre o relevo, checkpoint, retornos, bateria, vento, GPS, obstáculo, perda de sinal — para que não haja surpresa no voo real. São $count testes automáticos; o relatório vai para o Google Drive.")
                    InfoBlock("Como funciona", "O drone fica parado no chão e o voo acontece dentro dele (GPS, altura e velocidade simulados). Na tela você acompanha a câmera com a rota em realidade aumentada, o teste em andamento, o que está sendo simulado e a telemetria.")
                    InfoBlock("⚠ Antes de começar", "TIRE AS HÉLICES: os motores podem girar. Coloque um VENTILADOR em cima do drone: a simulação leva cerca de 11 minutos com o drone ligado e parado, sem o vento do voo para resfriar — ele pode superaquecer. Se passar de 60 °C, a simulação para sozinha.", warn = true)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Confirme para liberar", fontWeight = FontWeight.Bold, color = Aero.Ink)
                    Check("Hélices REMOVIDAS", props) { props = it }
                    Check("Ventilador ligado em cima do drone", fan) { fan = it }
                    Check("Drone no chão, estável, longe de cabos e pets", ground) { ground = it }
                    Spacer(Modifier.height(4.dp))
                    Text("Drone ${if (tel.connected) "conectado" else "DESCONECTADO"} · bateria ${if (tel.battery < 0) "—" else "${tel.battery}%"} (mín. 40%) · ${if (tel.isFlying) "NO AR" else "no chão"}",
                        fontSize = 12.sp, color = if (droneOk) Aero.LeafDark else Aero.Ruby)
                    AeroButton("Iniciar simulação", Modifier.fillMaxWidth(), color = Aero.Sun, dark = Aero.Ember, icon = Icons.Default.PlayArrow,
                        enabled = props && fan && ground && droneOk) { onStart() }
                    Text("Deixe o app aberto e a tela ligada. Ao terminar, reinicie o drone antes de voar.", fontSize = 11.sp, color = Aero.InkSoft)
                }
            }
        }
    }
}

@Composable
private fun InfoBlock(title: String, text: String, warn: Boolean = false) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (warn) Color(0x26FF9F1C) else Color(0x0D0B2240))
        .then(if (warn) Modifier.border(1.dp, Aero.Ember, RoundedCornerShape(14.dp)) else Modifier).padding(12.dp)) {
        Text(title, fontWeight = FontWeight.Bold, color = if (warn) Color(0xFF8A3B00) else Aero.Ink)
        Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = if (warn) Color(0xFF8A3B00) else Aero.Ink)
    }
}

@Composable
private fun Check(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(value, onChange, colors = CheckboxDefaults.colors(checkedColor = Aero.AquaDark))
        Text(label, color = Aero.Ink, fontSize = 14.sp)
    }
}

/** Falhas que a simulação está injetando agora (vento, GPS, obstáculo, morro, direção). */
@Composable
private fun InjectedFaults() {
    var faults by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) {
        while (true) {
            faults = buildList {
                TestHooks.wind?.let { add("🌬 Vento simulado ${"%.0f".format(it)} m/s") }
                TestHooks.gps?.let { add("🛰 GPS simulado: $it satélites") }
                TestHooks.obstacle?.let { add("🧱 Obstáculo simulado a ${"%.0f".format(it)} m") }
                if (TestHooks.groundBias != 0.0) add("⛰ Terreno ${"%+.0f".format(TestHooks.groundBias)} m acima do modelo")
                if (TestHooks.flipVelocity) add("↔ Direção do drone invertida")
            }
            delay(400)
        }
    }
    if (faults.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        faults.forEach { Text(it, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xD0C92C55)).padding(horizontal = 10.dp, vertical = 5.dp)) }
    }
}

@Composable
private fun SimTelemetry(tel: Telemetry, lab: LabState, es: EngineState, modifier: Modifier) {
    val hot = !lab.tempC.isNaN() && lab.tempC > 50
    Row(modifier.background(Color(0xB0000000)).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
        T("Bateria", if (tel.battery < 0) "—" else "${tel.battery}%")
        T("Temp.", if (lab.tempC.isNaN()) "—" else "%.1f °C".format(lab.tempC), if (hot) Aero.Ruby else Color.White)
        T("Altura", "%.1f m".format(tel.altitude))
        T("Veloc.", "%.1f m/s".format(hypot(tel.vNorth, tel.vEast)))
        T("Rumo", "%.0f°".format(tel.yaw))
        T("GPS", "${tel.gpsSatellites}")
        T("Modo", tel.flightMode.ifBlank { "—" }.replace('_', ' '))
        if (es.totalWaypoints > 0) T("WP", "${es.target}/${es.stageWaypoints}")
        if (es.photos > 0) T("Fotos", "${es.photos}")
    }
}

@Composable
private fun T(label: String, v: String, color: Color = Color.White) = Column {
    Text(label, color = Color(0xFFAAB6C4), fontSize = 10.sp)
    Text(v, color = color, fontWeight = FontWeight.Bold, fontSize = 14.sp)
}
