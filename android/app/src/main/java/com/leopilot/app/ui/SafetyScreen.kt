package com.leopilot.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leopilot.app.drone.Telemetry

/**
 * Central de Segurança: cada regra com explicação em linguagem simples.
 * As alterações valem na hora (são salvas automaticamente) e passam a valer no próximo início ou retomada.
 */
@Composable
fun SafetyScreen(
    prefs: PilotPrefs, tel: Telemetry, missions: List<MissionItem>, selected: MissionItem?,
    onChange: (PilotPrefs) -> Unit, onSimulator: (Boolean, MissionItem?) -> Unit, onBack: () -> Unit, onTestLab: () -> Unit,
) {
    var simAt by remember { mutableStateOf(selected ?: missions.firstOrNull()) }
    val p = prefs
    fun set(f: (PilotPrefs) -> PilotPrefs) = onChange(f(p))

    AeroSky {
        Column(Modifier.fillMaxSize().safeArea().padding(horizontal = 12.dp, vertical = 8.dp)) {
            // cabeçalho
            Row(Modifier.fillMaxWidth().aeroGlass(RoundedCornerShape(20.dp)).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = Aero.Ink) }
                Icon(Icons.Default.Shield, null, tint = Aero.AquaDark, modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Central de Segurança", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Aero.Ink)
                    Text("Tudo é salvo automaticamente e vale a partir do próximo início ou retomada da missão.", fontSize = 12.sp, color = Aero.InkSoft)
                }
                AeroButton("Restaurar padrões", color = Color(0xFF7FA9D1), dark = Color(0xFF4A76A3), icon = Icons.Default.Restore) { onChange(PilotPrefs(simulator = p.simulator)) }
            }
            Spacer(Modifier.height(10.dp))

            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {

                // ================= SIMULADOR CLAUDE
                Section(Icons.Default.Psychology, "Simulador Claude", "Bateria de testes automática de todas as funções", accent = Aero.Ember) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1.4f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Bullet("Testes escritos pelo Claude que o app executa sozinho no simulador: decolagem, eixos, altitude, rumo, missão sobre relevo, pausa, checkpoint, voo livre e volta ao ponto, RTH do drone, bateria, vento, GPS, raio, obstáculo, terreno, perda de sinal, troca de etapa e caixa preta.")
                            Bullet("O relatório vai para o Google Drive; o Claude lê e corrige o que falhar.")
                            Bullet("Hélices fora e ventilador ligado. Duração ~25 min.", warn = true)
                        }
                        AeroButton("Abrir Simulador Claude", Modifier.weight(1f), color = Aero.Sun, dark = Aero.Ember, icon = Icons.Default.Science) { onTestLab() }
                    }
                }

                // ================= SIMULADOR
                Section(Icons.Default.Science, "Simulador DJI", "Teste a missão inteira sem decolar de verdade", accent = Aero.Sun) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1.2f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Bullet("O drone fica parado no chão, mas \"voa\" por dentro: GPS, altura e velocidade são simulados no local da missão.")
                            Bullet("Serve para conferir a rota, as fotos, a pausa, o manual, o RTH e a caixa preta antes do voo real.")
                            Bullet("Os motores podem girar: TIRE AS HÉLICES antes de ligar.", warn = true)
                            Bullet("No simulador, a parada por obstáculo é ignorada (os sensores veem a sala de verdade); fica só registrada.")
                            Bullet("Ao terminar: desligue aqui e reinicie o drone antes de voar de verdade.", warn = true)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val on = tel.simulator
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(14.dp).clip(CircleShape).background(if (on) Aero.Sun else Color(0xFFB0BAC5)))
                                Spacer(Modifier.width(8.dp))
                                Text(if (on) "Simulador LIGADO no drone" else if (tel.connected) "Simulador desligado" else "Drone desconectado", fontWeight = FontWeight.Bold, color = Aero.Ink)
                            }
                            Text("Simular no local da missão:", fontSize = 12.sp, color = Aero.InkSoft)
                            if (missions.isEmpty()) Text("Nenhuma missão ainda — planeje uma no site.", fontSize = 12.sp, color = Aero.Ruby)
                            missions.take(4).forEach { m ->
                                val sel = simAt?.mission?.id == m.mission.id
                                Text((if (sel) "● " else "○ ") + m.mission.name, fontSize = 13.sp, color = if (sel) Aero.AquaDark else Aero.Ink, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (sel) Color(0x2200B4E6) else Color.Transparent).clickable { simAt = m }.padding(6.dp))
                            }
                            if (on) AeroButton("Desligar simulador", Modifier.fillMaxWidth(), color = Color(0xFF8FA3B8), dark = Color(0xFF5B6F86), icon = Icons.Default.PowerSettingsNew) { onSimulator(false, null) }
                            else AeroButton("Ligar simulador", Modifier.fillMaxWidth(), color = Aero.Sun, dark = Aero.Ember, enabled = tel.connected && simAt != null, icon = Icons.Default.PlayArrow) { onSimulator(true, simAt) }
                            if (!tel.connected) Text("Ligue o drone e o RC-N1 para usar o simulador.", fontSize = 11.sp, color = Aero.InkSoft)
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // ================= ANTES DE DECOLAR
                    Section(Icons.Default.FactCheck, "Antes de decolar", "Checklist da tela da missão", Modifier.weight(1f)) {
                        Setting("Bateria mínima para decolar", "A missão só começa com a bateria do drone pelo menos neste nível.") { Stepper(p.takeoffBatteryMin, 5, 30..100, "%") { v -> set { it.copy(takeoffBatteryMin = v) } } }
                        Setting("Satélites de GPS mínimos", "Com menos satélites a posição fica imprecisa. 10 é seguro; abaixo de 8 evite voar.") { Stepper(p.gpsMin, 1, 6..20, "") { v -> set { it.copy(gpsMin = v) } } }
                        Setting("Bloquear o início se o checklist falhar", "Desligado: o app só avisa e deixa você decidir.") { Switch(p.blockPreflight, { v -> set { it.copy(blockPreflight = v) } }, colors = sw()) }
                    }
                    // ================= BATERIA EM VOO
                    Section(Icons.Default.BatteryChargingFull, "Bateria durante o voo", "Quando parar e voltar", Modifier.weight(1f)) {
                        Setting("Reserva para voltar", "Quando a bateria chegar a este nível, a missão para, o ponto é salvo e o drone volta para casa. Se o próprio drone calcular que precisa de mais para voltar (pela distância), o app usa o maior valor + 10%.") { Stepper(p.batteryMin, 5, 15..60, "%") { v -> set { it.copy(batteryMin = v) } } }
                        Setting("Voltar sozinho ao chegar na reserva", "Ligado: o drone volta na hora e você pode cancelar o retorno na tela. Desligado: o drone só para e pergunta.") { Switch(p.autoRthOnBattery, { v -> set { it.copy(autoRthOnBattery = v) } }, colors = sw()) }
                        Setting("Aviso antecipado", "Bipa quando faltar esta margem para a reserva (ex.: reserva 30% + 10 → bipa em 40%).") { Stepper(p.batteryWarnMargin, 5, 0..30, "%") { v -> set { it.copy(batteryWarnMargin = v) } } }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // ================= RETORNO
                    Section(Icons.Default.Home, "Retorno para casa (RTH)", "Para onde e como o drone volta", Modifier.weight(1f)) {
                        Setting("Se o sinal do controle cair", "Sem sinal o celular não comanda o drone; ele faz isto sozinho. Fica pré-marcado na pergunta antes de cada voo. Quando o sinal volta, o app pergunta se quer continuar, criar um checkpoint, voltar ou pilotar.") {
                            Choice(listOf("GOHOME" to "Voltar", "HOVER" to "Pairar", "LANDING" to "Pousar"), p.failsafe) { v -> set { it.copy(failsafe = v) } }
                        }
                        Setting("Altura de retorno", "Automática: calculada para passar acima de todo o terreno da missão + altura de voo + 10 m (recomendado em área com morro ou mata). Fixa: sempre a altura escolhida.") {
                            Choice(listOf("auto" to "Automática", "fixa" to "Fixa"), if (p.rthAuto) "auto" else "fixa") { v -> set { it.copy(rthAuto = v == "auto") } }
                        }
                        if (!p.rthAuto) Setting("Altura fixa de retorno", "Acima do ponto de decolagem.") { Stepper(p.rthHeight, 5, 20..120, "m") { v -> set { it.copy(rthHeight = v) } } }
                    }
                    // ================= LIMITES
                    Section(Icons.Default.Fence, "Limites (gravados no drone)", "O drone não passa disto, nem no manual", Modifier.weight(1f)) {
                        Setting("Altura máxima", "Acima do ponto de decolagem. No Brasil o limite legal é 120 m acima do solo (DECEA/ANAC).") { Stepper(p.heightLimit, 10, 20..120, "m") { v -> set { it.copy(heightLimit = v) } } }
                        Setting("Limitar a distância da casa", "Cerca virtual: o drone não se afasta mais que o raio abaixo. A missão também para e pergunta se chegar nele.") { Switch(p.distanceLimitOn, { v -> set { it.copy(distanceLimitOn = v) } }, colors = sw()) }
                        if (p.distanceLimitOn) Setting("Raio máximo", "Mantenha o drone à vista: em área urbana 500–1000 m costuma ser o limite prático.") { Stepper(p.distanceLimit, 100, 100..8000, "m") { v -> set { it.copy(distanceLimit = v) } } }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // ================= OBSTÁCULOS E TERRENO
                    Section(Icons.Default.Sensors, "Obstáculos e terreno", "Evitar bater em algo", Modifier.weight(1f)) {
                        Setting("Parar ao detectar obstáculo", "Usa os sensores do Mini 3 Pro (frente, trás e embaixo — ele NÃO enxerga dos lados). O drone para, apita e pergunta: voltar para casa ou assumir manual.") { Switch(p.obstacleStop, { v -> set { it.copy(obstacleStop = v) } }, colors = sw()) }
                        if (p.obstacleStop) Setting("Distância de parada", "Para se algo aparecer mais perto que isso à frente do movimento. Em velocidade alta o app aumenta sozinho (1,5 s de voo + 3 m).") { Stepper(p.obstacleDistance, 1, 3..20, "m") { v -> set { it.copy(obstacleDistance = v) } } }
                        Setting("Proteção pelo terreno", "Compara a altura real do drone com o modelo de terreno baixado no site. Protege quando o relevo é mais alto do que o mapa previa.") { Switch(p.terrainCheck, { v -> set { it.copy(terrainCheck = v) } }, colors = sw()) }
                        if (p.terrainCheck) Setting("Altura mínima sobre o terreno", "Se o drone ficar mais perto do chão do que isso (pelo modelo), ele para e pergunta. Ex.: voo planejado a 70 m e mínimo 15 m → só para se ficar a menos de 15 m do solo.") { Stepper(p.terrainMinClearance, 5, 5..60, "m") { v -> set { it.copy(terrainMinClearance = v) } } }
                    }
                    // ================= CLIMA E SINAL
                    Section(Icons.Default.Air, "Vento e sinal", "Condições do voo", Modifier.weight(1f)) {
                        Setting("Vento máximo", "Acima disso a missão para e pergunta. O Mini 3 Pro resiste a até ~10,7 m/s; para fotos nítidas, prefira até 8 m/s.") { Stepper(p.windMax, 1, 4..12, "m/s") { v -> set { it.copy(windMax = v) } } }
                        Setting("Aviso de sinal fraco", "Bipa quando a qualidade do rádio cair abaixo disso (a missão continua). Aproxime-se ou ganhe altura.") { Stepper(p.signalWarn, 5, 10..80, "%") { v -> set { it.copy(signalWarn = v) } } }
                    }
                }

                // ================= SEMPRE ATIVAS
                Section(Icons.Default.VerifiedUser, "Proteções sempre ativas", "Não dá para desligar", accent = Aero.Leaf) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Bullet("Mexer em qualquer stick do RC-N1 devolve o controle na hora (modo manual) e salva o ponto.")
                            Bullet("Botão de pausa do RC-N1 ou mudar o seletor C/N/S também para a missão.")
                            Bullet("Perda de sinal: ponto salvo; quando o sinal volta, o app pergunta o que fazer.")
                            Bullet("Pausar, checkpoint, retomar daqui ou do próximo waypoint a qualquer momento.")
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Bullet("Se o drone não se mover na direção comandada (eixo trocado, vento muito forte), ele para e avisa.")
                            Bullet("O retorno por bateria baixa e o pouso por bateria crítica do próprio drone ficam sempre ligados.")
                            Bullet("Missões maiores que uma bateria: pausa automática e retomada do ponto salvo, com histórico das trocas.")
                            Bullet("Caixa preta: grava todo voo e envia a análise para o Google Drive.")
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

// ------------------------------------------------------------------ peças

@Composable
private fun Section(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier, accent: Color = Aero.AquaDark, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.aeroGlass().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.75f), accent))).glossTop(0.45f), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Aero.Ink)
                Text(subtitle, fontSize = 12.sp, color = Aero.InkSoft)
            }
        }
        content()
    }
}

@Composable
private fun Setting(title: String, explanation: String, control: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x0D0B2240)).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontWeight = FontWeight.SemiBold, color = Aero.Ink, modifier = Modifier.weight(1f))
            control()
        }
        Text(explanation, fontSize = 12.sp, color = Aero.InkSoft, lineHeight = 16.sp)
    }
}

@Composable
private fun Stepper(value: Int, step: Int, range: IntRange, unit: String, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SmallRound("−") { onChange((value - step).coerceIn(range)) }
        Text("$value${if (unit.isNotEmpty()) " $unit" else ""}", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Aero.AquaDark, modifier = Modifier.widthIn(min = 70.dp).padding(horizontal = 6.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        SmallRound("+") { onChange((value + step).coerceIn(range)) }
    }
}

@Composable
private fun SmallRound(t: String, onClick: () -> Unit) {
    Box(Modifier.size(34.dp).shadow(3.dp, CircleShape).clip(CircleShape).background(Brush.verticalGradient(listOf(Color(0xFF7FDBFF), Aero.AquaDark))).glossTop(0.4f).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(t, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}

@Composable
private fun Choice(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(50)).border(1.dp, Color(0x5500B4E6), RoundedCornerShape(50))) {
        options.forEach { (v, label) ->
            val sel = v == selected
            Text(label, color = if (sel) Color.White else Aero.Ink, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, fontSize = 13.sp,
                modifier = Modifier.background(if (sel) Brush.verticalGradient(listOf(Aero.Aqua, Aero.AquaDark)) else Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent)))
                    .clickable { onSelect(v) }.padding(horizontal = 12.dp, vertical = 7.dp))
        }
    }
}

@Composable
private fun Bullet(text: String, warn: Boolean = false) {
    Row {
        Text(if (warn) "⚠ " else "• ", color = if (warn) Aero.Ember else Aero.AquaDark, fontWeight = FontWeight.Bold)
        Text(text, fontSize = 13.sp, color = if (warn) Color(0xFF8A3B00) else Aero.Ink, fontWeight = if (warn) FontWeight.SemiBold else FontWeight.Normal, lineHeight = 17.sp)
    }
}

@Composable
private fun sw() = SwitchDefaults.colors(checkedTrackColor = Aero.Aqua)
