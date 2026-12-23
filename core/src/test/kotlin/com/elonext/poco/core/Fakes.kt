package com.elonext.poco.core

import com.elonext.poco.core.capabilities.Capability
import com.elonext.poco.core.adapters.GenericAndroidFallback
import com.elonext.poco.core.capabilities.CapabilityCategory
import com.elonext.poco.core.capabilities.CapabilityMapper
import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.capabilities.InMemoryCapabilityRegistry
import com.elonext.poco.core.catalog.CatalogDevice
import com.elonext.poco.core.catalog.CatalogDocument
import com.elonext.poco.core.catalog.CatalogModel
import com.elonext.poco.core.catalog.CatalogParser
import com.elonext.poco.core.catalog.CatalogSoc
import com.elonext.poco.core.catalog.CatalogUpdateStore
import com.elonext.poco.core.catalog.CatalogUpdateVerifier
import com.elonext.poco.core.catalog.SignedCatalogUpdate
import com.elonext.poco.core.catalog.CatalogSourceRef
import com.elonext.poco.core.catalog.PocoCatalog
import com.elonext.poco.core.catalog.SourceKind
import com.elonext.poco.core.contracts.*
import com.elonext.poco.core.device.DeviceDetector
import com.elonext.poco.core.device.SocDetector
import com.elonext.poco.core.policy.AdaptiveRules
import com.elonext.poco.core.policy.UserPreference
import com.elonext.poco.core.profiling.AbiAnalyzer
import com.elonext.poco.core.profiling.AndroidAnalyzer
import com.elonext.poco.core.profiling.CpuAnalyzer
import com.elonext.poco.core.profiling.GpuAnalyzer
import com.elonext.poco.core.profiling.MemoryAnalyzer
import com.elonext.poco.core.profiling.StorageAnalyzer
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.runtime.BasicCpuRuntime
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.RuntimeProvider
import com.elonext.poco.core.system.EnginePermission
import com.elonext.poco.core.system.PermissionMatrix
import com.elonext.poco.core.system.PermissionProvider
import com.elonext.poco.core.system.PermissionStatus
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/*
 * TUDO neste arquivo é SIMULADO. Nenhum valor daqui foi medido em aparelho físico nem pode ser
 * citado como homologação ou desempenho de um POCO.
 */

const val GIB: Long = 1L shl 30
const val MIB: Long = 1L shl 20

fun gib(x: Double): Long = (x * GIB).toLong()

/** Relógio virtual: só anda quando o teste manda (ou [stepNs] a cada leitura). */
class VirtualClock(private val stepNs: Long = 0) : EngineClock {
    private val ns = AtomicLong(1_000)
    override fun wallMs(): Long = 1_700_000_000_000 + ns.get() / 1_000_000
    override fun monotonicNs(): Long = ns.getAndAdd(stepNs)
    fun advanceMs(ms: Long) { ns.addAndGet(ms * 1_000_000) }
}

/** Catálogo sintético mínimo, com os casos difíceis reais (codename compartilhado, irmãos, rebrands). */
object SimCatalog {
    private val json = Json { encodeDefaults = true }

    private fun soc(id: String, vendor: SocVendor, name: String, isa: String, vararg codes: String, gpu: String? = null, npu: String? = null) =
        CatalogSoc(id, vendor, if (vendor == SocVendor.QUALCOMM) "Snapdragon" else "MediaTek", name, codes.toList(), "sim", isa, 8, gpu, npu, Confidence.HIGH, listOf("src"))

    private fun dev(id: String, name: String, family: PocoFamily, codename: String, soc: String?, models: List<Pair<String, String>>, siblings: List<Sibling> = emptyList()) =
        CatalogDevice(id, name, family, codename, models.map { CatalogModel(it.first, it.second, "POCO") }, soc, soc?.let { Confidence.HIGH },
            listOf(8), listOf("arm64-v8a"), 33, null, siblings, listOf("src"), Homologation.AUTOMATED)

    val document = CatalogDocument(
        schemaVersion = 1, catalogVersion = "2026.01.10.1", generatedAt = "2026-01-10",
        sources = listOf(CatalogSourceRef("src", SourceKind.COMMUNITY, "https://example.invalid/sim", "2026-01-10")),
        socs = listOf(
            soc("sm7475", SocVendor.QUALCOMM, "Snapdragon 7+ Gen 2", "armv9-a", "SM7475", gpu = "Adreno 725", npu = "Hexagon"),
            soc("sm8550", SocVendor.QUALCOMM, "Snapdragon 8 Gen 2", "armv9-a", "SM8550", "kalama", gpu = "Adreno 740", npu = "Hexagon"),
            soc("sm8450", SocVendor.QUALCOMM, "Snapdragon 8 Gen 1", "armv9-a", "SM8450", "taro", gpu = "Adreno 730", npu = "Hexagon"),
            soc("mt6833", SocVendor.MEDIATEK, "Dimensity 700", "armv8.2-a", "MT6833", gpu = "Mali-G57"),
            soc("mt6789", SocVendor.MEDIATEK, "Helio G99", "armv8.2-a", "MT6789", gpu = "Mali-G57"),
            soc("mt6765", SocVendor.MEDIATEK, "Helio G35", "armv8-a", "MT6765", gpu = "PowerVR GE8320"),
        ),
        devices = listOf(
            dev("f5", "POCO F5", PocoFamily.F, "marble", "sm7475", listOf("23049PCD8G" to "GLOBAL", "23049PCD8I" to "INDIA"),
                listOf(Sibling("Redmi", "Redmi Note 12 Turbo", "marble", "23049RAD8C"))),
            dev("m5", "POCO M5", PocoFamily.M, "rock", "mt6789", listOf("22071219CG" to "GLOBAL")),
            dev("m5s", "POCO M5s", PocoFamily.M, "rosemary", null, listOf("2207117BPG" to "UNKNOWN"),
                listOf(Sibling("Redmi", "Redmi Note 10S", "rosemary", "M2101K7BG"))),
            dev("c3", "POCO C3", PocoFamily.C, "angelicain", "mt6765", listOf("M2006C3MI" to "INDIA")),
            dev("c31", "POCO C31", PocoFamily.C, "angelicain", "mt6765", listOf("211033MI" to "INDIA")),
            dev("x3nfc", "POCO X3 NFC", PocoFamily.X, "surya", null, listOf("M2007J20CG" to "GLOBAL")),
            dev("x3", "POCO X3", PocoFamily.X, "karna", null, listOf("M2007J20CI" to "INDIA")),
        ),
    )
    fun encode(doc: CatalogDocument): String = json.encodeToString(doc)
    val text: String = encode(document)
    val catalog: PocoCatalog = CatalogParser.parse(text.toByteArray()).valueOrNull()!!
    fun source(body: String = text, sha: String = CatalogParser.sha256(body.toByteArray())) = object : CatalogSource {
        override fun readCatalog() = body.toByteArray()
        override fun readChecksum() = sha
    }
}

object Builds {
    /** POCO F5 simulado com HyperOS 2. */
    val f5 = BuildInfo(
        brand = "POCO", manufacturer = "Xiaomi", model = "23049PCD8G", device = "marble", product = "marble_global",
        hardware = "qcom", board = "marble", socModel = "SM7475", socManufacturer = "QTI", tags = "release-keys", type = "user",
        incremental = "OS2.0.1.0.VMRMIXM", display = "AQ3A.240912.001", release = "15", sdkInt = 35,
        fingerprint = "POCO/marble_global/marble:15/AQ3A.240912.001/OS2.0.1.0.VMRMIXM:user/release-keys",
        abis = listOf("arm64-v8a", "armeabi-v7a", "armeabi"),
        properties = mapOf(PublicProperty.HYPEROS_NAME to "OS2.0", PublicProperty.HYPEROS_INCREMENTAL to "OS2.0.1.0.VMRMIXM", PublicProperty.MIUI_NAME to "V816"),
    )
    val m5 = f5.copy(model = "22071219CG", device = "rock", product = "rock_global", board = "rock", hardware = "mt6789", socModel = "MT6789V/CD",
        socManufacturer = "Mediatek", incremental = "V14.0.5.0.TLUMIXM", release = "13", sdkInt = 33, fingerprint = "POCO/rock_global/rock:13/x/V14.0.5.0.TLUMIXM:user/release-keys",
        properties = mapOf(PublicProperty.MIUI_NAME to "V140"))
    val c3 = f5.copy(model = "M2006C3MI", device = "angelicain", product = "angelicain", hardware = "mt6765", socModel = null, socManufacturer = null,
        incremental = "V12.5.4.0.QCDINXM", release = "10", sdkInt = 29, fingerprint = "POCO/angelicain/angelicain:10/x/V12.5.4.0.QCDINXM:user/release-keys",
        properties = mapOf(PublicProperty.MIUI_NAME to "V125"))
    val future = f5.copy(model = "2799PCX99G", device = "nebula", product = "nebula_global", board = "nebula", hardware = "qcom", socModel = "SM9950", sdkInt = 40, release = "20",
        incremental = "OS5.0.1.0.ZZZMIXM", fingerprint = "POCO/nebula_global/nebula:20/x/OS5:user/release-keys", properties = mapOf(PublicProperty.HYPEROS_NAME to "OS5.0", PublicProperty.MARKET_NAME to "POCO F12 Ultra"))
}

val FULL_FEATURES: Set<CpuFeature> = setOf(CpuFeature.NEON, CpuFeature.FP16, CpuFeature.DOTPROD, CpuFeature.I8MM, CpuFeature.BF16, CpuFeature.ATOMICS, CpuFeature.AES, CpuFeature.CRC32)
val MID_FEATURES: Set<CpuFeature> = FULL_FEATURES - CpuFeature.I8MM - CpuFeature.BF16
val OLD_FEATURES: Set<CpuFeature> = setOf(CpuFeature.NEON, CpuFeature.AES, CpuFeature.CRC32)

fun cpu(features: Set<CpuFeature>? = FULL_FEATURES, arch: CpuArch = CpuArch.ARM64, cores: Int? = 8) =
    CpuReading(arch, nativeAvailable = features != null, cores, cores, 4096, 1, 1, features, features, List(cores ?: 0) { if (it < 4) 1_800_000L else 2_900_000L })

fun mem(total: Double?, available: Double? = total?.times(0.5), low: Boolean? = false) = MemoryReading(
    totalBytes = total?.let(::gib), availableBytes = available?.let(::gib), thresholdBytes = 216 * MIB, lowMemory = low, memoryClassMb = 256, lowRamDevice = false)

fun disk(free: Double? = 60.0, writable: Boolean? = true) =
    StorageReading(gib(230.0), free?.let(::gib), free?.let(::gib), 0, 64 * MIB, writable, "mounted", true)

fun gfx(stage: GraphicsStage, name: String = "Vulkan") = GraphicsApi(name, stage, "1.3")
val announcedGpu = GpuReading(gfx(GraphicsStage.ANNOUNCED, "OpenGL ES"), gfx(GraphicsStage.ANNOUNCED))
val verifiedGpu = GpuReading(gfx(GraphicsStage.OPERATION_VERIFIED, "OpenGL ES"), gfx(GraphicsStage.OPERATION_VERIFIED), "Adreno (TM) 725", "Qualcomm", "sim-driver")

val healthyState = SystemState(gib(3.5), MemoryPressure.NORMAL, ThermalState.NONE, 80, false, false, Connectivity.UNMETERED, true)

/** Monta um perfil de hardware SIMULADO passando pelos analisadores reais. */
fun hardware(
    build: BuildInfo = Builds.f5, cpu: CpuReading = cpu(), memory: MemoryReading = mem(7.4), storage: StorageReading = disk(),
    gpu: GpuReading = announcedGpu, neural: List<NeuralBackend> = emptyList(), packaged: List<String> = listOf("arm64-v8a", "armeabi-v7a"),
): HardwareProfile {
    val soc = SocDetector(SimCatalog.catalog).detect(build, SimCatalog.catalog.byModelCode(build.model).singleOrNull())
    return HardwareProfile(
        abi = AbiAnalyzer.analyze(build, packaged, cpu, soc), soc = soc, cpu = CpuAnalyzer.analyze(cpu), gpu = GpuAnalyzer.analyze(gpu, soc),
        neural = NeuralProfile(soc.announcedNpu, neural, neural.isNotEmpty()), memory = MemoryAnalyzer.analyze(memory), storage = StorageAnalyzer.analyze(storage),
        display = DisplayProfile(Fact.detected(1080, "sim"), Fact.detected(2400, "sim"), Fact.detected(440, "sim"), Fact.detected(listOf(60f, 120f), "sim")),
        peripherals = emptyList(),
    )
}

fun decide(hw: HardwareProfile, state: SystemState = healthyState, pref: UserPreference = UserPreference()) = AdaptiveRules.decide(caps(hw), state, pref)

/** Registro preenchido pelo mapeador real a partir de um perfil SIMULADO. */
fun caps(hw: HardwareProfile): CapabilitySnapshot = InMemoryCapabilityRegistry().replaceAll(CapabilityMapper.map(
    DeviceDetector(SimCatalog.catalog).detect(Builds.f5), hw, AndroidAnalyzer.analyze(Builds.f5, true),
    GenericAndroidFallback().profile(Builds.f5, BackgroundState()), PermissionMatrix(35, emptyMap()), 0))

val npuVerified = NeuralBackend("qnn-htp", NeuralKind.QUALCOMM, FactState.VERIFIED, setOf("dot-i8"))
val npuDetected = NeuralBackend("qnn-htp", NeuralKind.QUALCOMM, FactState.DETECTED)

class FakeRuntime(override val backend: Backend, private val body: (ByteArray, ByteArray) -> Int = BasicCpuRuntime::dotI8) : RuntimeProvider {
    val calls = AtomicInteger()
    override fun supports(operation: Operation) = operation.id == Operation.DOT_I8.id
    override fun dotI8(a: ByteArray, b: ByteArray): Int { calls.incrementAndGet(); return body(a, b) }
}

fun peripheral(id: String, state: FactState = FactState.DETECTED) = Capability(id, id, CapabilityCategory.SENSOR, state, "sim")

class MemoryStore(@Volatile var text: String? = null) : ProfileStore {
    val saves = AtomicInteger(); val clears = AtomicInteger()
    override fun load(): String? = text
    override fun save(json: String) { saves.incrementAndGet(); text = json }
    override fun clear() { clears.incrementAndGet(); text = null }
}

class MemoryUpdates(@Volatile var saved: SignedCatalogUpdate? = null) : CatalogUpdateStore {
    override fun load() = saved
    override fun save(update: SignedCatalogUpdate) { saved = update }
    override fun clear() { saved = null }
}

/** Bancada: cada provider é uma lambda trocável e toda chamada é contada. */
class Rig(val store: ProfileStore = MemoryStore()) {
    val calls = ConcurrentHashMap<String, AtomicInteger>()
    private fun <T> hit(name: String, f: () -> T): T { calls.getOrPut(name) { AtomicInteger() }.incrementAndGet(); return f() }
    fun count(name: String) = calls[name]?.get() ?: 0

    @Volatile var build: () -> BuildInfo = { Builds.f5 }
    @Volatile var cpuRead: () -> CpuReading = { cpu() }
    @Volatile var kernels: () -> KernelReport = { KernelReport("i8mm", setOf(CpuFeature.NEON, CpuFeature.DOTPROD, CpuFeature.I8MM)) }
    @Volatile var gpuAnnounced: () -> GpuReading = { announcedGpu }
    @Volatile var gpuDiagnose: () -> GpuReading = { verifiedGpu }
    @Volatile var discover: () -> List<NeuralBackend>? = { listOf(npuDetected) }
    @Volatile var verify: (List<NeuralBackend>) -> List<NeuralBackend> = { listOf(npuVerified) }
    @Volatile var memory: () -> MemoryReading = { mem(7.4) }
    @Volatile var storage: () -> StorageReading = { disk() }
    @Volatile var display: () -> DisplayProfile = { hardware().display }
    @Volatile var peripherals: () -> List<Capability> = { listOf(peripheral("sensor.accelerometer")) }
    @Volatile var abis: () -> List<String> = { listOf("arm64-v8a", "armeabi-v7a") }
    @Volatile var background: () -> BackgroundState = { BackgroundState(true, false, 10, false, true) }
    @Volatile var state: () -> SystemState = { healthyState }
    @Volatile var permission: (EnginePermission) -> PermissionStatus = { PermissionStatus.GRANTED }
    @Volatile var catalogBytes: () -> ByteArray = { SimCatalog.text.toByteArray() }
    @Volatile var checksum: () -> String = { CatalogParser.sha256(SimCatalog.text.toByteArray()) }
    var updates: CatalogUpdateStore? = null
    var verifier: CatalogUpdateVerifier? = null
    var runtimes: List<RuntimeProvider> = listOf(BasicCpuRuntime, FakeRuntime(Backend.CPU_OPTIMIZED), FakeRuntime(Backend.GPU))

    fun providers(): EngineProviders = EngineProviders(
        device = { hit("device") { build() } },
        cpu = object : CpuProvider {
            override fun read() = hit("cpu") { cpuRead() }
            override fun verifyKernels() = hit("kernels") { kernels() }
        },
        gpu = object : GpuProvider {
            override fun announced() = hit("gpu.announced") { gpuAnnounced() }
            override fun diagnose() = hit("gpu.diagnose") { gpuDiagnose() }
        },
        neural = object : NeuralCapabilityProvider {
            override fun discover() = hit("neural.discover") { this@Rig.discover() }
            override fun verify(backends: List<NeuralBackend>) = hit("neural.verify") { this@Rig.verify(backends) }
        },
        memory = { hit("memory") { memory() } },
        storage = { hit("storage") { storage() } },
        hardware = object : HardwareProvider {
            override fun display() = hit("display") { this@Rig.display() }
            override fun peripherals() = hit("peripherals") { this@Rig.peripherals() }
        },
        packageInfo = { hit("abis") { abis() } },
        background = { hit("background") { background() } },
        systemState = object : SystemStateProvider {
            override fun current() = hit("state") { state() }
            override fun states(): Flow<SystemState> = flowOf(state())
        },
        permissions = object : PermissionProvider {
            override fun status(permission: EnginePermission) = hit("permissions") { permission(permission) }
        },
        catalog = object : CatalogSource {
            override fun readCatalog() = hit("catalog") { catalogBytes() }
            override fun readChecksum() = checksum()
        },
        store = store, runtimes = runtimes, catalogUpdates = updates,
    )

    fun engine(clock: EngineClock = VirtualClock(), stepMs: Long = 2_000, diagMs: Long = 2_000) =
        PocoEngine(providers(), clock = clock, stepTimeoutMs = stepMs, diagnosticTimeoutMs = diagMs, catalogTimeoutMs = maxOf(stepMs, 400), catalogVerifier = verifier)
}

fun <T> Outcome<T>.ok(): T = valueOrNull() ?: throw AssertionError("falhou: ${errorOrNull()}")
