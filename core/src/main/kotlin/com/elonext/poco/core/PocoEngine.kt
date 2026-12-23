package com.elonext.poco.core

import com.elonext.poco.core.adapters.GenericAndroidFallback
import com.elonext.poco.core.adapters.OemAdapters
import com.elonext.poco.core.capabilities.Capability
import com.elonext.poco.core.capabilities.CapabilityCategory
import com.elonext.poco.core.capabilities.CapabilityMapper
import com.elonext.poco.core.capabilities.CapabilityRegistry
import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.capabilities.InMemoryCapabilityRegistry
import com.elonext.poco.core.catalog.CatalogParser
import com.elonext.poco.core.catalog.CatalogUpdateStore
import com.elonext.poco.core.catalog.CatalogUpdateVerifier
import com.elonext.poco.core.catalog.PocoCatalog
import com.elonext.poco.core.catalog.SignedCatalogUpdate
import com.elonext.poco.core.contracts.BackgroundState
import com.elonext.poco.core.contracts.BackgroundStateProvider
import com.elonext.poco.core.contracts.BuildInfo
import com.elonext.poco.core.contracts.CatalogSource
import com.elonext.poco.core.contracts.Confidence
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuProvider
import com.elonext.poco.core.contracts.CpuReading
import com.elonext.poco.core.contracts.DeviceProvider
import com.elonext.poco.core.contracts.DisplayProfile
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.EngineError
import com.elonext.poco.core.contracts.ErrorCode
import com.elonext.poco.core.contracts.Fact
import com.elonext.poco.core.contracts.FactState
import com.elonext.poco.core.contracts.GpuProfile
import com.elonext.poco.core.contracts.GpuProvider
import com.elonext.poco.core.contracts.GpuReading
import com.elonext.poco.core.contracts.GraphicsApi
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.HardwareProfile
import com.elonext.poco.core.contracts.HardwareProvider
import com.elonext.poco.core.contracts.KernelReport
import com.elonext.poco.core.contracts.MatchKind
import com.elonext.poco.core.contracts.MemoryProvider
import com.elonext.poco.core.contracts.MemoryReading
import com.elonext.poco.core.contracts.NeuralBackend
import com.elonext.poco.core.contracts.NeuralCapabilityProvider
import com.elonext.poco.core.contracts.NeuralProfile
import com.elonext.poco.core.contracts.Outcome
import com.elonext.poco.core.contracts.PackageInfoProvider
import com.elonext.poco.core.contracts.ProfileStore
import com.elonext.poco.core.contracts.StorageProvider
import com.elonext.poco.core.contracts.StorageReading
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.contracts.SystemStateProvider
import com.elonext.poco.core.device.DeviceDetector
import com.elonext.poco.core.device.SocDetector
import com.elonext.poco.core.fallback.CircuitBreaker
import com.elonext.poco.core.fallback.Degradation
import com.elonext.poco.core.fallback.SafeRunner
import com.elonext.poco.core.policy.AdaptiveConfigurator
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.AgentOrchestratorHost
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.ResourceGovernor
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.ResourcePolicyEngine
import com.elonext.poco.core.policy.UserPreference
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.profiling.AbiAnalyzer
import com.elonext.poco.core.profiling.AndroidAnalyzer
import com.elonext.poco.core.profiling.CpuAnalyzer
import com.elonext.poco.core.profiling.GpuAnalyzer
import com.elonext.poco.core.profiling.MemoryAnalyzer
import com.elonext.poco.core.profiling.StorageAnalyzer
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.runtime.BasicCpuRuntime
import com.elonext.poco.core.runtime.Execution
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.RuntimeCapabilities
import com.elonext.poco.core.runtime.RuntimeExecutor
import com.elonext.poco.core.runtime.RuntimeProvider
import com.elonext.poco.core.runtime.Selection
import com.elonext.poco.core.runtime.SelectionContext
import com.elonext.poco.core.system.PermissionMatrix
import com.elonext.poco.core.system.PermissionProvider
import com.elonext.poco.core.validation.ValidationEngine
import com.elonext.poco.core.validation.ValidationReport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Conjunto de providers. Qualquer um pode ser trocado sem afetar os demais. */
public class EngineProviders(
    public val device: DeviceProvider,
    public val cpu: CpuProvider,
    public val gpu: GpuProvider,
    public val neural: NeuralCapabilityProvider,
    public val memory: MemoryProvider,
    public val storage: StorageProvider,
    public val hardware: HardwareProvider,
    public val packageInfo: PackageInfoProvider,
    public val background: BackgroundStateProvider,
    public val systemState: SystemStateProvider,
    public val permissions: PermissionProvider,
    public val catalog: CatalogSource,
    public val store: ProfileStore,
    public val runtimes: List<RuntimeProvider> = listOf(BasicCpuRuntime),
    public val oem: OemAdapters = OemAdapters(),
    public val catalogUpdates: CatalogUpdateStore? = null,
)

/**
 * Fachada do pilar 01. [initialize] é leve e não toca em drivers; [diagnose] executa os testes de GPU,
 * NPU e rotinas nativas e só deve ser chamado com autorização do usuário.
 */
public class PocoEngine(
    private val providers: EngineProviders,
    private val registry: CapabilityRegistry = InMemoryCapabilityRegistry(),
    private val clock: EngineClock = EngineClock.System,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val stepTimeoutMs: Long = 3_000,
    private val diagnosticTimeoutMs: Long = 10_000,
    /** Sem catálogo não há identificação; um início frio lento não pode descartá-lo cedo demais. */
    private val catalogTimeoutMs: Long = 10_000,
    /** Autentica a atualização guardada a cada abertura. Sem ele, só o catálogo embutido é carregado. */
    private val catalogVerifier: CatalogUpdateVerifier? = null,
) : NeuralEngineHost, AgentOrchestratorHost {
    private val mutex = Mutex()
    private val runner = SafeRunner(dispatcher)
    private val configurator = AdaptiveConfigurator(clock)
    private val governor = ResourceGovernor()
    private val executor = RuntimeExecutor(providers.runtimes, runner, clock)
    private val _snapshot = MutableStateFlow<EngineSnapshot?>(null)
    private val _policy = MutableStateFlow(ResourcePolicy.CONSERVATIVE)
    /** Protege a publicação: um evento do sistema nunca sobrescreve um diagnóstico que acabou de sair. */
    private val publishLock = Any()
    private var preference = UserPreference()
    private var pendingState: SystemState? = null

    @Volatile private var activeCatalog: PocoCatalog = PocoCatalog.EMPTY

    public val catalog: PocoCatalog get() = activeCatalog
    public val snapshot: StateFlow<EngineSnapshot?> = _snapshot.asStateFlow()
    override val policy: StateFlow<ResourcePolicy> = _policy.asStateFlow()
    override val capabilities: StateFlow<CapabilitySnapshot> get() = registry.snapshots

    /** Reaproveita o perfil salvo quando nada relevante mudou; caso contrário, detecta de novo. */
    public suspend fun initialize(forceRefresh: Boolean = false): EngineSnapshot = withContext(dispatcher) {
        mutex.withLock {
            val log = StepLog()
            synchronized(publishLock) { pendingState = null }
            loadEmbeddedCatalog(log)
            val build = log.step("build", ErrorCode.INITIALIZATION_FAILED, stepTimeoutMs, "campos vazios", { BuildInfo() }) { providers.device.read() }
            val key = EngineSnapshot.cacheKey(build, activeCatalog.version)
            val cached = if (forceRefresh || log.degradations.isNotEmpty()) null else loadCached(key, log)
            val result = if (cached != null) refreshVolatile(cached, build, log) else detect(build, key, log)
            // Um detector que falhou agora pode funcionar na próxima abertura: perfil incompleto não é salvo.
            publishAndSave(result, persist = cached == null)
        }
    }

    private suspend fun loadEmbeddedCatalog(log: StepLog) {
        if (activeCatalog !== PocoCatalog.EMPTY) return
        val result = log.step("catalog", ErrorCode.CATALOG_CORRUPTED, catalogTimeoutMs, "sem catálogo", { Outcome.Ok(PocoCatalog.EMPTY) }) { CatalogParser.load(providers.catalog) }
        result.errorOrNull()?.let { log.degrade("catalog", it, "sem catálogo") }
        val embedded = result.valueOrNull() ?: PocoCatalog.EMPTY
        activeCatalog = storedCatalog(embedded, log) ?: embedded
    }

    /** Atualização instalada antes: a assinatura e a versão são conferidas de novo contra a embutida. */
    private suspend fun storedCatalog(embedded: PocoCatalog, log: StepLog): PocoCatalog? {
        val store = providers.catalogUpdates ?: return null
        val verifier = catalogVerifier ?: return null
        val update = log.optional("catalog-update", ErrorCode.CATALOG_CORRUPTED, catalogTimeoutMs, "catálogo embutido") { StoredUpdate(store.load()) }?.update ?: return null
        val result = verifier.verify(update, embedded)
        // Versão igual ou anterior à embutida é normal depois de atualizar o aplicativo.
        result.errorOrNull()?.takeIf { it.cause != CatalogUpdateVerifier.NOT_NEWER }?.let {
            log.degrade("catalog-update", it, "catálogo embutido")
            // Inválida hoje, inválida sempre: guardá-la só repetiria a falha a cada abertura.
            runner.run(ErrorCode.CATALOG_CORRUPTED, stepTimeoutMs) { store.clear() }
        }
        return result.valueOrNull()
    }

    /** Diagnóstico autorizado. Requer consentimento explícito porque aciona drivers. */
    public suspend fun diagnose(userAuthorized: Boolean): Outcome<EngineSnapshot> {
        if (!userAuthorized) return Outcome.Failed(EngineError(ErrorCode.PERMISSION_DENIED, "diagnóstico sem autorização"))
        val base = initialize(forceRefresh = true)
        return withContext(dispatcher) {
            mutex.withLock {
                synchronized(publishLock) { pendingState = null }
                val log = StepLog(base.degradations, base.timingsMs)
                val build = log.step("build", ErrorCode.INITIALIZATION_FAILED, stepTimeoutMs, "campos vazios", { BuildInfo() }) { providers.device.read() }
                val kernels = log.optional("cpu-kernels", ErrorCode.CPU_KERNEL_MISMATCH, diagnosticTimeoutMs, "rotina básica") { providers.cpu.verifyKernels() }
                val reading = log.step("cpu", ErrorCode.INITIALIZATION_FAILED, stepTimeoutMs, "CPU desconhecida", { UNKNOWN_CPU }) { providers.cpu.read() }
                val gpu = log.optional("gpu-diagnosis", ErrorCode.GPU_DRIVER_FAILURE, diagnosticTimeoutMs, "CPU") { providers.gpu.diagnose() }
                val discovered = log.optional("npu-discovery", ErrorCode.NPU_OPERATION_FAILED, diagnosticTimeoutMs, "CPU") { Discovery(providers.neural.discover()) }?.backends
                val verified = discovered?.let {
                    log.optional("npu-diagnosis", ErrorCode.NPU_OPERATION_FAILED, diagnosticTimeoutMs, "CPU") { providers.neural.verify(it) } ?: it
                }
                val hw = base.hardware.copy(
                    cpu = CpuAnalyzer.analyze(reading, kernels),
                    gpu = gpu?.let { GpuAnalyzer.analyze(it, base.hardware.soc) } ?: undiagnosed(base.hardware.gpu, log),
                    neural = NeuralProfile(base.hardware.soc.announcedNpu, verified.orEmpty(), discoveryCompleted = verified != null),
                )
                val runtime = verifyRuntimes(log)
                val result = assemble(base.copy(hardware = hw, diagnosed = true), build, runtime, log)
                Outcome.Ok(publishAndSave(result, persist = true))
            }
        }
    }

    /** O diagnóstico não terminou: travamento ou erro do driver contam como falha; uma API ausente continua ausente. */
    private fun undiagnosed(gpu: GpuProfile, log: StepLog): GpuProfile {
        val cause = log.degradations.lastOrNull { it.component == "gpu-diagnosis" }?.error?.code
        if (cause != ErrorCode.TIMEOUT && cause != ErrorCode.GPU_DRIVER_FAILURE) return gpu
        fun failed(api: GraphicsApi) = if (api.stage == GraphicsStage.UNAVAILABLE) api else api.copy(stage = GraphicsStage.DRIVER_FAILURE)
        return gpu.copy(openGlEs = failed(gpu.openGlEs), vulkan = failed(gpu.vulkan))
    }

    /** Reavalia configuração e política para um novo estado do sistema, sem repetir a detecção. */
    public fun onSystemState(state: SystemState) {
        synchronized(publishLock) {
            pendingState = state
            _snapshot.value?.let { emit(reconfigure(it, state)) }
        }
    }

    public fun setPreference(value: UserPreference) {
        synchronized(publishLock) {
            preference = value
            _snapshot.value?.let { emit(reconfigure(it, it.state)) }
        }
    }

    private fun reconfigure(base: EngineSnapshot, state: SystemState): EngineSnapshot {
        val decision = configurator.evaluate(base.capabilities, state, preference)
        return base.copy(state = state, configuration = decision, policy = ResourcePolicyEngine.derive(decision, base.capabilities, state))
    }

    public fun validate(): ValidationReport? = _snapshot.value?.let { ValidationEngine.validate(it, activeCatalog) }

    /** Troca o catálogo somente após verificação completa; o perfil salvo é invalidado pela nova versão. */
    public suspend fun installCatalog(update: SignedCatalogUpdate, verifier: CatalogUpdateVerifier): Outcome<EngineSnapshot> {
        var unsaved: EngineError? = null
        val rejected = withContext(dispatcher) {
            mutex.withLock {
                // A versão embutida precisa estar carregada para que uma mais antiga seja recusada.
                loadEmbeddedCatalog(StepLog())
                val result = verifier.verify(update, activeCatalog)
                result.valueOrNull()?.let {
                    activeCatalog = it
                    unsaved = runner.run(ErrorCode.CATALOG_CORRUPTED, stepTimeoutMs) { providers.catalogUpdates?.save(update) }.errorOrNull()
                }
                result as? Outcome.Failed
            }
        }
        if (rejected != null) return rejected
        val s = initialize()
        // Vale nesta sessão, mas não sobreviverá ao reinício: o chamador precisa saber.
        return unsaved?.let { Outcome.Degraded(s, it) } ?: Outcome.Ok(s)
    }

    override fun select(operation: Operation): Selection = executor.select(operation, context())

    override fun admit(request: WorkRequest): Admission = governor.admit(request)

    public suspend fun dotI8(a: ByteArray, b: ByteArray): Outcome<Execution> {
        val result = executor.dotI8(a, b, context())
        if (result.valueOrNull()?.failures.orEmpty().isNotEmpty()) synchronized(publishLock) {
            // Com uma detecção em curso o registro já é mais novo que o snapshot; a publicação dela fará o ajuste.
            _snapshot.value?.takeIf { it.capabilities.revision == registry.current.revision }?.let { old -> reconcile(old).takeIf { it != old }?.let(::emit) }
        }
        return result
    }

    /**
     * Backend desativado em uso deixa de constar como comprovado: registro, snapshot e seletor não podem discordar,
     * nem depois de reler o perfil salvo. Chamado sempre dentro de [publishLock].
     */
    private fun reconcile(s: EngineSnapshot): EngineSnapshot {
        // A rotina básica continua em uso mesmo com o disjuntor aberto.
        val disabled = (Backend.entries - Backend.CPU_BASIC).filter { b ->
            executor.breaker(b).state == CircuitBreaker.State.DISABLED && registry.current.verified(RuntimeCapabilities.id(b, Operation.DOT_I8))
        }
        if (disabled.isEmpty()) return s.copy(capabilities = registry.current)
        val updated = registry.publish(disabled.map { b ->
            registry.current.items.getValue(RuntimeCapabilities.id(b, Operation.DOT_I8)).copy(
                state = FactState.ERROR, confidence = Confidence.NONE, evidence = "desativado após falhas repetidas",
                restrictions = listOf(ErrorCode.BACKEND_DISABLED.code), lastCheckedMs = clock.wallMs(),
            )
        })
        val causes = disabled.map { Degradation("runtime-" + CapabilityMapper.slug(it.name), EngineError(ErrorCode.BACKEND_DISABLED, it.name), "próximo backend") }
        return s.copy(capabilities = updated, degradations = (s.degradations + causes).distinct())
    }

    private fun context(): SelectionContext {
        val s = _snapshot.value
        return SelectionContext(
            capabilities = registry.current, policy = _policy.value, abi = registry.current.text("abi.selected"),
            availableMemoryMb = s?.state?.availableMemoryBytes?.div(1024 * 1024),
        )
    }

    private suspend fun detect(build: BuildInfo, key: String, log: StepLog): EngineSnapshot = coroutineScope {
        val t = stepTimeoutMs
        val init = ErrorCode.INITIALIZATION_FAILED
        // Leituras independentes em paralelo; cada uma falha sozinha.
        val cpu = async { log.step("cpu", init, t, "CPU desconhecida", { UNKNOWN_CPU }) { providers.cpu.read() } }
        val gpu = async { log.step("gpu", ErrorCode.GPU_UNAVAILABLE, t, "CPU", { UNKNOWN_GPU }) { providers.gpu.announced() } }
        val memory = async { log.step("memory", init, t, "memória desconhecida", { MemoryReading(null, null, null, null) }) { providers.memory.read() } }
        val storage = async { log.step("storage", ErrorCode.STORAGE_NOT_WRITABLE, t, "somente memória", { UNKNOWN_STORAGE }) { providers.storage.read() } }
        val display = async { log.step("display", init, t, "tela desconhecida", { UNKNOWN_DISPLAY }) { providers.hardware.display() } }
        val peripherals = async { log.step("peripherals", init, t, "nenhum periférico", { emptyList() }) { providers.hardware.peripherals() } }
        val packaged = async { log.step("abi", ErrorCode.ABI_INCOMPATIBLE, t, "rotinas Kotlin", { emptyList() }) { providers.packageInfo.packagedAbis() } }

        val device = DeviceDetector(activeCatalog).detect(build)
        // A ficha do aparelho só alimenta o SoC quando a identidade é exata e sem contradição.
        val trusted = device.match == MatchKind.EXACT && device.commercialName.confidence == Confidence.HIGH
        val soc = SocDetector(activeCatalog).detect(build, device.catalogId?.takeIf { trusted }?.let(activeCatalog::device))
        val cpuReading = cpu.await()
        if (!cpuReading.nativeAvailable) log.degrade("cpu", EngineError(ErrorCode.NATIVE_LIBRARY_UNAVAILABLE, "leitura sem biblioteca nativa"), "rotinas Kotlin")
        val hw = HardwareProfile(
            abi = AbiAnalyzer.analyze(build, packaged.await(), cpuReading, soc),
            soc = soc,
            cpu = CpuAnalyzer.analyze(cpuReading),
            gpu = GpuAnalyzer.analyze(gpu.await(), soc),
            neural = NeuralProfile(soc.announcedNpu),
            memory = MemoryAnalyzer.analyze(memory.await()),
            storage = StorageAnalyzer.analyze(storage.await()),
            display = display.await(),
            peripherals = peripherals.await(),
        )
        val shell = EngineSnapshot(
            catalogVersion = activeCatalog.version, createdAtMs = clock.wallMs(), cacheKey = key,
            device = device, hardware = hw,
            android = AndroidAnalyzer.analyze(build, if (cpuReading.arch == CpuArch.UNKNOWN) null else cpuReading.arch == CpuArch.ARM64 || cpuReading.arch == CpuArch.X86_64),
            oem = GenericAndroidFallback().profile(build, BackgroundState()),
            permissions = PermissionMatrix(api(build), emptyMap()), state = SystemState(),
            configuration = com.elonext.poco.core.policy.AdaptiveDecision.failSafe(EngineError(ErrorCode.CONFIGURATION_INVALID, "não calculada")),
            policy = ResourcePolicy.CONSERVATIVE, capabilities = CapabilitySnapshot(),
        )
        assemble(shell, build, emptyList(), log)
    }

    /** Dados de hardware vêm do cache; memória, espaço, permissões e estado são sempre relidos. */
    private suspend fun refreshVolatile(cached: EngineSnapshot, build: BuildInfo, log: StepLog): EngineSnapshot = coroutineScope {
        val memory = async { log.optional("memory", ErrorCode.INITIALIZATION_FAILED, stepTimeoutMs, "último valor") { providers.memory.read() } }
        val storage = async { log.optional("storage", ErrorCode.STORAGE_NOT_WRITABLE, stepTimeoutMs, "último valor") { providers.storage.read() } }
        val hw = cached.hardware.let { old ->
            old.copy(
                memory = memory.await()?.let(MemoryAnalyzer::analyze) ?: old.memory,
                storage = storage.await()?.let(StorageAnalyzer::analyze) ?: old.storage,
            )
        }
        val runtime = cached.capabilities.byCategory(CapabilityCategory.RUNTIME)
        // Degradações persistentes (ex.: driver com falha) continuam visíveis.
        cached.degradations.filter { it.component !in VOLATILE_STEPS }.forEach { log.degrade(it.component, it.error, it.fallback) }
        assemble(cached.copy(hardware = hw, origin = SnapshotOrigin.CACHE, createdAtMs = clock.wallMs()), build, runtime, log)
    }

    private fun api(build: BuildInfo): Int? = build.sdkInt.takeIf { it > 0 }

    private suspend fun assemble(base: EngineSnapshot, build: BuildInfo, runtime: List<Capability>, log: StepLog): EngineSnapshot {
        val background = log.step("background", ErrorCode.INITIALIZATION_FAILED, stepTimeoutMs, "estado desconhecido", { BackgroundState() }) { providers.background.read() }
        val oem = log.step("oem", ErrorCode.INITIALIZATION_FAILED, stepTimeoutMs, "Android genérico", { GenericAndroidFallback().profile(build, background) }) {
            providers.oem.select(build).profile(build, background)
        }
        val permissions = log.step("permissions", ErrorCode.PERMISSION_DENIED, stepTimeoutMs, "nenhuma permissão", { PermissionMatrix(api(build), emptyMap()) }) { PermissionMatrix.build(api(build), providers.permissions) }
        val state = log.step("system-state", ErrorCode.INITIALIZATION_FAILED, stepTimeoutMs, "estado desconhecido", { SystemState() }) { providers.systemState.current() }
        val mapped = CapabilityMapper.map(base.device, base.hardware, base.android, oem, permissions, clock.wallMs())
        val caps = unique((if (base.origin == SnapshotOrigin.CACHE) keepCheckTime(mapped, base.capabilities) else mapped) + runtime, log)
        // Configuração e política só enxergam o registro, por isso ele é preenchido antes.
        val registered = base.copy(capabilities = registry.replaceAll(caps))
        return synchronized(publishLock) { reconfigure(registered, state) }.copy(
            oem = oem, permissions = permissions,
            degradations = log.degradations, timingsMs = log.timings,
        )
    }

    /** O que veio do cache não foi verificado de novo: mantém a data da última verificação real. */
    private fun keepCheckTime(mapped: List<Capability>, cached: CapabilitySnapshot): List<Capability> = mapped.map { c ->
        if (c.category in REREAD) c else cached.items[c.id]?.let { c.copy(lastCheckedMs = it.lastCheckedMs) } ?: c
    }

    /** Dois itens com o mesmo identificador: fica o de menor confiança, e a repetição é registrada. */
    private fun unique(capabilities: List<Capability>, log: StepLog): List<Capability> {
        val groups = capabilities.groupBy { it.id }
        groups.filterValues { it.size > 1 }.keys.takeIf { it.isNotEmpty() }?.let {
            log.degrade("capabilities", EngineError(ErrorCode.DATA_INCOMPLETE, "identificadores repetidos: ${it.joinToString()}"), "menor confiança")
        }
        return groups.values.map { same -> same.minBy { it.confidence } }
    }

    /** Comprova a operação de diagnóstico em cada backend, comparando com a rotina de referência. */
    private suspend fun verifyRuntimes(log: StepLog): List<Capability> {
        val a = ByteArray(64) { (it * 7 - 128).toByte() }
        val b = ByteArray(64) { (127 - it * 3).toByte() }
        val expected = BasicCpuRuntime.dotI8(a, b)
        return providers.runtimes.filter { it.supports(Operation.DOT_I8) }.map { p ->
            val value = log.optional("runtime-" + CapabilityMapper.slug(p.backend.name), ErrorCode.BACKEND_FAILED, stepTimeoutMs, "CPU básica") { p.dotI8(a, b) }
            val ok = value == expected
            // Resultado errado desativa o backend; uma falha passageira só o deixa sem comprovação.
            if (ok) executor.breaker(p.backend).reset() else if (value != null) executor.breaker(p.backend).disable()
            Capability(
                id = RuntimeCapabilities.id(p.backend, Operation.DOT_I8), name = "${p.backend} dot-i8", category = CapabilityCategory.RUNTIME,
                state = if (ok) FactState.VERIFIED else FactState.ERROR, source = "operação de diagnóstico",
                confidence = if (ok) Confidence.HIGH else Confidence.NONE,
                evidence = if (ok) "resultado $value igual à referência" else if (value == null) "não respondeu" else "esperado $expected, obtido $value",
                lastCheckedMs = clock.wallMs(), fallback = "CPU_BASIC",
            )
        }
    }

    /** Publica o resultado; um estado do sistema recebido durante a detecção é mais novo e prevalece. */
    private fun publish(s: EngineSnapshot): EngineSnapshot = synchronized(publishLock) {
        // Reconfigura sempre: a preferência do usuário também pode ter mudado durante a detecção.
        emit(reconfigure(reconcile(s), pendingState ?: s.state))
    }

    /** Publica antes de gravar: cancelar durante a gravação não pode separar registro e snapshot. Devolve o que está publicado ao terminar. */
    private suspend fun publishAndSave(s: EngineSnapshot, persist: Boolean): EngineSnapshot {
        val published = publish(s)
        if (persist) save(s)
        return _snapshot.value ?: published
    }

    private fun emit(s: EngineSnapshot): EngineSnapshot {
        governor.update(s.policy)
        _policy.value = s.policy
        _snapshot.value = s
        return s
    }

    private suspend fun loadCached(key: String, log: StepLog): EngineSnapshot? {
        val text = log.optional("cache-read", ErrorCode.CACHE_INVALID, stepTimeoutMs, "nova detecção") { providers.store.load().orEmpty() }
        if (text.isNullOrEmpty()) return null
        val decoded = SnapshotCodec.decode(text)?.takeIf { it.cacheKey == key }
        if (decoded == null) runner.run(ErrorCode.CACHE_INVALID, stepTimeoutMs) { providers.store.clear() }
        return decoded
    }

    private suspend fun save(s: EngineSnapshot) {
        if (s.degradations.any { it.component in DETECTION_STEPS }) return
        // Sem cache o engine continua correto; apenas detecta de novo na próxima abertura.
        runner.run(ErrorCode.CACHE_INVALID, stepTimeoutMs) { providers.store.save(SnapshotCodec.encode(s)) }
    }

    private class Discovery(val backends: List<NeuralBackend>?)
    private class StoredUpdate(val update: SignedCatalogUpdate?)

    private inner class StepLog(initial: List<Degradation> = emptyList(), times: Map<String, Double> = emptyMap()) {
        private val _degradations = initial.toMutableList()
        private val _timings = LinkedHashMap(times)
        val degradations: List<Degradation> get() = synchronized(this) { _degradations.toList() }
        val timings: Map<String, Double> get() = synchronized(this) { LinkedHashMap(_timings) }

        fun degrade(component: String, error: EngineError, fallback: String): Unit = synchronized(this) {
            val item = Degradation(component, error, fallback)
            if (item !in _degradations) _degradations += item
        }

        suspend fun <T : Any> optional(name: String, code: ErrorCode, timeoutMs: Long, fallback: String, block: () -> T): T? {
            val start = clock.monotonicNs()
            val result = runner.run(code, timeoutMs, block = block)
            synchronized(this) { _timings[name] = (clock.monotonicNs() - start) / 1e6 }
            result.errorOrNull()?.let { degrade(name, it, fallback) }
            return result.valueOrNull()
        }

        suspend fun <T : Any> step(name: String, code: ErrorCode, timeoutMs: Long, fallback: String, default: () -> T, block: () -> T): T =
            optional(name, code, timeoutMs, fallback, block) ?: default()
    }

    private companion object {
        /** Etapas cujo resultado fica no perfil salvo; falha em qualquer uma impede salvar. */
        val DETECTION_STEPS = setOf("catalog", "build", "cpu", "gpu", "memory", "storage", "display", "peripherals", "abi")

        /** Etapas relidas a cada abertura; a falha antiga não acompanha o perfil salvo. */
        val VOLATILE_STEPS = setOf("memory", "storage", "background", "oem", "permissions", "system-state", "cache-read", "catalog-update")
        val REREAD = setOf(CapabilityCategory.MEMORY, CapabilityCategory.STORAGE, CapabilityCategory.PERMISSION, CapabilityCategory.SYSTEM)
        val UNKNOWN_CPU = CpuReading(CpuArch.UNKNOWN, nativeAvailable = false)
        val UNKNOWN_GPU = GpuReading(GraphicsApi("OpenGL ES", GraphicsStage.UNKNOWN), GraphicsApi("Vulkan", GraphicsStage.UNKNOWN))
        val UNKNOWN_STORAGE = StorageReading(null, null, null, null, null, null, null, scopedStorage = null)
        val UNKNOWN_DISPLAY = DisplayProfile(Fact.unknown(), Fact.unknown(), Fact.unknown(), Fact.unknown())
    }
}
