package com.leopilot.app.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.viewinterop.AndroidView
import com.leopilot.app.drone.Drone
import com.leopilot.app.drone.Telemetry
import com.leopilot.app.model.Geo
import com.leopilot.app.model.Mission
import kotlin.math.cos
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

/**
 * Realidade aumentada: projeta a rota planejada sobre o vídeo.
 * Câmera: sensor e focal do drone da missão (vídeo ao vivo na proporção da foto).
 * Posição: GPS do drone; altitude = solo na decolagem + barômetro; orientação = rumo do drone + inclinação do gimbal.
 */
@Composable
fun ArOverlay(mission: Mission, tel: Telemetry, takeoffGround: Double?, stage: Int, target: Int, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val pos = tel.position ?: return@Canvas
        val g0 = takeoffGround ?: mission.refGround
        val camAlt = g0 + tel.altitude
        // área ocupada pela imagem dentro da tela (CENTER_INSIDE)
        val cam = mission.drone
        val imgAspect = (cam.sensorW / cam.sensorH).toFloat()
        val vw: Float; val vh: Float
        if (size.width / size.height > imgAspect) { vh = size.height; vw = vh * imgAspect } else { vw = size.width; vh = vw / imgAspect }
        val ox = (size.width - vw) / 2; val oy = (size.height - vh) / 2
        val fx = vw / 2 / (cam.sensorW / 2 / cam.focal).toFloat()
        val fy = vh / 2 / (cam.sensorH / 2 / cam.focal).toFloat()
        val psi = Math.toRadians(tel.yaw)
        val th = Math.toRadians(tel.gimbalPitch)
        // eixos da câmera em ENU (leste, norte, cima)
        val f = doubleArrayOf(sin(psi) * cos(th), cos(psi) * cos(th), sin(th))
        val r = doubleArrayOf(cos(psi), -sin(psi), 0.0)
        val u = doubleArrayOf(-sin(psi) * sin(th), -cos(psi) * sin(th), cos(th))

        fun project(lat: Double, lon: Double, alt: Double): Offset? {
            val (e, n) = Geo.enu(pos, com.leopilot.app.model.LatLon(lat, lon))
            val up = alt - camAlt
            val zc = e * f[0] + n * f[1] + up * f[2]
            if (zc < 1.0) return null
            val xc = e * r[0] + n * r[1]
            val yc = e * u[0] + n * u[1] + up * u[2]
            return Offset(ox + vw / 2 + (fx * xc / zc).toFloat(), oy + vh / 2 - (fy * yc / zc).toFloat())
        }

        val st = mission.stages.getOrNull(stage) ?: return@Canvas
        val wps = st.waypoints
        fun absAlt(i: Int) = wps[i].let { if (mission.agl) it.ground + it.agl else g0 + it.altRef }

        // malha planejada (linhas já voadas mais apagadas)
        for (i in 1 until wps.size) {
            val a = project(wps[i - 1].lat, wps[i - 1].lon, absAlt(i - 1)) ?: continue
            val b = project(wps[i].lat, wps[i].lon, absAlt(i)) ?: continue
            if (a.getDistance() > 1e5 || b.getDistance() > 1e5) continue
            val color = when {
                i == target -> Color(0xFF00E676)
                i < target -> Color(0x66FFFFFF)
                else -> Color(0xFFFFE600)
            }
            drawLine(color, a, b, strokeWidth = if (i == target) 7f else 4f,
                pathEffect = if (wps[i - 1].photo) null else PathEffect.dashPathEffect(floatArrayOf(18f, 12f)))
        }
        // próximos waypoints numerados
        for (i in target until min(target + 6, wps.size)) {
            val p = project(wps[i].lat, wps[i].lon, absAlt(i)) ?: continue
            drawCircle(Color(0xFFF07C1B), radius = if (i == target) 16f else 10f, center = p)
            drawCircle(Color.White, radius = if (i == target) 16f else 10f, center = p, style = Stroke(3f))
            drawLabel("${i + 1}", p + Offset(18f, -18f))
        }
        // seta de direção até o alvo
        wps.getOrNull(target)?.let { w ->
            val rel = Geo.wrap180(Geo.bearing(pos, w.pos) - tel.yaw)
            drawDirectionArrow(rel, Offset(size.width / 2, size.height - 70f))
            drawLabel("WP ${target + 1} · ${Geo.distance(pos, w.pos).toInt()} m", Offset(size.width / 2 + 50f, size.height - 60f))
        }
    }
}

private fun DrawScope.drawLabel(text: String, at: Offset) {
    val p = android.graphics.Paint().apply { color = android.graphics.Color.WHITE; textSize = 34f; isAntiAlias = true; setShadowLayer(4f, 0f, 0f, android.graphics.Color.BLACK) }
    drawContext.canvas.nativeCanvas.drawText(text, at.x, at.y, p)
}

private fun DrawScope.drawDirectionArrow(relDeg: Double, c: Offset) {
    val a = Math.toRadians(relDeg)
    val len = 40f
    fun pt(ang: Double, l: Float) = Offset(c.x + (l * sin(ang)).toFloat(), c.y - (l * cos(ang)).toFloat())
    val path = Path().apply {
        val tip = pt(a, len); val l = pt(a + 2.5, len * 0.7f); val rr = pt(a - 2.5, len * 0.7f)
        moveTo(tip.x, tip.y); lineTo(l.x, l.y); lineTo(c.x, c.y); lineTo(rr.x, rr.y); close()
    }
    drawPath(path, Color(0xFF00E676))
    drawPath(path, Color.White, style = Stroke(3f))
}

@Composable
fun VideoWithAr(mission: Mission, tel: Telemetry, takeoffGround: Double?, stage: Int, target: Int, ar: Boolean, modifier: Modifier = Modifier) {
    Box(modifier) {
        DroneVideo(Modifier.fillMaxSize())
        if (ar) ArOverlay(mission, tel, takeoffGround, stage, target, Modifier.fillMaxSize())
    }
}

