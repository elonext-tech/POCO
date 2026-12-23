package com.elonext.poco.engine

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.elonext.poco.core.EngineProviders
import com.elonext.poco.core.PocoEngine
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.FactState
import com.elonext.poco.core.contracts.MemoryPressure
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.system.EnginePermission
import com.elonext.poco.core.system.PermissionStatus
import com.elonext.poco.engine.nativelayer.NativeBridge
import com.elonext.poco.engine.nativelayer.NativeCpuProvider
import com.elonext.poco.engine.platform.AndroidDeviceProvider
import com.elonext.poco.engine.platform.AndroidHardwareProvider
import com.elonext.poco.engine.platform.AndroidMemoryProvider
import com.elonext.poco.engine.platform.AndroidPermissionProvider
import com.elonext.poco.engine.platform.AndroidStorageProvider
import com.elonext.poco.core.catalog.SignedCatalogUpdate
import com.elonext.poco.core.contracts.NeuralKind
import com.elonext.poco.engine.nativelayer.parseNnapiDevice
import com.elonext.poco.engine.platform.FileCatalogUpdateStore
import com.elonext.poco.engine.platform.FileCrashSentinel
import com.elonext.poco.engine.platform.GraphicsProvider
import com.elonext.poco.engine.platform.ThermalEvents
import com.elonext.poco.engine.platform.FileProfileStore
import com.elonext.poco.engine.platform.SystemMonitor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager
import org.robolectric.shadows.ShadowBuild
import java.io.File
import java.io.IOException

/** Executa a camada Android na versão mínima e em versões atuais, sem biblioteca nativa. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27, 28, 29, 30, 31, 33, 34, 35, 36])
class AndroidProvidersTest {
    @get:Rule val folder = TemporaryFolder()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun engine(change: (EngineProviders) -> EngineProviders = { it }) = PocoEngine(change(PocoEngineFactory.providers(context)))

    @Test fun engineStartsWithoutNativeLibraryOnEveryApi() = runBlocking {
        assertFalse(NativeBridge.available)
        val s = engine().initialize()
        assertEquals(Build.VERSION.SDK_INT, s.android.apiLevel)
        assertTrue(s.android.supported)
        assertTrue(s.degradations.any { it.component == "cpu" })
        assertTrue(s.hardware.cpu.features.values.all { it == FactState.UNKNOWN })
        assertEquals(emptyList<Any>(), com.elonext.poco.core.validation.ValidationEngine.validate(s, engineCatalog()).failures)
    }

    private fun engineCatalog() = com.elonext.poco.core.catalog.CatalogParser
        .load(com.elonext.poco.engine.platform.AssetCatalogSource(context)).valueOrNull()!!

    @Test fun buildFieldsAreReadWithoutPersonalIdentifiers() {
        ShadowBuild.setBrand("POCO"); ShadowBuild.setModel("2511FPC34G"); ShadowBuild.setDevice("klee"); ShadowBuild.setManufacturer("Xiaomi")
        val asked = mutableListOf<String>()
        val b = AndroidDeviceProvider { asked += it; null }.read()
        assertEquals(listOf("POCO", "2511FPC34G", "klee"), listOf(b.brand, b.model, b.device))
        assertTrue(asked.none { p -> listOf("serial", "imei", "mac", "address").any(p::contains) })
        assertEquals(Build.VERSION.SDK_INT >= 31, b.socModel != null)
    }

    @Test fun pocoX8ProIsIdentifiedEndToEnd() = runBlocking {
        ShadowBuild.setBrand("POCO"); ShadowBuild.setModel("2511FPC34G"); ShadowBuild.setDevice("klee"); ShadowBuild.setManufacturer("Xiaomi")
        val s = engine().initialize()
        assertEquals("POCO X8 Pro", s.device.commercialName.value)
    }

    @Test fun permissionsAreOnlyInspected() {
        val provider = AndroidPermissionProvider(context)
        assertEquals(PermissionStatus.GRANTED, provider.status(EnginePermission.NETWORK_STATE).also { shadowOf(context as Application).grantPermissions(Manifest.permission.ACCESS_NETWORK_STATE) }.let { provider.status(EnginePermission.NETWORK_STATE) })
        assertEquals(PermissionStatus.NOT_DECLARED, provider.status(EnginePermission.CAMERA))
        assertNull(shadowOf(context as Application).nextStartedActivity)
    }

    @Test fun revokedNetworkPermissionDoesNotBreakTheEngine() = runBlocking {
        shadowOf(context as Application).denyPermissions(Manifest.permission.ACCESS_NETWORK_STATE)
        val s = engine().initialize()
        assertEquals(PermissionStatus.DENIED, s.permissions.entries[EnginePermission.NETWORK_STATE])
        assertFalse(s.capabilities.usable("permission.network-state"))
    }

    @Test fun memoryPressureFollowsActivityManager() {
        val shadow = shadowOf(context.getSystemService(android.app.ActivityManager::class.java)) as ShadowActivityManager
        shadow.setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { totalMem = 3L shl 30; availMem = 100L shl 20; threshold = 216L shl 20; lowMemory = true })
        shadow.setIsLowRamDevice(true)
        val r = AndroidMemoryProvider(context, folder.newFile().apply { writeText("MemTotal: 3000000 kB\nSwapTotal:  2097148 kB\n") }).read()
        val p = com.elonext.poco.core.profiling.MemoryAnalyzer.analyze(r)
        assertEquals(MemoryPressure.CRITICAL, p.pressure)
        assertEquals(3L shl 30, p.physicalBytes.value)
        assertEquals(2097148L * 1024, p.swapBytes.value)
        assertEquals(true, p.lowRamDevice.value)
    }

    @Test fun blockedProcFileLeavesSwapUnknown() {
        assertNull(AndroidMemoryProvider(context, File(folder.root, "ausente")).read().swapTotalBytes)
    }

    @Test fun storageProbeLeavesNoFileBehind() {
        val r = AndroidStorageProvider(context).read()
        assertEquals(true, r.privateWritable)
        assertFalse(File(context.cacheDir, "poco-write-probe").exists())
    }

    @Test fun unwritableStorageIsReportedNotThrown() {
        // Um diretório no lugar do arquivo de teste faz a escrita falhar mesmo para o superusuário.
        val blocker = File(context.cacheDir, "poco-write-probe").apply { mkdirs(); File(this, "x").createNewFile() }
        assertEquals(false, AndroidStorageProvider(context).read().privateWritable)
        blocker.deleteRecursively()
    }

    @Test fun peripheralsNeverOpenCameraOrMicrophone() {
        val list = AndroidHardwareProvider(context).peripherals()
        assertTrue(list.isNotEmpty())
        assertTrue(list.none { it.state == FactState.VERIFIED })
        assertEquals(list.size, list.map { it.id }.distinct().size)
    }

    @Test fun cpuFallbackDoesNotGuessFeatures() {
        val r = NativeCpuProvider().read()
        assertFalse(r.nativeAvailable)
        assertNull(r.libraryFeatures)
        assertTrue(r.arch != CpuArch.OTHER)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun monitorRegistersOnlyWhileCollectedAndReactsToEvents() = runTest(UnconfinedTestDispatcher()) {
        val app = context as Application
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_NETWORK_STATE)
        val network = shadowOf(context.getSystemService(ConnectivityManager::class.java))
        val receivers = shadowOf(app).registeredReceivers.size
        val callbacks = network.networkCallbacks.size
        val seen = mutableListOf<SystemState>()
        val job = SystemMonitor(context).states().onEach { seen += it }.launchIn(this)
        assertEquals(receivers + 1, shadowOf(app).registeredReceivers.size)
        app.sendBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 12).putExtra(BatteryManager.EXTRA_SCALE, 100).putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_DISCHARGING))
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(12, seen.last().batteryPercent)
        assertEquals(false, seen.last().charging)
        job.cancel()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("receptores", receivers, shadowOf(app).registeredReceivers.size)
        assertEquals("rede", callbacks, network.networkCallbacks.size)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun monitorRemovesThermalConfigurationAndActivityListeners() = runTest(UnconfinedTestDispatcher()) {
        val open = mutableListOf<Any>()
        val app = object : Application() {
            init { attachBaseContext(context) }
            override fun getApplicationContext(): Context = this
            override fun registerComponentCallbacks(callback: android.content.ComponentCallbacks) { open += callback }
            override fun unregisterComponentCallbacks(callback: android.content.ComponentCallbacks) { open -= callback }
            override fun registerActivityLifecycleCallbacks(callback: ActivityLifecycleCallbacks) { open += callback }
            override fun unregisterActivityLifecycleCallbacks(callback: ActivityLifecycleCallbacks) { open -= callback }
        }
        val thermal = object : ThermalEvents {
            override fun add(power: PowerManager, executor: java.util.concurrent.Executor, listener: PowerManager.OnThermalStatusChangedListener) { open += listener }
            override fun remove(power: PowerManager, listener: PowerManager.OnThermalStatusChangedListener) { open -= listener }
        }
        val job = SystemMonitor(app, thermal).states().launchIn(this)
        assertEquals(if (Build.VERSION.SDK_INT >= 29) 3 else 2, open.size)
        job.cancel()
        assertEquals(emptyList<Any>(), open)
    }

    @Test fun onlyRealAcceleratorsCountAsNpu() {
        fun kind(line: String) = parseNnapiDevice(line)?.kind
        assertEquals(NeuralKind.QUALCOMM, kind("qti-dsp|4|1.3|30"))
        assertEquals(NeuralKind.MEDIATEK, kind("mtk-neuron_shim|4|1.3|30"))
        assertEquals(NeuralKind.OTHER, kind("edgetpu|4|1|30"))
        assertEquals(NeuralKind.REFERENCE_CPU, kind("nnapi-reference|2|1|30"))
        for (l in listOf("qti-default|4|1|30", "qti-gpu|4|1|30", "mtk-gpu_shim|3|1|30", "qti-dsp|0|1|30", "qti-dsp|1|1|30", "qti-dsp", "", "|4|1|30")) assertNull(l, parseNnapiDevice(l))
    }

    @Test fun signedUpdateFileRoundTripsAndRejectsTruncation() {
        val store = FileCatalogUpdateStore(folder.root)
        assertNull(store.load())
        store.save(SignedCatalogUpdate(byteArrayOf(9, 8, 7), ByteArray(70) { it.toByte() }))
        val r = store.load()!!
        assertEquals(listOf<Byte>(9, 8, 7), r.payload.toList()); assertEquals(70, r.signature.size)
        File(folder.root, "poco-catalog-update.bin").writeBytes(byteArrayOf(70, 1, 2))
        assertThrows(IOException::class.java) { store.load() }
    }

    @Test fun unwritableMarkerIsNotADriverFailure() {
        val sentinel = object : com.elonext.poco.core.contracts.CrashSentinel {
            override fun crashedBefore(key: String) = false
            override fun <T> guard(key: String, block: () -> T): T = throw IOException("sem espaço")
        }
        val r = GraphicsProvider(context, sentinel).diagnose()
        assertTrue(listOf(r.openGlEs, r.vulkan).none { it.stage == com.elonext.poco.core.contracts.GraphicsStage.DRIVER_FAILURE })
    }

    @Test fun thermalStatusMapsEveryPlatformValue() {
        assertEquals(ThermalState.entries.drop(1), (0..6).map(SystemMonitor::thermal))
        assertEquals(ThermalState.UNKNOWN, SystemMonitor.thermal(99))
        val current = SystemMonitor(context).current().thermal
        if (Build.VERSION.SDK_INT < 29) assertEquals(ThermalState.UNKNOWN, current)
        else assertEquals(SystemMonitor.thermal(context.getSystemService(PowerManager::class.java).currentThermalStatus), current)
    }

    @Test fun sentinelSurvivesCrashAndIsScopedToTheBuild() {
        val sentinel = FileCrashSentinel(folder.root, "build-1")
        assertEquals(7, sentinel.guard("gpu") { 7 })
        assertFalse(sentinel.crashedBefore("gpu"))
        // Exceção tratável não é queda de processo.
        runCatching { sentinel.guard("gpu") { throw IOException() } }
        assertFalse(sentinel.crashedBefore("gpu"))
        // Simula a morte do processo: o marcador criado dentro da operação permanece.
        sentinel.guard("gpu") { folder.root.listFiles()!!.single().copyTo(File(folder.root, "copia")) }
        File(folder.root, "copia").renameTo(File(folder.root, "poco-probe-gpu-" + "build-1".hashCode().toUInt().toString(16)))
        assertTrue(sentinel.crashedBefore("gpu"))
        assertFalse(FileCrashSentinel(folder.root, "build-2").crashedBefore("gpu"))
    }

    @Test fun profileStoreIsAtomicAndClearable() {
        val store = FileProfileStore(folder.root)
        assertNull(store.load())
        store.save("a"); store.save("b")
        assertEquals("b", store.load())
        store.clear()
        assertNull(store.load())
    }
}
