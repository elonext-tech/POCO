package com.elonext.poco.core

import com.elonext.poco.core.capabilities.Capability
import com.elonext.poco.core.capabilities.CapabilityCategory
import com.elonext.poco.core.capabilities.InMemoryCapabilityRegistry
import com.elonext.poco.core.catalog.CatalogUpdateStore
import com.elonext.poco.core.catalog.CatalogUpdateVerifier
import com.elonext.poco.core.catalog.SignedCatalogUpdate
import com.elonext.poco.core.contracts.*
import com.elonext.poco.core.diagnostics.DiagnosticEngine
import com.elonext.poco.core.fallback.CircuitBreaker
import com.elonext.poco.core.policy.PerformanceProfile
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.UserPreference
import com.elonext.poco.core.profiling.AndroidAnalyzer
import com.elonext.poco.core.runtime.*
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Defeitos encontrados pela auditoria por critério; cada teste falhava antes da correção. */
class AuditRegressionTest {
    private val a = ByteArray(8) { it.toByte() }
    private val gpuId = RuntimeCapabilities.id(Backend.GPU, Operation.DOT_I8)

    // PE-002.2
    @Test fun `leitura que falha fica desconhecida e nunca vira valor`() = runBlocking {
        val s = Rig().apply { cpuRead = { error("sim") }; storage = { error("sim") } }.engine().initialize()
        assertEquals(FactState.UNKNOWN, s.hardware.cpu.clusters.state); assertEquals(FactState.UNKNOWN, s.android.process64Bit.state); assertEquals(FactState.UNKNOWN, s.hardware.storage.scopedStorage.state)
        val t = Rig().apply { cpuRead = { cpu().copy(pageSize = -1) } }.engine().initialize()
        assertEquals(FactState.UNKNOWN, t.hardware.abi.pageSize.state)
        assertEquals(true, t.android.process64Bit.value); assertEquals(false, AndroidAnalyzer.analyze(Builds.f5, false).process64Bit.value)
    }

    @Test fun `sem leitura do Build a versao fica desconhecida e nada e dado como ausente`() = runBlocking {
        val e = Rig().apply { build = { error("sim") } }.engine(); val s = e.initialize()
        assertNull(s.android.apiLevel); assertNull(s.android.supported); assertNull(s.android.preview)
        assertEquals(MatchKind.NOT_READ, s.device.match); assertNull(s.device.isPoco); assertNull(s.permissions.apiLevel)
        assertTrue(s.capabilities.items.keys.none { it.startsWith("android.") })
        assertEquals(setOf(FactState.UNKNOWN), s.capabilities.items.values.filter { it.id.startsWith("permission.") }.map { it.state }.toSet())
        val codes = DiagnosticEngine.report(s).findings.map { it.code }
        assertFalse(ErrorCode.ANDROID_UNSUPPORTED.code in codes); assertFalse(ErrorCode.ANDROID_API_MISSING.code in codes); assertTrue(e.validate()!!.failures.isEmpty())
    }

    // PE-013.1
    @Test fun `diagnostico relata o que esta no registro`() = runBlocking {
        val s = Rig().engine().initialize(); val vulkan = s.capabilities["gpu.vulkan"]!!
        val changed = s.copy(capabilities = s.capabilities.copy(items = s.capabilities.items + ("gpu.vulkan" to vulkan.copy(state = FactState.ERROR, confidence = Confidence.NONE, evidence = "sim"))))
        assertFalse(DiagnosticEngine.report(s).findings.any { it.code == ErrorCode.GPU_DRIVER_FAILURE.code }); assertTrue(DiagnosticEngine.report(changed).findings.any { it.code == ErrorCode.GPU_DRIVER_FAILURE.code })
    }

    @Test fun `politica e configuracao so conhecem o registro`() {
        val main = File("src/main/kotlin/com/elonext/poco/core"); assertTrue(main.absolutePath, main.isDirectory)
        val profiles = Regex("HardwareProfile|CpuReading|GpuReading|MemoryReading|StorageReading|\\b(Device|Cpu|Gpu|Memory|Storage|Hardware|NeuralCapability)Provider\\b")
        for (dir in listOf("policy", "runtime")) for (f in File(main, dir).listFiles()!!) assertFalse("${f.name} lê hardware fora do registro", profiles.containsMatchIn(f.readText()))
        // Diagnóstico e validação leem o snapshot publicado; nenhum deles aciona provider de detecção.
        val calls = Regex("providers\\.(device|cpu|gpu|neural|memory|storage|hardware|packageInfo)\\b")
        val users = main.walk().filter { it.isFile && calls.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(listOf("PocoEngine.kt"), users)
    }

    @Test fun `cada deteccao ocorre uma vez e as consultas nao repetem nenhuma`() = runBlocking {
        val rig = Rig(); val e = rig.engine(); val s = e.initialize()
        val detectors = listOf("device", "cpu", "gpu.announced", "memory", "storage", "display", "peripherals", "abis")
        assertEquals(detectors.associateWith { 1 }, detectors.associateWith(rig::count))
        e.select(Operation.DOT_I8); e.dotI8(a, a); e.validate(); DiagnosticEngine.report(s); e.setPreference(UserPreference(PerformanceProfile.LITE)); e.onSystemState(healthyState)
        assertEquals(detectors.associateWith { 1 }, detectors.associateWith(rig::count))
    }

    @Test fun `mudar o registro muda a decisao`() {
        val all = caps(Tiers.flagship); val without = all.copy(items = all.items - "memory.physical")
        assertEquals(PerformanceProfile.ULTRA, com.elonext.poco.core.policy.AdaptiveRules.decide(all, healthyState, UserPreference()).profile)
        assertEquals(PerformanceProfile.LITE, com.elonext.poco.core.policy.AdaptiveRules.decide(without, healthyState, UserPreference()).profile)
    }

    // PE-013.3
    @Suppress("UNCHECKED_CAST")
    @Test fun `snapshot publicado nao pode ser alterado nem por codigo Java`() {
        val registry = InMemoryCapabilityRegistry(); val source = linkedMapOf("sensor.a" to peripheral("sensor.a"))
        fun frozen(m: Map<*, *>) = assertThrows(UnsupportedOperationException::class.java) { (m as MutableMap<Any?, Any?>).clear() }
        frozen(registry.publish(source.values).items); frozen(registry.replaceAll(source.values).items)
        registry.restore(registry.current.copy(items = source)); source.clear()
        assertEquals(setOf("sensor.a"), registry.current.items.keys); frozen(registry.current.items)
        registry.publish(listOf(peripheral("sensor.b").copy(restrictions = arrayListOf("x"))))
        assertThrows(UnsupportedOperationException::class.java) { (registry.current["sensor.b"]!!.restrictions as MutableList<String>).clear() }
    }

    // PE-019.2
    @Test fun `falha passageira no diagnostico nao desativa o backend ate reiniciar`() = runBlocking {
        val broken = AtomicBoolean(true); val gpu = FakeRuntime(Backend.GPU) { x, y -> if (broken.get()) error("sim") else BasicCpuRuntime.dotI8(x, y) }
        val e = Rig().apply { runtimes = listOf(BasicCpuRuntime, gpu) }.engine()
        assertEquals(FactState.ERROR, e.diagnose(true).ok().capabilities.state(gpuId)); assertFalse(Backend.GPU in e.select(Operation.DOT_I8).order)
        broken.set(false)
        assertEquals(FactState.VERIFIED, e.diagnose(true).ok().capabilities.state(gpuId)); assertTrue(Backend.GPU in e.select(Operation.DOT_I8).order)
    }

    @Test fun `backend desativado em uso sai do registro e gera PE-RUN-002`() = runBlocking {
        val broken = AtomicBoolean(false); val clock = VirtualClock()
        val gpu = FakeRuntime(Backend.GPU) { x, y -> if (broken.get()) error("sim") else BasicCpuRuntime.dotI8(x, y) }
        val e = Rig().apply { runtimes = listOf(BasicCpuRuntime, gpu) }.engine(clock); e.diagnose(true).ok()
        broken.set(true); repeat(12) { assertEquals(BasicCpuRuntime.dotI8(a, a), e.dotI8(a, a).ok().value); clock.advanceMs(60_000) }
        val s = e.snapshot.value!!
        assertEquals(FactState.ERROR, s.capabilities.state(gpuId)); assertEquals(s.capabilities, e.capabilities.value)
        assertFalse(Backend.GPU in e.select(Operation.DOT_I8).order); assertEquals(1, s.degradations.count { it.error.code == ErrorCode.BACKEND_DISABLED })
        assertTrue(DiagnosticEngine.report(s).findings.any { it.code == ErrorCode.BACKEND_DISABLED.code })
        // O perfil salvo ainda diz VERIFIED; reabrir na mesma sessão não pode ressuscitar o backend no registro.
        val again = e.initialize(); assertEquals(SnapshotOrigin.CACHE, again.origin); assertEquals(FactState.ERROR, again.capabilities.state(gpuId)); assertEquals(again.capabilities, e.capabilities.value)
        broken.set(false); assertEquals(FactState.VERIFIED, e.diagnose(true).ok().capabilities.state(gpuId)); assertTrue(Backend.GPU in e.select(Operation.DOT_I8).order)
    }

    @Test fun `cancelar durante a gravacao nao separa registro e snapshot`() = runBlocking {
        val saving = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        val slow = object : ProfileStore { override fun load(): String? = null; override fun save(json: String) { saving.countDown(); release.await() }; override fun clear() = Unit }
        val e = Rig(slow).engine(); val job = launch(Dispatchers.Default) { e.initialize() }
        saving.await(); job.cancelAndJoin(); release.countDown()
        assertNotNull(e.snapshot.value); assertEquals(e.capabilities.value, e.snapshot.value!!.capabilities)
    }

    @Test fun `rotina basica com falhas em uso continua comprovada e selecionavel`() = runBlocking {
        val broken = AtomicBoolean(false); val clock = VirtualClock(); val basicId = RuntimeCapabilities.id(Backend.CPU_BASIC, Operation.DOT_I8)
        val basic = FakeRuntime(Backend.CPU_BASIC) { x, y -> if (broken.get()) error("sim") else BasicCpuRuntime.dotI8(x, y) }
        val e = Rig().apply { runtimes = listOf(basic) }.engine(clock); e.diagnose(true).ok()
        broken.set(true); repeat(12) { assertTrue(e.dotI8(a, a) is Outcome.Failed); clock.advanceMs(60_000) }; broken.set(false)
        val s = e.initialize(); assertEquals(FactState.VERIFIED, s.capabilities.state(basicId)); assertEquals(listOf(Backend.CPU_BASIC), e.select(Operation.DOT_I8).order)
        assertTrue(e.dotI8(a, a) is Outcome.Ok); assertTrue(e.snapshot.value!!.degradations.none { it.error.code == ErrorCode.BACKEND_DISABLED })
    }

    @Test fun `backend pulado pelo disjuntor aparece na trilha com codigo proprio`() = runBlocking {
        val gpu = FakeRuntime(Backend.GPU) { _, _ -> error("sim") }; val x = RuntimeExecutor(listOf(gpu, BasicCpuRuntime), clock = VirtualClock())
        val c = SelectionContext(InMemoryCapabilityRegistry().publish(listOf(Capability(gpuId, "gpu", CapabilityCategory.RUNTIME, FactState.VERIFIED, "sim", evidence = "sim"))), ResourcePolicy.CONSERVATIVE.copy(backendPreference = listOf(Backend.GPU, Backend.CPU_BASIC)), "arm64-v8a", 2048)
        repeat(2) { assertEquals(ErrorCode.BACKEND_FAILED, x.dotI8(a, a, c).errorOrNull()?.code) }
        assertEquals(CircuitBreaker.State.OPEN, x.breaker(Backend.GPU).state); assertEquals(ErrorCode.BACKEND_DISABLED, x.dotI8(a, a, c).errorOrNull()?.code); assertEquals(2, gpu.calls.get())
    }

    // PE-019.3
    @Test fun `rotina basica nunca sai da cadeia mesmo depois de estourar o tempo`() = runBlocking {
        val slow = AtomicBoolean(true); val basic = FakeRuntime(Backend.CPU_BASIC) { x, y -> if (slow.get()) Thread.sleep(400); BasicCpuRuntime.dotI8(x, y) }
        val x = RuntimeExecutor(listOf(basic), clock = VirtualClock()); val c = SelectionContext(caps(Tiers.unknown), ResourcePolicy.CONSERVATIVE.copy(operationTimeoutMs = 50), "arm64-v8a", 2048)
        repeat(4) { assertEquals(ErrorCode.TIMEOUT, x.dotI8(a, a, c).errorOrNull()?.code) }
        slow.set(false); assertEquals(BasicCpuRuntime.dotI8(a, a), x.dotI8(a, a, c).ok().value)
    }

    // PE-023.1
    @Test fun `queda anterior do driver tem codigo proprio`() = runBlocking {
        val crashed = GraphicsApi("Vulkan", GraphicsStage.DRIVER_FAILURE, detail = "queda anterior registrada", previousCrash = true)
        val s = Rig().apply { gpuDiagnose = { verifiedGpu.copy(vulkan = crashed) } }.engine().diagnose(true).ok()
        val codes = DiagnosticEngine.report(s).findings.map { it.code }
        assertTrue(ErrorCode.GPU_PREVIOUS_CRASH.code in codes); assertFalse(ErrorCode.GPU_DRIVER_FAILURE.code in codes)
    }

    @Test fun `todo codigo de falha e emitido por algum caminho de producao`() {
        val sources = listOf(File("src/main/kotlin"), File("../engine/src/main/kotlin")).flatMap { root -> root.walk().filter { it.extension == "kt" && it.name != "Errors.kt" }.map { it.readText() } }
        assertEquals(emptyList<ErrorCode>(), ErrorCode.entries.filter { code -> sources.none { Regex("ErrorCode\\.${code.name}\\b").containsMatchIn(it) } })
    }

    // Catálogo
    private val pair = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private fun update(): SignedCatalogUpdate {
        val bytes = SimCatalog.text.replace("\"${SimCatalog.document.catalogVersion}\"", "\"2026.03.01.1\"").toByteArray()
        return SignedCatalogUpdate(bytes, java.security.Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(bytes); sign() })
    }

    @Test fun `atualizacao que nao foi guardada e avisada ao chamador`() = runBlocking {
        val v = CatalogUpdateVerifier(pair.public)
        val full = object : CatalogUpdateStore { override fun load(): SignedCatalogUpdate? = null; override fun save(update: SignedCatalogUpdate) = throw IOException("sem espaço"); override fun clear() = Unit }
        val r = Rig().apply { updates = full; verifier = v }.engine().installCatalog(update(), v)
        assertTrue(r is Outcome.Degraded); assertEquals("2026.03.01.1", r.ok().catalogVersion); assertEquals(ErrorCode.CATALOG_CORRUPTED, r.errorOrNull()?.code)
    }

    @Test fun `atualizacao guardada invalida e descartada e nao atrapalha a abertura seguinte`() = runBlocking {
        val good = update(); val disk = MemoryUpdates(SignedCatalogUpdate(good.payload.copyOf().also { it[50] = (it[50] + 1).toByte() }, good.signature)); val store = MemoryStore()
        fun start() = Rig(store).apply { updates = disk; verifier = CatalogUpdateVerifier(pair.public) }.engine()
        assertTrue(start().initialize().degradations.any { it.component == "catalog-update" }); assertNull(disk.saved)
        assertFalse(start().initialize().degradations.any { it.component == "catalog-update" }); assertEquals(SnapshotOrigin.CACHE, start().initialize().origin)
    }
}
