package com.leopilot.app.mission

import com.leopilot.app.model.Geo
import com.leopilot.app.model.Mission
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Cartão de memória da câmera, antes de decolar. */
object StorageCheck {
    enum class Level { OK, LOW, UNKNOWN, FULL, MISSING }
    data class Result(val level: Level, val text: String) {
        /** Sem lugar para gravar: exige confirmação para decolar. */
        val needsConfirm get() = level == Level.MISSING || level == Level.FULL
    }

    /**
     * @param state estado do armazenamento em uso (INSERTED / NOT_INSERTED / vazio)
     * @param inserted leitura direta "há cartão?" (null = o drone não informou)
     * @param photosLeft fotos que ainda cabem (−1 = não informado)
     */
    fun check(state: String, inserted: Boolean?, photosLeft: Int, needed: Int): Result = when {
        state == "NOT_INSERTED" || (state != "INSERTED" && inserted == false) -> Result(Level.MISSING, "SEM CARTÃO DE MEMÓRIA no drone: as fotos não serão gravadas")
        // 23/12: sem cartão, o Mini 3 Pro só informou "cabem 0 fotos"
        photosLeft == 0 && state != "INSERTED" && inserted != true -> Result(Level.MISSING, "SEM CARTÃO DE MEMÓRIA (ou cartão cheio): cabem 0 fotos")
        photosLeft == 0 -> Result(Level.FULL, "Cartão de memória CHEIO: não cabe mais nenhuma foto")
        photosLeft in 1 until needed -> Result(Level.LOW, "Cartão: cabem $photosLeft fotos e a missão tem $needed")
        photosLeft > 0 -> Result(Level.OK, "Cartão de memória: cabem $photosLeft fotos")
        state == "INSERTED" || inserted == true -> Result(Level.OK, "Cartão de memória colocado")
        else -> Result(Level.UNKNOWN, "Cartão de memória: o drone ainda não informou")
    }
}

/** Tempo e bateria da missão pelos números medidos nos voos reais, não pelos de catálogo. */
object BatteryEstimate {
    /** Consumo medido em missão com o Mini 3 Pro: 4,0 a 4,8 % por minuto. Vale o pior. */
    const val PCT_PER_MIN = 4.8
    /** Decolagem, subida, ida até a linha, retorno e pouso (medido: 90 a 100 s). */
    private const val OVERHEAD_S = 100.0
    private const val STOP_S = 5.0

    /** Minutos do ponto (etapa, waypoint) até o fim da missão, com decolagem e pouso. */
    fun minutes(m: Mission, stage: Int, wp: Int): Double {
        var s = OVERHEAD_S
        m.stages.drop(stage).forEachIndexed { k, st ->
            val pts = st.segments.flatMap { sg -> sg.waypoints.map { it to sg } }
            for (i in max(1, if (k == 0) wp else 1) until pts.size) {
                val (a, sg) = pts[i - 1]; val b = pts[i].first
                val v = if (a.photo && sg.photo != null) min(a.speed, max(1.0, sg.photo.distance / 2.2)) else a.speed
                s += Geo.distance(a.pos, b.pos) / v.coerceAtLeast(1.0)
                val next = pts.getOrNull(i + 1)?.first
                if (next == null || abs(Geo.wrap180(Geo.bearing(b.pos, next.pos) - Geo.bearing(a.pos, b.pos))) > 20) s += STOP_S
            }
        }
        return s / 60
    }

    data class Result(val enough: Boolean, val text: String)
    fun check(minutes: Double, battery: Int, reserve: Int): Result {
        val usable = max(0, battery - reserve) / PCT_PER_MIN
        val need = "faltam ~${max(1, minutes.roundToInt())} min de voo"
        return if (usable >= minutes) Result(true, "Bateria suficiente: $need")
        else Result(false, "Bateria não chega ao fim: $need e ela dá ~${usable.roundToInt()} min. O drone volta em $reserve% e você retoma com outra.")
    }
}

/** Resumo do voo em linguagem simples: o que aconteceu, quando, por quê e o que fazer. */
data class FlightReport(val start: String, val numbers: String, val findings: List<Finding>) {
    enum class Level { PROBLEM, WARNING, INFO }
    data class Finding(val level: Level, val title: String, val times: List<String>, val cause: String, val action: String) {
        val whenText get() = when {
            times.size <= 3 -> times.joinToString(", ")
            else -> "${times.size} vezes, das ${times.first()} às ${times.last()}"
        }
    }

    companion object {
        private data class Info(val level: Level, val title: String, val cause: String, val action: String)

        private fun explain(type: String, note: String): Info? = when (type) {
            "sem_cartao" -> Info(Level.PROBLEM, "Voo iniciado sem cartão de memória", "O piloto confirmou a decolagem sem lugar para gravar as fotos.", "Coloque o cartão e refaça a missão.")
            "foto", "foto_perdida" -> {
                val lost = type == "foto_perdida"
                if ("472" in note || "WEAK_GPS" in note)
                    Info(Level.PROBLEM, "A câmera recusou as fotos (código −472)", "A DJI chama este código de \"GPS fraco\", mas em 23/12 ele apareceu em todas as fotos do voo sem cartão de memória e sumiu com o cartão.", "Confira o cartão. Se ele estiver colocado, confira os satélites de GPS.")
                else if ("473" in note || "VLOTAGE" in note || "VOLTAGE" in note)
                    Info(if (lost) Level.PROBLEM else Level.WARNING, if (lost) "Foto perdida: a câmera recusou o disparo (código −473)" else "A câmera recusou o disparo (código −473)",
                        "A DJI chama este código de \"alarme de tensão\", mas ele aparece até com a bateria cheia. O mais provável é a câmera ainda estar ocupada com a foto anterior.",
                        if (lost) "Falta uma foto neste trecho. Com 80% de sobreposição, costuma não deixar buraco." else "O app tenta de novo na hora. Confira a sobreposição se aparecer muitas vezes.")
                else Info(if (lost) Level.PROBLEM else Level.WARNING, if (lost) "Foto perdida" else "A câmera recusou o disparo", note, "Confira o cartão e a câmera.")
            }
            "fotos_paradas" -> Info(Level.PROBLEM, "Missão pausada: fotos não estavam sendo gravadas", note, "Confira o cartão de memória antes de retomar.")
            "direcao" -> Info(Level.PROBLEM, "Missão parada: direção não confere", "O drone não foi para onde o app mandou ($note). Causas possíveis: giro rápido enquanto acelerava, vento forte ou bússola com interferência.", "Se repetir, calibre a bússola longe de metal e confira o vento.")
            "controle_perdido" -> Info(Level.PROBLEM, "O drone parou de aceitar os comandos do app", note, "Não encoste no seletor C/N/S durante a missão. Se repetir com o seletor parado, avise.")
            "erro" -> Info(Level.PROBLEM, "Erro na missão", note, "Toque em Retomar. Se repetir, pouse e reinicie o drone.")
            "sinal_perdido" -> Info(Level.PROBLEM, "Sinal do controle perdido", "Distância, prédios ou interferência entre o controle e o drone.", "Aponte a antena para o drone e fique num lugar aberto.")
            "rth_do_drone", "pouso_do_drone" -> Info(Level.WARNING, if (type == "rth_do_drone") "O drone começou a voltar sozinho" else "O drone começou a pousar sozinho", note, "O ponto da missão foi salvo.")
            "bateria_baixa" -> Info(Level.WARNING, "Bateria na reserva: retorno automático", "$note. O limite é a reserva da Central de Segurança ou o que o drone precisa para voltar + 10%, o que for maior.", "Comportamento esperado. Troque a bateria e retome do checkpoint.")
            "obstaculo" -> Info(Level.WARNING, "Obstáculo detectado", note, "O drone parou e perguntou. Confira o local.")
            "vento" -> Info(Level.WARNING, "Vento acima do limite", note, "Espere o vento baixar.")
            "gps" -> Info(Level.WARNING, "GPS fraco", note, "Voe em lugar aberto e espere mais satélites antes de decolar.")
            "distancia" -> Info(Level.WARNING, "Limite de distância", note, "Aumente o raio na Central de Segurança ou decole mais perto.")
            "terreno" -> Info(Level.WARNING, "Drone perto do terreno", note, "Aumente a altura de voo da missão.")
            "manual" -> Info(Level.INFO, "Controle manual", note, "")
            "pausa" -> Info(Level.INFO, "Missão pausada", note, "")
            "checkpoint" -> Info(Level.INFO, "Checkpoint criado", note, "")
            "rth" -> if (note.startsWith("Bateria baixa")) null else Info(Level.INFO, "Retorno para casa", note, "")
            "fim" -> Info(Level.INFO, "Missão concluída", "", "")
            else -> null
        }

        /** `a` é o JSON da análise da caixa-preta (campo "eventos"). */
        fun from(a: JSONObject): FlightReport {
            val groups = LinkedHashMap<Pair<Level, String>, Pair<Info, MutableList<String>>>()
            val ev = a.optJSONArray("eventos")
            for (i in 0 until (ev?.length() ?: 0)) {
                val e = ev!!.getJSONObject(i)
                val info = explain(e.optString("type"), e.optString("note")) ?: continue
                groups.getOrPut(info.level to info.title) { info to mutableListOf() }.second += e.optString("time").substringAfter('T').take(8)
            }
            val ph = a.optJSONObject("fotos"); val b = a.optJSONObject("bateria")
            val s = a.optDouble("duracao_s", 0.0).roundToInt()
            val numbers = listOfNotNull(
                "%d:%02d de voo".format(s / 60, s % 60),
                ph?.let { "${it.optInt("tiradas")} fotos" },
                b?.let { "bateria de ${it.optInt("inicio_pct")}% a ${it.optInt("fim_pct")}%" },
            ).joinToString(" · ")
            return FlightReport(a.optString("inicio"), numbers, groups.values.map { (i, t) -> Finding(i.level, i.title, t, i.cause, i.action) }.sortedBy { it.level })
        }
    }
}
