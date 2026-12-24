package com.leopilot.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Cor de cada tipo de voo (topo e base do gradiente). */
fun typeColors(t: String): Pair<Color, Color> = when (t) {
    "crosshatch" -> Color(0xFFC9A6FF) to Color(0xFF6B3FC7)  // roxo
    "oblique" -> Color(0xFFFF9FB2) to Color(0xFFC92C55)     // rubi
    "linear" -> Color(0xFF9BE7FF) to Color(0xFF1677B8)      // azul
    "waypoint" -> Color(0xFFFFD08A) to Color(0xFFE06A12)    // laranja
    else -> Color(0xFFB8F28C) to Color(0xFF3E9A1E)          // área: verde
}

/**
 * Ícone desenhado de cada tipo de voo (vidro Aero com o desenho em branco):
 * área = polígono com linhas de varredura; passagem cruzada = polígono com grade;
 * waypoint = rota ligando pontos; linear = faixa ao longo de um eixo curvo;
 * oblíquo = prédio visto por câmeras inclinadas dos quatro lados.
 */
@Composable
fun MissionTypeIcon(type: String, size: Dp = 52.dp) {
    val (top, bottom) = typeColors(type)
    val shape = RoundedCornerShape(size * 0.28f)
    Box(
        Modifier.size(size).shadow(4.dp, shape).clip(shape)
            .background(Brush.verticalGradient(listOf(Aero.fill(top), Aero.fill(bottom))))
            .border(1.dp, Aero.edge(0.67f), shape)
            .glossTop(0.45f),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size).padding(size * 0.16f)) {
            when (type) {
                "crosshatch" -> crosshatch()
                "oblique" -> oblique()
                "linear" -> linear()
                "waypoint" -> waypoint()
                else -> area()
            }
        }
    }
}

private val W get() = Aero.OnDark
private val Soft get() = Aero.OnDark.copy(alpha = 0.8f)

private fun DrawScope.stroke(w: Float = 0.075f) = Stroke(width = size.minDimension * w, cap = StrokeCap.Round, join = StrokeJoin.Round)
private fun DrawScope.p(x: Float, y: Float) = Offset(size.width * x, size.height * y)

/** Polígono da área (pentágono irregular). */
private fun DrawScope.areaPath(): Path = Path().apply {
    moveTo(size.width * 0.10f, size.height * 0.30f)
    lineTo(size.width * 0.55f, size.height * 0.06f)
    lineTo(size.width * 0.94f, size.height * 0.32f)
    lineTo(size.width * 0.84f, size.height * 0.92f)
    lineTo(size.width * 0.16f, size.height * 0.88f)
    close()
}

private fun DrawScope.area() {
    val outline = areaPath()
    drawPath(outline, Soft, style = stroke(0.06f))
    // linhas de varredura em zigue-zague (como o drone voa)
    val sweep = Path().apply {
        moveTo(size.width * 0.24f, size.height * 0.30f)
        lineTo(size.width * 0.24f, size.height * 0.80f)
        lineTo(size.width * 0.42f, size.height * 0.80f)
        lineTo(size.width * 0.42f, size.height * 0.20f)
        lineTo(size.width * 0.60f, size.height * 0.20f)
        lineTo(size.width * 0.60f, size.height * 0.82f)
        lineTo(size.width * 0.76f, size.height * 0.82f)
        lineTo(size.width * 0.76f, size.height * 0.36f)
    }
    drawPath(sweep, W, style = stroke())
}

private fun DrawScope.crosshatch() {
    drawPath(areaPath(), Soft, style = stroke(0.06f))
    val s = stroke(0.06f)
    for (x in listOf(0.30f, 0.50f, 0.70f)) drawLine(W, p(x, 0.20f), p(x, 0.84f), s.width, StrokeCap.Round)
    for (y in listOf(0.38f, 0.56f, 0.74f)) drawLine(W, p(0.18f, y), p(0.86f, y), s.width, StrokeCap.Round)
}

private fun DrawScope.waypoint() {
    val pts = listOf(p(0.12f, 0.80f), p(0.38f, 0.30f), p(0.64f, 0.66f), p(0.88f, 0.18f))
    val route = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
    drawPath(route, Soft, style = Stroke(size.minDimension * 0.06f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(size.minDimension * 0.10f, size.minDimension * 0.08f))))
    pts.forEachIndexed { i, c ->
        val r = size.minDimension * (if (i == pts.lastIndex) 0.13f else 0.10f)
        drawCircle(W, r, c)
        drawCircle(Color(0x33000000), r * 0.45f, c)
    }
}

private fun DrawScope.linear() {
    // eixo curvo (estrada/rio) com a faixa mapeada dos dois lados
    fun curve(off: Float) = Path().apply {
        moveTo(size.width * 0.06f, size.height * (0.86f + off))
        cubicTo(size.width * 0.40f, size.height * (0.86f + off), size.width * 0.30f, size.height * (0.14f + off), size.width * 0.94f, size.height * (0.14f + off))
    }
    drawPath(curve(-0.14f), W, style = stroke(0.065f))
    drawPath(curve(0.14f), W, style = stroke(0.065f))
    drawPath(curve(0f), Soft, style = Stroke(size.minDimension * 0.05f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(size.minDimension * 0.09f, size.minDimension * 0.08f))))
}

private fun DrawScope.oblique() {
    // prédio no centro
    val b = Path().apply {
        moveTo(size.width * 0.36f, size.height * 0.80f)
        lineTo(size.width * 0.36f, size.height * 0.40f)
        lineTo(size.width * 0.50f, size.height * 0.30f)
        lineTo(size.width * 0.64f, size.height * 0.40f)
        lineTo(size.width * 0.64f, size.height * 0.80f)
        close()
    }
    drawPath(b, W)
    drawLine(Color(0x55000000), p(0.50f, 0.42f), p(0.50f, 0.80f), size.minDimension * 0.03f)
    // câmeras inclinadas olhando para o prédio pelos quatro cantos
    val s = stroke(0.06f)
    listOf(p(0.08f, 0.10f) to p(0.30f, 0.34f), p(0.92f, 0.10f) to p(0.70f, 0.34f), p(0.06f, 0.94f) to p(0.28f, 0.78f), p(0.94f, 0.94f) to p(0.72f, 0.78f)).forEach { (a, z) ->
        drawLine(Soft, a, z, s.width, StrokeCap.Round)
        drawCircle(W, size.minDimension * 0.075f, a)
    }
}
