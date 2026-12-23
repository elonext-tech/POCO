package com.elonext.poco.neural.android

import android.content.Context
import android.os.BatteryManager
import android.os.Debug
import com.elonext.poco.core.EngineSnapshot
import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.engine.PocoEngineFactory
import java.io.File
import java.io.IOException

/** Leituras do Android para o benchmark. null significa que o ambiente não permite medir; nunca é estimativa. */
public class AndroidProbes(context: Context) {
    private val app = context.applicationContext

    /** Memória residente do processo agora. */
    public fun residentKb(): Long? = status("VmRSS")

    /** Maior memória residente desde o início do processo; não volta a cair entre medições. */
    public fun peakResidentKb(): Long? = status("VmHWM")

    /** PSS atual. Mais lento que [residentKb]; não chamar dentro do trecho cronometrado. */
    public fun pssKb(): Long? = Debug.getPss().takeIf { it > 0 }

    /** Energia restante da bateria, em nWh. Só em aparelho físico fora da tomada, quando o medidor existe. */
    public fun batteryEnergyNwh(snapshot: EngineSnapshot): Long? = battery(snapshot, BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)

    /** Carga restante, em µAh, nas mesmas condições. */
    public fun batteryChargeUah(snapshot: EngineSnapshot): Long? = battery(snapshot, BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)

    public fun environment(snapshot: EngineSnapshot, conditions: Map<String, String> = emptyMap()): MeasurementContext =
        PocoEngineFactory.measurementContext(snapshot, conditions)

    private fun battery(snapshot: EngineSnapshot, property: Int): Long? {
        if (environment(snapshot).environment != MeasurementEnvironment.PHYSICAL_DEVICE) return null
        val manager = app.getSystemService(BatteryManager::class.java) ?: return null
        // Na tomada o contador sobe ou fica parado e não descreve o consumo.
        if (manager.isCharging) return null
        // Aparelhos sem o medidor devolvem 0, Int.MIN_VALUE ou Long.MIN_VALUE.
        return manager.getLongProperty(property).takeIf { it > 0 }
    }

    private fun status(field: String): Long? = try {
        File("/proc/self/status").useLines { parseStatus(it, field) }
    } catch (_: IOException) {
        null
    }
}

internal fun parseStatus(lines: Sequence<String>, field: String): Long? =
    lines.firstOrNull { it.startsWith("$field:") }?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull()?.takeIf { it > 0 }
