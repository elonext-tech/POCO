package com.elonext.poco.battery.android

import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.battery.BatteryConfig
import com.elonext.poco.battery.BatteryController
import com.elonext.poco.battery.benchmark.BatteryBenchmark
import com.elonext.poco.battery.benchmark.BatteryCostReport
import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.EnergyActivity
import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.EnergyReason
import com.elonext.poco.battery.contracts.MeterGap
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.PerformanceProfile
import com.elonext.poco.core.policy.ResourceGovernor
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.Selection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Battery Intelligence completo sobre o Android real. A simulação de bateria pelo `dumpsys` só roda em emulador; em aparelho
 * físico nada é simulado nem alterado. O roteiro `tools/homologation/battery_physical.py` guarda o resultado.
 */
class BatteryHomologationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val virtual = AndroidBatteryPlatform(context).use { it.capabilities().virtual }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    @After fun restore() { if (virtual) { shell("dumpsys battery reset"); shell("settings put global low_power 0") } }

    private class Host(policy: ResourcePolicy) : NeuralEngineHost {
        private val governor = ResourceGovernor(policy)
        override val policy = MutableStateFlow(policy)
        override val capabilities = MutableStateFlow(CapabilitySnapshot())
        override fun select(operation: Operation) = Selection(listOf(Backend.CPU_BASIC), emptyList(), "teste")
        override fun admit(request: WorkRequest) = governor.admit(request)
    }

    private fun BatteryController.waitFor(level: EnergyLevel) = runBlocking { withTimeout(20_000) { state.first { it.level == level } } }

    @Test
    fun custoDoPilarMedidoNoAparelho() {
        val environment = if (virtual) MeasurementEnvironment.EMULATOR else MeasurementEnvironment.PHYSICAL_DEVICE
        BatteryIntelligenceFactory.create(context).use { battery ->
            battery.start()
            val policy = ResourcePolicy(PerformanceProfile.PRO, 1_024, 6, 2, 10_000, listOf(Backend.CPU_BASIC), WorkPriority.entries.toSet(), emptySet(), emptySet())
            val report = BatteryBenchmark(battery, BatteryClock, environment).run(Host(policy), 2_000)
            emit("COST", Json.encodeToString(BatteryCostReport.serializer(), report))
            emit("DIAG", battery.diagnostics.export().replace("\n", ""))
            assertEquals(environment, report.environment)
            if (virtual) assertEquals(MeterGap.VIRTUAL_DEVICE, battery.state.value.consumption.gap)
        }
    }

    @Test
    fun cicloDeVidaRepetidoNoAparelho() {
        val battery = BatteryIntelligenceFactory.create(context)
        repeat(20) { battery.start(); battery.begin(EnergyActivity.LIGHT).close(); battery.stop() }
        battery.start()
        assertTrue("${battery.state.value}", battery.state.value.sample != null)
        battery.close()
        assertTrue(battery.state.value.level.severity >= EnergyLevel.UNKNOWN.severity)
    }

    /** Do evento do sistema até a decisão, sem chamar `refresh`. */
    @Test
    fun eventosReaisMudamONivelNoEmulador() {
        assumeTrue("só em emulador", virtual)
        shell("dumpsys battery unplug"); shell("dumpsys battery set status 3"); shell("dumpsys battery set level 80")
        BatteryIntelligenceFactory.create(context, config = BatteryConfig(holdMs = 1_000)).use { battery ->
            battery.start()
            assertEquals(ChargePhase.ON_BATTERY, battery.state.value.phase)
            assertEquals(EnergyLevel.NORMAL, battery.state.value.level)
            shell("dumpsys battery set level 4")
            battery.waitFor(EnergyLevel.CRITICAL)
            shell("dumpsys battery set ac 1"); shell("dumpsys battery set status 2")
            battery.waitFor(EnergyLevel.LOW)
            assertEquals(ChargePhase.CHARGING, battery.state.value.phase)
            assertTrue(EnergyReason.CHARGING in battery.state.value.reasons)
            emit("EVENT", battery.diagnostics.export().replace("\n", ""))
        }
    }

    /** Em linhas curtas: o logcat corta mensagens longas. */
    private fun emit(kind: String, json: String) = json.chunked(3_000).forEachIndexed { i, part -> Log.i("PocoBattery", "$kind $i $part") }
}
