package com.elonext.poco.neural.android

import android.annotation.SuppressLint
import android.content.Context
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.Availability
import com.elonext.poco.neural.contracts.InferenceBackend
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment

/**
 * GPU pelo CompiledModel, em FP32 e sem volta automática para a CPU: quem decide a alternativa é o Neural Engine.
 * Exige que o aplicativo declare `com.google.ai.edge.litert:litert-gpu`, na mesma versão do runtime.
 */
public class LiteRtGpuBackend private constructor(delegate: InferenceBackend) : InferenceBackend by delegate {
    public constructor(context: Context) : this(create(context.applicationContext))

    private companion object {
        fun create(context: Context) = CompiledBackend(
            Backend.GPU, "litert-gpu", NeuralCrashSentinel(context), { gpuAvailability(NativeLibraries.App) },
        ) { bytes ->
            LiteRtHandle.open(context, bytes, options()) { Environment.create(context) }
        }

        fun options() = strictOptions(Accelerator.GPU).apply {
            gpuOptions = CompiledModel.GpuOptions(precision = CompiledModel.GpuOptions.Precision.FP32)
        }
    }
}

/** Público no artefato, mas marcado como interno do Google; sem ele a CPU entraria sem aviso. */
@SuppressLint("VisibleForTests", "RestrictedApi")
internal fun strictOptions(accelerator: Accelerator): CompiledModel.Options = CompiledModel.Options(accelerator).disableAutoFallbackToCpu()

internal fun gpuAvailability(libraries: NativeLibraries): Availability = when {
    libraries.path(LITERT_JNI) == null || libraries.path(LITERT_RUNTIME) == null -> Availability(false, "Runtime LiteRT ausente do pacote para esta ABI")
    libraries.path("LiteRtClGlAccelerator") == null -> Availability(false, "Módulo opcional litert-gpu ausente do pacote")
    else -> Availability(true, "Runtime de GPU presente; o driver só é conhecido ao abrir um modelo", LITERT_VERSION)
}
