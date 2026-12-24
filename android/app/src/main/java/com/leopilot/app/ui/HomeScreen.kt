package com.leopilot.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leopilot.app.BuildConfig
import com.leopilot.app.R
import com.leopilot.app.drone.Telemetry

val Blue get() = Aero.AquaDark
val Orange get() = Aero.Ember
val OkGreen get() = Aero.LeafDark
val Danger get() = Aero.Ruby

@Composable
fun HomeScreen(ui: UiState, tel: Telemetry, onConnectDrive: () -> Unit, onSignOut: () -> Unit, onSync: () -> Unit, onOpen: (MissionItem) -> Unit, onSafety: () -> Unit, onPlanner: (String?) -> Unit, theme: ThemeMode, onTheme: () -> Unit) {
    var confirmSignOut by remember { mutableStateOf(false) }
    if (confirmSignOut) AlertDialog(
        onDismissRequest = { confirmSignOut = false },
        title = { Text("Sair da conta?") },
        text = { Text("Os voos sincronizados saem deste celular, mas continuam no seu Google Drive. Checkpoints em aberto deixam de valer até você entrar de novo.") },
        confirmButton = { TextButton(onClick = { confirmSignOut = false; onSignOut() }) { Text("Sair") } },
        dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancelar") } },
    )
    AeroSky {
        Row(Modifier.fillMaxSize().safeArea().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            // Painel de status (vidro)
            Column(Modifier.width(310.dp).fillMaxHeight().aeroGlass().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.leo_logo), null, Modifier.size(56.dp).shadow(8.dp, RoundedCornerShape(14.dp)))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Leo Pilot", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Aero.Ink)
                        Text("v${BuildConfig.VERSION_NAME}", color = Aero.InkSoft, fontSize = 12.sp)
                    }
                }
                StatusRow("SDK DJI", tel.sdkRegistered, if (!BuildConfig.HAS_DJI_KEY) "APK sem chave DJI" else tel.sdkMessage)
                StatusRow("Controle RC-N1", tel.rcConnected, if (tel.rcConnected) "Conectado" else "Conecte o cabo USB")
                StatusRow("Drone", tel.connected, if (tel.connected) "${com.leopilot.app.drone.DroneSupport.name(tel.productType)} · 🔋 ${tel.battery}% · GPS ${tel.gpsSatellites}" else "Ligue o drone")
                StatusRow("Google Drive", ui.driveConnected, ui.driveStatus)
                if (!ui.driveConnected) AeroButton("Entrar com Google", Modifier.fillMaxWidth(), icon = Icons.Default.CloudSync, onClick = onConnectDrive)
                else TextButton(onClick = { confirmSignOut = true }) { Text("Sair da conta", color = Aero.InkSoft, fontSize = 13.sp) }
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onTheme).padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (Aero.dark) Icons.Default.DarkMode else Icons.Default.LightMode, null, tint = Aero.AquaDark, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Tema: ${theme.label}", color = Aero.Ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(if (theme == ThemeMode.AUTO) "escuro das 18h às 6h · toque para trocar" else "toque para trocar", color = Aero.InkSoft, fontSize = 11.sp)
                    }
                }
                AeroButton("Central de Segurança", Modifier.fillMaxWidth(), color = Color(0xFF5B7FA6), dark = Color(0xFF34557D), icon = Icons.Default.Shield) { onSafety() }
            }
            // Missões
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Meus voos", fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), style = Aero.onVideo)
                    if (ui.syncing) CircularProgressIndicator(Modifier.size(24.dp), color = Aero.OnDark, strokeWidth = 3.dp)
                    Spacer(Modifier.width(8.dp))
                    AeroButton("Criar voo", icon = Icons.Default.Add, onClick = { onPlanner(NEW_MISSION) })
                    Spacer(Modifier.width(8.dp))
                    AeroBubble(Icons.Default.Sync, Aero.Aqua, "Sincronizar", 52.dp, onClick = onSync)
                }
                Text("Crie aqui (Criar voo) ou no site; o lápis edita um voo. As missões ficam no celular para usar sem internet e vão ao Drive.", fontSize = 14.sp, style = Aero.onVideo)
                Spacer(Modifier.height(12.dp))
                if (ui.missions.isEmpty()) Text("Nenhuma missão ainda. Toque em Criar voo para fazer a primeira.", Modifier.aeroGlass().padding(24.dp), color = Aero.InkSoft)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
                    items(ui.missions, key = { it.mission.id }) { item ->
                        val m = item.mission
                        Row(Modifier.fillMaxWidth().aeroGlass(RoundedCornerShape(20.dp)).clickable { onOpen(item) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            MissionTypeIcon(m.type, 52.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(m.name, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = Aero.Ink)
                                val st = m.stats
                                Text("${typeName(m.type)} · ⏱ ${fmtMin(st.optDouble("time"))} · 📍 ${m.allWaypoints.size} · 📷 ${st.optInt("photos")} · ${m.stages.size} etapa(s)", color = Aero.InkSoft, fontSize = 13.sp)
                            }
                            IconButton(onClick = { onPlanner(m.id) }) { Icon(Icons.Default.Edit, "Editar no planejador", tint = Aero.AquaDark) }
                            Icon(Icons.Default.ChevronRight, null, tint = Aero.AquaDark)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StatusRow(title: String, ok: Boolean, detail: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 4.dp).size(14.dp).shadow(3.dp, CircleShape).clip(CircleShape)
            .background(Brush.radialGradient(if (ok) listOf(Color(0xFFB8FF8F), Aero.LeafDark) else listOf(Color(0xFFE3E8EE), Color(0xFF9AA6B2))))
            .border(1.dp, Color(0xCCFFFFFF), CircleShape))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, fontWeight = FontWeight.SemiBold, color = Aero.Ink)
            Text(detail, color = Aero.InkSoft, fontSize = 12.sp)
        }
    }
}

@Composable
fun SwitchRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Aero.Ink)
        Switch(value, onChange, colors = SwitchDefaults.colors(checkedTrackColor = Aero.Aqua))
    }
}

@Composable
fun NumberRow(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Aero.Ink)
        TextButton(onClick = { onChange((value - 5).coerceIn(range)) }) { Text("−5") }
        Text("$value", fontWeight = FontWeight.Bold, color = Aero.AquaDark, style = TextStyle(fontSize = 18.sp))
        TextButton(onClick = { onChange((value + 5).coerceIn(range)) }) { Text("+5") }
    }
}

fun typeIcon(t: String) = when (t) { "crosshatch" -> "▩"; "oblique" -> "◈"; "linear" -> "≋"; "waypoint" -> "⟟"; else -> "▦" }
fun typeName(t: String) = when (t) { "crosshatch" -> "Passagem cruzada"; "oblique" -> "Smart oblíquo"; "linear" -> "Mapeamento linear"; "waypoint" -> "Waypoint"; else -> "Mapeamento de área" }
fun fmtMin(s: Double) = if (s.isNaN()) "—" else "%d:%02d".format((s / 60).toInt(), (s % 60).toInt())
