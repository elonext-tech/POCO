package com.elonext.poco.core.device

import com.elonext.poco.core.catalog.CatalogDevice
import com.elonext.poco.core.catalog.CatalogSoc
import com.elonext.poco.core.catalog.PocoCatalog
import com.elonext.poco.core.contracts.BuildInfo
import com.elonext.poco.core.contracts.Confidence
import com.elonext.poco.core.contracts.Fact
import com.elonext.poco.core.contracts.PublicProperty
import com.elonext.poco.core.contracts.SocProfile
import com.elonext.poco.core.contracts.SocVendor

public class SocDetector(private val catalog: PocoCatalog) {

    /** @param device entrada do catálogo quando o aparelho foi reconhecido com segurança. */
    public fun detect(build: BuildInfo, device: CatalogDevice?): SocProfile {
        val declared = catalog.soc(device?.soc)
        val observed = observedCodes(build)
        val matched = observed.firstNotNullOfOrNull { (code, source, confidence) ->
            catalog.socByCode(code)?.let { Match(it, code, source, confidence) }
        }
        return when {
            matched != null -> {
                val conflict = declared != null && declared.id != matched.soc.id
                val note = "catálogo indica ${declared?.name}, sistema informa ${matched.code}"
                profile(matched.soc, Fact.detected(matched.code, matched.source, matched.confidence), minOf(matched.confidence, matched.soc.confidence))
                    .copy(contradiction = note.takeIf { conflict })
            }
            // O sistema informou um SoC específico fora do catálogo: ele prevalece sobre a ficha do aparelho.
            build.socModel.usable() != null -> unknownSoc(build, observed)
            declared != null -> {
                val confidence = minOf(device?.socConfidence ?: Confidence.LOW, declared.confidence)
                profile(declared, Fact.reported(declared.codes.first(), "catálogo ${catalog.version}", confidence), confidence)
            }
            else -> unknownSoc(build, observed)
        }
    }

    private class Match(val soc: CatalogSoc, val code: String, val source: String, val confidence: Confidence)

    private fun observedCodes(b: BuildInfo): List<Triple<String, String, Confidence>> = listOf(
        Triple(b.socModel, "Build.SOC_MODEL", Confidence.HIGH),
        Triple(b.properties[PublicProperty.MEDIATEK_PLATFORM], PublicProperty.MEDIATEK_PLATFORM, Confidence.HIGH),
        Triple(b.properties[PublicProperty.BOARD_PLATFORM], PublicProperty.BOARD_PLATFORM, Confidence.MEDIUM),
        Triple(b.hardware, "Build.HARDWARE", Confidence.LOW),
        Triple(b.board, "Build.BOARD", Confidence.LOW),
    ).mapNotNull { (value, source, confidence) -> value.usable()?.let { Triple(it, source, confidence) } }

    private fun profile(soc: CatalogSoc, code: Fact<String>, confidence: Confidence): SocProfile {
        val source = "catálogo ${catalog.version}"
        fun fact(value: String?): Fact<String> = value?.let { Fact.reported(it, source, confidence) } ?: Fact.unknown()
        return SocProfile(
            vendor = Fact.reported(soc.vendor, source, confidence),
            family = fact(soc.family),
            name = fact(soc.name),
            code = code,
            generation = fact(soc.generation),
            isa = fact(soc.isa),
            catalogId = soc.id,
            announcedGpu = fact(soc.gpu),
            announcedNpu = fact(soc.npu),
        )
    }

    /** Perfil conservador: repete o código lido e nada mais. A marca não implica capacidade alguma. */
    private fun unknownSoc(b: BuildInfo, observed: List<Triple<String, String, Confidence>>): SocProfile {
        val code = observed.firstOrNull { CHIP_CODE.matches(it.first) } ?: observed.firstOrNull { it.second == "Build.SOC_MODEL" }
        val vendor = when {
            b.socManufacturer.usable()?.let { Regex("qualcomm|^qti", RegexOption.IGNORE_CASE).containsMatchIn(it) } == true -> SocVendor.QUALCOMM
            b.socManufacturer.usable()?.contains("mediatek", ignoreCase = true) == true -> SocVendor.MEDIATEK
            b.socManufacturer.usable() != null -> SocVendor.OTHER
            else -> null
        }
        return SocProfile(
            vendor = Fact.ofNullable(vendor, "Build.SOC_MANUFACTURER"),
            family = Fact.unknown("SoC fora do catálogo"),
            name = Fact.unknown("SoC fora do catálogo"),
            code = code?.let { Fact.detected(it.first, it.second, it.third) } ?: Fact.unknown(),
            generation = Fact.unknown(),
            isa = Fact.unknown(),
        )
    }

    private fun String?.usable() = this?.trim()?.takeUnless { it.isEmpty() || it.equals("unknown", ignoreCase = true) }

    private companion object {
        val CHIP_CODE = Regex("^(sm|sdm|qcs|mt|cq)\\d{3,4}.*", RegexOption.IGNORE_CASE)
    }
}
