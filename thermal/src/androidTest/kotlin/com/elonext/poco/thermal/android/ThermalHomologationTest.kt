package com.elonext.poco.thermal.android

import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.thermal.ThermalController
import com.elonext.poco.thermal.benchmark.ThermalBenchmark
import com.elonext.poco.thermal.benchmark.ThermalBenchmarkReport
import com.elonext.poco.thermal.contracts.ThermalActivity
import com.elonext.poco.thermal.governor.ThermalProfile
import com.elonext.poco.neural.budget.NeuralProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Carga real de CPU sob o Thermal Control. Sem argumentos dura poucos segundos; o roteiro
 * `tools/homologation/thermal_physical.py` pede a duração longa e guarda o resultado.
 */
class ThermalHomologationTest {
    private val arguments: Bundle = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun cargaSustentadaComRecuperacao() = runBlocking {
        val seconds = arguments.getString("sustainSeconds")?.toLong() ?: 5
        val profile = NeuralProfile.valueOf(arguments.getString("profile") ?: "C")
        val virtual = Build.HARDWARE.lowercase().let { "ranchu" in it || "goldfish" in it } || Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("arm") != true
        val environment = if (virtual) MeasurementEnvironment.EMULATOR else MeasurementEnvironment.PHYSICAL_DEVICE
        val platform = AndroidThermalPlatform(context)
        ThermalController(platform, ThermalProfile.of(profile), BootClock, Dispatchers.Default).use { controller ->
            controller.start()
            val benchmark = ThermalBenchmark(controller, BootClock, environment, { Debug.getPss() }, ::consumedMwh)
            val values = FloatArray(1 shl 16) { it * 0.5f }
            val report = controller.begin(ThermalActivity.HEAVY).use {
                benchmark.run(seconds * 1_000, workers = 2, recoveryLimitMs = if (seconds > 60) 600_000 else 1_000) { load(values) }
            }
            // Em linhas curtas: o logcat corta mensagens longas.
            Json.encodeToString(ThermalBenchmarkReport.serializer(), report).chunked(3_000).forEachIndexed { i, part -> Log.i(TAG, "BENCH $i $part") }
            controller.diagnostics.export().replace("\n", "").chunked(3_000).forEachIndexed { i, part -> Log.i(TAG, "DIAG $i $part") }
            assertEquals(environment, report.environment)
            assertTrue("nenhum bloco terminou", report.sustained.completed > 0)
            if (virtual) assertNull(report.sustained.energyMwh)
        }
    }

    private fun load(values: FloatArray) { repeat(40) { for (i in values.indices) values[i] = values[i] * 0.999f + 1f } }

    /** Consumo do aparelho inteiro desde a carga completa; null na tomada ou sem medidor. */
    private fun consumedMwh(): Double? {
        val manager = context.getSystemService(BatteryManager::class.java) ?: return null
        if (manager.isCharging) return null
        return manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER).takeIf { it > 0 }?.let { -it / 1e6 }
    }

    private companion object { const val TAG = "PocoThermal" }
}
