package com.leopilot.app

import com.leopilot.app.model.Geo
import com.leopilot.app.model.Mission
import com.leopilot.app.ui.ArCamera
import com.leopilot.app.ui.ArGuide
import com.leopilot.app.ui.ArPath
import com.leopilot.app.ui.Arrow3D
import com.leopilot.app.ui.P3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArGeometryTest {
    private val m = Mission.parse(javaClass.getResourceAsStream("/mission_fixture.json")!!.bufferedReader().readText())
    private fun cam(yaw: Double, pitch: Double) = ArCamera(yaw, pitch, 800f, 600f, 9.65, 7.24, 6.72)

    @Test fun cameraParaBaixoVeOChaoComAFrenteParaCima() {
        val c = cam(90.0, -90.0)
        val under = c.project(P3(0.0, 0.0, -30.0))!!
        assertEquals(400f, under.x, 0.5f); assertEquals(300f, under.y, 0.5f)
        val ahead = c.project(P3(10.0, 0.0, -30.0))!! // drone virado para leste: leste fica no alto da imagem
        assertTrue(ahead.y < 300); assertEquals(400f, ahead.x, 0.5f)
        val right = c.project(P3(0.0, -10.0, -30.0))!! // sul = direita
        assertTrue(right.x > 400)
    }

    /** Defeito da build 34: com a câmera a −90° nada da rota aparecia. */
    @Test fun rotaNaAlturaDoVooNaoApareceParaBaixoMasNoChaoAparece() {
        val stage = 0; val target = 1
        val a = m.stages[0].waypoints[0]; val b = m.stages[0].waypoints[1]
        val pos = a.pos; val alt = a.ground + a.agl
        val c = cam(Geo.bearing(a.pos, b.pos), -90.0)
        val air = ArPath.ahead(m, stage, target, pos, alt, m.refGround, false, 30.0)
        val ground = ArPath.ahead(m, stage, target, pos, alt, m.refGround, true, 30.0)
        assertTrue(air.points.count { c.project(it) != null } <= air.points.size / 4)
        assertEquals(ground.points.size, ground.points.count { c.project(it) != null })
        val last = c.project(ground.points.last())!!
        assertTrue("segue para o alto da tela", last.y < 300)
    }

    @Test fun segmentoQueComecaAtrasDaCameraECortado() {
        val c = cam(0.0, 0.0)
        assertNull(c.project(P3(0.0, -5.0, 0.0)))
        assertNotNull(c.segment(P3(0.0, -5.0, -1.0), P3(0.0, 20.0, -1.0)))
        assertNull(c.segment(P3(0.0, -5.0, 0.0), P3(1.0, -9.0, 0.0)))
    }

    @Test fun setaApontaParaOWaypoint() {
        val a = m.stages[0].waypoints[0]; val b = m.stages[0].waypoints[1]
        val brg = Geo.bearing(a.pos, b.pos)
        assertEquals(0.0, ArGuide.of(m, 0, 1, a.pos, brg)!!.relDeg, 0.5)
        assertEquals(90.0, ArGuide.of(m, 0, 1, a.pos, Geo.wrap180(brg - 90))!!.relDeg, 0.5)
        fun tip(rel: Double) = Arrow3D.faces(rel).last().points.first()
        assertTrue(tip(0.0).y < -0.4); assertTrue(tip(90.0).x > 0.6); assertTrue(tip(-90.0).x < -0.6); assertTrue(tip(180.0).y > 0.4)
    }
}
