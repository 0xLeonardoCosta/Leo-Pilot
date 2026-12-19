package com.leopilot.app

import com.leopilot.app.mission.Guidance
import com.leopilot.app.mission.RoutePoint
import com.leopilot.app.model.Geo
import com.leopilot.app.model.LatLon
import com.leopilot.app.model.Mission
import com.leopilot.app.model.Utm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class CoreTest {
    private val fixture = javaClass.classLoader!!.getResource("mission_fixture.json")!!.readText()

    @Test fun parsesWebMission() {
        val m = Mission.parse(fixture)
        assertEquals("Teste rampa", m.name)
        assertEquals(2, m.stages.size) // passagem cruzada dividida em 2 etapas
        assertEquals(164, m.allWaypoints.size)
        assertEquals(31982, m.epsg)
        assertNotNull(m.terrain)
        // mesmo valor que o planejador web calcula na grade
        assertEquals(30.205, m.terrain!!.sample(-1.3405, -48.4003), 0.06)
        assertEquals(19.23, m.refGround, 0.01)
    }

    @Test fun altitudeFollowsTerrainFromRealTakeoff() {
        val m = Mission.parse(fixture)
        val w = m.allWaypoints.maxBy { it.ground }
        // decolando 5 m mais alto que o planejado, todas as altitudes caem 5 m
        val planned = m.targetAlt(w, m.refGround)
        val real = m.targetAlt(w, m.refGround + 5)
        assertEquals(planned - 5, real, 1e-9)
        assertEquals(w.ground + 70 - m.refGround, planned, 0.05)
        for (x in m.allWaypoints) assertEquals(70.0, x.agl, 0.05)
    }

    @Test fun utmMatchesProj4() {
        // valores do proj4 (planejador web) para o mesmo ponto
        val u = Utm.from(-1.33, -48.39)
        assertEquals(22, u.zone)
        assertEquals(31982, u.epsg)
        assertEquals(790450.971, u.easting, 0.01)
        assertEquals(9852841.142, u.northing, 0.01)
    }

    @Test fun guidanceFollowsLineAndCorrectsCrossTrack() {
        val a = LatLon(-1.35, -48.40)
        val b = Geo.offset(a, 0.0, 200.0) // 200 m para o norte
        val start = RoutePoint(a, 50.0)
        val target = RoutePoint(b, 70.0)
        // drone no meio, 5 m a leste da linha
        val pos = Geo.offset(a, 5.0, 100.0)
        val c = Guidance.follow(start, target, pos, 10.0, stopAtTarget = false)
        assertTrue("vai para o norte", c.vNorth > 9)
        assertTrue("corrige para oeste", c.vEast < -1)
        assertEquals(60.0, c.alt, 0.5) // altitude interpolada no meio do trecho
        assertEquals(100.0, c.remaining, 0.5)
        assertEquals(5.0, c.cross, 0.1)
    }

    @Test fun guidanceBrakesBeforeStop() {
        val a = LatLon(-1.35, -48.40)
        val b = Geo.offset(a, 100.0, 0.0)
        val pos = Geo.offset(a, 99.0, 0.0)
        val c = Guidance.follow(RoutePoint(a, 50.0), RoutePoint(b, 50.0), pos, 10.0, stopAtTarget = true)
        assertTrue(hypot(c.vNorth, c.vEast) < 2.1)
        assertTrue(c.vEast > 0)
    }

    @Test fun goToHoldIsStableNearPoint() {
        // simula o drone com atraso de 0,5 s na velocidade: perto do ponto não pode oscilar
        val target = LatLon(-1.468, -48.506)
        var pos = Geo.offset(target, 0.0, 3.0)
        var vE = 0.0; var vN = 0.0
        var maxLate = 0.0
        for (k in 0 until 300) {
            val (cn, ce) = Guidance.goTo(pos, target, 2.0)
            vN += (cn - vN) * 0.1 / 0.5; vE += (ce - vE) * 0.1 / 0.5
            pos = Geo.offset(pos, vE * 0.1, vN * 0.1)
            if (k > 150) maxLate = maxOf(maxLate, hypot(vN, vE))
        }
        assertTrue("parado no ponto: ${Geo.distance(pos, target)} m", Geo.distance(pos, target) < 0.2)
        assertTrue("sem oscilar: $maxLate m/s", maxLate < 0.15)
    }

    @Test fun directionAndObstacle() {
        assertEquals(0.0, Guidance.directionError(5.0, 0.0, 4.0, 0.0)!!, 1e-6)
        assertEquals(90.0, Guidance.directionError(5.0, 0.0, 0.0, 4.0)!!, 1e-6)
        // 8 setores de 45°, obstáculo à frente (setor 0) a 4 m; drone virado para o norte voando para o norte
        val sectors = listOf(4.0) + List(7) { Double.POSITIVE_INFINITY }
        assertEquals(4.0, Guidance.obstacleAhead(sectors, 45, 0.0, 5.0, 0.0), 1e-9)
        // voando para o sul, o obstáculo da frente não conta
        assertTrue(Guidance.obstacleAhead(sectors, 45, 0.0, -5.0, 0.0).isInfinite())
    }

    @Test fun wrap() {
        assertEquals(-170.0, Geo.wrap180(190.0), 1e-9)
        assertEquals(10.0, Geo.wrap180(370.0), 1e-9)
        assertTrue(abs(Geo.bearing(LatLon(0.0, 0.0), LatLon(0.0, 1.0)) - 90) < 1e-6)
    }
}
