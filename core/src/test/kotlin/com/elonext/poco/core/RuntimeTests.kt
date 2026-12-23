package com.elonext.poco.core

import com.elonext.poco.core.capabilities.*
import com.elonext.poco.core.contracts.*
import com.elonext.poco.core.fallback.CircuitBreaker
import com.elonext.poco.core.fallback.SafeRunner
import com.elonext.poco.core.policy.*
import com.elonext.poco.core.runtime.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

private val OP = Operation.DOT_I8
private val V = byteArrayOf(1, 2, 3)
private val policy = ResourcePolicy.CONSERVATIVE.copy(memoryBudgetMb = 512, operationTimeoutMs = 5_000,
    backendPreference = listOf(Backend.NPU_QUALCOMM, Backend.NPU_MEDIATEK, Backend.CPU_OPTIMIZED, Backend.GPU, Backend.CPU_BASIC))

private fun ctx(vararg verified: Backend, p: ResourcePolicy = policy, abi: String? = "arm64-v8a", mem: Long? = 4096, measured: Map<Backend, Long> = emptyMap(), state: FactState = FactState.VERIFIED) = SelectionContext(
    CapabilitySnapshot(items = verified.map { Capability(RuntimeCapabilities.id(it, OP), "x", CapabilityCategory.RUNTIME, state, "sim", evidence = "sim") }.associateBy { it.id }), p, abi, mem, measured)

class RuntimeSelectorTest {
    private val providers = Backend.entries.map { if (it == Backend.CPU_BASIC) BasicCpuRuntime else FakeRuntime(it) }

    @Test fun `ordem nao depende da ordem dos providers`() {
        val c = ctx(Backend.GPU, Backend.CPU_OPTIMIZED, Backend.NPU_QUALCOMM); val expected = RuntimeSelector.select(OP, providers, c)
        repeat(50) { assertEquals(expected, RuntimeSelector.select(OP, providers.shuffled(Random(it)), c)) }
        assertEquals(listOf(Backend.NPU_QUALCOMM, Backend.CPU_OPTIMIZED, Backend.GPU, Backend.CPU_BASIC), expected.order)
    }

    @Test fun `GPU e NPU sem comprovacao nunca sao escolhidas`() {
        for (s in FactState.entries - FactState.VERIFIED) assertEquals(listOf(Backend.CPU_BASIC), RuntimeSelector.select(OP, providers, ctx(Backend.GPU, Backend.NPU_QUALCOMM, Backend.NPU_MEDIATEK, state = s)).order)
        val r = RuntimeSelector.select(OP, providers, ctx()); assertEquals(Backend.entries.toSet() - Backend.CPU_BASIC, r.rejected.map { it.backend }.toSet()); assertTrue(r.rejected.all { it.reason.isNotBlank() })
    }

    @Test fun `comprovacao vale por operacao`() = assertEquals(emptyList<Backend>(), RuntimeSelector.select(Operation("conv2d"), providers, ctx(Backend.GPU)).order)

    @Test fun `ABI e memoria incompativeis recusam`() {
        assertEquals(emptyList<Backend>(), RuntimeSelector.select(OP.copy(abis = setOf("x86_64")), providers, ctx(Backend.GPU)).order)
        assertEquals(emptyList<Backend>(), RuntimeSelector.select(OP.copy(abis = setOf("arm64-v8a")), providers, ctx(Backend.GPU, abi = null)).order)
        assertEquals(emptyList<Backend>(), RuntimeSelector.select(OP.copy(memoryMb = 100), providers, ctx(Backend.GPU, mem = 50)).order)
        assertEquals(emptyList<Backend>(), RuntimeSelector.select(OP.copy(memoryMb = 1000), providers, ctx(Backend.GPU)).order)
        assertTrue(RuntimeSelector.select(OP.copy(memoryMb = 100), providers, ctx(Backend.GPU, mem = null)).order.isNotEmpty())
    }

    @Test fun `medianas medidas decidem somente quando completas`() {
        val full = mapOf(Backend.CPU_BASIC to 90L, Backend.GPU to 10L, Backend.CPU_OPTIMIZED to 40L)
        assertEquals(listOf(Backend.GPU, Backend.CPU_OPTIMIZED, Backend.CPU_BASIC), RuntimeSelector.select(OP, providers, ctx(Backend.GPU, Backend.CPU_OPTIMIZED, measured = full)).order)
        assertEquals(Backend.CPU_OPTIMIZED, RuntimeSelector.select(OP, providers, ctx(Backend.GPU, Backend.CPU_OPTIMIZED, measured = full - Backend.CPU_BASIC)).selected)
        assertEquals(listOf(Backend.CPU_BASIC), RuntimeSelector.select(OP, providers, ctx(measured = mapOf(Backend.GPU to 1L, Backend.CPU_BASIC to 5L))).order)
    }

    @Test fun `externo exige autorizacao e nunca passa na frente do processamento local`() {
        assertFalse(Backend.EXTERNAL in RuntimeSelector.select(OP, providers, ctx(Backend.EXTERNAL)).order)
        val s = RuntimeSelector.select(OP.copy(allowExternal = true), providers, ctx(Backend.EXTERNAL, Backend.CPU_OPTIMIZED))
        assertTrue(Backend.EXTERNAL in s.order); assertNotEquals("dados sairiam do aparelho com CPU local disponível", Backend.EXTERNAL, s.selected)
    }

    @Test fun `politica restrita tira aceleradores comprovados`() = assertEquals(listOf(Backend.CPU_BASIC), RuntimeSelector.select(OP, providers, ctx(Backend.GPU, Backend.NPU_QUALCOMM, p = ResourcePolicy.CONSERVATIVE)).order)
}

class RuntimeExecutorTest {
    @Test fun `falha usa o proximo backend e registra a causa`() = runBlocking {
        val gpu = FakeRuntime(Backend.GPU) { _, _ -> throw IllegalStateException("driver") }
        val r = RuntimeExecutor(listOf(gpu, BasicCpuRuntime)).dotI8(V, V, ctx(Backend.GPU))
        assertTrue(r is Outcome.Degraded); assertEquals(14, r.ok().value); assertEquals(Backend.CPU_BASIC, r.ok().backend); assertEquals(Backend.GPU, r.ok().failures.single().first)
    }

    @Test fun `falhas repetidas desativam o backend sem laco infinito`() = runBlocking {
        val clock = VirtualClock(); val gpu = FakeRuntime(Backend.GPU) { _, _ -> throw UnsatisfiedLinkError("sim") }; val e = RuntimeExecutor(listOf(gpu, BasicCpuRuntime), clock = clock); val c = ctx(Backend.GPU)
        repeat(10) { assertEquals(14, e.dotI8(V, V, c).ok().value) }; assertEquals(2, gpu.calls.get()); assertFalse(Backend.GPU in e.select(OP, c).order)
        repeat(20) { clock.advanceMs(60_000); e.dotI8(V, V, c) }; assertEquals(4, gpu.calls.get()); assertEquals(CircuitBreaker.State.DISABLED, e.breaker(Backend.GPU).state)
    }

    @Test fun `provider travado estoura o tempo e cede a vez`() = runBlocking {
        val gpu = FakeRuntime(Backend.GPU) { _, _ -> Thread.sleep(3_000); 1 }; val t = System.nanoTime()
        val r = RuntimeExecutor(listOf(gpu, BasicCpuRuntime)).dotI8(V, V, ctx(Backend.GPU, p = policy.copy(operationTimeoutMs = 100)))
        assertEquals(ErrorCode.TIMEOUT, r.errorOrNull()?.code); assertEquals(14, r.ok().value); assertTrue((System.nanoTime() - t) / 1_000_000 < 2_500)
    }

    @Test fun `nada compativel e erro tipado e tamanhos diferentes sao recusados`() = runBlocking {
        assertEquals(ErrorCode.BACKEND_NONE, RuntimeExecutor(emptyList()).dotI8(V, V, ctx()).errorOrNull()?.code)
        assertTrue(runCatching { RuntimeExecutor(listOf(BasicCpuRuntime)).dotI8(V, byteArrayOf(1), ctx()) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { RuntimeExecutor(listOf(BasicCpuRuntime, BasicCpuRuntime)) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun `referencia calcula extremos de int8`() { val m = ByteArray(64) { -128 }; assertEquals(64 * 16384, BasicCpuRuntime.dotI8(m, m)); assertEquals(0, BasicCpuRuntime.dotI8(ByteArray(0), ByteArray(0))) }
}

class SafeFallbackTest {
    private fun fail(t: Throwable, attempts: Int = 1, n: AtomicInteger = AtomicInteger()) = runBlocking { SafeRunner(maxAttempts = attempts).run<Int>(ErrorCode.INITIALIZATION_FAILED, 5_000) { n.incrementAndGet(); throw t } }

    @Test fun `cada falha vira erro tipado com causa`() {
        for ((t, c) in listOf(IllegalStateException("x") to ErrorCode.INITIALIZATION_FAILED, SecurityException("x") to ErrorCode.PERMISSION_DENIED, UnsatisfiedLinkError("x") to ErrorCode.NATIVE_LIBRARY_UNAVAILABLE,
            NoSuchMethodError("x") to ErrorCode.ANDROID_API_MISSING, NoClassDefFoundError("x") to ErrorCode.ANDROID_API_MISSING, OutOfMemoryError("x") to ErrorCode.MEMORY_EXHAUSTED)) {
            val e = fail(t).errorOrNull()!!; assertEquals(c, e.code); assertTrue(t::class.java.simpleName in e.cause)
        }
    }

    @Test fun `StackOverflowError de um provider vira falha tipada`() { assertNotNull(fail(StackOverflowError("sim")).errorOrNull()) }

    @Test fun `CancellationException lancada pelo proprio provider vira falha, nao cancelamento do chamador`() { assertNotNull(fail(java.util.concurrent.CancellationException("Future cancelado")).errorOrNull()) }

    @Test fun `tentativas sao limitadas e memoria esgotada nao repete`() {
        val n = AtomicInteger(); fail(IllegalStateException(), 3, n); assertEquals(3, n.get())
        n.set(0); fail(OutOfMemoryError(), 3, n); assertEquals(1, n.get())
        for (bad in listOf(0, -1, 6, Int.MAX_VALUE)) assertThrows(IllegalArgumentException::class.java) { SafeRunner(maxAttempts = bad) }
        runBlocking { var k = 0; assertEquals(7, (SafeRunner(maxAttempts = 3).run(ErrorCode.INITIALIZATION_FAILED, 5_000) { if (++k < 3) error("x"); 7 } as Outcome.Ok).value) }
    }

    @Test fun `tempo limite abandona bloco travado, nao repete e usa a alternativa`() = runBlocking {
        val n = AtomicInteger(); val t = System.nanoTime()
        val r = SafeRunner(maxAttempts = 3).run(ErrorCode.INITIALIZATION_FAILED, 80, { -1 }) { n.incrementAndGet(); Thread.sleep(3_000); 1 }
        assertEquals(-1, r.valueOrNull()); assertTrue(r is Outcome.Degraded); assertEquals(ErrorCode.TIMEOUT, r.errorOrNull()?.code); assertEquals(1, n.get()); assertTrue((System.nanoTime() - t) / 1_000_000 < 2_500)
    }

    @Test fun `cancelamento do chamador se propaga`() = runBlocking {
        val started = CountDownLatch(1); var finished = false
        val job = launch(Dispatchers.Default) { SafeRunner().run(ErrorCode.TIMEOUT, 60_000, { 0 }) { started.countDown(); Thread.sleep(1_500); 1 }; finished = true }
        assertTrue(started.await(5, TimeUnit.SECONDS)); withTimeout(1_000) { job.cancelAndJoin() }; assertTrue(job.isCancelled); assertFalse(finished)
    }

    @Test fun `circuito abre, testa uma vez e fecha`() {
        val c = VirtualClock(); val b = CircuitBreaker(c, 2, 1_000, 3)
        b.failure(); assertEquals(CircuitBreaker.State.CLOSED, b.state); b.success(); b.failure(); assertEquals(CircuitBreaker.State.CLOSED, b.state); b.failure(); assertEquals(CircuitBreaker.State.OPEN, b.state); assertFalse(b.tryAcquire())
        c.advanceMs(999); assertFalse(b.tryAcquire()); c.advanceMs(1); assertEquals(CircuitBreaker.State.HALF_OPEN, b.state); assertTrue(b.tryAcquire()); assertFalse(b.tryAcquire())
        b.release(); assertTrue(b.tryAcquire()); b.success(); assertEquals(CircuitBreaker.State.CLOSED, b.state)
    }

    @Test fun `sonda que falha reabre e o limite de aberturas desativa para sempre`() {
        val c = VirtualClock(); val b = CircuitBreaker(c, 2, 1_000, 3); repeat(2) { b.failure() }
        repeat(2) { c.advanceMs(1_000); assertTrue(b.tryAcquire()); b.failure() }; assertEquals(CircuitBreaker.State.DISABLED, b.state)
        c.advanceMs(Long.MAX_VALUE / 4_000_000); assertFalse(b.tryAcquire()); b.success(); b.failure(); b.release(); assertEquals(CircuitBreaker.State.DISABLED, b.state)
    }

    @Test fun `uma unica sonda entre muitas threads`() {
        repeat(30) { val c = VirtualClock(); val b = CircuitBreaker(c, 1, 10, 3); b.failure(); c.advanceMs(10); val got = AtomicInteger(); val go = CountDownLatch(1)
            val ts = List(12) { thread { go.await(); if (b.tryAcquire()) got.incrementAndGet() } }; go.countDown(); ts.forEach { it.join() }; assertEquals(1, got.get()) }
    }

    @Test fun `rajada de falhas simultaneas conta como uma abertura, nao como tres`() {
        val b = CircuitBreaker(VirtualClock(), 2, 1_000, 3); repeat(6) { assertTrue(b.tryAcquire()) }; repeat(6) { b.failure() }
        assertEquals(CircuitBreaker.State.OPEN, b.state)
    }

    @Test fun `disable e definitivo`() { val b = CircuitBreaker(VirtualClock()); b.disable(); b.success(); assertEquals(CircuitBreaker.State.DISABLED, b.state) }
}
