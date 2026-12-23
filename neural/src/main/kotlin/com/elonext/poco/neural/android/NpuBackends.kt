package com.elonext.poco.neural.android

import android.content.Context
import android.os.Build
import com.elonext.poco.core.PocoEngine
import com.elonext.poco.core.contracts.SocVendor
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.Availability
import com.elonext.poco.neural.contracts.InferenceBackend
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.BuiltinNpuAcceleratorProvider
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.NpuCompatibilityChecker

/**
 * NPU Qualcomm pelo mecanismo oficial do LiteRT. Exige que o aplicativo declare `litert-npu-runtime-qualcomm`
 * e, sob a licença proprietária dela, `com.qualcomm.qti:qnn-runtime`; nenhum dos dois acompanha este módulo.
 */
public class QualcommBackend private constructor(delegate: InferenceBackend) : InferenceBackend by delegate {
    public constructor(context: Context, engine: PocoEngine) : this(npuBackend(context.applicationContext, NpuVendor.QUALCOMM, engine))
}

/** NPU MediaTek pelo mecanismo oficial do LiteRT. Exige que o aplicativo declare `litert-npu-runtime-mediatek`. */
public class MediaTekBackend private constructor(delegate: InferenceBackend) : InferenceBackend by delegate {
    public constructor(context: Context, engine: PocoEngine) : this(npuBackend(context.applicationContext, NpuVendor.MEDIATEK, engine))
}

internal enum class NpuVendor(
    val label: String,
    val backend: Backend,
    val soc: SocVendor,
    /** Biblioteca e o artefato oficial que a fornece. */
    val libraries: Map<String, String>,
) {
    QUALCOMM(
        "Qualcomm", Backend.NPU_QUALCOMM, SocVendor.QUALCOMM,
        mapOf(
            "LiteRtDispatch_Qualcomm" to "litert-npu-runtime-qualcomm",
            "LiteRtCompilerPlugin_Qualcomm" to "litert-npu-runtime-qualcomm",
            "QnnHtp" to "com.qualcomm.qti:qnn-runtime",
            "QnnSystem" to "com.qualcomm.qti:qnn-runtime",
        ),
    ),
    MEDIATEK(
        "MediaTek", Backend.NPU_MEDIATEK, SocVendor.MEDIATEK,
        mapOf(
            "LiteRtDispatch_MediaTek" to "litert-npu-runtime-mediatek",
            "LiteRtCompilerPlugin_MediaTek" to "litert-npu-runtime-mediatek",
        ),
    ),
    ;

    val checker: NpuCompatibilityChecker
        get() = when (this) {
            QUALCOMM -> NpuCompatibilityChecker.Qualcomm
            MEDIATEK -> NpuCompatibilityChecker.Mediatek
        }
}

/** O que se sabe do hardware, por duas fontes: o verificador oficial do LiteRT e o POCO Engine. */
internal class NpuHardware(val sdk: Int, val officiallySupported: Boolean, val soc: SocVendor?)

/** Hardware e runtime são examinados separadamente, e cada ausência tem o próprio motivo. */
internal fun npuAvailability(vendor: NpuVendor, hardware: NpuHardware, libraries: NativeLibraries): Availability {
    val known = hardware.soc?.takeIf { it != SocVendor.UNKNOWN }
    val hardwareIssue = when {
        known != null && known != vendor.soc -> "Hardware: o processador não é ${vendor.label}"
        hardware.sdk < 31 -> "Hardware: antes do Android 12 o LiteRT não confirma o fabricante do processador"
        !hardware.officiallySupported -> "Hardware: o LiteRT não reconhece um processador ${vendor.label}"
        else -> null
    }
    val missing = vendor.libraries.filterKeys { libraries.path(it) == null }.values.toSortedSet()
    val runtimeIssue = when {
        libraries.path(LITERT_JNI) == null || libraries.path(LITERT_RUNTIME) == null -> "Runtime: LiteRT ausente do pacote para esta ABI"
        missing.isNotEmpty() -> "Runtime: módulo opcional ausente do pacote (${missing.joinToString()})"
        // O LiteRT procura estas bibliotecas por diretório; dentro do APK ele não as encontra.
        vendor.libraries.keys.any { !libraries.extracted(it) } -> "Runtime: bibliotecas não extraídas; o aplicativo precisa de useLegacyPackaging"
        else -> null
    }
    val issues = listOfNotNull(hardwareIssue, runtimeIssue)
    return if (issues.isEmpty()) Availability(true, "Processador ${vendor.label} e runtime oficial presentes; o uso da NPU só é declarado após a execução", LITERT_VERSION)
    else Availability(false, issues.joinToString(". "))
}

private fun npuBackend(context: Context, vendor: NpuVendor, engine: PocoEngine): InferenceBackend {
    val hardware = { NpuHardware(Build.VERSION.SDK_INT, vendor.checker.isDeviceSupported(), engine.snapshot.value?.hardware?.soc?.vendor?.value) }
    return CompiledBackend(
        vendor.backend, "litert-npu-${vendor.name.lowercase()}", NeuralCrashSentinel(context),
        { npuAvailability(vendor, hardware(), NativeLibraries.App) },
    ) { bytes ->
        LiteRtHandle.open(context, bytes, strictOptions(Accelerator.NPU)) {
            Environment.create(context, BuiltinNpuAcceleratorProvider(context, vendor.checker))
        }
    }
}
