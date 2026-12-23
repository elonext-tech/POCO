package com.elonext.poco.engine

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import com.elonext.poco.core.EngineProviders
import com.elonext.poco.core.EngineSnapshot
import com.elonext.poco.core.PocoEngine
import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.catalog.CatalogUpdateVerifier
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
import com.elonext.poco.engine.platform.FileCatalogUpdateStore
import com.elonext.poco.engine.platform.FileCrashSentinel
import com.elonext.poco.engine.platform.FileProfileStore
import com.elonext.poco.engine.platform.GraphicsProvider
import com.elonext.poco.engine.platform.SystemMonitor
import java.security.PublicKey

/** Ponto de entrada do AAR. Mantenha uma única instância por processo. */
public object PocoEngineFactory {
    /** @param catalogKey chave pública que autentica atualizações do catálogo; sem ela só o catálogo embutido é usado. */
    public fun create(context: Context, catalogKey: PublicKey? = null): PocoEngine =
        PocoEngine(providers(context), catalogVerifier = catalogKey?.let(::CatalogUpdateVerifier))

    /** Providers padrão do Android; use para substituir apenas um deles em testes ou integrações. */
    public fun providers(context: Context): EngineProviders {
        val app = context.applicationContext
        val directory = app.noBackupFilesDir
        val sentinel = FileCrashSentinel(directory, Build.VERSION.INCREMENTAL.orEmpty()) { pid, since -> harmlessExit(app, pid, since) }
        return EngineProviders(
            device = AndroidDeviceProvider({ hostRevision(app) }),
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
            catalogUpdates = FileCatalogUpdateStore(directory),
        )
    }

    /** API 30+: só o encerramento do próprio processo [pid], por motivo alheio ao teste, libera nova tentativa. Sem informação, o bloqueio permanece. */
    internal fun harmlessExit(context: Context, pid: Int, sinceMs: Long): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val exits = try {
            context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, pid, 0)
        } catch (_: RuntimeException) {
            return false
        }
        // O número do processo pode ser reutilizado; a data do arquivo pode ter resolução de segundos.
        val own = exits.filter { it.pid == pid && it.timestamp >= sinceMs - 1_000 }.minByOrNull { it.timestamp } ?: return false
        return own.reason in HARMLESS_EXITS
    }

    private val HARMLESS_EXITS = setOf(
        ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED, ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_PERMISSION_CHANGE, ApplicationExitInfo.REASON_DEPENDENCY_DIED,
    )

    /** Data de instalação do pacote e largura do processo: ambas mudam o que o engine enxerga. */
    private fun hostRevision(context: Context): String =
        "${context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime}/${if (Process.is64Bit()) 64 else 32}"

    /** Contexto de medição; um emulador nunca é descrito como aparelho físico, nem outro aparelho como POCO. */
    public fun measurementContext(snapshot: EngineSnapshot, conditions: Map<String, String> = emptyMap()): MeasurementContext {
        val emulator = listOf(Build.HARDWARE, Build.PRODUCT, Build.FINGERPRINT).any { value ->
            EMULATOR_MARKERS.any { value.orEmpty().contains(it, ignoreCase = true) }
        }
        return MeasurementContext(
            environment = if (emulator) MeasurementEnvironment.EMULATOR else MeasurementEnvironment.PHYSICAL_DEVICE,
            deviceModel = Build.MODEL.orEmpty(), systemBuild = Build.VERSION.INCREMENTAL.orEmpty(),
            engineVersion = com.elonext.poco.core.EngineInfo.VERSION, isPoco = snapshot.device.isPoco == true, conditions = conditions,
        )
    }

    private val EMULATOR_MARKERS = listOf("ranchu", "goldfish", "generic", "sdk_gphone", "robolectric", "emulator")
}
