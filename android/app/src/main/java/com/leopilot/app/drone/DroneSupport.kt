package com.leopilot.app.drone

/**
 * Drones do DJI Mobile SDK v5. "Testado" = voou de verdade com o Leo Pilot. Os outros são
 * experimentais: só liberam missões depois que a Simulação de voo passa inteira naquele modelo.
 */
object DroneSupport {
    private val names = mapOf(
        "DJI_MINI_3_PRO" to "DJI Mini 3 Pro",
        "DJI_MINI_3" to "DJI Mini 3",
        "DJI_MINI_4_PRO" to "DJI Mini 4 Pro",
        "DJI_MAVIC_3_ENTERPRISE_SERIES" to "DJI Mavic 3 Enterprise",
        "DJI_MATRICE_4_SERIES" to "DJI Matrice 4",
        "DJI_MATRICE_4D_SERIES" to "DJI Matrice 4D",
        "M30_SERIES" to "DJI Matrice 30",
        "M300_RTK" to "DJI Matrice 300 RTK",
        "M350_RTK" to "DJI Matrice 350 RTK",
        "DJI_MATRICE_400" to "DJI Matrice 400",
    )
    private val validated = setOf("DJI_MINI_3_PRO")

    /** O SDK ainda não informou o modelo. */
    fun unknown(product: String) = product.isBlank() || product == "UNKNOWN" || product == "UNRECOGNIZED"
    fun name(product: String) = names[product] ?: product.replace('_', ' ')
    fun isValidated(product: String) = product in validated

    data class Verdict(val ok: Boolean, val text: String)

    /** O drone ligado é o da missão? Outra câmera muda a sobreposição e o tamanho do pixel. */
    fun matches(product: String, missionProducts: List<String>, missionDrone: String): Verdict = when {
        unknown(product) -> Verdict(true, "Missão para $missionDrone (o drone ainda não informou o modelo)")
        product in missionProducts -> Verdict(true, "Drone da missão: $missionDrone")
        else -> Verdict(false, "Missão planejada para $missionDrone, mas o drone ligado é ${name(product)}. Edite o voo e troque o modelo.")
    }

    /** null = não precisa de simulação (modelo testado). */
    fun simulation(product: String, missionValidated: Boolean, passed: Boolean): Verdict? {
        if (if (unknown(product)) missionValidated else isValidated(product)) return null
        return if (passed) Verdict(true, "Modelo experimental: Simulação de voo aprovada")
        else Verdict(false, "Modelo experimental: passe na Simulação de voo (Central de Segurança) para liberar")
    }
}
