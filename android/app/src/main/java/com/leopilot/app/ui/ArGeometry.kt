package com.leopilot.app.ui

import com.leopilot.app.model.Geo
import com.leopilot.app.model.LatLon
import com.leopilot.app.model.Mission
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Ponto em metros em volta do drone: leste, norte, cima (relativo à câmera). */
data class P3(val e: Double, val n: Double, val u: Double) {
    operator fun plus(o: P3) = P3(e + o.e, n + o.n, u + o.u)
    operator fun times(k: Double) = P3(e * k, n * k, u * k)
}

/** Ponto na imagem, em pixels da área do vídeo. */
data class P2(val x: Float, val y: Float)

/** Câmera do drone (modelo pinhole). `yaw` e `pitch` em graus; pitch −90 = olhando para baixo. */
class ArCamera(yaw: Double, pitch: Double, private val w: Float, private val h: Float, sensorW: Double, sensorH: Double, focal: Double) {
    private val fx = w * focal / sensorW
    private val fy = h * focal / sensorH
    private val a = Math.toRadians(yaw)
    private val t = Math.toRadians(pitch)
    private val f = P3(sin(a) * cos(t), cos(a) * cos(t), sin(t))
    private val r = P3(cos(a), -sin(a), 0.0)
    private val up = P3(-sin(a) * sin(t), -cos(a) * sin(t), cos(t))
    private fun dot(p: P3, q: P3) = p.e * q.e + p.n * q.n + p.u * q.u
    fun depth(p: P3) = dot(p, f)

    fun project(p: P3): P2? {
        val z = depth(p)
        if (z < NEAR) return null
        return P2((w / 2 + fx * dot(p, r) / z).toFloat(), (h / 2 - fy * dot(p, up) / z).toFloat())
    }

    /** Projeta um segmento cortando a parte que fica atrás da câmera. */
    fun segment(p: P3, q: P3): Pair<P2, P2>? {
        val zp = depth(p); val zq = depth(q)
        if (zp < NEAR && zq < NEAR) return null
        val cut = NEAR * 1.001
        val a = if (zp < NEAR) p + (q + p * -1.0) * ((cut - zp) / (zq - zp)) else p
        val b = if (zq < NEAR) q + (p + q * -1.0) * ((cut - zq) / (zp - zq)) else q
        return (project(a) ?: return null) to (project(b) ?: return null)
    }

    companion object { const val NEAR = 0.5 }
}

/** Caminho à frente do drone, em pontos a cada ~2 m, até `length` metros. */
class ArPath(val points: List<P3>, val dist: List<Double>) {
    companion object {
        /** @param onGround true = no chão (câmera olhando para baixo); false = na altura do voo */
        fun ahead(m: Mission, stage: Int, target: Int, pos: LatLon, camAlt: Double, takeoffGround: Double, onGround: Boolean, length: Double, step: Double = 2.0): ArPath {
            val wps = m.stages.getOrNull(stage)?.waypoints ?: return ArPath(emptyList(), emptyList())
            val pts = ArrayList<P3>(); val ds = ArrayList<Double>()
            fun ground(p: LatLon, fallback: Double) = m.groundAt(p) ?: fallback
            var from = pos
            var fromAlt = camAlt
            var d = 0.0
            fun add(p: LatLon, alt: Double) { val (e, n) = Geo.enu(pos, p); pts += P3(e, n, alt - camAlt); ds += d }
            add(pos, if (onGround) ground(pos, takeoffGround) else camAlt)
            for (i in target until wps.size) {
                val w = wps[i]
                val alt = if (m.agl) w.ground + w.agl else takeoffGround + w.altRef
                val len = Geo.distance(from, w.pos)
                val n = max(1, ceil(len / step).toInt())
                val (e, nn) = Geo.enu(from, w.pos)
                val base = d
                for (k in 1..n) {
                    val t = k.toDouble() / n
                    d = base + len * t
                    val p = Geo.offset(from, e * t, nn * t)
                    add(p, if (onGround) ground(p, w.ground) else fromAlt + (alt - fromAlt) * t)
                    if (d >= length) return ArPath(pts, ds)
                }
                from = w.pos; fromAlt = alt
            }
            return ArPath(pts, ds)
        }
    }
}

/** Instrução da seta: para onde ir agora e o que vem depois do próximo waypoint. */
data class ArGuide(val relDeg: Double, val distance: Double, val waypoint: Int, val nextTurnDeg: Double?) {
    val text get() = "WP $waypoint · ${distance.toInt()} m"
    val turnText: String? get() = when {
        nextTurnDeg == null -> "último ponto"
        abs(nextTurnDeg) < 20 -> null
        abs(nextTurnDeg) > 150 -> "depois: meia-volta"
        else -> "depois: ${if (nextTurnDeg > 0) "direita" else "esquerda"} ${abs(nextTurnDeg).toInt()}°"
    }

    companion object {
        fun of(m: Mission, stage: Int, target: Int, pos: LatLon, yaw: Double): ArGuide? {
            val wps = m.stages.getOrNull(stage)?.waypoints ?: return null
            val w = wps.getOrNull(target) ?: return null
            val prev = wps.getOrNull(target - 1)?.pos ?: pos
            // o trecho dá um rumo estável até em cima do waypoint; fora dele vale o rumo do drone ao alvo
            val d = Geo.distance(pos, w.pos)
            val inB = if (Geo.distance(prev, w.pos) > 1) Geo.bearing(prev, w.pos) else Geo.bearing(pos, w.pos)
            val to = if (d > 3) Geo.bearing(pos, w.pos) else inB
            val turn = wps.getOrNull(target + 1)?.let { Geo.wrap180(Geo.bearing(w.pos, it.pos) - inB) }
            return ArGuide(Geo.wrap180(to - yaw), d, target + 1, turn)
        }
    }
}

/**
 * Seta 3D (placa grossa deitada, vista de trás e de cima) girada para `relDeg`.
 * Devolve as faces de trás para a frente, com coordenadas em unidades da seta (−1..1).
 */
object Arrow3D {
    data class Face(val points: List<P2>, val shade: Float)

    private val outline = listOf(0.0 to 1.0, 0.72 to 0.12, 0.3 to 0.22, 0.3 to -0.85, -0.3 to -0.85, -0.3 to 0.22, -0.72 to 0.12)

    fun faces(relDeg: Double, tiltDeg: Double = 52.0, thickness: Double = 0.34): List<Face> {
        val a = Math.toRadians(relDeg); val t = Math.toRadians(tiltDeg)
        fun pt(x: Double, y: Double, z: Double): Triple<P2, Double, Double> {
            val e = x * cos(a) + y * sin(a); val n = -x * sin(a) + y * cos(a) // gira (relDeg horário)
            val sy = n * sin(t) + z * cos(t); val depth = n * cos(t) - z * sin(t)
            val k = 3.2 / (3.2 + depth) // perspectiva leve
            return Triple(P2((e * k).toFloat(), (-sy * k).toFloat()), depth, n)
        }
        val top = outline.map { (x, y) -> pt(x, y, thickness / 2) }
        val bottom = outline.map { (x, y) -> pt(x, y, -thickness / 2) }
        val sides = outline.indices.map { i ->
            val j = (i + 1) % outline.size
            val depth = (top[i].second + top[j].second + bottom[i].second + bottom[j].second) / 4
            val dx = top[j].first.x - top[i].first.x
            Triple(depth, listOf(top[i].first, top[j].first, bottom[j].first, bottom[i].first), 0.45f + 0.25f * min(1.0, abs(dx).toDouble() / max(0.01, hypot(dx.toDouble(), (top[j].first.y - top[i].first.y).toDouble()))).toFloat())
        }.sortedByDescending { it.first }
        return sides.map { Face(it.second, it.third) } + Face(top.map { it.first }, 1f)
    }
}

internal const val TAU = 2 * PI
