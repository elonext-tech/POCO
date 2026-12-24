@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.battery

import com.elonext.poco.battery.benchmark.BatteryBenchmark
import com.elonext.poco.battery.benchmark.BatteryCostReport
import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.EnergyActivity
import com.elonext.poco.battery.governor.EnergyProfiles
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.instant.InstantPlatform
import com.elonext.poco.instant.InstantState
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionExecutor
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.AppCatalog
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.InstantRequest
import com.elonext.poco.memory.MemoryController
import com.elonext.poco.memory.contracts.MemoryCapabilities
import com.elonext.poco.memory.contracts.MemoryPlatform
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.MemorySignal
import com.elonext.poco.memory.contracts.ProcessExit
import com.elonext.poco.memory.contracts.SampleDepth
import com.elonext.poco.neural.NeuralConfig
import com.elonext.poco.neural.NeuralEngine
import com.elonext.poco.neural.NeuralPlatform
import com.elonext.poco.neural.budget.BudgetControls
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.neural.contracts.InferenceRequest
import com.elonext.poco.neural.contracts.NeuralResult
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.neural.model.ModelValidator
import com.elonext.poco.neural.model.ReferenceSets
import com.elonext.poco.neural.store.BundledModelRepository
import com.elonext.poco.thermal.ThermalController
import com.elonext.poco.thermal.contracts.BatteryHeat
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalPlatform
import com.elonext.poco.thermal.governor.ThermalProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import com.elonext.poco.memory.contracts.Support as MemorySupport
import com.elonext.poco.thermal.contracts.Support as ThermalSupport

/** Pilares 01 a 05 reais por baixo da bateria, com modelo e inferência de verdade. */
class PillarIntegrationTest {
    private val hardware = NeuralHardware(
        arch = CpuArch.ARM64, cores = 8, cpuFeatures = setOf(CpuFeature.NEON, CpuFeature.DOTPROD, CpuFeature.I8MM),
        openGlEs = GraphicsStage.OPERATION_VERIFIED, physicalMemoryMb = 8_000, androidApi = 36,
    )
    private val models = BundledModelRepository { File(System.getProperty("poco.models.dir"), it).inputStream() }

    private fun request(id: String, priority: WorkPriority = WorkPriority.USER_VISIBLE): InferenceRequest {
        val manifest = models.manifests().first { it.id == id }
        val graph = ModelValidator.validate(manifest, models.model(manifest))
        val case = ReferenceSets.parse(models.references(manifest), graph).first()
        return InferenceRequest(graph.inputSpecs.mapIndexed { i, spec -> Tensor(spec, case.inputs[i]) }, id, priority = priority)
    }

    private class Heat(var state: ThermalState = ThermalState.NONE) : ThermalPlatform {
        private var listener: ((ThermalState) -> Unit)? = null
        override fun capabilities() = ThermalCapabilities(36, ThermalSupport.SUPPORTED)
        override fun status() = state
        override fun listen(listener: (ThermalState) -> Unit): AutoCloseable { this.listener = listener; listener(state); return AutoCloseable { this.listener = null } }
        override fun headroom(forecastSeconds: Int): Float? = null
        override fun headroomThresholds(): Map<ThermalState, Float> = emptyMap()
        override fun battery() = BatteryHeat(31.0, false)
        fun emit(now: ThermalState) { state = now; listener?.invoke(now) }
    }

    private class Ram(private val clock: EngineClock) : MemoryPlatform {
        var availableMb = 5_000L
        override fun capabilities() = MemoryCapabilities(36, MemorySupport.SUPPORTED, MemorySupport.SUPPORTED, MemorySupport.SUPPORTED, MemorySupport.SUPPORTED, MemorySupport.SUPPORTED)
        override fun sample(depth: SampleDepth) = MemorySample(clock.monotonicNs(), 8_000L shl 20, availableMb shl 20, 400L shl 20, availableMb <= 400, false, javaUsedBytes = 40L shl 20, javaMaxBytes = 512L shl 20)
        override fun listen(listener: (MemorySignal) -> Unit) = AutoCloseable { }
        override fun exits(): List<ProcessExit> = emptyList()
        override fun close() { }
    }

    private companion object { val JSON = Json { prettyPrint = true } }

    private inner class Stack(scope: TestScope) : AutoCloseable {
        val lab = Lab(scope)
        val heat = Heat()
        val ram = Ram(lab.clock)
        val thermal = ThermalController(heat, ThermalProfile.of(hardware), lab.clock, scope.backgroundScope.coroutineContext)
        val memory = MemoryController(ram, null, lab.clock, scope.backgroundScope.coroutineContext)
        val base = CountedHost()
        val host by lazy { lab.battery.guard(thermal.guard(memory.guard(base))) }
        init { memory.start(); thermal.start(); lab.battery.start() }
        override fun close() { lab.battery.close(); thermal.close(); memory.close() }
    }

    @Test
    fun `inferencia real passa pelos cinco pilares e para quando a bateria acaba`() = runTest {
        Stack(this).use { s ->
            val controls = BudgetControls(thermal = s.thermal.control, memory = s.memory.control, battery = s.lab.battery.control)
            NeuralEngine(NeuralPlatform(s.host, { hardware }), models, emptyList(), NeuralConfig(controls = controls)).use { neural ->
                suspend fun run(priority: WorkPriority = WorkPriority.USER_VISIBLE) = withContext(Dispatchers.Default) { neural.run(request("digits-cnn-int8", priority)) }
                assertTrue(run(WorkPriority.BACKGROUND) is NeuralResult.Success)
                val first = run()
                assertTrue((first as? NeuralResult.Failure)?.error.toString(), first is NeuralResult.Success)
                s.lab.percent(12)
                runCurrent()
                assertTrue("com pouca bateria nenhum acelerador", neural.budget().backends.none { it == Backend.GPU || it == Backend.NPU_QUALCOMM })
                assertTrue("segundo plano recusado", run(WorkPriority.BACKGROUND) is NeuralResult.Failure)
                val background = s.host.admit(WorkRequest("indice", WorkPriority.BACKGROUND, 1))
                assertEquals(Admission.Refused("Prioridade BACKGROUND suspensa para poupar bateria"), background)
                assertEquals(Admission.Refused("Trabalho pesado suspenso para poupar bateria"), s.host.admit(WorkRequest("modelo", WorkPriority.USER_VISIBLE, 1, heavy = true)))
            }
        }
    }

    @Test
    fun `vale sempre o limite mais restritivo dos tres`() = runTest {
        Stack(this).use { s ->
            runCurrent()
            val open = s.host.policy.value
            s.heat.emit(ThermalState.CRITICAL); runCurrent()
            val hot = s.host.policy.value
            assertEquals(0, hot.maxHeavyOperations)
            s.lab.percent(4); runCurrent()
            val empty = s.host.policy.value
            assertTrue(empty.maxConcurrency <= hot.maxConcurrency && empty.memoryBudgetMb <= hot.memoryBudgetMb && hot.allowedPriorities.containsAll(empty.allowedPriorities))
            assertTrue(open.maxHeavyOperations >= hot.maxHeavyOperations)
            for (percent in listOf(4, 12, 25, 80)) { s.lab.percent(percent); val quick = s.host.admit(WorkRequest("comando", WorkPriority.CRITICAL, 0)); assertTrue("$percent%: $quick", quick is Admission.Granted); (quick as Admission.Granted).close() }
        }
    }

    @Test
    fun `vagas voltam por inteiro depois de mil admissoes`() = runTest {
        Stack(this).use { s ->
            runCurrent()
            var granted = 0
            repeat(1_000) { i ->
                s.lab.phone.percent = if (i % 7 == 0) 12 else 80
                if (i % 50 == 0) s.lab.battery.refresh()
                (s.host.admit(WorkRequest("t$i", WorkPriority.entries[i % 4], 1, heavy = i % 5 == 0)) as? Admission.Granted)?.also { granted++ }?.close()
            }
            assertTrue(granted > 200)
            val slots = List(6) { s.base.admit(WorkRequest("livre", WorkPriority.CRITICAL, 100)) }
            assertTrue("todas as vagas voltaram", slots.all { it is Admission.Granted })
        }
    }

    @Test
    fun `memoria sondada no Smart RAM nao faz falta a quem cabe no limite`() = runTest {
        Stack(this).use { s ->
            runCurrent()
            s.lab.percent(12); runCurrent()
            val limit = s.host.policy.value.memoryBudgetMb
            repeat(50) { i ->
                val whole = s.host.admit(WorkRequest("tudo$i", WorkPriority.USER_VISIBLE, limit))
                assertTrue("$i: $whole", whole is Admission.Granted)
                (whole as Admission.Granted).close()
                assertTrue(s.host.admit(WorkRequest("demais$i", WorkPriority.USER_VISIBLE, limit + 1)) is Admission.Refused)
            }
        }
    }

    private class Phone : AppCatalog, ActionExecutor {
        var done = 0
        override suspend fun installed() = listOf(InstalledApp("com.whatsapp", "WhatsApp"))
        override fun observe(onChange: () -> Unit) = AutoCloseable {}
        override fun unavailable(action: Action): ActionResult? = null
        override suspend fun execute(action: Action): ActionResult { done++; return ActionResult(ActionState.DISPATCHED) }
    }

    @Test
    fun `comando real do Instant Response roda em qualquer nivel sem ler a bateria`() = runTest {
        Stack(this).use { s ->
            runCurrent()
            val phone = Phone()
            InstantEngine(InstantPlatform(s.host, phone, phone, 36)).use { instant ->
                val percents = listOf(80, 25, 12, 4)
                for (percent in percents) {
                    s.lab.percent(percent)
                    val reads = s.lab.phone.samples
                    val outcome = withContext(Dispatchers.Default) { instant.handle(InstantRequest("Abre o WhatsApp.")) }
                    assertEquals("$percent%", InstantState.DISPATCHED, outcome.state)
                    assertEquals(reads, s.lab.phone.samples)
                }
                assertEquals(percents.size, phone.done)
            }
        }
    }

    @Test
    fun `hospedeiro devolve o mesmo e reserva uma vaga para comandos`() = runTest {
        val lab = Lab(this).also { it.battery.start() }
        val base = CountedHost(roomy(concurrency = 3))
        val host = lab.battery.guard(base)
        assertSame(host, lab.battery.guard(base))
        assertSame(host, lab.battery.guard(host))
        val held = List(3) { host.admit(WorkRequest("w$it", WorkPriority.USER_VISIBLE, 1)) }
        assertEquals(2, held.count { it is Admission.Granted })
        val quick = host.admit(WorkRequest("comando", WorkPriority.CRITICAL, 0))
        assertTrue(quick is Admission.Granted)
        lab.percent(4)
        assertEquals(1, host.policy.value.maxConcurrency)
        assertEquals("o que já rodava não é tomado, só barra novos", true, host.admit(WorkRequest("x", WorkPriority.USER_VISIBLE, 1)) is Admission.Refused)
        val selection = host.select(Operation("op"))
        assertEquals(listOf(Backend.CPU_OPTIMIZED, Backend.CPU_BASIC), selection.order)
        assertEquals(2, selection.rejected.size)
    }

    @Test
    fun `parametros termicos seguem para o ajuste da bateria`() = runTest {
        val s = Stack(this)
        val asked = com.elonext.poco.thermal.contracts.InferenceTuning(threads = 8, contextTokens = 4_000)
        val knobs = com.elonext.poco.thermal.contracts.InferenceKnob.entries.toSet()
        s.lab.percent(12)
        val both = s.lab.battery.tune(s.thermal.tune(asked, knobs).tuning, knobs)
        assertEquals(2, both.tuning.threads)
        assertEquals(3_000, both.tuning.contextTokens)
        assertTrue(both.mustInform)
        s.close()
    }

    @Test
    fun `custo do pilar medido e rotulado`() {
        val phone = FakePhone(EngineClock.System)
        BatteryController(phone, EngineClock.System, Dispatchers.Default, profile = EnergyProfiles.of(STANDARD_HARDWARE)).use { battery ->
            battery.start()
            assertEquals(EnergyLevel.NORMAL, battery.state.value.level)
            val report = BatteryBenchmark(battery, EngineClock.System, MeasurementEnvironment.HOST_JVM).run(CountedHost(), 20_000)
            assertEquals(MeasurementEnvironment.HOST_JVM, report.environment)
            assertTrue("$report", report.limits.p95Ns < 1_000_000 && report.admission.p95Ns < 5_000_000)
            System.getProperty("poco.battery.report")?.let { dir ->
                File(dir).mkdirs()
                File(dir, "host.json").writeText(JSON.encodeToString(BatteryCostReport.serializer(), report) + "\n")
            }
        }
    }
}
