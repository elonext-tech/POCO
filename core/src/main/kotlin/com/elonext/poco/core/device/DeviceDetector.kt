package com.elonext.poco.core.device

import com.elonext.poco.core.catalog.CatalogDevice
import com.elonext.poco.core.catalog.PocoCatalog
import com.elonext.poco.core.contracts.BuildInfo
import com.elonext.poco.core.contracts.Confidence
import com.elonext.poco.core.contracts.DeviceProfile
import com.elonext.poco.core.contracts.Fact
import com.elonext.poco.core.contracts.Homologation
import com.elonext.poco.core.contracts.MatchKind
import com.elonext.poco.core.contracts.PocoFamily
import com.elonext.poco.core.contracts.PublicProperty
import com.elonext.poco.core.contracts.RomSignal

/**
 * Identifica o aparelho cruzando MODEL, DEVICE, BRAND e o catálogo. Quando as fontes não bastam,
 * o nome comercial fica UNKNOWN: o detector nunca completa um nome por semelhança.
 */
public class DeviceDetector(private val catalog: PocoCatalog) {

    public fun detect(build: BuildInfo): DeviceProfile {
        val signals = romSignals(build)
        val siblings = catalog.bySiblingModel(build.model)
        val exact = resolveExact(build)?.takeUnless { soldAsSibling(build, it) }
        val sameCodename = catalog.byCodename(build.device)
        val declaresPoco = declaresPoco(build)
        return when {
            exact != null -> fromCatalog(build, exact, MatchKind.EXACT, signals)
            siblings.isNotEmpty() -> sibling(build, siblings, signals)
            sameCodename.isNotEmpty() && !declaresPoco -> sibling(build, sameCodename, signals)
            sameCodename.size == 1 -> fromCatalog(build, sameCodename.single(), MatchKind.CODENAME_ONLY, signals)
            sameCodename.size > 1 -> fromName(build, sameCodename)
                ?.let { fromCatalog(build, it, MatchKind.CODENAME_ONLY, signals) }
                ?: ambiguous(build, sameCodename, signals)
            declaresPoco -> unregistered(build, signals)
            listOf(build.brand, build.manufacturer, build.model).all { it.isBlank() } -> base(build, MatchKind.NOT_READ, signals)
            else -> base(build, MatchKind.NOT_POCO, signals)
        }
    }

    /** O mesmo código pode servir a mais de um nome (raro); nesse caso o codename desempata. */
    private fun resolveExact(build: BuildInfo): CatalogDevice? {
        val matches = catalog.byModelCode(build.model)
        return matches.singleOrNull() ?: matches.singleOrNull { it.codename.equals(build.device, ignoreCase = true) }
    }

    /** Um mesmo código pode ser vendido como POCO e como Redmi ou Xiaomi; nesse caso a marca do sistema decide. */
    private fun soldAsSibling(build: BuildInfo, device: CatalogDevice): Boolean {
        val brand = build.brand.trim()
        val model = PocoCatalog.normalize(build.model)
        val pocoBrands = device.models.filter { PocoCatalog.normalize(it.code) == model }.map { it.brand }
        return pocoBrands.none { it.equals(brand, ignoreCase = true) } &&
            device.siblings.any { PocoCatalog.normalize(it.model) == model && it.brand.equals(brand, ignoreCase = true) }
    }

    /** ROMs alternativas costumam gravar o nome comercial em MODEL. */
    private fun fromName(build: BuildInfo, candidates: List<CatalogDevice>): CatalogDevice? {
        val names = setOf(build.model, build.properties[PublicProperty.MARKET_NAME].orEmpty())
            .map(PocoCatalog::normalize)
        return candidates.singleOrNull { PocoCatalog.normalize(it.name) in names }
    }

    private fun fromCatalog(build: BuildInfo, d: CatalogDevice, kind: MatchKind, signals: List<RomSignal>): DeviceProfile {
        val contradicts = contradicts(build, d)
        val confidence = when {
            contradicts -> Confidence.LOW
            kind == MatchKind.EXACT -> Confidence.HIGH
            else -> Confidence.MEDIUM
        }
        val model = d.models.firstOrNull { PocoCatalog.normalize(it.code) == PocoCatalog.normalize(build.model) }
        val source = "catálogo ${catalog.version}"
        return base(build, kind, if (contradicts) signals + RomSignal.IDENTITY_CONTRADICTION else signals).copy(
            catalogId = d.id,
            commercialName = Fact.reported(d.name, source, confidence),
            family = Fact.reported(d.family, source, confidence),
            region = model?.region?.takeIf { it != "UNKNOWN" }
                ?.let { Fact.reported(it, source, confidence) } ?: Fact.unknown("código sem região documentada"),
            siblings = d.siblings,
            homologation = if (kind == MatchKind.EXACT && !contradicts) d.homologation else Homologation.NOT_HOMOLOGATED,
        )
    }

    private fun contradicts(build: BuildInfo, d: CatalogDevice): Boolean {
        val otherCodename = build.device.isNotBlank() &&
            !build.device.trim().equals(d.codename, ignoreCase = true) &&
            catalog.byModelCode(build.model).none { it.codename.equals(build.device.trim(), ignoreCase = true) }
        return otherCodename || !brandIsXiaomiGroup(build)
    }

    private fun sibling(build: BuildInfo, relatives: List<CatalogDevice>, signals: List<RomSignal>): DeviceProfile =
        base(build, MatchKind.SIBLING_OF_POCO, signals).copy(
            candidates = relatives.map { it.name }.distinct(),
            siblings = relatives.flatMap { it.siblings }.distinct(),
        )

    private fun ambiguous(build: BuildInfo, options: List<CatalogDevice>, signals: List<RomSignal>): DeviceProfile {
        val family = options.map { it.family }.distinct().singleOrNull()
        return base(build, MatchKind.AMBIGUOUS, signals).copy(
            candidates = options.map { it.name },
            family = family?.let { Fact.reported(it, "catálogo ${catalog.version}", Confidence.MEDIUM) } ?: Fact.unknown(),
        )
    }

    /** Fluxo de aparelho futuro: só repete o que o próprio sistema declara, sem homologação. */
    private fun unregistered(build: BuildInfo, signals: List<RomSignal>): DeviceProfile {
        val declared = listOf(build.properties[PublicProperty.MARKET_NAME] to PublicProperty.MARKET_NAME, build.model to "Build.MODEL")
            .firstOrNull { (value, _) -> value != null && COMMERCIAL_NAME.containsMatchIn(value) }
        val family = declared?.first?.let(::familyOf)
        return base(build, MatchKind.UNREGISTERED_POCO, signals).copy(
            commercialName = declared?.let { Fact.reported(it.first!!.trim(), it.second, Confidence.LOW) }
                ?: Fact.unknown("modelo fora do catálogo"),
            family = family?.let { Fact.reported(it, declared.second, Confidence.LOW) } ?: Fact.unknown(),
        )
    }

    private fun base(build: BuildInfo, kind: MatchKind, signals: List<RomSignal>) = DeviceProfile(
        match = kind,
        manufacturer = text(build.manufacturer, "Build.MANUFACTURER"),
        brand = text(build.brand, "Build.BRAND"),
        modelCode = text(build.model, "Build.MODEL"),
        codename = text(build.device, "Build.DEVICE"),
        commercialName = Fact.unknown(),
        family = Fact.unknown(),
        region = Fact.unknown(),
        romSignals = signals.distinct(),
        homologation = Homologation.NOT_HOMOLOGATED,
    )

    private fun text(value: String, source: String): Fact<String> =
        Fact.ofNullable(value.trim().takeUnless { it.isEmpty() || it.equals("unknown", ignoreCase = true) }, source)

    private fun declaresPoco(b: BuildInfo) = b.brand.trim().equals("poco", ignoreCase = true) ||
        COMMERCIAL_NAME.containsMatchIn(b.model) || b.model.trim().startsWith("POCOPHONE", ignoreCase = true)

    private fun brandIsXiaomiGroup(b: BuildInfo) =
        listOf(b.brand, b.manufacturer).any { it.trim().lowercase() in setOf("poco", "xiaomi", "redmi") }

    /** Reúne indícios observáveis. A ausência de indícios não é prova de autenticidade. */
    private fun romSignals(b: BuildInfo): List<RomSignal> = buildList {
        if (b.tags.contains("test-keys") || b.tags.contains("dev-keys")) add(RomSignal.TEST_KEYS)
        if (b.type.isNotBlank() && b.type != "user") add(RomSignal.NON_USER_BUILD)
        val print = b.fingerprint.split('/')
        if (print.size >= 3 && b.device.isNotBlank() && !print[2].substringBefore(':').equals(b.device, ignoreCase = true)) {
            add(RomSignal.FINGERPRINT_MISMATCH)
        }
        if (brandIsXiaomiGroup(b) && OEM_KEYS.none { b.properties.containsKey(it) } && !OEM_INCREMENTAL.containsMatchIn(b.incremental)) {
            add(RomSignal.OEM_LAYER_MISSING)
        }
        if (CUSTOM_MARKERS.containsMatchIn(b.display) || CUSTOM_MARKERS.containsMatchIn(b.product)) add(RomSignal.CUSTOM_ROM_MARKER)
    }

    public companion object {
        private val COMMERCIAL_NAME = Regex("^\\s*POCO\\s+(PAD|[CMXF]\\d)", RegexOption.IGNORE_CASE)
        private val OEM_KEYS = listOf(PublicProperty.HYPEROS_NAME, PublicProperty.MIUI_NAME, PublicProperty.MIUI_CODE)
        private val OEM_INCREMENTAL = Regex("^(OS|V)\\d+\\.\\d+", RegexOption.IGNORE_CASE)
        private val CUSTOM_MARKERS =
            Regex("lineage|crdroid|evolution|pixelexperience|pixelos|arrow|aospa|havoc|derpfest|\\beng\\.", RegexOption.IGNORE_CASE)

        public fun familyOf(commercialName: String): PocoFamily? =
            COMMERCIAL_NAME.find(commercialName)?.groupValues?.get(1)?.uppercase()?.let {
                if (it == "PAD") PocoFamily.PAD else PocoFamily.valueOf(it.take(1))
            }
    }
}
