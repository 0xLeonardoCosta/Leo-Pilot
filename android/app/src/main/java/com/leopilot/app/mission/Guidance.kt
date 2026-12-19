package com.leopilot.app.mission

import com.leopilot.app.model.Geo
import com.leopilot.app.model.LatLon
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Ponto 3D da rota: posição e altitude alvo relativa à decolagem real. */
data class RoutePoint(val pos: LatLon, val alt: Double)

data class GuidanceCmd(
    val vNorth: Double,
    val vEast: Double,
    val alt: Double,
    /** Distância que falta até o alvo, ao longo do trecho (m). */
    val remaining: Double,
    /** Distância percorrida desde o início do trecho, projetada (m). */
    val along: Double,
    /** Desvio lateral da linha (m, positivo = à direita). */
    val cross: Double,
    val legLength: Double,
)

/**
 * Condução ao longo de um trecho reto: segue a linha do início ao alvo, corrige o desvio lateral,
 * desacelera se for preciso parar no alvo e interpola a altitude ao longo do trecho (é assim que
 * o voo acompanha o terreno entre os waypoints).
 */
object Guidance {
    const val ACCEL = 2.0 // m/s², desaceleração planejada
    const val CROSS_GAIN = 0.6
    const val HOLD_GAIN = 0.8 // 1/s
    const val CROSS_MAX = 3.0

    /**
     * @param altLeadM antecipação da altitude (m ao longo do trecho): o drone demora a subir/descer,
     *        então o comando usa a altitude de um ponto um pouco à frente.
     */
    fun follow(start: RoutePoint, target: RoutePoint, pos: LatLon, speed: Double, stopAtTarget: Boolean, altLeadM: Double = 0.0): GuidanceCmd {
        val (te, tn) = Geo.enu(start.pos, target.pos)
        val (pe, pn) = Geo.enu(start.pos, pos)
        val len = hypot(te, tn)
        if (len < 0.5) {
            // trecho degenerado: vai direto ao alvo
            val (de, dn) = Geo.enu(pos, target.pos)
            val d = hypot(de, dn)
            val v = min(speed, sqrt(2 * ACCEL * d))
            val k = if (d > 1e-3) v / d else 0.0
            return GuidanceCmd(dn * k, de * k, target.alt, d, 0.0, 0.0, len)
        }
        val ue = te / len
        val un = tn / len
        val along = pe * ue + pn * un
        val cross = pe * un - pn * ue // à direita do sentido de voo = positivo
        val remaining = len - along
        var v = speed
        if (stopAtTarget) v = min(v, sqrt(2 * ACCEL * max(remaining, 0.0)))
        if (remaining < 0) v = if (stopAtTarget) -min(speed, sqrt(2 * ACCEL * -remaining)) else v
        val vc = (-CROSS_GAIN * cross).coerceIn(-CROSS_MAX, CROSS_MAX)
        // velocidade = ao longo da linha + correção perpendicular (perpendicular à direita = (un, -ue) em (e, n))
        val vE = ue * v + un * vc
        val vN = un * v - ue * vc
        val f = ((along + altLeadM) / len).coerceIn(0.0, 1.0)
        val alt = start.alt + (target.alt - start.alt) * f
        return GuidanceCmd(vN, vE, alt, remaining, along, cross, len)
    }

    /** Ir até um ponto (transporte): velocidade limitada com chegada suave. */
    fun goTo(pos: LatLon, target: LatLon, speed: Double): Pair<Double, Double> {
        val (de, dn) = Geo.enu(pos, target)
        val d = hypot(de, dn)
        if (d < 0.05) return 0.0 to 0.0
        // perto do ponto, ganho linear (0,8/s): a raiz tem ganho infinito em d→0 e fazia o drone
        // oscilar ±0,8 m/s em volta do ponto (3ª bateria, descida da etapa 2)
        val v = min(speed, min(sqrt(2 * ACCEL * d) * 0.8, d * HOLD_GAIN))
        return dn / d * v to de / d * v
    }

    /** Ângulo (graus) entre a velocidade comandada e a medida; null se alguma for pequena demais. */
    fun directionError(cmdN: Double, cmdE: Double, measN: Double, measE: Double): Double? {
        val a = hypot(cmdN, cmdE)
        val b = hypot(measN, measE)
        if (a < 1.5 || b < 1.0) return null
        val cos = ((cmdN * measN + cmdE * measE) / (a * b)).coerceIn(-1.0, 1.0)
        return Math.toDegrees(kotlin.math.acos(cos))
    }

    /**
     * Menor distância a obstáculo no sentido do movimento (±35°), usando os setores do sensor
     * (relativos à frente do drone). Infinity se não houver leitura nessa direção.
     */
    fun obstacleAhead(sectors: List<Double>, sectorDeg: Int, yaw: Double, vN: Double, vE: Double): Double {
        if (sectors.isEmpty() || sectorDeg <= 0 || hypot(vN, vE) < 0.5) return Double.POSITIVE_INFINITY
        val travel = Math.toDegrees(kotlin.math.atan2(vE, vN))
        val rel = (travel - yaw + 720) % 360
        var best = Double.POSITIVE_INFINITY
        sectors.forEachIndexed { i, d ->
            val center = (i + 0.5) * sectorDeg
            val diff = abs(Geo.wrap180(center - rel))
            if (diff <= 35 + sectorDeg / 2.0) best = min(best, d)
        }
        return best
    }
}
