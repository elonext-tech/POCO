package com.elonext.poco.engine

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.core.SnapshotCodec
import com.elonext.poco.core.SnapshotOrigin
import com.elonext.poco.core.contracts.ErrorCode
import com.elonext.poco.core.contracts.FactState
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.Homologation
import com.elonext.poco.core.contracts.NeuralStatus
import com.elonext.poco.core.contracts.Outcome
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.diagnostics.DiagnosticEngine
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.system.EnginePermission
import com.elonext.poco.core.system.PermissionStatus
import com.elonext.poco.core.validation.CheckResult
import com.elonext.poco.engine.nativelayer.NativeBridge
import com.elonext.poco.engine.platform.GraphicsProvider
import com.elonext.poco.engine.platform.SystemMonitor
import com.elonext.poco.core.contracts.CrashSentinel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Executa no Android real ou emulado. O ambiente é registrado pelo relatório; emulador não é POCO. */
@RunWith(AndroidJUnit4::class)
class EngineDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun cleanState() {
        context.noBackupFilesDir.listFiles()?.filter { it.name.startsWith("poco-") }?.forEach { it.delete() }
    }

    @Test fun nativeLibraryLoadsAndAgreesWithReference() {
        assertTrue("biblioteca nativa", NativeBridge.available)
        val sizes = listOf(0, 1, 7, 15, 16, 17, 31, 32, 33, 64, 255, 4096)
        for (n in sizes) {
            val a = ByteArray(n) { (it * 31 - 128).toByte() }
            val b = ByteArray(n) { (-128 + it % 5).toByte() }
            assertEquals("n=$n", a.indices.sumOf { a[it] * b[it] }, NativeBridge.nDotI8(a, b))
        }
    }

    @Test fun nativeRejectsDifferentLengths() {
        val failure = runCatching { NativeBridge.nDotI8(ByteArray(3), ByteArray(4)) }.exceptionOrNull()
        assertTrue("$failure", failure is IllegalArgumentException)
    }

    @Test fun basicInitializationIsConsistentAndAsksNothing() = runBlocking {
        val s = PocoEngineFactory.create(context).initialize()
        assertEquals(Build.VERSION.SDK_INT, s.android.apiLevel)
        assertTrue(s.catalogVersion, s.catalogVersion != "none")
        assertNotNull(s.hardware.memory.physicalBytes.value)
        assertNotNull(s.hardware.abi.selected.value)
        assertFalse(s.diagnosed)
        assertEquals(emptyList<Any>(), s.degradations)
        val sensitive = listOf(EnginePermission.CAMERA, EnginePermission.MICROPHONE, EnginePermission.CONTACTS, EnginePermission.LOCATION, EnginePermission.SMS)
        sensitive.forEach { assertEquals(PermissionStatus.NOT_DECLARED, s.permissions.entries[it]) }
        assertTrue(s.hardware.peripherals.isNotEmpty())
        if (s.device.catalogId == null) assertEquals(Homologation.NOT_HOMOLOGATED, s.device.homologation)
    }

    @Test fun secondStartUsesCacheAndSnapshotRoundTrips() = runBlocking {
        val first = PocoEngineFactory.create(context).initialize()
        assertEquals(SnapshotOrigin.FRESH, first.origin)
        assertEquals(first, SnapshotCodec.decode(SnapshotCodec.encode(first)))
        assertEquals(SnapshotOrigin.CACHE, PocoEngineFactory.create(context).initialize().origin)
    }

    @Test fun corruptedCacheIsDiscarded() = runBlocking {
        File(context.noBackupFilesDir, "poco-profile.json").writeText("{\"schemaVersion\":1,")
        assertEquals(SnapshotOrigin.FRESH, PocoEngineFactory.create(context).initialize().origin)
    }

    @Test fun diagnosisRequiresAuthorization() = runBlocking {
        val r = PocoEngineFactory.create(context).diagnose(userAuthorized = false)
        assertEquals(ErrorCode.PERMISSION_DENIED, (r as Outcome.Failed).error.code)
    }

    @Test fun fullDiagnosisVerifiesOnlyWhatRan() = runBlocking {
        val engine = PocoEngineFactory.create(context)
        val s = requireNotNull(engine.diagnose(userAuthorized = true).valueOrNull())
        assertTrue(s.diagnosed)
        val gles = s.hardware.gpu.openGlEs
        assertTrue("$gles", gles.stage == GraphicsStage.OPERATION_VERIFIED || gles.stage == GraphicsStage.DRIVER_FAILURE)
        if (s.hardware.neural.status == NeuralStatus.VERIFIED) {
            assertTrue(s.hardware.neural.backends.any { it.verifiedOperations.isNotEmpty() })
        }
        assertEquals(FactState.VERIFIED, s.capabilities.state("runtime.cpu-optimized.dot-i8"))
        val a = ByteArray(100) { it.toByte() }
        val run = requireNotNull(engine.dotI8(a, a).valueOrNull())
        assertEquals(a.sumOf { it * it }, run.value)
        assertTrue(run.backend == Backend.CPU_OPTIMIZED || run.backend == Backend.CPU_BASIC)
        val validation = requireNotNull(engine.validate())
        assertEquals("${validation.failures}", emptyList<Any>(), validation.failures)
        assertTrue(validation.components.any { it.result == CheckResult.PASS })
        val json = DiagnosticEngine.report(s).toJson()
        assertFalse(json.contains(Build.FINGERPRINT))
        assertNotNull(Json.parseToJsonElement(json).jsonObject["findings"])
        File(context.filesDir, "poco-report.json").writeText(json)
        android.util.Log.i("PocoEngineTest", DiagnosticEngine.report(s).toText())
        Unit
    }

    /** Vazamento de contexto ou superfície EGL esgotaria o driver bem antes de 40 ciclos. */
    @Test fun gpuDiagnosisReleasesResources() {
        val provider = GraphicsProvider(context, CrashSentinel.None)
        val first = provider.diagnose()
        val fd = { File("/proc/self/fd").list()?.size ?: 0 }
        repeat(5) { provider.diagnose() }
        val before = fd()
        repeat(35) { assertEquals(first.openGlEs.stage, provider.diagnose().openGlEs.stage) }
        assertTrue("descritores: $before -> ${fd()}", fd() <= before + 5)
    }

    @Test fun systemMonitorEmitsAndStops() = runBlocking {
        val monitor = SystemMonitor(context)
        val state: SystemState = withTimeout(10_000) { monitor.states().first() }
        assertNotNull(state.batteryPercent)
        assertNotNull(state.availableMemoryBytes)
        // Coletas repetidas falhariam por excesso de receptores se o encerramento não funcionasse.
        repeat(50) { withTimeout(10_000) { monitor.states().take(1).toList() } }
    }

    @Test fun concurrentInitializationIsSafe() = runBlocking {
        val engine = PocoEngineFactory.create(context)
        val all = List(8) { async { engine.initialize() } }.map { it.await() }
        assertEquals(1, all.map { it.cacheKey }.distinct().size)
        assertEquals(1, all.map { it.hardware.soc }.distinct().size)
    }
}
