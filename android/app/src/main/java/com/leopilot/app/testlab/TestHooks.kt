package com.leopilot.app.testlab

/**
 * Injeção de falhas para a bateria de testes do Simulador Claude.
 * SÓ tem efeito com o simulador da DJI ligado (o motor da missão confere): num voo real é ignorado.
 */
object TestHooks {
    @Volatile var wind: Double? = null
    @Volatile var gps: Int? = null
    /** Distância (m) de um obstáculo falso à frente do movimento. */
    @Volatile var obstacle: Double? = null
    /** Soma ao terreno do modelo (m) — simula um morro mais alto que o previsto. */
    @Volatile var groundBias: Double = 0.0
    /** Inverte a velocidade medida — simula eixo trocado / drone indo para o lado errado. */
    @Volatile var flipVelocity: Boolean = false

    fun clear() { wind = null; gps = null; obstacle = null; groundBias = 0.0; flipVelocity = false }
}
