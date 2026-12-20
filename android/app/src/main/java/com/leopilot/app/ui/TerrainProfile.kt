package com.leopilot.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leopilot.app.model.Geo
import com.leopilot.app.model.Mission
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/** Pontos do perfil: terreno denso (a cada ~15 m) e altitude de voo nos waypoints. */
class ProfileData(val ground: List<Pair<Double, Double>>, val flight: List<Pair<Double, Double>>, val total: Double, val ref: Double) {
    val minClearance: Double = run {
        // menor folga do voo sobre o terreno, interpolando o voo nos pontos do terreno
        var best = Double.MAX_VALUE
        var j = 0
        for ((x, g) in ground) {
            while (j < flight.size - 2 && flight[j + 1].first < x) j++
            val (x0, y0) = flight[j]; val (x1, y1) = flight[minOf(j + 1, flight.lastIndex)]
            val y = if (x1 > x0) y0 + (y1 - y0) * ((x - x0) / (x1 - x0)).coerceIn(0.0, 1.0) else y0
            best = minOf(best, y - g)
        }
        best
    }

    companion object {
        /** Mesma conta do planejador (web/src/profile.js), com a grade de terreno embutida na missão. */
        fun of(m: Mission, stage: Int? = null): ProfileData? {
            val wps = m.stages.filterIndexed { i, _ -> stage == null || i == stage }.flatMap { it.waypoints }
            if (wps.size < 2) return null
            val grid = m.terrain
            val ground = mutableListOf<Pair<Double, Double>>()
            val flight = mutableListOf<Pair<Double, Double>>()
            var d = 0.0
            wps.forEachIndexed { i, w ->
                if (i > 0) {
                    val a = wps[i - 1]
                    val len = Geo.distance(a.pos, w.pos)
                    val n = max(1, ceil(len / 15).toInt())
                    for (k in 1..n) {
                        val t = k.toDouble() / n
                        val lat = a.lat + (w.lat - a.lat) * t; val lon = a.lon + (w.lon - a.lon) * t
                        val g = grid?.sample(lat, lon) ?: (a.ground + (w.ground - a.ground) * t)
                        ground += (d + len * t) to g
                    }
                    d += len
                } else ground += 0.0 to w.ground
                flight += d to (w.ground + w.agl)
            }
            return ProfileData(ground, flight, d, m.refGround)
        }
    }
}

/**
 * Perfil do terreno × altura de voo, no estilo do planejador: terreno marrom, voo amarelo com os
 * waypoints, nível da decolagem de referência tracejado em verde.
 */
@Composable
fun TerrainProfileChart(p: ProfileData, modifier: Modifier = Modifier) {
    val tm = rememberTextMeasurer()
    val label = TextStyle(color = Color(0xFF8A93A6), fontSize = 10.sp)
    Canvas(modifier) {
        val ys = p.ground.map { it.second } + p.flight.map { it.second } + p.ref
        val yMin = floor(ys.min() - 5); val yMax = ceil(ys.max() + 5)
        val l = 44.dp.toPx(); val r = 10.dp.toPx(); val t = 10.dp.toPx(); val b = 18.dp.toPx()
        fun X(x: Double) = (l + (x / p.total) * (size.width - l - r)).toFloat()
        fun Y(y: Double) = (size.height - b - ((y - yMin) / (yMax - yMin)) * (size.height - t - b)).toFloat()

        // grade e rótulos
        val stepY = niceStep((yMax - yMin) / 4)
        var y = ceil(yMin / stepY) * stepY
        while (y <= yMax) {
            drawLine(Color(0xFF2A3142), Offset(l, Y(y)), Offset(size.width - r, Y(y)), 1f)
            drawText(tm, "${y.toInt()} m", Offset(4f, Y(y) - 7.dp.toPx()), label)
            y += stepY
        }
        val stepX = niceStep(p.total / 5)
        var x = 0.0
        while (x <= p.total) {
            drawText(tm, if (x >= 1000) "%.1f km".format(x / 1000) else "${x.toInt()} m", Offset(X(x) - 10.dp.toPx(), size.height - 14.dp.toPx()), label)
            x += stepX
        }
        // terreno
        val g = Path().apply {
            moveTo(X(0.0), Y(yMin))
            p.ground.forEach { (gx, gy) -> lineTo(X(gx), Y(gy)) }
            lineTo(X(p.total), Y(yMin)); close()
        }
        drawPath(g, Color(0x8C8B5E34))
        // decolagem de referência
        drawLine(Color(0xFF4CAF50), Offset(l, Y(p.ref)), Offset(size.width - r, Y(p.ref)), 1.5f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f)))
        // voo
        val f = Path().apply { p.flight.forEachIndexed { i, (fx, fy) -> if (i == 0) moveTo(X(fx), Y(fy)) else lineTo(X(fx), Y(fy)) } }
        drawPath(f, Color(0xFFFFE600), style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
        p.flight.forEach { (fx, fy) -> drawCircle(Color(0xFFFFE600), 1.8.dp.toPx(), Offset(X(fx), Y(fy))) }
    }
}

/** Faixa recolhível sob o mapa, como no planejador ("Perfil do terreno ▲/▼"). */
@Composable
fun TerrainProfilePanel(m: Mission, stage: Int?, modifier: Modifier = Modifier) {
    val data = remember(m.id, stage) { ProfileData.of(m, stage) } ?: return
    var open by remember { mutableStateOf(true) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Perfil do terreno ${if (open) "▼" else "▲"}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).background(Color(0xE61A1F2B))
                .clickable { open = !open }.padding(horizontal = 14.dp, vertical = 6.dp))
        if (open) Column(Modifier.fillMaxWidth().background(Color(0xE61A1F2B))) {
            TerrainProfileChart(data, Modifier.fillMaxWidth().height(150.dp))
            val agl = m.allWaypoints.map { it.agl }
            Text(
                "Terreno ${"%.0f".format(data.ground.minOf { it.second })}–${"%.0f".format(data.ground.maxOf { it.second })} m · " +
                    "altura sobre o solo ${"%.0f".format(agl.min())}–${"%.0f".format(agl.max())} m · " +
                    "menor folga ${"%.0f".format(data.minClearance)} m · ${if (data.total >= 1000) "%.2f km".format(data.total / 1000) else "${data.total.toInt()} m"}",
                color = Color(0xFFCFD6E4), fontSize = 11.sp, modifier = Modifier.padding(start = 10.dp, bottom = 6.dp),
            )
        }
    }
}

private fun niceStep(raw: Double): Double {
    val p = 10.0.pow(floor(log10(max(raw, 1e-9))))
    for (k in listOf(1.0, 2.0, 5.0, 10.0)) if (raw <= k * p) return k * p
    return 10 * p
}
