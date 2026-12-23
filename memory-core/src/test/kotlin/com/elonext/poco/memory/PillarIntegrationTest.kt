@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory

import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.ThermalState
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
import com.elonext.poco.memory.benchmark.MemoryBenchmark
import com.elonext.poco.memory.benchmark.MemoryCostReport
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.governor.ForegroundMode
import com.elonext.poco.neural.NeuralConfig
import com.elonext.poco.neural.NeuralEngine
import com.elonext.poco.neural.NeuralPlatform
import com.elonext.poco.neural.benchmark.ProcMemoryProbe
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
import com.elonext.poco.thermal.contracts.Support
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalPlatform
import com.elonext.poco.thermal.governor.ThermalProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Pilares 01 a 04 reais por cima do Smart RAM, com modelo e inferência de verdade. */
class PillarIntegrationTest {
    private val hardware = NeuralHardware(
        arch = CpuArch.ARM64, cores = 8, cpuFeatures = setOf(CpuFeature.NEON, CpuFeature.DOTPROD, CpuFeature.I8MM),
        openGlEs = GraphicsStage.OPERATION_VERIFIED, physicalMemoryMb = 8_000, androidApi = 36,
    )
    private val models = BundledModelRepository { File(System.getProperty("poco.models.dir"), it).inputStream() }

    private fun request(id: String): InferenceRequest {
        val manifest = models.manifests().first { it.id == id }
        val graph = ModelValidator.validate(manifest, models.model(manifest))
        val case = ReferenceSets.parse(models.references(manifest), graph).first()
        return InferenceRequest(graph.inputSpecs.mapIndexed { i, spec -> Tensor(spec, case.inputs[i]) }, id)
    }

    /** Prazos do pilar 02 em tempo real, fora do relógio virtual. */
    private suspend fun NeuralEngine.real(id: String): NeuralResult = withContext(Dispatchers.Default) { run(request(id)) }

    private class Heat(private var state: ThermalState = ThermalState.NONE) : ThermalPlatform {
        private var listener: ((ThermalState) -> Unit)? = null
        override fun capabilities() = ThermalCapabilities(36, Support.SUPPORTED, Support.UNSUPPORTED, batteryTemperature = Support.SUPPORTED)
        override fun status() = state
        override fun listen(listener: (ThermalState) -> Unit): AutoCloseable { this.listener = listener; listener(state); return AutoCloseable { this.listener = null } }
        override fun headroom(forecastSeconds: Int): Float? = null
        override fun headroomThresholds(): Map<ThermalState, Float> = emptyMap()
        override fun battery() = BatteryHeat(31.0, false)
        fun emit(now: ThermalState) { state = now; listener?.invoke(now) }
    }

    private fun TestScope.engine(lab: Lab, host: MemoryHost) =
        NeuralEngine(NeuralPlatform(host, { hardware }), models, emptyList(), NeuralConfig(controls = BudgetControls(memory = lab.ram.control)))

    @Test
    fun `sessao real entra na conta e a emergencia a solta`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        engine(lab, lab.ram.guard(GovernedHost())).use { neural ->
            lab.ram.register(NeuralMemory(neural))
            val first = neural.real("digits-cnn-int8")
            assertTrue((first as? NeuralResult.Failure)?.error.toString(), first is NeuralResult.Success)
            lab.ram.hosted()
            assertEquals(neural.diagnostics().sessions.memoryMb * MB, lab.ram.allocations.heldBytes)
            assertTrue(lab.ram.allocations.heldBytes > 0)
            lab.memory(300)
            assertEquals(emptySet<String>(), neural.diagnostics().loadedModels)
            assertEquals(0L, lab.ram.allocations.heldBytes)
            assertTrue(neural.real("digits-cnn-int8") is NeuralResult.Failure)
            assertEquals("a recusa não carrega nada", 0, neural.diagnostics().sessions.memoryMb)
        }
        lab.ram.close()
    }

    @Test
    fun `modelo ocioso e descarregado sozinho e depois nada fica agendado`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        engine(lab, lab.ram.guard(GovernedHost())).use { neural ->
            lab.ram.register(NeuralMemory(neural, lab.clock))
            // Bloqueia de propósito: suspenso, o relógio virtual correria durante a inferência, que usa tempo real.
            assertTrue(runBlocking { neural.real("digits-cnn-int8") } is NeuralResult.Success)
            testScheduler.advanceTimeBy(60_000)
            assertEquals("dentro do prazo continua pronto", setOf("digits-cnn-int8"), neural.diagnostics().loadedModels)
            testScheduler.advanceTimeBy(PROFILE.of(MemoryLevel.NORMAL).idleModelMs + 60_000)
            assertEquals(emptySet<String>(), neural.diagnostics().loadedModels)
            assertEquals(0L, lab.ram.allocations.heldBytes)
            testScheduler.advanceTimeBy(60_000)
            val reads = lab.phone.samples
            testScheduler.advanceTimeBy(3_600_000)
            assertEquals(reads, lab.phone.samples)
        }
        lab.ram.close()
    }

    @Test
    fun `orcamento final respeita memoria e temperatura juntas`() = runTest {
        val lab = Lab(this)
        val heat = Heat()
        ThermalController(heat, ThermalProfile.of(NeuralProfile.F), lab.clock, StandardTestDispatcher(testScheduler)).use { thermal ->
            thermal.start(); lab.ram.start()
            lab.ram.followTemperature { thermal.limits().memoryPercent }
            val base = GovernedHost()
            val stacked = thermal.guard(lab.ram.guard(base))
            for (state in listOf(ThermalState.NONE, ThermalState.MODERATE, ThermalState.CRITICAL)) for (free in listOf(5_000L, 900L, 300L)) {
                heat.emit(state); lab.memory(free)
                testScheduler.advanceTimeBy(1)
                val now = stacked.policy.value
                assertTrue("$state $free: ${now.memoryBudgetMb} e ${lab.ram.limits().budgetBytes / MB}", now.memoryBudgetMb <= maxOf(1L, lab.ram.restrict(base.policy.value).memoryBudgetMb.toLong()))
                assertTrue(now.maxHeavyOperations <= minOf(lab.ram.limits().maxHeavy, thermal.limits().maxHeavy))
                assertTrue(now.memoryBudgetMb <= base.policy.value.memoryBudgetMb * thermal.limits().memoryPercent / 100)
            }
        }
        lab.ram.close()
    }

    private class Phone : AppCatalog, ActionExecutor {
        var done = 0
        override suspend fun installed() = listOf(InstalledApp("com.whatsapp", "WhatsApp"))
        override fun observe(onChange: () -> Unit) = AutoCloseable {}
        override fun unavailable(action: Action): ActionResult? = null
        override suspend fun execute(action: Action): ActionResult { done++; return ActionResult(ActionState.DISPATCHED) }
    }

    @Serializable
    private data class HostReport(
        val commit: String, val warning: String, val cost: MemoryCostReport,
        val commands: Int, val aloneMedianNs: Long, val guardedMedianNs: Long, val criticalMedianNs: Long, val addedMedianNs: Long,
    )

    /** Só o acréscimo do Smart RAM interessa. O número só é publicado com -Ppoco.memory.report, rotulado como de computador. */
    @Test
    fun `comando rapido sob pressao critica nao carrega modelo e o custo e medido`(): Unit = runBlocking {
        val phone = Bench(EngineClock.System)
        MemoryController(phone, PROFILE, EngineClock.System, Dispatchers.Default).use { ram ->
            ram.start()
            // Os casos se alternam a cada comando: medidos em sequência, o primeiro pagaria o aquecimento da JVM.
            suspend fun medians(vararg hosts: com.elonext.poco.core.policy.AgentOrchestratorHost): List<Long> {
                val actions = hosts.map { Phone() }
                val engines = hosts.mapIndexed { i, host -> InstantEngine(InstantPlatform(host, actions[i], actions[i], 36)) }
                try {
                    suspend fun once(i: Int) { assertEquals(InstantState.DISPATCHED, engines[i].handle(InstantRequest("Abre o WhatsApp.")).state) }
                    repeat(WARMUP) { for (i in hosts.indices) once(i) }
                    val times = hosts.map { LongArray(COMMANDS) }
                    for (n in 0 until COMMANDS) for (i in hosts.indices) { val start = System.nanoTime(); once(i); times[i][n] = System.nanoTime() - start }
                    for (phone in actions) assertEquals(COMMANDS + WARMUP, phone.done)
                    return times.map { it.apply { sort() }[COMMANDS / 2] }
                } finally { engines.forEach { it.close() } }
            }
            val base = GovernedHost()
            val plain = object : com.elonext.poco.core.policy.AgentOrchestratorHost {
                override val policy = base.policy
                override fun admit(request: com.elonext.poco.core.policy.WorkRequest) = base.admit(request)
            }
            val host = ram.guard(base)
            val (alone, guarded) = medians(plain, host)
            phone.availableMb = 300; ram.refresh()
            assertEquals(MemoryLevel.CRITICAL, ram.state.value.level)
            val reads = phone.samples
            val (critical) = medians(host)
            assertTrue("o comando não lê memória", phone.samples - reads <= 3)
            assertEquals(0L, ram.allocations.heldBytes)
            phone.availableMb = 5_000; ram.mode(ForegroundMode.NORMAL)
            val cost = MemoryBenchmark(ram, EngineClock.System, MeasurementEnvironment.HOST_JVM) { ProcMemoryProbe.residentKb() }.run(20_000)
            val report = HostReport(System.getenv("POCO_COMMIT") ?: "não informado", "Computador, com sinais simulados: não representa um POCO.", cost, COMMANDS, alone, guarded, critical, guarded - alone)
            assertTrue("$report", cost.limits.p95Ns < 1_000_000)
            assertTrue("$report", critical < 20_000_000)
            System.getProperty("poco.memory.report")?.let { File(it).apply { mkdirs() }.resolve("host.json").writeText(PRETTY.encodeToString(HostReport.serializer(), report) + "\n") }
        }
    }

    private companion object {
        const val COMMANDS = 2_000
        const val WARMUP = 3_000
        val PRETTY = Json { prettyPrint = true }
    }
}
