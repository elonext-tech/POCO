package com.elonext.poco.core.contracts

import kotlinx.serialization.Serializable

/** Espelha PowerManager.THERMAL_STATUS_*; UNKNOWN quando a API não existe. */
@Serializable
public enum class ThermalState { UNKNOWN, NONE, LIGHT, MODERATE, SEVERE, CRITICAL, EMERGENCY, SHUTDOWN }

@Serializable
public enum class Connectivity { UNKNOWN, NONE, METERED, UNMETERED }

@Serializable
public data class SystemState(
    val availableMemoryBytes: Long? = null,
    val pressure: MemoryPressure = MemoryPressure.UNKNOWN,
    val thermal: ThermalState = ThermalState.UNKNOWN,
    val batteryPercent: Int? = null,
    val charging: Boolean? = null,
    val powerSave: Boolean? = null,
    val connectivity: Connectivity = Connectivity.UNKNOWN,
    val foreground: Boolean? = null,
    /** Incrementado a cada mudança de configuração do sistema. */
    val configurationRevision: Int = 0,
)
