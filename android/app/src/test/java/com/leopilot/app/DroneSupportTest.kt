package com.leopilot.app

import com.leopilot.app.drone.DroneSupport
import com.leopilot.app.model.Mission
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DroneSupportTest {
    private val mini = listOf("DJI_MINI_3_PRO")
    private val m3e = listOf("DJI_MAVIC_3_ENTERPRISE_SERIES")

    @Test fun mini3ProVoaSemSimulacao() {
        assertTrue(DroneSupport.matches("DJI_MINI_3_PRO", mini, "DJI Mini 3 Pro").ok)
        assertNull(DroneSupport.simulation("DJI_MINI_3_PRO", missionValidated = true, passed = false))
    }

    @Test fun modeloAindaDesconhecidoNaoTravaMissaoDoMini3Pro() {
        assertTrue(DroneSupport.matches("", mini, "DJI Mini 3 Pro").ok)
        assertNull(DroneSupport.simulation("", missionValidated = true, passed = false))
        // mas não libera missão de modelo experimental
        assertFalse(DroneSupport.simulation("UNKNOWN", missionValidated = false, passed = false)!!.ok)
    }

    @Test fun droneDiferenteDaMissaoBloqueia() {
        assertFalse(DroneSupport.matches("DJI_MINI_4_PRO", mini, "DJI Mini 3 Pro").ok)
    }

    @Test fun experimentalSoLiberaDepoisDaSimulacao() {
        assertTrue(DroneSupport.matches("DJI_MAVIC_3_ENTERPRISE_SERIES", m3e, "Mavic 3E").ok)
        assertFalse(DroneSupport.simulation("DJI_MAVIC_3_ENTERPRISE_SERIES", false, passed = false)!!.ok)
        assertTrue(DroneSupport.simulation("DJI_MAVIC_3_ENTERPRISE_SERIES", false, passed = true)!!.ok)
    }

    @Test fun missaoLevaACameraDoDroneEAntigaValeMini3Pro() {
        val text = javaClass.getResourceAsStream("/mission_fixture.json")!!.bufferedReader().readText()
        assertEquals(mini, Mission.parse(text).drone.products)
        val j = JSONObject(text)
        j.getJSONObject("plan").put("drone", JSONObject("""{"name":"X","products":["M30_SERIES"],"validated":false,"sensorW":6.4,"sensorH":4.8,"focal":4.5}"""))
        val d = Mission.parse(j).drone
        assertEquals(listOf("M30_SERIES"), d.products); assertFalse(d.validated); assertEquals(4.5, d.focal, 0.0)
    }
}
