package com.elonext.poco.engine

import android.content.Context
import android.os.Build
import com.elonext.poco.core.EngineProviders
import com.elonext.poco.core.PocoEngine
import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.runtime.BasicCpuRuntime
import com.elonext.poco.engine.nativelayer.NativeCpuProvider
import com.elonext.poco.engine.nativelayer.NativeCpuRuntime
import com.elonext.poco.engine.nativelayer.NativeNeuralProvider
import com.elonext.poco.engine.platform.AndroidBackgroundStateProvider
import com.elonext.poco.engine.platform.AndroidDeviceProvider
import com.elonext.poco.engine.platform.AndroidHardwareProvider
import com.elonext.poco.engine.platform.AndroidMemoryProvider
import com.elonext.poco.engine.platform.AndroidPermissionProvider
import com.elonext.poco.engine.platform.AndroidStorageProvider
import com.elonext.poco.engine.platform.ApkAbiProvider
import com.elonext.poco.engine.platform.AssetCatalogSource
import com.elonext.poco.engine.platform.FileCrashSentinel
import com.elonext.poco.engine.platform.FileProfileStore
import com.elonext.poco.engine.platform.GraphicsProvider
import com.elonext.poco.engine.platform.SystemMonitor

/** Ponto de entrada do AAR. Mantenha uma única instância por processo. */
public object PocoEngineFactory {
    public fun create(context: Context): PocoEngine = PocoEngine(providers(context))

    /** Providers padrão do Android; use para substituir apenas um deles em testes ou integrações. */
    public fun providers(context: Context): EngineProviders {
        val app = context.applicationContext
        val directory = app.noBackupFilesDir
        val sentinel = FileCrashSentinel(directory, Build.VERSION.INCREMENTAL.orEmpty())
        return EngineProviders(
            device = AndroidDeviceProvider(),
            cpu = NativeCpuProvider(),
            gpu = GraphicsProvider(app, sentinel),
            neural = NativeNeuralProvider(sentinel),
            memory = AndroidMemoryProvider(app),
            storage = AndroidStorageProvider(app),
            hardware = AndroidHardwareProvider(app),
            packageInfo = ApkAbiProvider(app),
            background = AndroidBackgroundStateProvider(app),
            systemState = SystemMonitor(app),
            permissions = AndroidPermissionProvider(app),
            catalog = AssetCatalogSource(app),
            store = FileProfileStore(directory),
            runtimes = listOf(BasicCpuRuntime, NativeCpuRuntime()),
        )
    }

    /** Contexto de medição; um emulador nunca é descrito como aparelho físico. */
    public fun measurementContext(conditions: Map<String, String> = emptyMap()): MeasurementContext {
        val emulator = listOf(Build.HARDWARE, Build.PRODUCT, Build.FINGERPRINT).any { value ->
            EMULATOR_MARKERS.any { value.orEmpty().contains(it, ignoreCase = true) }
        }
        return MeasurementContext(
            environment = if (emulator) MeasurementEnvironment.EMULATOR else MeasurementEnvironment.PHYSICAL_DEVICE,
            deviceModel = Build.MODEL.orEmpty(), systemBuild = Build.VERSION.INCREMENTAL.orEmpty(),
            engineVersion = com.elonext.poco.core.EngineInfo.VERSION, conditions = conditions,
        )
    }

    private val EMULATOR_MARKERS = listOf("ranchu", "goldfish", "generic", "sdk_gphone", "robolectric", "emulator")
}
