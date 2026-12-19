package com.leopilot.app

import com.leopilot.app.model.Geo
import com.leopilot.app.model.LatLon
import com.leopilot.app.testlab.TestMissions
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class TestMissionsTest {
    private val home = LatLon(-1.4684, -48.5060)

    @Test fun m1Shape() {
        val m = TestMissions.m1(home)
        assertEquals(1, m.stages.size)
        val w = m.allWaypoints
        assertEquals(15, w.size) // 3 linhas × 5 pontos
        // solo do modelo = rampa conhecida, em qualquer waypoint
        for (p in w) {
            val e = Geo.enu(home, p.pos).first
            assertEquals(TestMissions.ground(e), m.terrain!!.sample(p.lat, p.lon), 0.15)
            assertEquals(TestMissions.ground(e), p.ground, 1e-6)
            assertEquals(25.0, p.agl, 1e-9)
        }
        assertEquals(35.0, m.groundAt(home)!!, 0.15)
        // decolando na casa: altitude relativa = solo + 25 − 35
        val first = w.first()
        assertEquals(first.ground + 25 - 35, m.targetAlt(first, 35.0), 1e-6)
        // a 1ª linha sobe 20 m de um lado ao outro
        assertEquals(20.0, abs(w[4].ground - w[0].ground), 0.01)
        // fotos nos trechos das linhas, não nas curvas
        assertTrue(w[0].photo); assertFalse(w[4].photo)
        assertEquals("line-end", w[4].kind)
    }

    @Test fun m2Stages() {
        val m = TestMissions.m2(home)
        assertEquals(2, m.stages.size)
        assertEquals(5, m.stages[1].waypoints.size)
    }
}
