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
    onChange: (PilotPrefs) -> Unit, onBack: () -> Unit, onTestLab: () -> Unit,
) {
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
                AeroButton("Restaurar padrões", color = Color(0xFF7FA9D1), dark = Color(0xFF4A76A3), icon = Icons.Default.Restore) { onChange(PilotPrefs()) }
            }
            Spacer(Modifier.height(10.dp))

            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {

                // ================= SIMULAÇÃO DE VOO
                Section(Icons.Default.Science, "Simulação de voo", "Testa o app com o seu drone antes do voo real", accent = Aero.Ember) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1.4f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Bullet("35 testes automáticos com o drone no chão: controle, missão sobre o relevo, checkpoint, retornos, bateria, vento, GPS, obstáculo e perda de sinal. Você acompanha pela câmera com realidade aumentada.")
                            Bullet("Hélices fora e ventilador em cima do drone. Cerca de 11 minutos.", warn = true)
                        }
                        AeroButton("Abrir simulação", Modifier.weight(1f), color = Aero.Sun, dark = Aero.Ember, icon = Icons.Default.PlayArrow) { onTestLab() }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // ================= BATERIA
                    Section(Icons.Default.BatteryChargingFull, "Bateria", "Decolar e voltar com folga", Modifier.weight(1f)) {
                        Setting("Mínima para decolar", "A missão só começa com a bateria pelo menos neste nível.") { Stepper(p.takeoffBatteryMin, 5, 30..100, "%") { v -> set { it.copy(takeoffBatteryMin = v) } } }
                        Setting("Reserva para voltar", "Ao chegar neste nível o ponto é salvo e o drone volta para casa na hora (sempre ligado). Se o drone calcular que precisa de mais pela distância, vale o maior valor + 10%.") { Stepper(p.batteryMin, 5, 15..60, "%") { v -> set { it.copy(batteryMin = v) } } }
                    }
                    // ================= RETORNO
                    Section(Icons.Default.Home, "Retorno e perda de sinal", "O que o drone faz sozinho", Modifier.weight(1f)) {
                        Setting("Se o sinal do controle cair", "Pré-marcado na pergunta antes de cada voo. Quando o sinal volta, o app pergunta se quer continuar, voltar ao checkpoint, voltar para casa ou pilotar.") {
                            Choice(listOf("GOHOME" to "Voltar", "HOVER" to "Pairar", "LANDING" to "Pousar"), p.failsafe) { v -> set { it.copy(failsafe = v) } }
                        }
                        Setting("Altura de retorno", "Automática: acima de todo o terreno da missão + altura de voo + 10 m (recomendado). Fixa: sempre a altura escolhida.") {
                            Choice(listOf("auto" to "Automática", "fixa" to "Fixa"), if (p.rthAuto) "auto" else "fixa") { v -> set { it.copy(rthAuto = v == "auto") } }
                        }
                        if (!p.rthAuto) Setting("Altura fixa de retorno", "Acima do ponto de decolagem. Precisa passar acima de prédios e árvores.") { Stepper(p.rthHeight, 5, 20..120, "m") { v -> set { it.copy(rthHeight = v) } } }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // ================= LIMITES
                    Section(Icons.Default.Fence, "Limites (gravados no drone)", "Valem também no manual", Modifier.weight(1f)) {
                        Setting("Altura máxima", "Acima da decolagem. No Brasil o limite é 120 m acima do solo.") { Stepper(p.heightLimit, 10, 20..120, "m") { v -> set { it.copy(heightLimit = v) } } }
                        Setting("Raio máximo da casa", "Cerca virtual: o drone não passa disso e a missão para e pergunta. Mantenha o drone à vista.") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (p.distanceLimitOn) Stepper(p.distanceLimit, 100, 100..8000, "m") { v -> set { it.copy(distanceLimit = v) } }
                                Switch(p.distanceLimitOn, { v -> set { it.copy(distanceLimitOn = v) } }, colors = sw())
                            }
                        }
                    }
                    // ================= DURANTE O VOO
                    Section(Icons.Default.Sensors, "Durante o voo", "Quando parar e perguntar", Modifier.weight(1f)) {
                        Setting("Parar diante de obstáculo", "Sensores da frente, de trás e de baixo (o Mini 3 Pro, por exemplo, não vê dos lados): para a 6 m, apita e pergunta.") { Switch(p.obstacleStop, { v -> set { it.copy(obstacleStop = v) } }, colors = sw()) }
                        Setting("Proteção pelo terreno", "Para e pergunta se o drone ficar a menos de 15 m do solo pelo modelo de terreno (relevo mais alto que o previsto).") { Switch(p.terrainCheck, { v -> set { it.copy(terrainCheck = v) } }, colors = sw()) }
                        Setting("Vento máximo", "Acima disso a missão para e pergunta. Para fotos nítidas, até 8 m/s.") { Stepper(p.windMax, 1, 4..12, "m/s") { v -> set { it.copy(windMax = v) } } }
                    }
                }

                // ================= SEMPRE ATIVAS
                Section(Icons.Default.VerifiedUser, "Sempre ativas", "Não dá para desligar", accent = Aero.Leaf) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Bullet("Mexer em qualquer stick, no botão de pausa ou no seletor C/N/S do RC-N1 devolve o controle na hora e salva o ponto.")
                            Bullet("Checklist antes de decolar: GPS (mín. 10 satélites), bateria e posição. Sem ele a missão não começa.")
                            Bullet("Sinal fraco (abaixo de 40%): o app bipa e avisa.")
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Bullet("Drone indo para o lado errado: para e avisa.")
                            Bullet("Retorno por bateria baixa e pouso por bateria crítica do próprio drone.")
                            Bullet("Caixa preta em todo voo, com a análise enviada ao Google Drive.")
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
                Icon(icon, null, tint = Aero.OnDark, modifier = Modifier.size(22.dp))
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
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Aero.Tint).padding(10.dp)) {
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
    Box(Modifier.size(34.dp).shadow(3.dp, CircleShape).clip(CircleShape).background(Brush.verticalGradient(listOf(Aero.fill(Color(0xFF7FDBFF)), Aero.fill(Color(0xFF0077B8))))).glossTop(0.4f).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(t, color = Aero.OnDark, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}

@Composable
private fun Choice(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(50)).border(1.dp, Color(0x5500B4E6), RoundedCornerShape(50))) {
        options.forEach { (v, label) ->
            val sel = v == selected
            Text(label, color = if (sel) Aero.OnDark else Aero.Ink, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, fontSize = 13.sp,
                modifier = Modifier.background(if (sel) Brush.verticalGradient(listOf(Aero.fill(Color(0xFF00B4E6)), Aero.fill(Color(0xFF0077B8)))) else Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent)))
                    .clickable { onSelect(v) }.padding(horizontal = 12.dp, vertical = 7.dp))
        }
    }
}

@Composable
private fun Bullet(text: String, warn: Boolean = false) {
    Row {
        Text(if (warn) "⚠ " else "• ", color = if (warn) Aero.Ember else Aero.AquaDark, fontWeight = FontWeight.Bold)
        Text(text, fontSize = 13.sp, color = if (warn) Aero.WarnInk else Aero.Ink, fontWeight = if (warn) FontWeight.SemiBold else FontWeight.Normal, lineHeight = 17.sp)
    }
}

@Composable
private fun sw() = SwitchDefaults.colors(checkedTrackColor = Aero.Aqua)
