package com.elonext.poco.core.catalog

import com.elonext.poco.core.contracts.CatalogSource
import com.elonext.poco.core.contracts.Confidence
import com.elonext.poco.core.contracts.EngineError
import com.elonext.poco.core.contracts.ErrorCode
import com.elonext.poco.core.contracts.Homologation
import com.elonext.poco.core.contracts.Outcome
import com.elonext.poco.core.contracts.PocoFamily
import com.elonext.poco.core.contracts.Sibling
import com.elonext.poco.core.contracts.SocVendor
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.security.MessageDigest

@Serializable
public enum class SourceKind { GOOGLE_PLAY, MANUFACTURER, OFFICIAL_DOC, COMMUNITY }

@Serializable
public data class CatalogSourceRef(
    val id: String,
    val kind: SourceKind,
    val url: String,
    val retrievedAt: String,
    val sha256: String? = null,
)

@Serializable
public data class CatalogSoc(
    val id: String,
    val vendor: SocVendor,
    val family: String,
    val name: String,
    val codes: List<String>,
    val generation: String? = null,
    val isa: String? = null,
    val cores: Int? = null,
    val gpu: String? = null,
    val npu: String? = null,
    val confidence: Confidence,
    val sources: List<String>,
)

@Serializable
public data class CatalogModel(val code: String, val region: String, val brand: String)

@Serializable
public data class CatalogDevice(
    val id: String,
    val name: String,
    val family: PocoFamily,
    val codename: String,
    val models: List<CatalogModel>,
    val soc: String? = null,
    val socConfidence: Confidence? = null,
    val ramGb: List<Int>? = null,
    val abis: List<String>? = null,
    val launchApi: Int? = null,
    val launchOs: String? = null,
    val siblings: List<Sibling> = emptyList(),
    val sources: List<String>,
    val homologation: Homologation,
)

@Serializable
public data class CatalogDocument(
    val schemaVersion: Int,
    val catalogVersion: String,
    val generatedAt: String,
    val sources: List<CatalogSourceRef>,
    val socs: List<CatalogSoc>,
    val devices: List<CatalogDevice>,
)

/** Catálogo validado e indexado. Imutável. */
public class PocoCatalog internal constructor(public val document: CatalogDocument) {
    public val version: String get() = document.catalogVersion
    private val byModel: Map<String, List<CatalogDevice>> =
        document.devices.flatMap { d -> d.models.map { normalize(it.code) to d } }.groupBy({ it.first }, { it.second })
    private val byCodename: Map<String, List<CatalogDevice>> = document.devices.groupBy { it.codename.lowercase() }
    private val bySiblingModel: Map<String, List<CatalogDevice>> =
        document.devices.flatMap { d -> d.siblings.map { normalize(it.model) to d } }.groupBy({ it.first }, { it.second })
    private val socById = document.socs.associateBy { it.id }
    private val socsByCode = document.socs.flatMap { s -> s.codes.map { it.lowercase() to s } }.groupBy({ it.first }, { it.second })

    public fun byModelCode(model: String): List<CatalogDevice> = byModel[normalize(model)].orEmpty().distinct()
    public fun byCodename(codename: String): List<CatalogDevice> = byCodename[codename.trim().lowercase()].orEmpty()
    public fun bySiblingModel(model: String): List<CatalogDevice> = bySiblingModel[normalize(model)].orEmpty().distinct()
    public fun device(id: String): CatalogDevice? = document.devices.firstOrNull { it.id == id }
    public fun soc(id: String?): CatalogSoc? = id?.let(socById::get)

    /**
     * Procura o código exato e, em seguida, o código base sem sufixo comercial (SM8550-AB, MT6833V/ZA).
     * Um código pode nomear mais de um produto (MT6899 é Dimensity 8400 e 8500); todos são devolvidos.
     */
    public fun socsByCode(code: String): List<CatalogSoc> {
        val normalized = code.trim().lowercase()
        return socsByCode[normalized] ?: BASE_CODE.find(normalized)?.let { socsByCode[it.value] }.orEmpty()
    }

    public companion object {
        public val EMPTY: PocoCatalog = PocoCatalog(
            CatalogDocument(CatalogParser.SCHEMA_VERSION, "none", "none", emptyList(), emptyList(), emptyList()),
        )
        private val BASE_CODE = Regex("^(sm|sdm|qcs|mt)\\d{3,4}")

        /** Maiúsculas, sem espaços duplicados. Não remove nada que diferencie dois modelos. */
        public fun normalize(name: String): String = name.trim().uppercase().replace(Regex("[\\s_]+"), " ")
    }
}

public object CatalogParser {
    public const val SCHEMA_VERSION: Int = 1
    public const val MAX_BYTES: Int = 1_000_000
    private const val MAX_DEVICES = 5_000
    private const val MAX_TEXT = 200
    private val json = Json { ignoreUnknownKeys = false; isLenient = false }
    private val version = Regex("\\d{4}\\.\\d{2}\\.\\d{2}\\.\\d+")

    public fun load(source: CatalogSource): Outcome<PocoCatalog> = try {
        val bytes = source.readCatalog()
        val expected = source.readChecksum().trim().substringBefore(' ').lowercase()
        if (expected != sha256(bytes)) corrupted("SHA-256 divergente") else parse(bytes)
    } catch (e: IOException) {
        Outcome.Failed(EngineError.of(ErrorCode.CATALOG_CORRUPTED, e))
    }

    public fun parse(bytes: ByteArray): Outcome<PocoCatalog> {
        if (bytes.size > MAX_BYTES) return corrupted("tamanho ${bytes.size} acima do limite")
        return try {
            val document = json.decodeFromString<CatalogDocument>(bytes.decodeToString(throwOnInvalidSequence = true))
            if (document.schemaVersion != SCHEMA_VERSION) {
                return Outcome.Failed(EngineError(ErrorCode.CATALOG_SCHEMA_UNSUPPORTED, "schema ${document.schemaVersion}"))
            }
            val problem = findProblem(document)
            if (problem != null) corrupted(problem) else Outcome.Ok(PocoCatalog(document))
        } catch (e: IllegalArgumentException) { // SerializationException e UTF-8 inválido
            // Profundidade e tipos inválidos já viram exceção tipada na biblioteca.
            Outcome.Failed(EngineError(ErrorCode.CATALOG_CORRUPTED, e::class.java.simpleName))
        } catch (e: java.nio.charset.CharacterCodingException) {
            Outcome.Failed(EngineError(ErrorCode.CATALOG_CORRUPTED, e::class.java.simpleName))
        }
    }

    private fun findProblem(doc: CatalogDocument): String? {
        if (!version.matches(doc.catalogVersion)) return "catalogVersion inválida"
        if (doc.devices.isEmpty() || doc.devices.size > MAX_DEVICES) return "quantidade de aparelhos inválida"
        val sources = doc.sources.map { it.id }.toSet()
        val socs = doc.socs.map { it.id }.toSet()
        if (sources.size != doc.sources.size || socs.size != doc.socs.size) return "identificadores repetidos"
        if (doc.devices.map { it.id }.toSet().size != doc.devices.size) return "aparelhos repetidos"
        for (s in doc.socs) {
            if (s.sources.isEmpty() || !sources.containsAll(s.sources)) return "SoC ${s.id} sem fonte"
            if (s.codes.isEmpty() || (s.codes + listOfNotNull(s.name, s.family, s.generation, s.isa, s.gpu, s.npu)).any(::badText)) return "SoC ${s.id} inválido"
        }
        for (d in doc.devices) {
            if (d.sources.isEmpty() || !sources.containsAll(d.sources)) return "aparelho ${d.id} sem fonte"
            if (d.models.isEmpty() || listOfNotNull(d.id, d.name, d.codename, d.launchOs).any(::badText)) return "aparelho ${d.id} inválido"
            if (d.models.any { badText(it.code) || badText(it.region) || badText(it.brand) }) return "aparelho ${d.id} com modelo inválido"
            if (d.siblings.any { s -> listOf(s.brand, s.name, s.codename, s.model).any(::badText) }) return "aparelho ${d.id} com irmão inválido"
            if (d.soc != null && (d.soc !in socs || d.socConfidence == null)) return "aparelho ${d.id} aponta SoC inexistente"
            if (d.ramGb != null && d.ramGb.any { it !in 1..64 }) return "aparelho ${d.id} com RAM inválida"
        }
        return null
    }

    private fun badText(s: String) = s.isBlank() || s.length > MAX_TEXT || s.any { it.isISOControl() }

    private fun corrupted(why: String) = Outcome.Failed(EngineError(ErrorCode.CATALOG_CORRUPTED, why))

    public fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
