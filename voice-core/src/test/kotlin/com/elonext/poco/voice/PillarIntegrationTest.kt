@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.voice

import com.elonext.poco.battery.BatteryController
import com.elonext.poco.battery.contracts.BatteryCapabilities
import com.elonext.poco.battery.contracts.BatteryPlatform
import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargeStatus
import com.elonext.poco.battery.contracts.PlugSource
import com.elonext.poco.battery.contracts.PowerConditions
import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.AgentOrchestratorHost
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.ResourceGovernor
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.instant.InstantConfig
import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.instant.InstantPlatform
import com.elonext.poco.instant.InstantState
import com.elonext.poco.instant.contracts.InstantRequest
import com.elonext.poco.memory.MemoryController
import com.elonext.poco.memory.contracts.MemoryCapabilities
import com.elonext.poco.memory.contracts.MemoryPlatform
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.MemorySignal
import com.elonext.poco.memory.contracts.ProcessExit
import com.elonext.poco.memory.contracts.SampleDepth
import com.elonext.poco.memory.policy.VoiceMemoryPolicy
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.thermal.ThermalController
import com.elonext.poco.thermal.contracts.BatteryHeat
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalPlatform
import com.elonext.poco.thermal.governor.ThermalProfile
import com.elonext.poco.voice.command.ConfidenceScale
import com.elonext.poco.voice.command.VoiceCommandRouter
import com.elonext.poco.voice.command.VoiceOutcome
import com.elonext.poco.voice.command.VoiceReason
import com.elonext.poco.voice.contracts.VoiceModelRole
import com.elonext.poco.voice.governor.VoiceModels
import com.elonext.poco.voice.governor.VoiceResourceGovernor
import com.elonext.poco.voice.language.SpokenLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.elonext.poco.battery.contracts.Support as BatterySupport
import com.elonext.poco.memory.contracts.Support as MemorySupport
import com.elonext.poco.thermal.contracts.Support as ThermalSupport

/** Controladores reais dos pilares 01, 03, 04, 05 e 06; só as leituras do aparelho são roteiros. */
class PillarIntegrationTest {
    private class Heat : ThermalPlatform {
        private var listener: ((ThermalState) -> Unit)? = null; private var state = ThermalState.NONE
        override fun capabilities() = ThermalCapabilities(36, ThermalSupport.SUPPORTED)
        override fun status() = state
        override fun listen(listener: (ThermalState) -> Unit): AutoCloseable { this.listener = listener; listener(state); return AutoCloseable { } }
        override fun headroom(forecastSeconds: Int): Float? = null
        override fun headroomThresholds(): Map<ThermalState, Float> = emptyMap()
        override fun battery() = BatteryHeat(31.0, false)
        fun emit(now: ThermalState) { state = now; listener?.invoke(now) }
    }

    private class Ram(private val clock: EngineClock) : MemoryPlatform {
        var availableMb = 5_000L; private var listener: ((MemorySignal) -> Unit)? = null
        override fun capabilities() = MemoryCapabilities(36, MemorySupport.SUPPORTED, MemorySupport.SUPPORTED, MemorySupport.SUPPORTED, MemorySupport.SUPPORTED, MemorySupport.SUPPORTED)
        override fun sample(depth: SampleDepth) = MemorySample(clock.monotonicNs(), 8_000L shl 20, availableMb shl 20, 400L shl 20, availableMb <= 400, false, javaUsedBytes = 40L shl 20, javaMaxBytes = 512L shl 20)
        override fun listen(listener: (MemorySignal) -> Unit): AutoCloseable { this.listener = listener; return AutoCloseable { } }
        override fun exits(): List<ProcessExit> = emptyList()
        override fun close() { }
    }

    private class Battery(private val clock: EngineClock) : BatteryPlatform {
        var percent = 80; val listeners = ArrayList<() -> Unit>()
        override fun capabilities() = BatteryCapabilities(36, false, BatterySupport.SUPPORTED, BatterySupport.SUPPORTED, events = BatterySupport.SUPPORTED)
        override fun sample() = BatterySample(clock.monotonicNs(), percent, ChargeStatus.DISCHARGING, PlugSource.NONE, 4_000, null, null, 5, null, null)
        override fun conditions() = PowerConditions(powerSave = false, deviceIdle = false)
        override fun listen(listener: () -> Unit): AutoCloseable { listeners += listener; return AutoCloseable { } }
        override fun close() { }
    }

    private class Base : NeuralEngineHost, AgentOrchestratorHost {
        private val governor = ResourceGovernor(ROOMY)
        override val policy = MutableStateFlow(ROOMY)
        override val capabilities = MutableStateFlow(CapabilitySnapshot())
        override fun select(operation: Operation) = error("sem uso")
        override fun admit(request: WorkRequest): Admission = governor.admit(request)
    }

    private class Stack(scope: TestScope) : AutoCloseable {
        val clock = FakeClock(); val heat = Heat(); val ram = Ram(clock); val cell = Battery(clock)
        val context = scope.backgroundScope.coroutineContext
        val thermal = ThermalController(heat, ThermalProfile.of(NeuralHardware(arch = CpuArch.ARM64, cores = 8, cpuFeatures = setOf(CpuFeature.NEON, CpuFeature.DOTPROD, CpuFeature.I8MM), openGlEs = GraphicsStage.OPERATION_VERIFIED, physicalMemoryMb = 8_000, androidApi = 36)), clock, context)
        val memory = MemoryController(ram, null, clock, context)
        val battery = BatteryController(cell, clock, context)
        val host by lazy { battery.guard(thermal.guard(memory.guard(Base()))) }
        val models by lazy { VoiceModels(host, VoiceMemoryPolicy(memory.broker), clock) }
        val careful = RECOGNIZER.copy(id = "grande", role = VoiceModelRole.CAREFUL_RECOGNIZER, memoryBytes = 200L shl 20)
        val governor by lazy { VoiceResourceGovernor(host, models, { listOf(RECOGNIZER, careful) }, { battery.state.value.level }, { memory.state.value.level }, 8).also { memory.register(it) } }
        init { memory.start(); thermal.start(); battery.start() }
        fun percent(value: Int) { cell.percent = value; cell.listeners.toList().forEach { it() }; battery.refresh() }
        override fun close() { battery.close(); thermal.close(); memory.close() }
    }

    @Test fun `o plano segue o limite mais restritivo e o comando simples continua`() = runTest {
        Stack(this).use { s ->
            runCurrent()
            val normal = s.governor.plan()
            assertEquals("rapido", normal.recognizer); assertEquals("${normal.reasons}", "grande", normal.careful)
            val recognizer = FakeRecognizer(ArrayDeque(listOf("abre o zap")))
            val apps = FakeApps(WHATSAPP); val executor = FakeExecutor()
            val instant = InstantEngine(InstantPlatform(s.host, apps, executor, 36), InstantConfig(), clock = s.clock)
            var heat: () -> Unit = {}
            val hook: suspend () -> Unit = { heat(); heat = {} }
            val phrase = quiet(3) + voiced(10) + listOf<Any>(hook) + voiced(10) + quiet(60)
            val engine = VoiceEngine(
                VoiceParts(
                    FakeMicrophone(scripts = ArrayDeque(List(4) { phrase })), { FakeDetector() }, s.models, { listOf(RECOGNIZER) }, { s.governor.plan() }, { _, _ -> recognizer },
                    VoiceCommandRouter(instant, SpokenLanguage(), ConfidenceScale(0.3f, 0.6f)), voice = { null },
                ), clock = s.clock,
            )
            suspend fun works(label: String) {
                s.clock.advance(5_000)
                val turn = withContext(Dispatchers.Default) { engine.listen() }
                assertTrue("$label: $turn ${turn.outcome.response} ${s.governor.plan()}", (turn.outcome as? VoiceOutcome.Understood)?.done == true)
            }
            works("normal")
            s.percent(4); runCurrent()
            assertNull("bateria", s.governor.plan().careful); assertEquals(1, s.governor.plan().threads); works("bateria")
            s.percent(80); s.clock.advance(120_000); s.battery.refresh(); s.clock.advance(120_000); s.battery.refresh(); runCurrent()
            assertEquals("grande", s.governor.plan().careful)
            // O calor chega com a pessoa falando: o pedido em curso termina, e só o próximo é recusado, com motivo.
            heat = { s.heat.emit(ThermalState.CRITICAL); runCurrent(); s.governor.adjust(s.governor.plan()) }
            works("calor no meio")
            assertNull(s.governor.plan().careful); assertEquals(1, s.governor.plan().threads)
            s.models.release()
            val hot = withContext(Dispatchers.Default) { engine.listen() }
            assertTrue("$hot", hot.outcome is VoiceOutcome.Understood || hot.reason == VoiceReason.MODEL_MISSING && hot.outcome.response.isNotBlank())
            assertEquals("digitado continua valendo", InstantState.DONE, instant.handle(InstantRequest("abre o zap")).state)
            engine.close()
            assertEquals("Smart RAM recebeu tudo de volta", 0L, s.memory.allocations.held().sumOf { it.bytes })
        }
    }

    @Test fun `memoria apertada tira o modelo grande e solta o ocioso`() = runTest {
        Stack(this).use { s ->
            runCurrent()
            val governor = s.governor
            s.models.use(RECOGNIZER, 1, 60_000, false, { FakeRecognizer(ArrayDeque(listOf(""))) }) { }
            assertEquals("já carregado continua cabendo", "rapido", governor.plan().recognizer)
            s.ram.availableMb = 450; s.clock.advance(10_000); s.memory.refresh(); runCurrent()
            assertNull(governor.plan().careful)
            assertEquals(0L, governor.plan().keepWarmMs)
            governor.adjust(governor.plan())
            assertEquals(emptySet<VoiceModelRole>(), s.models.active)
            assertNotNull(s.memory.state.value)
        }
    }
}
