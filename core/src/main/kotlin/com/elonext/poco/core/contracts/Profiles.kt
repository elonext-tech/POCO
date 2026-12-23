package com.elonext.poco.core.contracts

import com.elonext.poco.core.capabilities.Capability
import kotlinx.serialization.Serializable

/** Campos públicos e não pessoais de android.os.Build. Serial, IMEI e MAC não existem aqui de propósito. */
@Serializable
public data class BuildInfo(
    val brand: String = "",
    val manufacturer: String = "",
    val model: String = "",
    val device: String = "",
    val product: String = "",
    val hardware: String = "",
    val board: String = "",
    val socModel: String? = null,
    val socManufacturer: String? = null,
    val tags: String = "",
    val type: String = "",
    val incremental: String = "",
    val display: String = "",
    val fingerprint: String = "",
    val release: String = "",
    val sdkInt: Int = 0,
    val previewSdk: Int = 0,
    val abis: List<String> = emptyList(),
    /** Propriedades públicas de leitura livre (ver [PublicProperty]). */
    val properties: Map<String, String> = emptyMap(),
    /** Muda quando o aplicativo é atualizado ou passa a rodar em outra arquitetura; não identifica a unidade. */
    val hostRevision: String = "",
)

/** Lista fechada de propriedades consultadas; nenhuma identifica a pessoa ou a unidade. */
public object PublicProperty {
    public const val MARKET_NAME: String = "ro.product.marketname"
    public const val BOARD_PLATFORM: String = "ro.board.platform"
    public const val MEDIATEK_PLATFORM: String = "ro.mediatek.platform"
    public const val HYPEROS_NAME: String = "ro.mi.os.version.name"
    public const val HYPEROS_INCREMENTAL: String = "ro.mi.os.version.incremental"
    public const val MIUI_NAME: String = "ro.miui.ui.version.name"
    public const val MIUI_CODE: String = "ro.miui.ui.version.code"
    public const val MIUI_REGION: String = "ro.miui.region"
    public const val MEMORY_EXTENSION: String = "persist.miui.extm.enable"
    public val ALL: List<String> = listOf(
        MARKET_NAME, BOARD_PLATFORM, MEDIATEK_PLATFORM, HYPEROS_NAME, HYPEROS_INCREMENTAL,
        MIUI_NAME, MIUI_CODE, MIUI_REGION, MEMORY_EXTENSION,
    )
}

@Serializable
public enum class PocoFamily { C, M, X, F, PAD }

@Serializable
public enum class MatchKind {
    /** Código de modelo presente no catálogo. */
    EXACT,

    /** Codename conhecido e nome único, mas o código do modelo não está cadastrado. */
    CODENAME_ONLY,

    /** Codename conhecido, atendendo a mais de um nome comercial. */
    AMBIGUOUS,

    /** Identifica-se como POCO, mas não está no catálogo. */
    UNREGISTERED_POCO,

    /** Aparelho Redmi/Xiaomi que compartilha a plataforma de um POCO. */
    SIBLING_OF_POCO,
    NOT_POCO,

    /** Marca, fabricante e modelo não puderam ser lidos: não há como afirmar o que é. */
    NOT_READ,
}

@Serializable
public enum class Homologation { PLANNED, AUTOMATED, PHYSICAL, NOT_HOMOLOGATED }

@Serializable
public enum class RomSignal {
    TEST_KEYS, NON_USER_BUILD, FINGERPRINT_MISMATCH, OEM_LAYER_MISSING, CUSTOM_ROM_MARKER, IDENTITY_CONTRADICTION
}

@Serializable
public data class Sibling(val brand: String, val name: String, val codename: String, val model: String)

@Serializable
public data class DeviceProfile(
    val match: MatchKind,
    val catalogId: String? = null,
    val manufacturer: Fact<String>,
    val brand: Fact<String>,
    val modelCode: Fact<String>,
    val codename: Fact<String>,
    val commercialName: Fact<String>,
    val family: Fact<PocoFamily>,
    val region: Fact<String>,
    val candidates: List<String> = emptyList(),
    val siblings: List<Sibling> = emptyList(),
    /** Vazio significa "nenhum sinal encontrado"; nunca significa "autêntica". */
    val romSignals: List<RomSignal> = emptyList(),
    val homologation: Homologation,
) {
    /** null quando a identidade não foi lida. */
    val isPoco: Boolean?
        get() = if (match == MatchKind.NOT_READ) null else match != MatchKind.NOT_POCO && match != MatchKind.SIBLING_OF_POCO

    init {
        require(match == MatchKind.EXACT || homologation == Homologation.NOT_HOMOLOGATED) {
            "Somente correspondência exata pode carregar homologação"
        }
    }
}

@Serializable
public enum class SocVendor { QUALCOMM, MEDIATEK, OTHER, UNKNOWN }

@Serializable
public data class SocProfile(
    val vendor: Fact<SocVendor>,
    val family: Fact<String>,
    val name: Fact<String>,
    val code: Fact<String>,
    val generation: Fact<String>,
    val isa: Fact<String>,
    val catalogId: String? = null,
    val announcedGpu: Fact<String> = Fact.unknown(),
    val announcedNpu: Fact<String> = Fact.unknown(),
    val contradiction: String? = null,
) {
    val recognized: Boolean get() = catalogId != null
}

@Serializable
public enum class CpuFeature(public val minArch: String) {
    NEON("armv7"), FP16("armv8.2"), DOTPROD("armv8.2"), I8MM("armv8.2"), BF16("armv8.2"),
    ATOMICS("armv8.1"), SVE("armv8.2"), SVE2("armv9"), SME("armv9"),
    AES("armv8"), PMULL("armv8"), SHA1("armv8"), SHA2("armv8"), SHA3("armv8.2"), SHA512("armv8.2"), CRC32("armv8"),
}

@Serializable
public enum class CpuArch { ARM32, ARM64, X86, X86_64, OTHER, UNKNOWN }

/** Leitura crua feita pela camada nativa (ou pelo fallback Kotlin, com campos nulos). */
@Serializable
public data class CpuReading(
    val arch: CpuArch,
    val nativeAvailable: Boolean,
    val coresConfigured: Int? = null,
    val coresOnline: Int? = null,
    val pageSize: Int? = null,
    val hwcap: Long? = null,
    val hwcap2: Long? = null,
    /** Recursos segundo cpu_features. */
    val libraryFeatures: Set<CpuFeature>? = null,
    /** Recursos decodificados diretamente de HWCAP/HWCAP2. */
    val hwcapFeatures: Set<CpuFeature>? = null,
    /** Frequência máxima por núcleo em kHz; null quando o sysfs está bloqueado. */
    val maxFrequenciesKhz: List<Long>? = null,
)

@Serializable
public data class CpuCluster(val cores: Int, val maxFrequencyKhz: Long)

@Serializable
public data class CpuProfile(
    val arch: CpuArch,
    val coresConfigured: Fact<Int>,
    val coresOnline: Fact<Int>,
    val pageSize: Fact<Int>,
    val clusters: Fact<List<CpuCluster>>,
    val features: Map<CpuFeature, FactState>,
    val activeKernel: String,
    val contradictions: Set<CpuFeature> = emptySet(),
) {
    public fun has(feature: CpuFeature): Boolean =
        features[feature].let { it == FactState.DETECTED || it == FactState.VERIFIED }
}

@Serializable
public enum class GpuFamily { ADRENO, MALI, IMMORTALIS, POWERVR, XCLIPSE, SOFTWARE, OTHER, UNKNOWN }

/** Etapas comprovadas de uma API gráfica, em ordem crescente. */
@Serializable
public enum class GraphicsStage { UNKNOWN, UNAVAILABLE, ANNOUNCED, AVAILABLE, INITIALIZED, OPERATION_VERIFIED, DRIVER_FAILURE }

@Serializable
public data class GraphicsApi(
    val name: String,
    val stage: GraphicsStage,
    val version: String? = null,
    val extensions: List<String> = emptyList(),
    val limits: Map<String, Long> = emptyMap(),
    val formats: List<String> = emptyList(),
    val detail: String = "",
    /** O teste não foi repetido porque uma execução anterior derrubou o processo neste mesmo sistema. */
    val previousCrash: Boolean = false,
)

@Serializable
public data class GpuProfile(
    val family: Fact<GpuFamily>,
    val renderer: Fact<String>,
    val vendor: Fact<String>,
    val driver: Fact<String>,
    val openGlEs: GraphicsApi,
    val vulkan: GraphicsApi,
)

@Serializable
public enum class NeuralKind { QUALCOMM, MEDIATEK, OTHER, REFERENCE_CPU }

@Serializable
public enum class NeuralStatus { UNKNOWN, UNAVAILABLE, AVAILABLE, VERIFIED }

@Serializable
public data class NeuralBackend(
    val id: String,
    val kind: NeuralKind,
    val access: FactState,
    /** Operações que devolveram o resultado esperado neste backend, neste aparelho. */
    val verifiedOperations: Set<String> = emptySet(),
    val failure: String? = null,
    val detail: String = "",
) {
    init {
        require(verifiedOperations.isEmpty() || access == FactState.VERIFIED) { "Operação verificada exige acesso VERIFIED" }
        require(access != FactState.VERIFIED || verifiedOperations.isNotEmpty()) { "VERIFIED exige uma operação específica" }
    }
}

/** Três informações separadas: anunciado, acessível e comprovado. */
@Serializable
public data class NeuralProfile(
    val announced: Fact<String>,
    val backends: List<NeuralBackend> = emptyList(),
    /** false enquanto a descoberta não rodou: "não sei" é diferente de "não existe". */
    val discoveryCompleted: Boolean = false,
) {
    /** O backend de referência em CPU nunca conta como NPU. */
    private val accelerators get() = backends.filter { it.kind != NeuralKind.REFERENCE_CPU }
    val status: NeuralStatus
        get() = when {
            accelerators.any { it.access == FactState.VERIFIED } -> NeuralStatus.VERIFIED
            accelerators.any { it.access == FactState.DETECTED } -> NeuralStatus.AVAILABLE
            !discoveryCompleted || announced.state == FactState.REPORTED -> NeuralStatus.UNKNOWN
            else -> NeuralStatus.UNAVAILABLE
        }
}

@Serializable
public data class MemoryReading(
    val totalBytes: Long?,
    val availableBytes: Long?,
    val thresholdBytes: Long?,
    val lowMemory: Boolean?,
    /** RAM anunciada pelo fabricante (API 34+). */
    val advertisedBytes: Long? = null,
    val memoryClassMb: Int? = null,
    val largeMemoryClassMb: Int? = null,
    val lowRamDevice: Boolean? = null,
    val processPssKb: Int? = null,
    val swapTotalBytes: Long? = null,
    val extensionEnabled: Boolean? = null,
)

@Serializable
public enum class MemoryPressure { UNKNOWN, NORMAL, MODERATE, LOW, CRITICAL }

@Serializable
public enum class MemoryTier { UNKNOWN, ENTRY, MID, HIGH, FLAGSHIP }

@Serializable
public data class MemoryProfile(
    /** Memória física visível ao kernel. Nunca inclui swap nem expansão virtual. */
    val physicalBytes: Fact<Long>,
    /** Capacidade comercial (ex.: 8 GB): anunciada pela API 34+ ou estimada com confiança baixa. */
    val nominalGb: Fact<Int>,
    val availableBytes: Fact<Long>,
    val lowThresholdBytes: Fact<Long>,
    val memoryClassMb: Fact<Int>,
    val processPssKb: Fact<Int>,
    val lowRamDevice: Fact<Boolean>,
    /** Swap total (zram + expansão), sempre separado da memória física. */
    val swapBytes: Fact<Long>,
    val virtualExtension: Fact<Boolean>,
    val pressure: MemoryPressure,
    val tier: MemoryTier,
)

@Serializable
public data class StorageReading(
    val totalBytes: Long?,
    val freeBytes: Long?,
    val allocatableBytes: Long?,
    val cacheBytes: Long?,
    val cacheQuotaBytes: Long?,
    val privateWritable: Boolean?,
    val externalState: String?,
    val scopedStorage: Boolean?,
)

@Serializable
public data class StorageProfile(
    val totalBytes: Fact<Long>,
    val usableBytes: Fact<Long>,
    val cacheBytes: Fact<Long>,
    val cacheQuotaBytes: Fact<Long>,
    val privateWritable: Fact<Boolean>,
    val external: Fact<String>,
    val scopedStorage: Fact<Boolean>,
)

@Serializable
public data class DisplayProfile(
    val widthPx: Fact<Int>,
    val heightPx: Fact<Int>,
    val densityDpi: Fact<Int>,
    val refreshRatesHz: Fact<List<Float>>,
)

@Serializable
public data class AndroidProfile(
    val release: Fact<String>,
    /** null quando o sistema não informou a versão; nesse caso [features] fica vazio. */
    val apiLevel: Int?,
    val preview: Boolean?,
    val supported: Boolean?,
    val process64Bit: Fact<Boolean>,
    val features: Map<AndroidFeature, Boolean>,
    val restrictions: List<String>,
)

/** APIs que o engine ou os próximos pilares usam, com o nível mínimo e a alternativa. */
@Serializable
public enum class AndroidFeature(public val minApi: Int, public val alternative: String) {
    THERMAL_STATUS(29, "Sem estado térmico público: política conservadora"),
    THERMAL_HEADROOM(30, "Usar THERMAL_STATUS"),
    NNAPI_DEVICE_SELECTION(29, "Não enumerar aceleradores; estado UNKNOWN"),
    PROCESS_EXIT_REASONS(30, "Sentinela de queda em arquivo"),
    SOC_FIELDS(31, "Propriedades públicas da plataforma e catálogo"),
    PERFORMANCE_CLASS(31, "Classificação própria por capacidades"),
    PERFORMANCE_HINTS(31, "Sem dica de desempenho"),
    EXACT_NATIVE_LIBRARIES(31, "Carregamento direto"),
    NOTIFICATION_RUNTIME_PERMISSION(33, "Notificações liberadas na instalação"),
    ADVERTISED_MEMORY(34, "Estimar pela memória visível, confiança baixa"),
    FOREGROUND_SERVICE_TYPES_REQUIRED(34, "Tipo de serviço opcional"),
    PAGE_SIZE_16K(35, "Páginas de 4 KB"),
}

@Serializable
public data class AbiProfile(
    /** Ordem de preferência informada pelo sistema operacional. */
    val systemAbis: List<String>,
    /** ABIs que o pacote instalado contém. */
    val packagedAbis: List<String>,
    /** Capacidade física do processador, quando comprovável (pode ser 64 bits com sistema de 32). */
    val hardware64Bit: Fact<Boolean>,
    val selected: Fact<String>,
    val pageSize: Fact<Int>,
)

@Serializable
public enum class OemKind { HYPEROS, MIUI, GENERIC }

@Serializable
public data class OemRestriction(
    val id: String,
    val active: Fact<Boolean>,
    val guidance: String,
)

@Serializable
public data class OemProfile(
    val kind: OemKind,
    val version: Fact<String>,
    val region: Fact<String>,
    val restrictions: List<OemRestriction>,
    val limitations: List<String>,
)

/** Perfil de hardware versionado. */
@Serializable
public data class HardwareProfile(
    val schemaVersion: Int = SCHEMA_VERSION,
    val abi: AbiProfile,
    val soc: SocProfile,
    val cpu: CpuProfile,
    val gpu: GpuProfile,
    val neural: NeuralProfile,
    val memory: MemoryProfile,
    val storage: StorageProfile,
    val display: DisplayProfile,
    /** Áudio, microfone, câmeras, sensores, Bluetooth, Wi-Fi e recursos anunciados. */
    val peripherals: List<Capability>,
) {
    public companion object {
        public const val SCHEMA_VERSION: Int = 1
    }
}
