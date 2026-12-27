package tech.elonext.ai.app

import android.content.Context
import com.elonext.poco.battery.BatteryController
import com.elonext.poco.battery.android.BatteryIntelligenceFactory
import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.core.EngineSnapshot
import com.elonext.poco.engine.PocoEngineFactory
import com.elonext.poco.memory.MemoryController
import com.elonext.poco.memory.android.SmartRamFactory
import com.elonext.poco.memory.contracts.MemoryConsumer
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.ReleaseStage
import com.elonext.poco.memory.governor.ForegroundMode
import com.elonext.poco.thermal.ThermalController
import com.elonext.poco.thermal.android.ThermalControlFactory
import com.elonext.poco.thermal.contracts.ThermalRisk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import tech.elonext.ai.governor.DeviceSnapshot

/** Modelos do assistente que podem sair da memória quando ninguém os usa. */
interface IdleModels {
    fun heldBytes(): Long

    /** Solta só o que está ocioso e devolve quanto soltou. */
    fun releaseIdle(): Long
}

/**
 * Pilares 01, 04, 05 e 06 dentro do assistente. Eles só apertam o que o governador do assistente já decidiu: nenhuma leitura
 * deles libera mais memória, mais threads ou mais calor. Se um pilar falhar ao abrir, o assistente segue com as próprias leituras.
 */
class PocoRuntime private constructor(
    private val hardware: () -> EngineSnapshot?,
    private val thermal: ThermalController,
    private val memory: MemoryController,
    private val battery: BatteryController,
) {
    /** Aplica os níveis dos pilares ao retrato medido pelo assistente. */
    fun tighten(d: DeviceSnapshot): DeviceSnapshot {
        val mode = if (d.game) ForegroundMode.GAME else ForegroundMode.NORMAL
        if (memory.state.value.mode != mode) memory.mode(mode)
        return RuntimeVerdict(thermal.state.value.level, battery.state.value.level, memory.state.value.level).tighten(d)
    }

    fun describe(): String {
        val s = hardware()
        return buildString {
            append("Aparelho reconhecido: ")
            append(s?.let { name(it) } ?: "ainda não identificado").append('\n')
            append("Perfil: ").append(s?.configuration?.profile ?: "conservador")
            append(" · calor ").append(RuntimeVerdict.label(thermal.state.value.level))
            append(" · RAM ").append(RuntimeVerdict.label(memory.state.value.level))
            append(" · bateria ").append(RuntimeVerdict.label(battery.state.value.level))
        }
    }

    private fun name(s: EngineSnapshot): String {
        val name = s.device.commercialName.value ?: s.device.modelCode.value ?: "sem nome informado"
        return if (s.device.isPoco == true) "$name (catálogo POCO)" else name
    }

    companion object {
        /** Bloqueia até o reconhecimento do aparelho; chame fora da thread principal. Null quando algum pilar não abriu. */
        @JvmStatic
        fun start(context: Context, models: IdleModels, failed: java.util.function.Consumer<String>): PocoRuntime? {
            val engine = try {
                PocoEngineFactory.create(context)
            } catch (e: RuntimeException) {
                failed.accept("POCO Engine: ${e.message}")
                return null
            }
            return try {
                val memory = SmartRamFactory.create(context)
                val thermal = ThermalControlFactory.create(context, engine)
                val battery = BatteryIntelligenceFactory.create(context, engine)
                memory.register(consumer(models))
                memory.start(); thermal.start(); battery.start()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        engine.initialize()
                    } catch (e: RuntimeException) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        failed.accept("reconhecimento do aparelho: ${e.message}")
                    }
                }
                PocoRuntime({ engine.snapshot.value }, thermal, memory, battery)
            } catch (e: RuntimeException) {
                failed.accept("runtime POCO: ${e.message}")
                null
            }
        }

        private fun consumer(models: IdleModels) = object : MemoryConsumer {
            override val name = "modelos do assistente"
            override val stage = ReleaseStage.IDLE_MODEL
            override fun heldBytes(): Long = models.heldBytes()
            override fun release(level: MemoryLevel, bytes: Long): Long = models.releaseIdle()
        }
    }
}

/** Tradução pura dos níveis dos pilares para o governador do assistente. Nível desconhecido não muda nada. */
data class RuntimeVerdict(val thermal: ThermalRisk, val energy: EnergyLevel, val memory: MemoryLevel) {
    fun tighten(d: DeviceSnapshot): DeviceSnapshot {
        val heat = if (thermal == ThermalRisk.UNKNOWN) d.thermal else maxOf(d.thermal, thermal.severity)
        val saving = d.powerSave || (!d.charging && (energy == EnergyLevel.LOW || energy == EnergyLevel.CRITICAL))
        val short = d.lowMemory || memory == MemoryLevel.CRITICAL
        if (heat == d.thermal && saving == d.powerSave && short == d.lowMemory) return d
        return DeviceSnapshot(
            d.totalRamMb, d.availRamMb, short, heat, d.batteryPct, d.charging, saving, d.game, d.cores, d.lowThresholdMb,
        ).inConversation(d.conversation)
    }

    companion object {
        fun label(level: Enum<*>): String = when (level.name) {
            "NORMAL" -> "normal"
            "ATTENTION" -> "atenção"
            "MODERATE" -> "moderado"
            "ELEVATED" -> "alto"
            "LOW" -> "baixa"
            "CRITICAL" -> "crítico"
            "EMERGENCY" -> "emergência"
            else -> "sem leitura"
        }
    }
}
