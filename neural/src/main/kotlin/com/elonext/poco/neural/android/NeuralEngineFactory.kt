package com.elonext.poco.neural.android

import android.content.Context
import android.os.Build
import com.elonext.poco.core.PocoEngine
import com.elonext.poco.neural.NeuralConfig
import com.elonext.poco.neural.NeuralEngine
import com.elonext.poco.neural.NeuralInfo
import com.elonext.poco.neural.NeuralPlatform
import com.elonext.poco.neural.backend.Calibration
import com.elonext.poco.neural.backend.CalibrationStore
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.reference.ReferenceCpuBackend
import com.elonext.poco.neural.store.BundledModelRepository
import com.elonext.poco.neural.store.LayeredModelRepository
import com.elonext.poco.neural.store.ModelRepository
import com.elonext.poco.neural.store.SecureModelStore
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.security.PublicKey

/** Monta o Neural Engine sobre um POCO Engine já criado. Nada é carregado antes da primeira inferência. */
public object NeuralEngineFactory {
    /** Sem o módulo opcional correspondente, GPU e NPU apenas informam a ausência. */
    public fun backends(context: Context, engine: PocoEngine): List<InferenceBackend> = listOf(
        LiteRtCpuBackend(), LiteRtGpuBackend(context), QualcommBackend(context, engine), MediaTekBackend(context, engine),
        ReferenceCpuBackend(NativeDotKernel.select(context, engine).kernel),
    )

    public fun create(
        context: Context,
        engine: PocoEngine,
        models: ModelRepository,
        config: NeuralConfig = NeuralConfig(),
        backends: List<InferenceBackend> = backends(context, engine),
    ): NeuralEngine = NeuralEngine(
        NeuralPlatform.of(engine), models, backends, config, environment(), FileCalibrationStore(File(context.noBackupFilesDir, "poco-neural-calibration.json")),
    )

    /** Modelos de `assets/<folder>`; vazio, a raiz dos assets. */
    public fun assets(context: Context, folder: String = "models"): ModelRepository {
        val assets = context.applicationContext.assets
        return BundledModelRepository { name -> assets.open(if (folder.isEmpty()) name else "$folder/$name") }
    }

    /** Modelos instalados fora do APK, em diretório privado e com catálogo assinado; [embedded] continua valendo. */
    public fun installable(context: Context, catalogKey: PublicKey, embedded: ModelRepository? = null): Pair<SecureModelStore, ModelRepository> {
        val store = SecureModelStore(File(context.noBackupFilesDir, "poco-neural-models"), catalogKey)
        return store to LayeredModelRepository(listOfNotNull(embedded, store))
    }

    /** Uma atualização do sistema, do runtime ou do engine invalida as medições anteriores. */
    private fun environment() = "${Build.VERSION.SDK_INT}/${Build.VERSION.INCREMENTAL}/$LITERT_VERSION/${NeuralInfo.VERSION}"
}

/** Um arquivo ilegível vale como ausência de medição: o engine volta a calibrar. */
internal class FileCalibrationStore(private val file: File) : CalibrationStore {
    override fun load(): List<Calibration> = try {
        if (file.length() in 1..MAX_BYTES) JSON.decodeFromString(LIST, file.readText()) else emptyList()
    } catch (_: IOException) {
        emptyList()
    } catch (_: SerializationException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    @Synchronized
    override fun save(calibrations: List<Calibration>) {
        val temporary = File(file.path + ".tmp")
        try {
            temporary.writeText(JSON.encodeToString(LIST, calibrations))
            if (!temporary.renameTo(file)) temporary.delete()
        } catch (_: IOException) {
            // Sem espaço, só se perde a persistência; a medição continua válida neste processo.
            temporary.delete()
        }
    }

    private companion object {
        const val MAX_BYTES = 1_000_000L
        val LIST = ListSerializer(Calibration.serializer())
        val JSON = Json { ignoreUnknownKeys = true }
    }
}
