package com.leopilot.app

import com.leopilot.app.mission.BatteryEstimate
import com.leopilot.app.mission.FlightReport
import com.leopilot.app.mission.StorageCheck
import com.leopilot.app.model.Mission
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightAdviceTest {
    @Test fun semCartaoOuCheioPedeConfirmacao() {
        assertTrue(StorageCheck.check("NOT_INSERTED", null, -1, 200).needsConfirm)
        assertTrue(StorageCheck.check("", false, -1, 200).needsConfirm)
        assertEquals(StorageCheck.Level.MISSING, StorageCheck.check("", null, 0, 200).level) // voo de 23/12: "Cartão: 0"
        assertEquals(StorageCheck.Level.FULL, StorageCheck.check("INSERTED", true, 0, 200).level)
        assertTrue(StorageCheck.check("INSERTED", true, 0, 200).needsConfirm)
        assertEquals(StorageCheck.Level.LOW, StorageCheck.check("INSERTED", true, 50, 200).level)
        assertEquals(StorageCheck.Level.OK, StorageCheck.check("INSERTED", true, 900, 200).level)
        assertEquals(StorageCheck.Level.UNKNOWN, StorageCheck.check("", null, -1, 200).level)
    }

    private fun ev(t: String, type: String, note: String) = JSONObject().put("time", "2026-01-01T$t.000-03:00").put("type", type).put("note", note)

    @Test fun resumoAgrupaRepetidosEPoeProblemasPrimeiro() {
        val events = JSONArray(listOf(ev("10:00:00", "retomada", ""), ev("10:00:30", "pausa", "Pausado pelo piloto")) +
            (1..9).map { ev("10:01:0$it", "foto", "Foto recusada (error code = -472 (CANNOT_START_TASK_ON_WEAK_GPS))") } +
            listOf(ev("10:02:00", "direcao", "Erro de direção 73°"), ev("10:03:00", "rth", "Bateria baixa (28%)"), ev("10:03:00", "bateria_baixa", "Bateria 28% (limite 28%)")))
        val r = FlightReport.from(JSONObject().put("duracao_s", 391.5).put("eventos", events).put("fotos", JSONObject().put("tiradas", 119)))
        assertEquals("6:32 de voo · 119 fotos", r.numbers)
        assertEquals(4, r.findings.size) // foto agrupada; "rth" por bateria não repete a bateria baixa
        assertEquals(FlightReport.Level.PROBLEM, r.findings[0].level)
        assertEquals("9 vezes, das 10:01:01 às 10:01:09", r.findings[0].whenText)
        assertTrue(r.findings[0].cause.contains("cartão"))
        assertEquals(FlightReport.Level.INFO, r.findings.last().level)
    }

    @Test fun bateriaAvisaQuandoNaoChegaAoFim() {
        val m = Mission.parse(javaClass.getResourceAsStream("/mission_fixture.json")!!.bufferedReader().readText())
        val all = BatteryEstimate.minutes(m, 0, 0)
        assertTrue(all > BatteryEstimate.minutes(m, m.stages.lastIndex, m.stages.last().waypoints.lastIndex))
        assertTrue(BatteryEstimate.check(6.0, 100, 30).enough)
        assertFalse(BatteryEstimate.check(12.0, 54, 28).enough)
    }
}
