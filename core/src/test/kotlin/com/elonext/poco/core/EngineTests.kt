package com.elonext.poco.core

import com.elonext.poco.core.adapters.OemAdapters
import com.elonext.poco.core.capabilities.*
import com.elonext.poco.core.catalog.CatalogParser
import com.elonext.poco.core.catalog.CatalogUpdateVerifier
import com.elonext.poco.core.catalog.SignedCatalogUpdate
import com.elonext.poco.core.contracts.*
import com.elonext.poco.core.diagnostics.DiagnosticEngine
import com.elonext.poco.core.diagnostics.Redactor
import com.elonext.poco.core.policy.*
import com.elonext.poco.core.runtime.*
import com.elonext.poco.core.system.*
import com.elonext.poco.core.validation.*
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ProviderContractTest {
    @Test fun `todo provider declara a versao do contrato`() {
        val p = Rig().providers()
        val all: List<EngineProvider> = listOf(p.device, p.cpu, p.gpu, p.neural, p.memory, p.storage, p.hardware, p.packageInfo, p.background, p.systemState, p.permissions, p.catalog, p.store, InMemoryCapabilityRegistry(), CrashSentinel.None) + p.runtimes
        assertTrue(all.all { it.contractVersion == EngineProvider.CONTRACT_VERSION })
    }

    @Test fun `trocar um provider nao afeta os demais`() = runBlocking {
        val a = Rig().engine().initialize(); val b = Rig().apply { memory = { mem(3.62) } }.engine().initialize()
        assertEquals(a.hardware.cpu, b.hardware.cpu); assertEquals(a.device, b.device); assertNotEquals(a.hardware.memory, b.hardware.memory)
    }

    @Test fun `nenhum campo de contrato carrega identificador pessoal`() {
        val names = BuildInfo::class.java.declaredFields.map { it.name.lowercase() }.filter { '$' !in it } + PublicProperty.ALL
        assertTrue(names.none { n -> listOf("serial", "imei", "mac_", "androidid", "phone", "account").any { it in n } })
    }
}

class PermissionTest {
    private fun matrix(api: Int, st: (EnginePermission) -> PermissionStatus = { PermissionStatus.GRANTED }) = PermissionMatrix.build(api, object : PermissionProvider { override fun status(permission: EnginePermission) = st(permission) })

    @Test fun `matriz respeita a versao do Android`() {
        for ((api, na) in listOf(27 to setOf(EnginePermission.NOTIFICATIONS, EnginePermission.BLUETOOTH_CONNECT, EnginePermission.MEDIA_IMAGES, EnginePermission.FOREGROUND_SERVICE, EnginePermission.EXACT_ALARM),
            35 to setOf(EnginePermission.BLUETOOTH_LEGACY, EnginePermission.MEDIA_LEGACY))) assertEquals(na, matrix(api).entries.filterValues { it == PermissionStatus.NOT_APPLICABLE }.keys)
        for (api in 26..37) for (c in listOf("bluetooth.connect", "media.read")) { assertTrue(matrix(api).allows(c)); assertFalse(matrix(api) { PermissionStatus.DENIED }.allows(c)) }
    }

    @Test fun `so GRANTED libera e capacidade desconhecida nao`() {
        for (s in PermissionStatus.entries) assertEquals(s == PermissionStatus.GRANTED, matrix(35) { s }.allows("camera.use"))
        assertFalse(matrix(35).allows("inventada")); assertFalse(PermissionMatrix(35, emptyMap()).allows("camera.use"))
    }

    @Test fun `conselho nunca insiste`() {
        val P = PermissionRequestPolicy; val cam = EnginePermission.CAMERA; val d = PermissionStatus.DENIED
        assertEquals(RequestAdvice.DO_NOT_ASK, P.advise(cam, d, RequestHistory())); assertEquals(RequestAdvice.ASK_WITH_CONTEXT, P.advise(cam, d, RequestHistory(1, false, true)))
        for (h in listOf(RequestHistory(2, false, true), RequestHistory(99, false, true), RequestHistory(0, true, true))) assertEquals(RequestAdvice.OPEN_SETTINGS_IF_USER_WANTS, P.advise(cam, d, h))
        assertEquals(RequestAdvice.NOT_NEEDED, P.advise(cam, PermissionStatus.GRANTED, RequestHistory())); assertEquals(RequestAdvice.UNAVAILABLE, P.advise(cam, PermissionStatus.NOT_DECLARED, RequestHistory(0, false, true)))
        assertEquals(RequestAdvice.OPEN_SETTINGS_IF_USER_WANTS, P.advise(EnginePermission.OVERLAY, d, RequestHistory(0, false, true)))
    }
}

class DiagnosticEngineTest {
    @Test fun `codigos sao unicos, no formato e completos`() {
        assertEquals(ErrorCode.entries.size, ErrorCode.entries.map { it.code }.toSet().size)
        for (e in ErrorCode.entries) { assertTrue(e.code, Regex("PE-[A-Z]{3}-\\d{3}").matches(e.code)); assertTrue(e.message.isNotBlank() && e.action.isNotBlank()); assertSame(e, ErrorCode.fromCode(e.code)) }
        assertNull(ErrorCode.fromCode("PE-XXX-999")); assertEquals((1..25).map { "PE-%03d".format(it) }, Component.entries.map { it.id })
    }

    private fun report(f: Rig.() -> Unit = {}) = runBlocking { DiagnosticEngine.report(Rig().apply(f).engine().initialize()) }

    @Test fun `JSON e texto sao legiveis e sem fingerprint`() {
        val r = report(); val o = Json.parseToJsonElement(r.toJson()).jsonObject
        assertEquals(r.findings.size, o.getValue("findings").jsonArray.size); assertEquals(false, o.getValue("diagnosed").jsonPrimitive.boolean)
        for (t in listOf(r.toJson(), r.toText())) { assertFalse(Builds.f5.fingerprint in t); assertFalse("release-keys" in t); assertTrue("POCO F5" in t) }
    }

    @Test fun `relatorio mantem a versao do HyperOS e da MIUI`() {
        assertTrue(report().toText(), "2.0.1.0" in report().toText()); assertTrue("14.0.5.0" in report { build = { Builds.m5 } }.toText())
    }

    @Test fun `mensagens de excecao sao mascaradas`() {
        val t = report { memory = { throw IllegalStateException("fulano@example.com 02:00:5e:10:00:ff /storage/emulated/0/DCIM/a.jpg 350000000000006") } }.toJson()
        for (s in listOf("fulano", "5e:10", "DCIM", "350000000000006")) assertFalse(s, s in t)
        assertTrue(ErrorCode.INITIALIZATION_FAILED.code in t)
    }

    @Test fun `redator cobre cada categoria`() {
        for (s in listOf("a.b+c@mail.example.com", "02-00-5e-10-00-ff", "350000000000006", "192.168.10.200", "/sdcard/Download/x.txt", "/data/user/0/com.app/files/y", "content://media/1", "file:///x/y", "+55 11 91234-5678", "+55 (11) 91234-5678")) {
            val c = Redactor.clean("antes $s depois"); assertFalse(c, s in c); assertTrue(c, c.startsWith("antes [") && c.endsWith("] depois"))
        }
        for (ok in listOf("SM8550-AB", "23049PCD8G", "PE-DEV-001", "sem dados pessoais", "7577 MB")) assertEquals(ok, Redactor.clean(ok))
    }

    @Test fun `redator cobre telefone nacional e sem separadores`() {
        val leaked = listOf("(11) 91234-5678", "11 91234-5678", "+5511912345678", "+55 11 912345678").filter { it.takeLast(4) in Redactor.clean("tel $it fim") }
        assertEquals("telefones não mascarados", emptyList<String>(), leaked)
    }

    @Test fun `achados especificos aparecem`() {
        fun codes(f: Rig.() -> Unit) = report(f).findings.map { it.code }
        assertTrue(ErrorCode.STORAGE_NOT_WRITABLE.code in codes { storage = { disk(writable = false) } }); assertTrue(ErrorCode.STORAGE_INSUFFICIENT.code in codes { storage = { disk(0.2) } })
        assertTrue(ErrorCode.MEMORY_LOW.code in codes { memory = { mem(3.62, 0.15, true) } }); assertTrue(ErrorCode.ABI_INCOMPATIBLE.code in codes { abis = { listOf("x86") } })
        assertTrue(ErrorCode.DEVICE_CONTRADICTION.code in codes { build = { Builds.f5.copy(device = "rock") } }); assertTrue(ErrorCode.DEVICE_AMBIGUOUS.code in codes { build = { Builds.c3.copy(model = "X") } })
        assertTrue(ErrorCode.ANDROID_UNSUPPORTED.code in codes { build = { Builds.c3.copy(sdkInt = 26) } }); assertTrue(ErrorCode.PERMISSION_DENIED.code in codes { permission = { PermissionStatus.DENIED } })
    }
}

class ValidationEngineTest {
    private val engine = Rig().engine()
    private val good = runBlocking { engine.initialize() }
    private fun fails(c: Component, m: EngineSnapshot.() -> EngineSnapshot) { val r = ValidationEngine.validate(good.m(), engine.catalog); assertEquals("$c", CheckResult.FAIL, r.of(c).result) }
    private fun EngineSnapshot.hw(f: HardwareProfile.() -> HardwareProfile) = copy(hardware = hardware.f())

    @Test fun `perfis saudaveis nao tem falha e cobrem os 25 componentes`() = runBlocking {
        for ((b, c, m) in listOf(Triple(Builds.f5, cpu(), 7.4), Triple(Builds.m5, cpu(MID_FEATURES), 5.45), Triple(Builds.c3, cpu(OLD_FEATURES), 2.75), Triple(Builds.f5, cpu(), 15.1))) for (diag in listOf(false, true)) {
            val e = Rig().apply { build = { b }; cpuRead = { c }; memory = { mem(m) }; if (CpuFeature.I8MM !in c.hwcapFeatures!!) kernels = { KernelReport("neon", setOf(CpuFeature.NEON)) } }.engine()
            if (diag) e.diagnose(true).ok() else e.initialize()
            val r = e.validate()!!; assertEquals(emptyList<Check>(), r.failures); assertEquals(Component.entries.toList(), r.components.map { it.component }); assertTrue(r.components.all { it.checks.isNotEmpty() })
        }
    }

    @Test fun `sem perfil nao ha validacao aprovada`() { assertNull(Rig().engine().validate()) }

    @Test fun `NOT_EVALUATED nao conta como aprovado`() = assertEquals(CheckResult.NOT_EVALUATED, ValidationEngine.validate(good, engine.catalog).of(Component.MIUI_ADAPTER).result)

    @Test fun `incoerencias deliberadas sao reprovadas`() {
        val hw = good.hardware
        fails(Component.DEVICE_DETECTOR) { copy(device = device.copy(commercialName = Fact.reported("POCO F99", "x", Confidence.HIGH))) }
        fails(Component.DEVICE_DETECTOR) { copy(device = device.copy(catalogId = null)) }
        fails(Component.FUTURE_DEVICE_SUPPORT) { hw { copy(soc = SocProfile(Fact.unknown(), Fact.unknown(), Fact.unknown(), Fact.unknown(), Fact.unknown(), Fact.unknown())) } }
        fails(Component.SOC_DETECTOR) { hw { copy(soc = soc.copy(catalogId = "fantasma")) } }
        fails(Component.SOC_DETECTOR) { hw { copy(soc = soc.copy(catalogId = null)) } }
        fails(Component.COMPATIBILITY_DATABASE) { copy(catalogVersion = "2020.01.01.1") }
        fails(Component.HARDWARE_PROFILER) { hw { copy(peripherals = listOf(peripheral("a"), peripheral("a"))) } }
        fails(Component.HARDWARE_PROFILER) { hw { copy(peripherals = listOf(peripheral("camera.list").copy(state = FactState.VERIFIED, evidence = "x"))) } }
        fails(Component.CPU_PROFILER) { hw { copy(cpu = cpu.copy(contradictions = setOf(CpuFeature.NEON))) } }
        fails(Component.CPU_PROFILER) { hw { copy(cpu = cpu.copy(activeKernel = "i8mm", features = cpu.features + (CpuFeature.I8MM to FactState.ERROR))) } }
        fails(Component.CPU_PROFILER) { hw { copy(cpu = cpu.copy(coresOnline = Fact.detected(99, "x"))) } }
        fails(Component.GPU_DETECTOR) { hw { copy(gpu = gpu.copy(vulkan = gfx(GraphicsStage.OPERATION_VERIFIED))) } }
        fails(Component.RAM_PROFILER) { hw { copy(memory = memory.copy(physicalBytes = Fact.detected(gib(15.4), "física + swap"))) } }
        fails(Component.RAM_PROFILER) { hw { copy(memory = memory.copy(availableBytes = Fact.detected(gib(9.0), "x"))) } }
        fails(Component.STORAGE_PROFILER) { hw { copy(storage = storage.copy(usableBytes = Fact.detected(gib(900.0), "x"))) } }
        fails(Component.ABI_MANAGER) { hw { copy(abi = abi.copy(selected = Fact.detected("x86", "x"))) } }
        fails(Component.ANDROID_DETECTOR) { copy(android = android.copy(apiLevel = 28)) }
        fails(Component.ADAPTIVE_CONFIGURATION) { copy(configuration = configuration.copy(profile = PerformanceProfile.ULTRA)) }
        fails(Component.ADAPTIVE_CONFIGURATION) { copy(configuration = configuration.copy(ceilings = configuration.ceilings.drop(1))) }
        fails(Component.RESOURCE_POLICY) { copy(policy = policy.copy(memoryBudgetMb = 4096)) }
        fails(Component.RESOURCE_POLICY) { hw { copy(cpu = cpu.copy(coresConfigured = Fact.detected(2, "x"), coresOnline = Fact.unknown())) } }
        fails(Component.RESOURCE_POLICY) { copy(state = state.copy(thermal = ThermalState.CRITICAL)) }
        fails(Component.CAPABILITY_REGISTRY) { copy(capabilities = CapabilitySnapshot()) }
        fails(Component.CAPABILITY_REGISTRY) { hw { copy(cpu = hw.cpu.copy(features = hw.cpu.features + (CpuFeature.SVE to FactState.DETECTED))) } }
        fails(Component.PERMISSION_DETECTOR) { copy(permissions = PermissionMatrix(35, EnginePermission.entries.associateWith { PermissionStatus.DENIED })) }
        fails(Component.HYPEROS_ADAPTER) { copy(oem = oem.copy(restrictions = listOf(OemRestriction("autostart", Fact.detected(true, "inventado"), "x")))) }
        fails(Component.SYSTEM_MONITOR) { copy(state = state.copy(batteryPercent = 140)) }
        fails(Component.SAFE_FALLBACK) { copy(degradations = listOf(com.elonext.poco.core.fallback.Degradation("x", EngineError(ErrorCode.TIMEOUT), ""))) }
    }
}

class PocoEngineTest {
    private val hangMs = 1_200L
    private val injections: Map<String, Rig.(() -> Nothing) -> Unit> = mapOf(
        "build" to { t -> build = { t() } }, "cpu" to { t -> cpuRead = { t() } }, "gpu" to { t -> gpuAnnounced = { t() } }, "memory" to { t -> memory = { t() } }, "storage" to { t -> storage = { t() } },
        "display" to { t -> display = { t() } }, "peripherals" to { t -> peripherals = { t() } }, "abi" to { t -> abis = { t() } }, "background" to { t -> background = { t() } }, "permissions" to { t -> permission = { t() } },
        "system-state" to { t -> state = { t() } }, "catalog" to { t -> catalogBytes = { t() } })

    private fun matrix(throwing: () -> Nothing, stepMs: Long = 2_000) = runBlocking {
        val problems = injections.map { (name, inject) -> async(Dispatchers.Default) {
            val e = Rig().apply { inject(throwing) }.engine(stepMs = stepMs)
            val s = try { e.initialize() } catch (t: Throwable) { return@async "$name: initialize lançou $t" }
            val d = s.degradations.firstOrNull { it.component == name }
            when {
                d == null -> "$name: sem degradação (${s.degradations})"
                d.error.cause.isBlank() || d.fallback.isBlank() -> "$name: degradação sem causa ou alternativa"
                s.policy.maxConcurrency !in 1..8 || s.policy.memoryBudgetMb !in 1..4096 -> "$name: política sem limite"
                e.validate()!!.failures.any { it.component != Component.COMPATIBILITY_DATABASE } -> "$name: validação ${e.validate()!!.failures}"
                else -> null
            }
        } }.awaitAll().filterNotNull()
        assertEquals(emptyList<String>(), problems)
    }

    @Test fun `todo provider com Exception - inicializa degradado`() = matrix({ throw IllegalStateException("simulado") })
    @Test fun `todo provider com LinkageError - inicializa degradado`() = matrix({ throw UnsatisfiedLinkError("simulado") })
    @Test fun `todo provider com SecurityException - inicializa degradado`() = matrix({ throw SecurityException("simulado") })
    @Test fun `todo provider com StackOverflowError - inicializa degradado`() = matrix({ throw StackOverflowError("simulado") })
    @Test fun `todo provider com CancellationException propria - inicializa degradado`() = matrix({ throw java.util.concurrent.CancellationException("simulado") })
    @Test fun `todo provider travado - inicializa degradado`() = matrix({ Thread.sleep(hangMs); throw IllegalStateException("tarde") }, 250)

    @Test fun `todos falhando ao mesmo tempo, inclusive o cache, ainda devolve perfil minimo`() = runBlocking {
        val bad = object : ProfileStore { override fun load() = error("x"); override fun save(json: String) = error("x"); override fun clear() = error("x") }
        val s = Rig(bad).apply { injections.values.forEach { it { throw IllegalStateException("simulado") } } }.engine().initialize()
        assertTrue(s.degradations.size >= injections.size); assertEquals(PerformanceProfile.ULTRA_LITE, s.policy.profile); assertEquals(MatchKind.NOT_READ, s.device.match); assertNull(s.device.commercialName.value)
    }

    @Test fun `inicializacao nunca aciona drivers nem descoberta neural`() = runBlocking {
        val rig = Rig(); val e = rig.engine(); val s = e.initialize(); e.initialize(); e.initialize(true)
        for (c in listOf("gpu.diagnose", "neural.discover", "neural.verify", "kernels")) assertEquals(c, 0, rig.count(c))
        assertTrue(rig.runtimes.filterIsInstance<FakeRuntime>().all { it.calls.get() == 0 }); assertFalse(s.diagnosed); assertEquals(NeuralStatus.UNKNOWN, s.hardware.neural.status)
        assertEquals(listOf(Backend.CPU_BASIC), e.select(Operation.DOT_I8).order)
    }

    @Test fun `diagnostico sem autorizacao e recusado sem tocar em nada`() = runBlocking {
        val rig = Rig(); assertEquals(ErrorCode.PERMISSION_DENIED, rig.engine().diagnose(false).errorOrNull()?.code); assertTrue(rig.calls.isEmpty())
    }

    @Test fun `diagnostico autorizado comprova e so entao libera os backends`() = runBlocking {
        val e = Rig().engine(); val s = e.diagnose(true).ok()
        assertTrue(s.diagnosed); assertEquals(NeuralStatus.VERIFIED, s.hardware.neural.status); assertEquals(GraphicsStage.OPERATION_VERIFIED, s.hardware.gpu.vulkan.stage); assertEquals(FactState.VERIFIED, s.hardware.cpu.features[CpuFeature.I8MM])
        assertEquals(Backend.CPU_OPTIMIZED, e.select(Operation.DOT_I8).selected); assertEquals(14, e.dotI8(byteArrayOf(1, 2, 3), byteArrayOf(1, 2, 3)).ok().value)
    }

    @Test fun `diagnostico com falhas continua e desativa o que falhou`() = runBlocking {
        val rig = Rig().apply { kernels = { throw UnsatisfiedLinkError("x") }; gpuDiagnose = { Thread.sleep(hangMs); verifiedGpu }; discover = { throw NoClassDefFoundError("x") }; runtimes = listOf(BasicCpuRuntime, FakeRuntime(Backend.CPU_OPTIMIZED) { _, _ -> 1 }, FakeRuntime(Backend.GPU) { _, _ -> error("x") }) }
        val e = rig.engine(diagMs = 200); val s = e.diagnose(true).ok()
        assertEquals(GraphicsStage.DRIVER_FAILURE, s.hardware.gpu.vulkan.stage); assertNotEquals(NeuralStatus.VERIFIED, s.hardware.neural.status); assertEquals(listOf(Backend.CPU_BASIC), e.select(Operation.DOT_I8).order)
        assertTrue(s.degradations.map { it.component }.containsAll(listOf("cpu-kernels", "gpu-diagnosis", "npu-discovery"))); assertTrue(s.configuration.profile <= PerformanceProfile.BALANCED); assertEquals(emptyList<Check>(), e.validate()!!.failures)
    }

    @Test fun `segunda abertura usa o cache e rele so o que e volatil`() = runBlocking {
        val store = MemoryStore(); val first = Rig(store).engine().initialize(); val rig = Rig(store).apply { memory = { mem(7.4, 1.0) }; storage = { disk(9.0) } }; val s = rig.engine().initialize()
        assertEquals(SnapshotOrigin.FRESH, first.origin); assertEquals(SnapshotOrigin.CACHE, s.origin)
        for (c in listOf("cpu", "gpu.announced", "display", "peripherals", "abis")) assertEquals(c, 0, rig.count(c))
        for (c in listOf("memory", "storage", "state", "permissions", "background")) assertTrue(c, rig.count(c) > 0)
        assertEquals(gib(1.0), s.hardware.memory.availableBytes.value); assertEquals(gib(9.0), s.hardware.storage.usableBytes.value); assertEquals(first.device, s.device); assertEquals(first.hardware.cpu, s.hardware.cpu)
    }

    @Test fun `cache e descartado quando sistema ou catalogo mudam`() = runBlocking {
        for (change in listOf<Rig.() -> Unit>({ build = { Builds.f5.copy(incremental = "OS2.0.2.0.VMRMIXM") } }, { build = { Builds.f5.copy(sdkInt = 36) } }, { build = { Builds.m5 } },
            { val t = SimCatalog.encode(SimCatalog.document.copy(catalogVersion = "2026.02.01.1")).toByteArray(); catalogBytes = { t }; checksum = { CatalogParser.sha256(t) } })) {
            val store = MemoryStore(); Rig(store).engine().initialize(); val rig = Rig(store).apply(change); assertEquals(SnapshotOrigin.FRESH, rig.engine().initialize().origin); assertEquals(1, rig.count("cpu")); assertEquals(1, store.clears.get())
        }
    }

    @Test fun `cache corrompido e refeito sem lancar`() = runBlocking {
        for (t in listOf("lixo", "{}", "{\"schemaVersion\":9}", "\u0000", "[".repeat(900_000))) { val s = Rig(MemoryStore(t)).engine().initialize(); assertEquals(SnapshotOrigin.FRESH, s.origin); assertEquals("POCO F5", s.device.commercialName.value) }
    }

    @Test fun `falha passageira de deteccao nao fica presa no cache`() = runBlocking {
        val store = MemoryStore(); val broken = Rig(store).apply { cpuRead = { error("passageiro") } }.engine().initialize(); assertEquals(CpuArch.UNKNOWN, broken.hardware.cpu.arch)
        val s = Rig(store).engine().initialize(); assertEquals("CPU continua desconhecida na abertura seguinte", CpuArch.ARM64, s.hardware.cpu.arch); assertTrue(s.degradations.toString(), s.degradations.none { it.component == "cpu" })
    }

    @Test fun `permissao revogada entre chamadas aparece no perfil e no registro`() = runBlocking {
        val rig = Rig(); val e = rig.engine(); assertTrue(e.initialize().capabilities.usable("permission.camera")); rig.permission = { if (it == EnginePermission.CAMERA) PermissionStatus.DENIED else PermissionStatus.GRANTED }
        val s = e.initialize(); assertEquals(PermissionStatus.DENIED, s.permissions.entries[EnginePermission.CAMERA]); assertEquals(FactState.BLOCKED, s.capabilities.state("permission.camera")); assertFalse(e.capabilities.value.usable("permission.camera"))
    }

    @Test fun `quando a consulta de permissoes falha nenhuma permissao antiga continua valendo`() = runBlocking {
        val rig = Rig(); val e = rig.engine(); e.initialize(); rig.permission = { error("x") }; assertFalse(e.initialize().capabilities.usable("permission.camera")) }

    @Test fun `capacidade que deixou de existir sai do registro na nova deteccao`() = runBlocking {
        val rig = Rig(); val e = rig.engine(); e.diagnose(true).ok(); rig.peripherals = { emptyList() }; val s = e.initialize(forceRefresh = true)
        assertFalse(s.diagnosed); val stale = listOf("sensor.accelerometer", "npu.backend.qnn-htp", "runtime.gpu.dot-i8").filter { s.capabilities.usable(it) }; assertEquals("capacidades antigas ainda utilizáveis", emptyList<String>(), stale)
    }

    @Test fun `periferico com identificador repetido nao derruba a inicializacao`() = runBlocking { assertNotNull(Rig().apply { peripherals = { listOf(peripheral("sensor.a"), peripheral("sensor.a")) } }.engine().initialize()) }

    @Test fun `adaptador de fabricante com falha nao derruba a inicializacao`() = runBlocking {
        val p = Rig().providers(); val bad = object : OemAdapter { override val kind = OemKind.HYPEROS; override fun matches(build: BuildInfo): Boolean = error("x"); override fun profile(build: BuildInfo, state: BackgroundState): OemProfile = error("x") }
        val e = PocoEngine(EngineProviders(p.device, p.cpu, p.gpu, p.neural, p.memory, p.storage, p.hardware, p.packageInfo, p.background, p.systemState, p.permissions, p.catalog, p.store, p.runtimes, OemAdapters(listOf(bad))), clock = VirtualClock())
        assertEquals(OemKind.GENERIC, e.initialize().oem.kind)
    }

    @Test fun `inicializacoes concorrentes detectam uma unica vez`() = runBlocking {
        val rig = Rig(); val e = rig.engine(); val all = List(16) { async(Dispatchers.Default) { e.initialize() } }.awaitAll()
        assertEquals(1, rig.count("cpu")); assertEquals(1, all.map { it.device }.toSet().size); assertEquals(1, all.count { it.origin == SnapshotOrigin.FRESH })
    }

    @Test fun `mudanca de estado reavalia sem repetir deteccao`() = runBlocking {
        val rig = Rig(); val e = rig.engine(); e.onSystemState(healthyState); assertNull(e.snapshot.value); e.initialize(); val before = rig.calls.mapValues { it.value.get() }
        e.onSystemState(healthyState.copy(thermal = ThermalState.CRITICAL)); assertEquals(PerformanceProfile.ULTRA_LITE, e.policy.value.profile); assertEquals(before, rig.calls.mapValues { it.value.get() })
        assertTrue(e.admit(WorkRequest("a", WorkPriority.USER_VISIBLE, 1)) is Admission.Refused); assertEquals(emptyList<Check>(), e.validate()!!.failures)
        e.setPreference(UserPreference(PerformanceProfile.ULTRA)); assertEquals(PerformanceProfile.ULTRA_LITE, e.policy.value.profile)
    }

    @Test fun `estado do sistema concorrente nao desfaz um diagnostico recem publicado`() = runBlocking {
        var lost = 0
        repeat(12) {
            val e = Rig().engine(); e.initialize(); val stop = AtomicBoolean(); val ts = List(6) { thread { while (!stop.get()) e.onSystemState(healthyState) } }
            val r = e.diagnose(true).ok(); stop.set(true); ts.forEach { it.join() }; assertTrue(r.diagnosed); if (!e.snapshot.value!!.diagnosed) lost++
        }
        assertEquals("diagnósticos perdidos por onSystemState", 0, lost)
    }

    @Test fun `estado recebido durante a deteccao prevalece sobre o lido antes`() = runBlocking {
        val rig = Rig(); lateinit var e: PocoEngine
        rig.permission = { e.onSystemState(healthyState.copy(thermal = ThermalState.CRITICAL)); PermissionStatus.GRANTED }
        e = rig.engine(); val s = e.initialize()
        assertEquals(ThermalState.CRITICAL, s.state.thermal); assertEquals(setOf(WorkPriority.CRITICAL), s.policy.allowedPriorities)
        assertEquals(s.policy, e.policy.value)
    }

    @Test fun `catalogo lento em inicio frio ainda identifica o aparelho`() = runBlocking {
        val rig = Rig(); rig.catalogBytes = { Thread.sleep(250); SimCatalog.text.toByteArray() }
        assertEquals("POCO F5", rig.engine(stepMs = 100).initialize().device.commercialName.value)
    }

    @Test fun `aplicativo atualizado ou processo de outra largura refaz a deteccao`() = runBlocking {
        val store = MemoryStore(); Rig(store).apply { build = { Builds.f5.copy(hostRevision = "1/32") } }.engine().initialize()
        assertEquals(SnapshotOrigin.CACHE, Rig(store).apply { build = { Builds.f5.copy(hostRevision = "1/32") } }.engine().initialize().origin)
        for (r in listOf("1/64", "2/32")) assertEquals(r, SnapshotOrigin.FRESH, Rig(MemoryStore(store.text)).apply { build = { Builds.f5.copy(hostRevision = r) } }.engine().initialize().origin)
    }

    @Test fun `preferencia alterada durante a deteccao vale no resultado publicado`() = runBlocking {
        lateinit var e: PocoEngine
        val store = object : ProfileStore { override fun load(): String? = null; override fun save(json: String) { e.setPreference(UserPreference(PerformanceProfile.LITE)) }; override fun clear() = Unit }
        e = Rig(store).engine(); val s = e.initialize()
        assertTrue("${s.configuration.profile}", s.configuration.profile <= PerformanceProfile.LITE); assertEquals(s.policy, e.policy.value)
    }

    @Test fun `catalogo assinado sobrevive ao reinicio e nao permite voltar a versao anterior`() = runBlocking {
        val v = CatalogUpdateVerifier(pair.public); val disk = MemoryUpdates()
        fun start() = Rig().apply { updates = disk; verifier = v }.engine()
        assertTrue(start().installCatalog(update("2026.03.01.1"), v) is Outcome.Ok)
        val again = start(); assertEquals("2026.03.01.1", again.initialize().catalogVersion)
        assertTrue(start().installCatalog(update("2026.02.01.1"), v) is Outcome.Failed)
        assertEquals("2026.03.01.1", start().initialize().catalogVersion)
        // Arquivo adulterado no disco: volta ao embutido e registra a causa.
        val good = disk.saved!!; disk.saved = SignedCatalogUpdate(good.payload.copyOf().also { it[50] = (it[50] + 1).toByte() }, good.signature)
        val s = start().initialize(); assertEquals(SimCatalog.document.catalogVersion, s.catalogVersion); assertTrue(s.degradations.any { it.component == "catalog-update" })
    }

    @Test fun `falha que nao e do driver nao vira falha de driver`() = runBlocking {
        val s = Rig().apply { gpuDiagnose = { throw UnsatisfiedLinkError("sim") } }.engine().diagnose(true).ok()
        assertEquals(GraphicsStage.ANNOUNCED, s.hardware.gpu.vulkan.stage)
        val t = Rig().apply { gpuDiagnose = { error("driver") }; gpuAnnounced = { announcedGpu.copy(vulkan = GraphicsApi("Vulkan", GraphicsStage.UNAVAILABLE)) } }.engine().diagnose(true).ok()
        assertEquals(GraphicsStage.DRIVER_FAILURE, t.hardware.gpu.openGlEs.stage); assertEquals(GraphicsStage.UNAVAILABLE, t.hardware.gpu.vulkan.stage)
    }

    @Test fun `dado vindo do cache mantem a data da verificacao real`() = runBlocking {
        val store = MemoryStore(); val clock = VirtualClock(); val first = Rig(store).engine(clock).diagnose(true).ok()
        clock.advanceMs(3_600_000); val s = Rig(store).engine(clock).initialize(); assertEquals(SnapshotOrigin.CACHE, s.origin)
        assertEquals(first.capabilities["gpu.vulkan"]!!.lastCheckedMs, s.capabilities["gpu.vulkan"]!!.lastCheckedMs)
        assertTrue(s.capabilities["memory.physical"]!!.lastCheckedMs > first.capabilities["memory.physical"]!!.lastCheckedMs)
    }

    @Test fun `redator nao mascara numeros tecnicos`() {
        for (ok in listOf("7825604608 B", "sha 6dd2ce1f", "0x9e1f", "API 36", "2511FPC34G", "OS2.0.1.0.VMRMIXM", "-128 a 127")) assertEquals(ok, Redactor.clean(ok))
    }

    private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private fun update(version: String): SignedCatalogUpdate { val b = SimCatalog.encode(SimCatalog.document.copy(catalogVersion = version, devices = SimCatalog.document.devices.map { it.copy(name = it.name.replace("F5", "F5 Rev")) })).toByteArray()
        return SignedCatalogUpdate(b, Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(b); sign() }) }

    @Test fun `instalar catalogo novo redetecta, catalogo antigo ou adulterado mantem o atual`() = runBlocking {
        val e = Rig().engine(); e.initialize(); val v = CatalogUpdateVerifier(pair.public)
        assertNotNull(e.installCatalog(update("2025.01.01.1"), v).errorOrNull()); assertNotNull(e.installCatalog(SignedCatalogUpdate(update("2027.01.01.1").payload, ByteArray(8)), v).errorOrNull()); assertEquals("2026.01.10.1", e.catalog.version)
        val s = e.installCatalog(update("2027.01.01.1"), v).ok(); assertEquals("2027.01.01.1", s.catalogVersion); assertEquals("POCO F5 Rev", s.device.commercialName.value); assertEquals(SnapshotOrigin.FRESH, s.origin); assertEquals(emptyList<Check>(), e.validate()!!.failures)
    }

    @Test fun `instalar antes de inicializar nao permite rebaixar o catalogo embutido`() = runBlocking {
        val e = Rig().engine(); e.installCatalog(update("2025.01.01.1"), CatalogUpdateVerifier(pair.public)); e.initialize(); assertEquals("2026.01.10.1", e.catalog.version) }
}
