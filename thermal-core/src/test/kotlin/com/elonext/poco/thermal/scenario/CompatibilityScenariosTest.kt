@file:OptIn(ExperimentalCoroutinesApi::class)

package com.elonext.poco.thermal.scenario

import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.instant.InstantPlatform
import com.elonext.poco.instant.InstantState
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionExecutor
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.AppCatalog
import com.elonext.poco.instant.contracts.AudioStream
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.InstantRequest
import com.elonext.poco.instant.contracts.VolumeChange
import com.elonext.poco.neural.budget.BudgetControls
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.neural.budget.ResourceBudget
import com.elonext.poco.thermal.contracts.ThermalRisk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/** Cenários 19 e 20: os pilares 01, 02 e 03 reais por cima do controle térmico. */
class CompatibilityScenariosTest {
    private val whatsapp = InstalledApp("com.whatsapp", "WhatsApp")

    private class Phone(private val app: InstalledApp) : AppCatalog, ActionExecutor {
        val done: MutableList<Action> = Collections.synchronizedList(ArrayList())
        override suspend fun installed(): List<InstalledApp> = listOf(app)
        override fun observe(onChange: () -> Unit): AutoCloseable = AutoCloseable {}
        override fun unavailable(action: Action): ActionResult? = null
        override suspend fun execute(action: Action): ActionResult { done += action; return ActionResult(ActionState.DISPATCHED) }
    }

    /** O pilar 03 roda em threads reais; só o controle térmico usa o relógio virtual. */
    private fun commands(host: FakeEngineHost = FakeEngineHost(), setup: FakeThermalPlatform.() -> Unit = {}, body: suspend Lab.(InstantEngine, Phone) -> Unit) = runBlocking {
        Lab(TestCoroutineScheduler()).use { lab ->
            lab.platform.setup()
            lab.start()
            val phone = Phone(whatsapp)
            InstantEngine(InstantPlatform(lab.controller.guard(host), phone, phone, 36)).use { lab.body(it, phone) }
        }
    }

    private suspend fun Phone.obeys(engine: InstantEngine, label: String) {
        done.clear()
        assertEquals("$label: abrir", InstantState.DISPATCHED, engine.handle(InstantRequest("Abre o WhatsApp.")).state)
        assertEquals("$label: volume", InstantState.DISPATCHED, engine.handle(InstantRequest("Aumenta o volume.")).state)
        assertEquals(label, listOf(Action.OpenApp(whatsapp), Action.Volume(AudioStream.MEDIA, VolumeChange.Step(1))), done.toList())
    }

    @Test fun `cenario 19 - abrir aplicativo e volume funcionam em todos os niveis sem consultar sensor`() = commands { engine, phone ->
        for ((state, risk) in RISING) {
            heat(state)
            assertEquals(risk, level)
            val queries = platform.queries
            phone.obeys(engine, risk.name)
            assertEquals("o caminho rápido não consulta sensor", queries, platform.queries)
        }
    }

    @Test fun `cenario 19 - comandos funcionam tambem sem leitura termica`() = commands(setup = { silently(ThermalState.UNKNOWN); margin = null; heat = null; acceptsListener = false }) { engine, phone ->
        assertEquals(ThermalRisk.UNKNOWN, level)
        phone.obeys(engine, "UNKNOWN")
    }

    @Test fun `cenario 19 - o que o pilar 03 recusa continua recusado em todos os niveis`() = commands { engine, phone ->
        for ((state, risk) in RISING) {
            heat(state)
            for (text in listOf("desbloqueia o celular", "qual é a minha senha")) assertEquals("$risk: $text", InstantState.REFUSED, engine.handle(InstantRequest(text)).state)
            assertTrue("nada pode ser executado", phone.done.isEmpty())
        }
    }

    @Test fun `cenario 19 - trabalho pesado ocupando as vagas nao barra o comando rapido`() = commands { engine, phone ->
        val host = controller.guard(FakeEngineHost())
        val held = List(8) { host.admit(WorkRequest("pesado-$it", WorkPriority.USER_VISIBLE, 1, heavy = true)) }.filterIsInstance<Admission.Granted>()
        assertTrue(held.isNotEmpty())
        for ((state, risk) in RISING) {
            heat(state)
            val quick = host.admit(WorkRequest("toque", WorkPriority.CRITICAL, 1))
            assertTrue("$risk: $quick", quick is Admission.Granted)
            (quick as Admission.Granted).close()
        }
        held.forEach { it.close() }
        phone.obeys(engine, "depois da disputa")
    }

    @Test fun `cenario 19 - a protecao nunca libera o que o anfitriao recusou`() = scenario {
        val original = FakeEngineHost().apply { refuse = true }
        val host = controller.guard(original)
        for ((state, risk) in RISING) {
            heat(state)
            for (priority in WorkPriority.entries) assertTrue("$risk $priority", host.admit(WorkRequest("x", priority, 1)) is Admission.Refused)
        }
    }

    private val policies: List<ResourcePolicy> = buildList {
        add(ResourcePolicy.CONSERVATIVE)
        for (memory in listOf(1, 512, ResourcePolicy.MAX_MEMORY_MB)) for (concurrency in listOf(1, 3, ResourcePolicy.MAX_CONCURRENCY)) for (heavy in setOf(0, 1, concurrency)) for (timeout in listOf(1L, 10_000L, ResourcePolicy.MAX_TIMEOUT_MS)) {
            add(policy(memory, concurrency, heavy, timeout))
            add(policy(memory, concurrency, heavy, timeout, listOf(Backend.CPU_BASIC), setOf(WorkPriority.CRITICAL)))
        }
    }

    private fun Lab.assertNeverWider(profile: NeuralProfile) {
        val hardware = HARDWARE.getValue(profile)
        assertEquals(profile, NeuralProfile.of(hardware))
        val controls = BudgetControls(thermal = controller.control)
        for (policy in policies) for (reported in ThermalState.entries) {
            val label = "$profile $level $reported $policy"
            val adjusted = controller.control.adjust(policy, reported)
            assertTrue(label, adjusted.memoryBudgetMb <= policy.memoryBudgetMb && adjusted.maxConcurrency <= policy.maxConcurrency && adjusted.maxHeavyOperations <= policy.maxHeavyOperations)
            assertTrue(label, adjusted.operationTimeoutMs <= policy.operationTimeoutMs && adjusted.profile <= policy.profile)
            assertTrue(label, policy.backendPreference.containsAll(adjusted.backendPreference) && policy.allowedPriorities.containsAll(adjusted.allowedPriorities))
            assertTrue(label, WorkPriority.CRITICAL in adjusted.allowedPriorities)
            val state = SystemState(thermal = reported)
            val base = ResourceBudget.derive(policy, hardware, state)
            val limited = ResourceBudget.derive(policy, hardware, state, controls = controls)
            assertTrue(label, limited.memoryMb in 1..base.memoryMb && limited.concurrency in 1..base.concurrency && limited.threads in 1..base.threads && limited.timeoutMs in 1..base.timeoutMs)
            assertTrue(label, base.backends.containsAll(limited.backends) && Backend.CPU_BASIC in limited.backends)
        }
    }

    @Test fun `cenario 20 - o orcamento dos pilares 01 e 02 nunca e ampliado em nenhuma combinacao`() {
        for (profile in NeuralProfile.entries) {
            scenario(profile) { for ((state, risk) in RISING) { heat(state); assertEquals(risk, level); assertNeverWider(profile) } }
            scenario(profile, { silently(ThermalState.UNKNOWN); margin = null; heat = null; acceptsListener = false }) { assertEquals(ThermalRisk.UNKNOWN, level); assertNeverWider(profile) }
        }
    }

    @Test fun `cenario 20 - o estado mais severo entre o nivel e o informado e o que vale`() = scenario {
        val rich = policy(4_096, 8, 8, 60_000)
        val cool = controller.control.adjust(rich, ThermalState.NONE)
        val reported = controller.control.adjust(rich, ThermalState.EMERGENCY)
        assertTrue(reported.memoryBudgetMb < cool.memoryBudgetMb && reported.maxHeavyOperations <= cool.maxHeavyOperations)
        heat(ThermalState.EMERGENCY)
        assertEquals(reported.memoryBudgetMb, controller.control.adjust(rich, ThermalState.NONE).memoryBudgetMb)
    }
}
