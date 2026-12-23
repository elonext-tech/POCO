package com.elonext.poco.neural.android

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import com.elonext.poco.core.EngineSnapshot
import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.engine.PocoEngineFactory
import com.elonext.poco.neural.benchmark.EnergyProbe
import com.elonext.poco.neural.benchmark.ThermalReading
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

    /** Consumo acumulado do aparelho inteiro, pelo medidor da bateria; null na tomada, no emulador ou sem medidor. */
    public fun energy(snapshot: EngineSnapshot): EnergyProbe = BatteryEnergy {
        val volts = batteryIntent()?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)?.takeIf { it > 0 }
        BatteryReading(batteryEnergyNwh(snapshot), batteryChargeUah(snapshot), volts)
    }

    /** Temperatura da bateria e estado térmico que o Android publica, sem permissão. No emulador os valores são fictícios. */
    public fun thermal(): ThermalReading {
        val power = app.getSystemService(PowerManager::class.java)
        return ThermalReading(
            batteryCelsius = batteryIntent()?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.takeIf { it > 0 }?.let { it / 10.0 },
            status = if (Build.VERSION.SDK_INT >= 29) power?.currentThermalStatus else null,
            // O Android devolve NaN quando não sabe ou quando a consulta é frequente demais.
            headroom = if (Build.VERSION.SDK_INT >= 30) power?.getThermalHeadroom(0)?.takeIf { it.isFinite() }?.toDouble() else null,
        )
    }

    /** Aviso fixo do sistema: consultar não registra receptor. */
    private fun batteryIntent(): Intent? = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    public fun environment(snapshot: EngineSnapshot, conditions: Map<String, String> = emptyMap()): MeasurementContext =
        PocoEngineFactory.measurementContext(snapshot, conditions)

    private fun battery(snapshot: EngineSnapshot, property: Int): Long? {
        if (environment(snapshot).environment != MeasurementEnvironment.PHYSICAL_DEVICE) return null
        val manager = app.getSystemService(BatteryManager::class.java) ?: return null
        // Na tomada o contador sobe ou fica parado e não descreve o consumo.
        if (manager.isCharging || (batteryIntent()?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0) return null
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
