package com.elonext.poco.core.contracts

import com.elonext.poco.core.capabilities.Capability
import kotlinx.coroutines.flow.Flow

/** Todo provider é substituível e declara a versão do contrato que implementa. */
public interface EngineProvider {
    public val contractVersion: Int get() = CONTRACT_VERSION

    public companion object {
        public const val CONTRACT_VERSION: Int = 1
    }
}

public fun interface DeviceProvider : EngineProvider {
    public fun read(): BuildInfo
}

public interface CpuProvider : EngineProvider {
    public fun read(): CpuReading

    /** Executa as rotinas suportadas e compara com a rotina básica. Só toca instruções já validadas. */
    public fun verifyKernels(): KernelReport
}

/** Resultado da verificação de rotinas; [mismatched] lista as que divergiram da básica. */
public data class KernelReport(
    val active: String,
    val verified: Set<CpuFeature>,
    val mismatched: Set<CpuFeature> = emptySet(),
)

public interface GpuProvider : EngineProvider {
    /** Barato: só lê o que o sistema declara, sem criar contexto. */
    public fun announced(): GpuReading

    /** Cria contextos, executa uma operação mínima e libera tudo. Só em diagnóstico autorizado. */
    public fun diagnose(): GpuReading
}

public data class GpuReading(
    val openGlEs: GraphicsApi,
    val vulkan: GraphicsApi,
    val renderer: String? = null,
    val vendor: String? = null,
    val driver: String? = null,
)

public interface NeuralCapabilityProvider : EngineProvider {
    /** Enumera backends acessíveis sem executar nada neles. null = a plataforma não permite enumerar. */
    public fun discover(): List<NeuralBackend>?

    /** Executa uma operação mínima em cada backend acessível. Só em diagnóstico autorizado. */
    public fun verify(backends: List<NeuralBackend>): List<NeuralBackend>
}

public fun interface MemoryProvider : EngineProvider {
    public fun read(): MemoryReading
}

public fun interface StorageProvider : EngineProvider {
    public fun read(): StorageReading
}

public interface HardwareProvider : EngineProvider {
    public fun display(): DisplayProfile
    public fun peripherals(): List<Capability>
}

public fun interface PackageInfoProvider : EngineProvider {
    /** ABIs presentes no pacote instalado. */
    public fun packagedAbis(): List<String>
}

/** Estado de execução que os adaptadores de fabricante consultam por APIs públicas. */
public fun interface BackgroundStateProvider : EngineProvider {
    public fun read(): BackgroundState
}

public data class BackgroundState(
    val ignoringBatteryOptimizations: Boolean? = null,
    val backgroundRestricted: Boolean? = null,
    val standbyBucket: Int? = null,
    val powerSaveMode: Boolean? = null,
    val notificationsEnabled: Boolean? = null,
)

public interface OemAdapter : EngineProvider {
    public val kind: OemKind
    public fun matches(build: BuildInfo): Boolean
    public fun profile(build: BuildInfo, state: BackgroundState): OemProfile
}

public interface SystemStateProvider : EngineProvider {
    public fun current(): SystemState

    /** Fluxo frio: registra ouvintes ao ser coletado e os remove quando a coleta termina. */
    public fun states(): Flow<SystemState>
}

public interface CatalogSource : EngineProvider {
    public fun readCatalog(): ByteArray
    /** SHA-256 esperado, em hexadecimal. */
    public fun readChecksum(): String
}

/** Armazenamento do último perfil. Implementações devem gravar de forma atômica. */
public interface ProfileStore : EngineProvider {
    public fun load(): String?
    public fun save(json: String)
    public fun clear()
}

/** Marca o início e o fim de operações que podem derrubar o processo (drivers). */
public interface CrashSentinel : EngineProvider {
    public fun crashedBefore(key: String): Boolean
    public fun <T> guard(key: String, block: () -> T): T

    public object None : CrashSentinel {
        override fun crashedBefore(key: String): Boolean = false
        override fun <T> guard(key: String, block: () -> T): T = block()
    }
}
