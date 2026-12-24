package com.elonext.poco.battery.policy

import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.core.contracts.Connectivity
import kotlinx.serialization.Serializable

/** [BATCH]: pode ir, junto da próxima transferência. [DEFER]: espera; o motivo acompanha. */
@Serializable
public enum class NetworkTiming { NOW, BATCH, DEFER }

@Serializable
public data class NetworkDecision(val timing: NetworkTiming, val reason: String)

/** Só decide. Quem abre conexão, com a autorização da pessoa, é o pilar que a usa. */
public object NetworkEnergyPolicy {
    public fun decide(userInitiated: Boolean, bytes: Long, connectivity: Connectivity, level: EnergyLevel): NetworkDecision {
        require(bytes >= 0) { "bytes=$bytes" }
        val unmetered = connectivity == Connectivity.UNMETERED
        return when {
            connectivity == Connectivity.NONE -> NetworkDecision(NetworkTiming.DEFER, "Sem rede")
            userInitiated -> NetworkDecision(NetworkTiming.NOW, "Pedido da pessoa")
            level.severity >= EnergyLevel.LOW.severity -> NetworkDecision(NetworkTiming.DEFER, "Bateria no nível $level")
            !unmetered && bytes > SMALL_BYTES -> NetworkDecision(NetworkTiming.DEFER, "Transferência grande espera rede não tarifada")
            !unmetered || level != EnergyLevel.NORMAL -> NetworkDecision(NetworkTiming.BATCH, "Agrupar para ligar o rádio menos vezes")
            else -> NetworkDecision(NetworkTiming.NOW, "Rede não tarifada e bateria normal")
        }
    }

    public const val SMALL_BYTES: Long = 256 * 1024
}
