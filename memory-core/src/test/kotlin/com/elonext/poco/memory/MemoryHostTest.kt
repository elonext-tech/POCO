@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.memory

import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.TaskClass
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryHostTest {
    private fun work(mb: Int, priority: WorkPriority = WorkPriority.USER_VISIBLE, heavy: Boolean = false) = WorkRequest("teste", priority, mb, heavy)

    @Test
    fun `um hospedeiro por engine e a politica nunca passa da original`() = runTest {
        val lab = Lab(this)
        val base = GovernedHost()
        lab.ram.start()
        val host = lab.ram.guard(base)
        assertSame(host, lab.ram.guard(base)); assertSame(host, lab.ram.guard(host))
        for (free in listOf(5_000L, 900L, 600L, 300L)) {
            lab.memory(free)
            val now = host.policy.value
            assertTrue("$free", now.memoryBudgetMb <= base.policy.value.memoryBudgetMb && base.policy.value.allowedPriorities.containsAll(now.allowedPriorities))
        }
        assertEquals(0, host.policy.value.maxHeavyOperations)
        lab.ram.close()
    }

    @Test
    fun `reducao do pilar 01 vale no proximo pedido sem nova leitura`() = runTest {
        val lab = Lab(this)
        val base = GovernedHost()
        lab.ram.start()
        val host = lab.ram.guard(base)
        runCurrent()
        val reads = lab.phone.samples
        base.policy.value = roomy(memoryMb = 16)
        assertTrue(lab.ram.broker.tryReserve(MemoryRequest("a", 20 * MB, TaskClass.CONVERSATION, MemoryKind.TENSOR)) is MemoryGrant.Refused)
        assertTrue(host.admit(work(20)) is Admission.Refused)
        assertEquals(16 * MB, lab.ram.limits().budgetBytes)
        assertEquals(reads, lab.phone.samples)
        lab.ram.close()
    }

    @Test
    fun `comando critico leve passa em qualquer nivel e o resto obedece`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val host = lab.ram.guard(GovernedHost())
        lab.memory(300)
        assertEquals(MemoryLevel.CRITICAL, lab.ram.state.value.level)
        assertTrue(host.admit(work(1, WorkPriority.CRITICAL)) is Admission.Granted)
        assertTrue(host.admit(work(1)) is Admission.Refused)
        assertTrue(host.admit(work(1, WorkPriority.BACKGROUND)) is Admission.Refused)
        assertTrue(host.admit(work(1, WorkPriority.CRITICAL, heavy = true)) is Admission.Refused)
        lab.ram.close()
    }

    @Test
    fun `memoria reservada fora diminui o que o Neural Engine pode usar`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val host = lab.ram.guard(GovernedHost())
        val budget = (lab.ram.limits().budgetBytes / MB).toInt()
        val other = lab.ram.broker.tryReserve(MemoryRequest("cache", (budget - 50) * MB, TaskClass.CONVERSATION, MemoryKind.TENSOR)) as MemoryGrant.Lease
        assertTrue(host.admit(work(60)) is Admission.Refused)
        assertTrue(host.admit(work(40)) is Admission.Granted)
        other.close()
        assertTrue(host.admit(work(60)) is Admission.Granted)
        lab.ram.close()
    }

    @Test
    fun `admissao nao deixa reserva e devolve as vagas que sondou`() = runTest {
        val lab = Lab(this)
        lab.ram.start()
        val base = GovernedHost()
        val host = lab.ram.guard(base)
        repeat(1_000) { (host.admit(work(10, heavy = it % 2 == 0)) as? Admission.Granted)?.close() }
        assertEquals(0L, lab.ram.allocations.heldBytes)
        val slots = List(4) { base.admit(work(1, WorkPriority.CRITICAL)) }
        assertTrue(slots.all { it is Admission.Granted })
        lab.ram.close()
    }
}
