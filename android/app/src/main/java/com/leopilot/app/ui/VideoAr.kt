package com.leopilot.app.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.leopilot.app.drone.Drone
import com.leopilot.app.drone.Telemetry
import com.leopilot.app.model.Geo
import com.leopilot.app.model.LatLon
import com.leopilot.app.model.Mission
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Transmissão ao vivo da câmera do drone. */
@Composable
fun DroneVideo(modifier: Modifier = Modifier) {
    AndroidView(modifier = modifier, factory = { ctx ->
        SurfaceView(ctx).apply {
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) {}
                override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hh: Int) { runCatching { Drone.attachVideo(h.surface, w, hh) } }
                override fun surfaceDestroyed(h: SurfaceHolder) { runCatching { Drone.detachVideo(h.surface) } }
            })
        }
    })
}

private const val GROUND_AHEAD = 90.0
private const val AIR_AHEAD = 120.0

/** Posição e atitude suavizadas: a telemetria chega a ~5–10 Hz e a rota não pode tremer no vídeo. */
internal class ArPose {
    var pos: LatLon? = null
    var alt = 0.0; var yaw = 0.0; var pitch = -90.0
    fun step(tel: Telemetry, dt: Double) {
        val p = tel.position ?: run { pos = null; return }
        val k = 1 - exp(-dt / 0.15)
        val cur = pos
        if (cur == null || Geo.distance(cur, p) > 15) { pos = p; alt = tel.altitude; yaw = tel.yaw; pitch = tel.gimbalPitch; return }
        // a posição entre duas leituras avança com a velocidade medida
        val (e, n) = Geo.enu(cur, p)
        pos = Geo.offset(cur, e * k + tel.vEast * dt * (1 - k), n * k + tel.vNorth * dt * (1 - k))
        alt += (tel.altitude - alt) * k
        yaw = Geo.wrap180(yaw + Geo.wrap180(tel.yaw - yaw) * k)
        pitch += (tel.gimbalPitch - pitch) * k
    }
}

/**
 * Realidade aumentada sobre o vídeo:
 *  - câmera para baixo: a tubulação corre no CHÃO, embaixo do drone, com setas andando no sentido do voo;
 *  - câmera para a frente: a tubulação fica no ar, na altura do voo, em anéis até os próximos waypoints;
 *  - sempre: seta 3D grande apontando para o próximo waypoint, com distância e a próxima virada.
 * Até a build 34 a rota ficava só na altura do voo e, com a câmera a −90°, nunca entrava na imagem.
 */
@Composable
fun ArOverlay(mission: Mission, tel: Telemetry, takeoffGround: Double?, stage: Int, target: Int, modifier: Modifier = Modifier, arrowTop: Dp = 98.dp) {
    val latest = rememberUpdatedState(tel)
    val pose = remember { ArPose() }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) withFrameNanos { now ->
            if (last == 0L) last = now
            if (now - last >= 30_000_000L) { // ~30 quadros/s bastam
                pose.step(latest.value, ((now - last) / 1e9).coerceAtMost(0.5)); last = now; frame = now
            }
        }
    }
    val tubePath = remember { Path() }
    Canvas(modifier.clipToBounds()) {
        val time = frame / 1e9
        val pos = pose.pos ?: return@Canvas
        val wps = mission.stages.getOrNull(stage)?.waypoints ?: return@Canvas
        if (target !in wps.indices) return@Canvas
        val g0 = takeoffGround ?: mission.refGround
        val camAlt = g0 + pose.alt
        // área ocupada pela imagem dentro da tela (CENTER_INSIDE)
        val spec = mission.drone
        val aspect = (spec.sensorW / spec.sensorH).toFloat()
        val vw: Float; val vh: Float
        if (size.width / size.height > aspect) { vh = size.height; vw = vh * aspect } else { vw = size.width; vh = vw / aspect }
        val cam = ArCamera(pose.yaw, pose.pitch, vw, vh, spec.sensorW, spec.sensorH, spec.focal)

        if (pose.alt > 2) translate((size.width - vw) / 2, (size.height - vh) / 2) {
            clipRect(0f, 0f, vw, vh) {
                // malha inteira no chão, fina, para situar as linhas vizinhas
                if (pose.pitch < -30) for (i in 1 until wps.size) {
                    if (i == target) continue
                    val a = wps[i - 1]; val b = wps[i]
                    val (ae, an) = Geo.enu(pos, a.pos); val (be, bn) = Geo.enu(pos, b.pos)
                    val s = cam.segment(P3(ae, an, a.ground - camAlt), P3(be, bn, b.ground - camAlt)) ?: continue
                    drawLine(if (i < target) Color(0x55FFFFFF) else Color(0x99FFE600), s.first.o(), s.second.o(), 2.dp.toPx(),
                        pathEffect = if (a.photo) null else PathEffect.dashPathEffect(floatArrayOf(18f, 14f)))
                }
                if (pose.pitch < -40) {
                    val scale = (pose.alt / 30).coerceIn(0.4, 4.0)
                    val ahead = GROUND_AHEAD * scale
                    groundPipe(cam, ArPath.ahead(mission, stage, target, pos, camAlt, g0, true, ahead, 2.0 * scale), time, tubePath, scale, ahead)
                }
                if (pose.pitch > -60) airPipe(cam, ArPath.ahead(mission, stage, target, pos, camAlt, g0, false, AIR_AHEAD), time)
                // próximos waypoints numerados
                for (i in target until min(target + 4, wps.size)) {
                    val w = wps[i]; val (e, n) = Geo.enu(pos, w.pos)
                    val alt = if (pose.pitch < -40) w.ground else if (mission.agl) w.ground + w.agl else g0 + w.altRef
                    val p = cam.project(P3(e, n, alt - camAlt))?.o() ?: continue
                    val rr = (if (i == target) 13 else 9).dp.toPx()
                    drawCircle(Color(0xE6F07C1B), rr, p); drawCircle(Color(0xCCFFFFFF), rr, p, style = Stroke(2.dp.toPx()))
                    label("${i + 1}", p.x, p.y + 5.dp.toPx(), 13.sp.toPx())
                }
                // para onde o drone está indo de verdade (velocidade medida)
                val t = latest.value
                val v = hypot(t.vNorth, t.vEast)
                if (pose.pitch < -60 && v > 0.4) motionVector(Geo.wrap180(Math.toDegrees(kotlin.math.atan2(t.vEast, t.vNorth)) - pose.yaw), v, Offset(vw / 2, vh / 2))
            }
        }
        ArGuide.of(mission, stage, target, pos, pose.yaw)?.let { guideArrow(it, Offset(size.width / 2, arrowTop.toPx() + 32.dp.toPx()), 34.dp.toPx(), time) }
    }
}

private fun P2.o() = Offset(x, y)

/** Tubulação deitada no terreno: corpo translúcido com brilho no meio e setas correndo. */
private fun DrawScope.groundPipe(cam: ArCamera, path: ArPath, time: Double, buf: Path, scale: Double, ahead: Double) {
    val pts = path.points
    if (pts.size < 2) return
    val half = 1.4 * scale // meia largura no chão (m): a mesma largura na tela em qualquer altura
    fun side(i: Int, k: Double): P3 {
        val a = pts[max(0, i - 1)]; val b = pts[min(pts.lastIndex, i + 1)]
        val l = hypot(b.e - a.e, b.n - a.n).coerceAtLeast(1e-6)
        return pts[i] + P3((b.n - a.n) / l * k, -(b.e - a.e) / l * k, 0.0)
    }
    fun band(w0: Double, w1: Double, color: Color) {
        for (i in 1 until pts.size) {
            val q = listOf(side(i - 1, w0), side(i, w0), side(i, w1), side(i - 1, w1)).mapNotNull { cam.project(it) }
            if (q.size < 4) continue
            val fade = (1 - path.dist[i] / ahead).coerceIn(0.25, 1.0).toFloat()
            buf.reset(); buf.moveTo(q[0].x, q[0].y); for (k in 1..3) buf.lineTo(q[k].x, q[k].y); buf.close()
            drawPath(buf, color.copy(alpha = color.alpha * fade))
        }
    }
    band(-half, half, Color(0x4D00C8FF))
    band(-half * 0.35, half * 0.1, Color(0x59DFFBFF))
    for (k in listOf(-half, half)) for (i in 1 until pts.size) {
        val s = cam.segment(side(i - 1, k), side(i, k)) ?: continue
        drawLine(Color(0xE600E5FF), s.first.o(), s.second.o(), 2.5.dp.toPx(), StrokeCap.Round)
    }
    // setas correndo para a frente
    val gap = 6.0 * scale
    var next = (time * 0.8 % 1.0) * gap
    for (i in 1 until pts.size) while (next <= path.dist[i]) {
        if (path.dist[i] > path.dist[i - 1]) {
            val c = side(i, 0.0); val a = pts[i - 1]; val b = pts[i]
            val l = hypot(b.e - a.e, b.n - a.n).coerceAtLeast(1e-6); val fe = (b.e - a.e) / l; val fn = (b.n - a.n) / l
            val tip = cam.project(c + P3(fe, fn, 0.0) * (0.9 * scale)); val lf = cam.project(c + P3(-fn, fe, 0.0) * (0.8 * scale)); val rt = cam.project(c + P3(fn, -fe, 0.0) * (0.8 * scale))
            if (tip != null && lf != null && rt != null) {
                buf.reset(); buf.moveTo(lf.x, lf.y); buf.lineTo(tip.x, tip.y); buf.lineTo(rt.x, rt.y)
                drawPath(buf, Color(0xFF9DFF7A), style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        next += gap
    }
}

/** Tubulação no ar: anéis em volta da rota, na altura do voo, que o drone vai atravessando. */
private fun DrawScope.airPipe(cam: ArCamera, path: ArPath, time: Double) {
    val pts = path.points
    val radius = 2.5; val sides = 16
    var prev: List<P3>? = null
    var next = 4.0
    for (i in 1 until pts.size) {
        if (path.dist[i] < next) continue
        next = path.dist[i] + max(4.0, path.dist[i] * 0.22) // anéis mais espaçados ao longe
        val a = pts[i - 1]; val b = pts[i]
        val l = hypot(b.e - a.e, b.n - a.n).coerceAtLeast(1e-6)
        val rt = P3((b.n - a.n) / l, -(b.e - a.e) / l, 0.0)
        // o tubo passa 1 m abaixo da câmera, para não ficar em volta da lente
        val ring = (0 until sides).map { k -> val t = TAU * k / sides; b + rt * (radius * cos(t)) + P3(0.0, 0.0, radius * sin(t) - 1.0) }
        val fade = (1 - path.dist[i] / AIR_AHEAD).coerceIn(0.1, 1.0).toFloat()
        val pulse = if (((path.dist[i] - time * 12) % 24 + 24) % 24 < 4) 1f else 0.55f // onda de luz andando para a frente
        for (k in ring.indices) cam.segment(ring[k], ring[(k + 1) % sides])?.let { drawLine(Color(0xFF00E5FF).copy(alpha = fade * pulse), it.first.o(), it.second.o(), 2.5.dp.toPx(), StrokeCap.Round) }
        prev?.let { p -> for (k in 0 until sides step 4) cam.segment(p[k], ring[k])?.let { drawLine(Color(0xFF9DFF7A).copy(alpha = fade * 0.6f), it.first.o(), it.second.o(), 1.5.dp.toPx()) } }
        prev = ring
    }
}

/** Vetor do movimento real, saindo do ponto exatamente embaixo do drone. */
private fun DrawScope.motionVector(rel: Double, speed: Double, c: Offset) {
    val a = Math.toRadians(rel); val len = (18 + 9 * min(speed, 8.0)).dp.toPx()
    val d = Offset(sin(a).toFloat(), -cos(a).toFloat()); val s = Offset(-d.y, d.x)
    val tip = c + d * len; val h = 8.dp.toPx()
    for ((col, w) in listOf(Color(0x99000000) to 5.dp.toPx(), Color(0xFFFFFFFF) to 2.5.dp.toPx())) {
        drawLine(col, c, tip, w, StrokeCap.Round)
        drawLine(col, tip, tip - d * h + s * h * 0.6f, w, StrokeCap.Round); drawLine(col, tip, tip - d * h - s * h * 0.6f, w, StrokeCap.Round)
    }
    drawCircle(Color.White, 3.5.dp.toPx(), c)
}

/** Seta 3D que aponta para o próximo waypoint. Para cima = em frente. */
private fun DrawScope.guideArrow(g: ArGuide, c: Offset, r: Float, time: Double) {
    val aligned = kotlin.math.abs(g.relDeg) < 25
    val base = if (aligned) Color(0xFF3BE07A) else Color(0xFFFFB02E) // verde = no rumo; laranja = precisa virar
    val bob = if (aligned) 0f else (sin(time * 5) * 3).toFloat().dp.toPx()
    fun face(f: Arrow3D.Face) = Path().apply { f.points.forEachIndexed { i, p -> val x = c.x + p.x * r; val y = c.y + p.y * r + bob; if (i == 0) moveTo(x, y) else lineTo(x, y) }; close() }
    val faces = Arrow3D.faces(g.relDeg)
    faces.forEach { drawPath(face(it), Color(0x66000000), style = Stroke(5.dp.toPx(), join = StrokeJoin.Round)) }
    faces.forEach { drawPath(face(it), Color(base.red * it.shade, base.green * it.shade, base.blue * it.shade, 0.95f)) }
    drawPath(face(faces.last()), Color(0xCCFFFFFF), style = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round))
    // texto ao lado, para não cobrir o centro do vídeo
    label(g.text, c.x + r + 10.dp.toPx(), c.y, 17.sp.toPx(), left = true)
    g.turnText?.let { label(it, c.x + r + 10.dp.toPx(), c.y + 17.dp.toPx(), 13.sp.toPx(), left = true) }
}

private fun DrawScope.label(text: String, x: Float, y: Float, px: Float, left: Boolean = false) {
    val p = android.graphics.Paint().apply { color = android.graphics.Color.WHITE; textSize = px; isAntiAlias = true; isFakeBoldText = true; textAlign = if (left) android.graphics.Paint.Align.LEFT else android.graphics.Paint.Align.CENTER; setShadowLayer(5f, 0f, 1f, android.graphics.Color.BLACK) }
    drawContext.canvas.nativeCanvas.drawText(text, x, y, p)
}

@Composable
fun VideoWithAr(mission: Mission, tel: Telemetry, takeoffGround: Double?, stage: Int, target: Int, ar: Boolean, modifier: Modifier = Modifier) {
    Box(modifier) {
        DroneVideo(Modifier.fillMaxSize())
        if (ar) ArOverlay(mission, tel, takeoffGround, stage, target, Modifier.fillMaxSize())
    }
}
