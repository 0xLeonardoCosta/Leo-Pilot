package com.leopilot.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leopilot.app.drone.Drone
import com.leopilot.app.drone.Telemetry
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Barras acesas (0 a 4) para a qualidade do rádio em %. */
fun signalBars(quality: Int) = when {
    quality <= 0 -> 0
    quality < 25 -> 1
    quality < 50 -> 2
    quality < 75 -> 3
    else -> 4
}

/**
 * Sinal entre o controle e o drone, como o da rede do celular: barras da qualidade e duas setas.
 * ▲ comandos indo para o drone (do app ou dos sticks); ▼ dados chegando do drone.
 * As setas ficam acesas enquanto há tráfego, sem piscar (o piloto é fotossensível).
 */
@Composable
fun SignalChip(tel: Telemetry, help: Boolean) {
    val now by rememberUpdatedState(tel)
    var sending by remember { mutableStateOf(false) }
    var receiving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            val t = System.currentTimeMillis()
            val sticks = listOf(now.stickLH, now.stickLV, now.stickRH, now.stickRV).any { abs(it) > 20 }
            sending = now.connected && (sticks || t - Drone.lastSentAt < 1200)
            receiving = now.connected && t - Drone.lastReceivedAt < 1500
            delay(300)
        }
    }
    val bars = if (tel.connected) signalBars(tel.signal) else 0
    val on = when (bars) { 0, 1 -> Color(0xFFFF8A80); 2 -> Aero.Sun; else -> Aero.OnDark }
    val off = Aero.OnDark.copy(alpha = 0.28f)
    Column(Modifier.padding(horizontal = 7.dp).semantics {
        contentDescription = "Sinal do drone ${if (tel.signal >= 0) "${tel.signal}%" else "desconhecido"}, ${if (sending) "enviando" else "sem envio"}, ${if (receiving) "recebendo" else "sem receber"}"
    }, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Sinal", color = Aero.OnDarkSoft, fontSize = 10.sp)
        Canvas(Modifier.padding(top = 2.dp).size(38.dp, 17.dp)) {
            val w = 9.dp.toPx(); val h = 6.dp.toPx(); val gap = 2.5.dp.toPx()
            fun triangle(top: Float, up: Boolean, color: Color) = drawPath(Path().apply {
                if (up) { moveTo(0f, top + h); lineTo(w / 2, top); lineTo(w, top + h) } else { moveTo(0f, top); lineTo(w / 2, top + h); lineTo(w, top) }
                close()
            }, color)
            triangle(size.height - 2 * h - gap, true, if (sending) Color(0xFF9DFF7A) else off)
            triangle(size.height - h, false, if (receiving) Color(0xFF6FD8FF) else off)
            val x0 = w + 5.dp.toPx(); val bw = 4.5.dp.toPx(); val step = (size.width - x0 - bw) / 3
            for (i in 0..3) {
                val bh = size.height * (0.34f + 0.22f * i)
                drawRoundRect(if (i < bars) on else off, Offset(x0 + i * step, size.height - bh), Size(bw, bh), CornerRadius(1.5.dp.toPx()))
            }
            if (!tel.connected) drawLine(Color(0xFFFF8A80), Offset(x0, 0f), Offset(size.width, size.height), 2.dp.toPx())
        }
        if (help) Text("▲ envia · ▼ recebe", color = Color(0xFFAFC8E0), fontSize = 8.sp, maxLines = 1)
    }
}
