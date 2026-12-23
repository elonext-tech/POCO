package com.elonext.poco.core

import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.capabilities.SchemaMigrations
import com.elonext.poco.core.contracts.AndroidProfile
import com.elonext.poco.core.contracts.BuildInfo
import com.elonext.poco.core.contracts.DeviceProfile
import com.elonext.poco.core.contracts.HardwareProfile
import com.elonext.poco.core.contracts.OemProfile
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.fallback.Degradation
import com.elonext.poco.core.policy.AdaptiveDecision
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.system.PermissionMatrix
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

public object EngineInfo {
    public const val VERSION: String = "0.1.0"
}

@Serializable
public enum class SnapshotOrigin { FRESH, CACHE }

/** Resultado completo e imutável do engine. */
@Serializable
public data class EngineSnapshot(
    val schemaVersion: Int = SCHEMA_VERSION,
    val engineVersion: String = EngineInfo.VERSION,
    val catalogVersion: String,
    val createdAtMs: Long,
    /** Invalida o cache quando o sistema, o catálogo ou o engine mudam. */
    val cacheKey: String,
    val origin: SnapshotOrigin = SnapshotOrigin.FRESH,
    val device: DeviceProfile,
    val hardware: HardwareProfile,
    val android: AndroidProfile,
    val oem: OemProfile,
    val permissions: PermissionMatrix,
    val state: SystemState,
    val configuration: AdaptiveDecision,
    val policy: ResourcePolicy,
    val capabilities: CapabilitySnapshot,
    val degradations: List<Degradation> = emptyList(),
    /** Só verdadeiro depois do diagnóstico autorizado (GPU, NPU e rotinas nativas). */
    val diagnosed: Boolean = false,
    val timingsMs: Map<String, Double> = emptyMap(),
) {
    public companion object {
        public const val SCHEMA_VERSION: Int = 1

        public fun cacheKey(build: BuildInfo, catalogVersion: String): String =
            listOf(EngineInfo.VERSION, catalogVersion, build.model, build.device, build.incremental, build.sdkInt.toString(), build.abis.joinToString("+"), build.hostRevision)
                .joinToString("|")
    }
}

public object SnapshotCodec {
    private const val MAX_CHARS = 1_000_000
    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }
    private val migrations = SchemaMigrations(EngineSnapshot.SCHEMA_VERSION)

    public fun encode(snapshot: EngineSnapshot): String = json.encodeToString(snapshot)

    /** null para qualquer conteúdo que não seja um perfil válido desta versão. */
    public fun decode(text: String): EngineSnapshot? {
        if (text.length > MAX_CHARS) return null
        return try {
            json.decodeFromJsonElement(EngineSnapshot.serializer(), migrations.migrate(json.parseToJsonElement(text).jsonObject))
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
