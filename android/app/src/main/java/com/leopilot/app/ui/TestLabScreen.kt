package com.leopilot.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leopilot.app.drone.Telemetry
import com.leopilot.app.testlab.LabState
import com.leopilot.app.testlab.TStatus

/** Simulador Claude: bateria de testes automática que o Claude escreveu, rodando no simulador da DJI. */
@Composable
fun TestLabScreen(lab: LabState, tel: Telemetry, onStart: () -> Unit, onStop: () -> Unit, onBack: () -> Unit, onResend: () -> Unit, onShare: () -> Unit) {
    var props by remember { mutableStateOf(false) }
    var ground by remember { mutableStateOf(false) }
    var fan by remember { mutableStateOf(false) }
    AeroSky {
        Row(Modifier.fillMaxSize().safeArea().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // ---------- painel de controle
            Column(Modifier.width(380.dp).fillMaxHeight().aeroGlass().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, enabled = !lab.running) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = Aero.Ink) }
                    Icon(Icons.Default.Science, null, tint = Aero.Ember, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("Simulador Claude", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Aero.Ink)
                        Text("Bateria de testes automática", fontSize = 12.sp, color = Aero.InkSoft)
                    }
                }
                Text("${lab.cases.size} testes automáticos no simulador (o drone não sai do lugar). O relatório vai para o Drive.",
                    fontSize = 12.sp, color = Aero.Ink, lineHeight = 16.sp)
                if (!lab.running && !lab.finished) {
                    AeroButton("Iniciar bateria de testes", Modifier.fillMaxWidth(), color = Aero.Sun, dark = Aero.Ember, icon = Icons.Default.PlayArrow,
                        enabled = props && ground && tel.connected && tel.battery >= 40 && !tel.isFlying) { onStart() }
                    Text("Drone ${if (tel.connected) "conectado" else "DESCONECTADO"} · bateria ${tel.battery}% (mín. 40%) · ${if (tel.isFlying) "NO AR" else "pousado"}",
                        fontSize = 12.sp, color = if (tel.connected && tel.battery >= 40 && !tel.isFlying) Aero.LeafDark else Aero.Ruby)
                    CheckRow("Hélices REMOVIDAS", props) { props = it }
                    CheckRow("Drone pousado e estável, longe de cabos e pets", ground) { ground = it }
                    CheckRow("Ventilador apontado para o drone", fan) { fan = it }
                    Text("Marque os dois primeiros para liberar o botão. ~25 min; deixe o app aberto e a tela ligada.", fontSize = 11.sp, color = Aero.InkSoft)
                } else {
                    val pass = lab.cases.count { it.status == TStatus.PASS }; val fail = lab.cases.count { it.status == TStatus.FAIL }
                    val done = lab.cases.count { it.status != TStatus.PENDING && it.status != TStatus.RUNNING }
                    Text("$done de ${lab.cases.size} · ✅ $pass · ❌ $fail", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Aero.Ink)
                    LinearProgressIndicator(progress = { done.toFloat() / lab.cases.size }, modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50)), color = Aero.Aqua)
                    Text("Bateria ${tel.battery}% · ${if (lab.tempC.isNaN()) "—" else "%.1f °C".format(lab.tempC)} · ${tel.flightMode.ifBlank { "—" }} · alt ${"%.1f".format(tel.altitude)} m",
                        fontSize = 12.sp, color = if (!lab.tempC.isNaN() && lab.tempC > 50) Aero.Ruby else Aero.InkSoft)
                    if (lab.running) AeroButton("Parar testes (pousa com segurança)", Modifier.fillMaxWidth(), color = Color(0xFFFF6B6B), dark = Aero.Ruby, icon = Icons.Default.Stop) { onStop() }
                    if (lab.finished) {
                        Text(if (fail == 0 && !lab.aborted) "Tudo aprovado. O relatório foi para o Drive." else "Terminou com falhas. O relatório foi para o Drive — avise o Claude.",
                            fontWeight = FontWeight.Bold, color = if (fail == 0 && !lab.aborted) Aero.LeafDark else Aero.Ruby)
                        lab.reportName?.let { Text(it, fontSize = 11.sp, color = Aero.InkSoft) }
                        Text("Reinicie o drone antes de qualquer voo real.", fontSize = 12.sp, color = Aero.Ember, fontWeight = FontWeight.SemiBold)
                        AeroButton("Rodar de novo", Modifier.fillMaxWidth(), enabled = tel.connected && !tel.isFlying) { onStart() }
                    }
                }
                if (!lab.running) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AeroButton("Enviar relatórios ao Drive", Modifier.weight(1f), color = Color(0xFF7FA9D1), dark = Color(0xFF4A76A3), icon = Icons.Default.CloudUpload) { onResend() }
                    AeroButton("Compartilhar", Modifier.weight(0.8f), color = Color(0xFF7FA9D1), dark = Color(0xFF4A76A3), icon = Icons.Default.Share) { onShare() }
                }
                Text("Registro", fontWeight = FontWeight.Bold, color = Aero.Ink, fontSize = 13.sp)
                val ls = rememberLazyListState()
                LaunchedEffect(lab.log.size) { if (lab.log.isNotEmpty()) ls.animateScrollToItem(lab.log.size - 1) }
                LazyColumn(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x140B2240)).padding(6.dp), state = ls) {
                    items(lab.log) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = Aero.Ink) }
                }
            }
            // ---------- lista de testes
            LazyColumn(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(lab.cases, key = { it.id }) { c ->
                    Row(Modifier.fillMaxWidth().aeroGlass(RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(when (c.status) { TStatus.PASS -> "✅"; TStatus.FAIL -> "❌"; TStatus.SKIP -> "⏭"; TStatus.RUNNING -> "⏳"; else -> "○" }, fontSize = 18.sp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, fontWeight = FontWeight.SemiBold, color = Aero.Ink)
                            Text(if (c.detail.isNotBlank()) c.detail else c.what, fontSize = 12.sp, color = if (c.status == TStatus.FAIL) Aero.Ruby else Aero.InkSoft, lineHeight = 15.sp)
                        }
                        if (c.seconds > 0) Text("%.0f s".format(c.seconds), fontSize = 11.sp, color = Aero.InkSoft)
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(value, onChange, colors = CheckboxDefaults.colors(checkedColor = Aero.AquaDark))
        Text(label, color = Aero.Ink, fontSize = 14.sp)
    }
}
