package com.elonext.poco.battery.sensing

import com.elonext.poco.battery.contracts.EnergyLevel

/**
 * Piora na hora; melhora um degrau por vez, depois de [holdNs] contínuos. A primeira leitura desde o início, ou depois de uma
 * parada maior que o prazo, vale direto. Não é seguro entre threads.
 */
internal class LevelStateMachine(private val holdNs: Long) {
    var level: EnergyLevel = EnergyLevel.UNKNOWN
        private set
    private var better: Long? = null
    private var settled = false
    private var pausedNs: Long? = null

    /**
     * [raw] é o nível medido; [cautious], o nível com a margem exigida para melhorar. [doubtful] = medida aliviada pelo carregador
     * ou sem prova suficiente: nem depois de uma parada ela melhora direto um nível baixo ou crítico.
     */
    fun update(raw: EnergyLevel, cautious: EnergyLevel, nowNs: Long, doubtful: Boolean = false): EnergyLevel {
        pausedNs?.let { if (nowNs - it >= holdNs) settled = false }
        pausedNs = null
        if (raw == EnergyLevel.UNKNOWN) {
            better = null
            if (level.severity <= raw.severity) level = raw
            return level
        }
        val target = if (cautious.severity >= raw.severity) cautious else raw
        when {
            !settled && !(doubtful && raw.severity < level.severity && level.severity > EnergyLevel.UNKNOWN.severity) -> { level = raw; better = null }
            raw.severity > level.severity || level == EnergyLevel.UNKNOWN && raw.severity == level.severity -> { level = raw; better = null }
            target.severity < level.severity -> {
                val since = better ?: nowNs.also { better = it }
                if (nowNs - since >= holdNs) {
                    level = maxOf(LevelClassifier.relieved(level.known()), target, compareBy { it.severity })
                    better = nowNs.takeIf { target.severity < level.severity }
                }
            }
            else -> better = null
        }
        settled = true
        return level
    }

    /** Sem quem acompanhe, um nível baixo de cuidado deixa de ser garantido; um alto continua. */
    fun pause(nowNs: Long) {
        better = null
        pausedNs = nowNs
        if (level.severity <= EnergyLevel.UNKNOWN.severity) level = EnergyLevel.UNKNOWN
    }

    fun holdRemainingNs(nowNs: Long): Long? = better?.let { (holdNs - (nowNs - it)).coerceAtLeast(0) }

    private fun EnergyLevel.known() = if (this == EnergyLevel.UNKNOWN) EnergyLevel.ATTENTION else this
}
