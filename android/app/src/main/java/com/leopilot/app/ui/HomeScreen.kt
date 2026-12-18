package com.leopilot.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leopilot.app.BuildConfig
import com.leopilot.app.drone.Telemetry

val Blue = Color(0xFF2A5CAA)
val Orange = Color(0xFFF07C1B)
val OkGreen = Color(0xFF2E7D32)
val Danger = Color(0xFFD32F2F)

@Composable
fun HomeScreen(ui: UiState, tel: Telemetry, prefs: PilotPrefs, onConnectDrive: () -> Unit, onSync: () -> Unit, onOpen: (MissionItem) -> Unit, onPrefs: (PilotPrefs) -> Unit, onSimulator: (Boolean) -> Unit) {
    var showSettings by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxSize().background(Color(0xFFF4F5F7))) {
        // Coluna de status
        Column(Modifier.width(300.dp).fillMaxHeight().background(Color.White).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.leopilot.app.R.drawable.leo_logo), contentDescription = null, modifier = Modifier.size(48.dp))
                Spacer(Modifier.width(10.dp))
                Text("Leo Pilot", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            }
            Text("v${BuildConfig.VERSION_NAME}", color = Color.Gray, fontSize = 12.sp)
            StatusRow("SDK DJI", tel.sdkRegistered, if (!BuildConfig.HAS_DJI_KEY) "APK sem chave DJI — veja docs/app-android.md" else tel.sdkMessage)
            StatusRow("Controle RC-N1", tel.rcConnected, if (tel.rcConnected) "Conectado" else "Conecte o cabo USB")
            StatusRow("Drone", tel.connected, if (tel.connected) "${tel.productType.replace('_', ' ')} · bateria ${tel.battery}% · GPS ${tel.gpsSatellites}" else "Ligue o drone")
            StatusRow("Google Drive", ui.driveConnected, ui.driveStatus)
            if (!ui.driveConnected) Button(onClick = onConnectDrive, colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Text("Conectar Google Drive") }
            if (prefs.simulator || tel.simulator) Text("⚠ SIMULADOR LIGADO — o drone não decola de verdade. Tire as hélices.", color = Danger, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = { showSettings = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Settings, null); Spacer(Modifier.width(8.dp)); Text("Configurações de segurança")
            }
        }
        // Lista de missões
        Column(Modifier.weight(1f).fillMaxHeight().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Meus voos", fontSize = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                if (ui.syncing) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                IconButton(onClick = onSync) { Icon(Icons.Default.Sync, "Sincronizar") }
            }
            Text("As missões planejadas no site aparecem aqui sozinhas (pasta Leo Pilot do Google Drive) e ficam salvas para usar sem internet.", color = Color.Gray, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            if (ui.missions.isEmpty()) Text("Nenhuma missão ainda. Planeje no site e toque em sincronizar.", Modifier.padding(24.dp), color = Color.Gray)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ui.missions, key = { it.mission.id }) { item ->
                    val m = item.mission
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color.White).clickable { onOpen(item) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(Color(0xFFFDE6D2)), contentAlignment = Alignment.Center) {
                            Text(typeIcon(m.type), color = Orange, fontSize = 20.sp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.name, fontWeight = FontWeight.Medium, fontSize = 16.sp)
                            val st = m.stats
                            Text("${typeName(m.type)} · ${fmtMin(st.optDouble("time"))} · ${m.allWaypoints.size} WP · ${st.optInt("photos")} fotos · ${m.stages.size} etapa(s)", color = Color.Gray, fontSize = 13.sp)
                        }
                        Icon(Icons.Default.ChevronRight, null, tint = Color.Gray)
                    }
                }
            }
        }
    }
    if (showSettings) SettingsDialog(prefs, tel.simulator, onDismiss = { showSettings = false }, onSave = { onPrefs(it); showSettings = false }, onSimulator = onSimulator)
}

@Composable
fun StatusRow(title: String, ok: Boolean, detail: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 5.dp).size(10.dp).clip(CircleShape).background(if (ok) OkGreen else Color(0xFFB0B5BF)))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, fontWeight = FontWeight.Medium)
            Text(detail, color = Color.Gray, fontSize = 12.sp)
        }
    }
}

@Composable
fun SettingsDialog(p: PilotPrefs, simOn: Boolean, onDismiss: () -> Unit, onSave: (PilotPrefs) -> Unit, onSimulator: (Boolean) -> Unit) {
    var s by remember { mutableStateOf(p) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Segurança do voo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberRow("Bateria mínima para continuar (%)", s.batteryMin, 15..60) { s = s.copy(batteryMin = it) }
                SwitchRow("RTH automático com bateria baixa", s.autoRthOnBattery) { s = s.copy(autoRthOnBattery = it) }
                SwitchRow("Parar ao detectar obstáculo", s.obstacleStop) { s = s.copy(obstacleStop = it) }
                NumberRow("Folga mínima sobre o terreno (m)", s.terrainMinClearance, 5..60) { s = s.copy(terrainMinClearance = it) }
                HorizontalDivider()
                SwitchRow("Simulador DJI (hélices fora!)", simOn) { onSimulator(it) }
                Text("O simulador roda a missão dentro do drone, sem decolar de verdade. Use para testar cada missão nova.", fontSize = 12.sp, color = Color.Gray)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(s) }) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
fun SwitchRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f)); Switch(value, onChange)
    }
}

@Composable
fun NumberRow(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        TextButton(onClick = { onChange((value - 5).coerceIn(range)) }) { Text("−5") }
        Text("$value", fontWeight = FontWeight.Bold, color = Blue)
        TextButton(onClick = { onChange((value + 5).coerceIn(range)) }) { Text("+5") }
    }
}

fun typeIcon(t: String) = when (t) { "crosshatch" -> "▩"; "oblique" -> "◈"; "linear" -> "≋"; "waypoint" -> "⟟"; else -> "▦" }
fun typeName(t: String) = when (t) { "crosshatch" -> "Passagem cruzada"; "oblique" -> "Smart oblíquo"; "linear" -> "Mapeamento linear"; "waypoint" -> "Waypoint"; else -> "Mapeamento de área" }
fun fmtMin(s: Double) = if (s.isNaN()) "—" else "%d:%02d".format((s / 60).toInt(), (s % 60).toInt())
