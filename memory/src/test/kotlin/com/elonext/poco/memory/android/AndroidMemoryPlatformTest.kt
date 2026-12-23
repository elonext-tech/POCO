package com.elonext.poco.memory.android

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Build
import android.os.Debug
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elonext.poco.memory.contracts.ExitCause
import com.elonext.poco.memory.contracts.MemorySignal
import com.elonext.poco.memory.contracts.SampleDepth
import com.elonext.poco.memory.contracts.Support
import com.elonext.poco.memory.contracts.TrimKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.io.FileNotFoundException

@RunWith(AndroidJUnit4::class)
@Config(sdk = [27, 29, 30, 34, 36])
class AndroidMemoryPlatformTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    private class FakeCalls : MemoryCalls {
        var error: Exception? = null
        var lifecycleError: RuntimeException? = null
        var info = ActivityManager.MemoryInfo().apply { totalMem = 8000; availMem = 3000; threshold = 500; lowMemory = false }
        val files = mutableMapOf(
            "meminfo" to "MemTotal:        7812 kB\nSwapTotal:       4096 kB\nSwapFree:        1024 kB\n",
            "self/smaps_rollup" to "5583-7ffd ---p 00000000 00:00 0   [rollup]\nRss:    300 kB\nPss:    200 kB\nPss_Anon:  90 kB\nShared_Clean:   40 kB\nShared_Dirty:   10 kB\n",
            "self/status" to "Name:\tx\nVmHWM:\t     999 kB\nVmRSS:\t     310 kB\n",
        )
        val read = mutableListOf<String>()
        val debug = Debug.MemoryInfo().apply { nativePss = 150; nativeSharedDirty = 30 }
        var visible = false
        var debugReads = 0
        val components = mutableListOf<ComponentCallbacks2>()
        val lifecycles = mutableListOf<Application.ActivityLifecycleCallbacks>()
        var reports = true

        private fun <T> answer(block: () -> T): T { error?.let { throw it }; return block() }
        override fun memoryInfo(manager: ActivityManager) = answer { info }
        override fun lowRamDevice(manager: ActivityManager) = answer { false }
        override fun memoryClassMb(manager: ActivityManager) = answer { 256 }
        override fun nativeAllocated() = answer { 77L }
        override fun debugMemory() = answer { debugReads++; debug }
        override fun proc(path: String) = answer { read += path; files[path] ?: throw FileNotFoundException(path) }
        override fun visible() = answer { visible }
        override fun register(context: Context, callbacks: ComponentCallbacks2) = answer { components += callbacks }
        override fun unregister(context: Context, callbacks: ComponentCallbacks2) { components -= callbacks }
        override fun watchScreens(application: Application, callbacks: Application.ActivityLifecycleCallbacks) = answer {
            lifecycleError?.let { throw it }
            lifecycles += callbacks
        }
        override fun unwatchScreens(application: Application, callbacks: Application.ActivityLifecycleCallbacks) { lifecycles -= callbacks }
        override fun exits(manager: ActivityManager): List<ApplicationExitInfo> {
            if (Build.VERSION.SDK_INT < 30) throw AssertionError("API 30 chamada na ${Build.VERSION.SDK_INT}")
            return answer { emptyList() }
        }
        override fun reportsLowMemoryKill(): Boolean {
            if (Build.VERSION.SDK_INT < 30) throw AssertionError("API 30 chamada na ${Build.VERSION.SDK_INT}")
            return answer { reports }
        }
    }

    private val calls = FakeCalls()
    private val platform = AndroidMemoryPlatform(context, MemoryClock, calls)
    private val seen = mutableListOf<MemorySignal>()

    // --- leitura ---

    @Test fun eachFieldHasItsOwnSource() {
        val s = platform.sample(SampleDepth.PROCESS)
        assertEquals(listOf<Long?>(8000, 3000, 500), listOf(s.physicalBytes, s.availableBytes, s.thresholdBytes))
        assertEquals(false, s.lowMemory)
        assertEquals(listOf<Long?>(4096 * 1024L, 1024 * 1024L), listOf(s.swapTotalBytes, s.swapFreeBytes))
        assertEquals(77L, s.nativeAllocatedBytes)
        assertEquals(listOf<Long?>(200 * 1024L, 300 * 1024L, 50 * 1024L), listOf(s.pssBytes, s.rssBytes, s.sharedBytes))
        assertTrue(s.javaUsedBytes!! > 0)
        assertEquals("o smaps bastou", 0, calls.debugReads)
        assertEquals(256, platform.memoryClassMb)
        val c = platform.capabilities()
        assertEquals(List(3) { Support.SUPPORTED }, listOf(c.systemMemory, c.processMemory, c.swap))
        assertEquals(Build.VERSION.SDK_INT, c.sdk)
    }

    @Test fun quickReadingNeverTouchesProcessMemory() {
        val s = platform.sample(SampleDepth.QUICK)
        assertEquals(listOf(null, null, null), listOf(s.pssBytes, s.rssBytes, s.sharedBytes))
        assertEquals(listOf("meminfo"), calls.read)
        assertEquals(0, calls.debugReads)
        assertEquals(Support.UNPROVEN, platform.capabilities().processMemory)
    }

    @Test fun oldKernelFallsBackPerValue() {
        calls.files -= "self/smaps_rollup"
        val s = platform.sample(SampleDepth.PROCESS)
        assertEquals(listOf<Long?>(150 * 1024L, 310 * 1024L, 30 * 1024L), listOf(s.pssBytes, s.rssBytes, s.sharedBytes))
    }

    @Test fun everyFailureLeavesTheFieldAbsent() {
        calls.error = SecurityException("recusado")
        val s = platform.sample(SampleDepth.PROCESS)
        val absent = listOf(
            s.physicalBytes, s.availableBytes, s.thresholdBytes, s.lowMemory, s.lowRamDevice, s.swapTotalBytes, s.swapFreeBytes,
            s.nativeAllocatedBytes, s.pssBytes, s.rssBytes, s.sharedBytes, platform.memoryClassMb,
        )
        assertTrue("$absent", absent.all { it == null })
        assertNull(platform.listen {})
        assertTrue(platform.exits().isEmpty())
        val c = platform.capabilities()
        assertEquals(List(4) { Support.FAILED }, listOf(c.systemMemory, c.processMemory, c.swap, c.signals))
        assertEquals(if (Build.VERSION.SDK_INT >= 30) Support.FAILED else Support.UNSUPPORTED, c.exitReasons)
    }

    @Test fun zeroMeansNotInformedExceptForSwap() {
        calls.info = ActivityManager.MemoryInfo()
        calls.files["meminfo"] = "SwapTotal:  0 kB\nSwapFree:  0 kB\n"
        val s = platform.sample(SampleDepth.QUICK)
        assertEquals(listOf(null, null, null, null), listOf(s.physicalBytes, s.availableBytes, s.thresholdBytes, s.lowMemory))
        assertEquals("aparelho sem swap", 0L, s.swapTotalBytes)
        assertEquals(Support.FAILED, platform.capabilities().systemMemory)
    }

    @Test fun malformedProcTextIsIgnored() {
        assertEquals(mapOf("Ok" to 2048L), AndroidMemoryPlatform.kilobytes("lixo\nA: kB\nB: -1 kB\nC: 99999999999999999999 kB\nD: 9223372036854775807 kB\nOk:  2 kB\n"))
    }

    @Test fun realCallsNeverThrow() {
        val real = AndroidMemoryPlatform(context)
        real.sample(SampleDepth.PROCESS)
        real.exits()
        assertNotNull(real.listen {})
        real.close()
        assertEquals(Build.VERSION.SDK_INT, real.capabilities().sdk)
    }

    // --- avisos ---

    @Suppress("DEPRECATION")
    @Test fun trimLevelsAreTranslatedOneByOne() {
        val expected = mapOf(
            0 to null,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE to TrimKind.RUNNING_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW to TrimKind.RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL to TrimKind.RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN to TrimKind.UI_HIDDEN,
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND to TrimKind.BACKGROUND,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE to TrimKind.BACKGROUND_PRESSURE,
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE to TrimKind.BACKGROUND_PRESSURE,
        )
        assertEquals(expected, expected.mapValues { AndroidMemoryPlatform.trimKind(it.key) })
    }

    @Suppress("DEPRECATION")
    @Test fun listenerDeliversAndStopsAfterClose() {
        val handle = platform.listen { seen += it }!!
        val callbacks = calls.components.single()
        callbacks.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        callbacks.onLowMemory()
        assertEquals(listOf(MemorySignal.Trim(TrimKind.UI_HIDDEN), MemorySignal.Trim(TrimKind.BACKGROUND_PRESSURE)), seen)
        assertEquals(Support.SUPPORTED, platform.capabilities().signals)
        handle.close()
        handle.close()
        callbacks.onLowMemory()
        assertEquals(2, seen.size)
        assertTrue(calls.components.isEmpty() && calls.lifecycles.isEmpty())
    }

    @Test fun halfRegistrationIsUndone() {
        calls.lifecycleError = IllegalStateException("recusado")
        assertNull(platform.listen { seen += it })
        assertTrue(calls.components.isEmpty())
        assertEquals(Support.FAILED, platform.capabilities().signals)
    }

    @Test fun closingThePlatformRemovesEveryListener() {
        platform.listen {}
        platform.listen {}
        platform.close()
        assertTrue(calls.components.isEmpty() && calls.lifecycles.isEmpty())
        assertNull(platform.listen {})
    }

    @Test fun foregroundFollowsTheScreensWithoutRepeating() {
        platform.listen { seen += it }
        val callbacks = calls.lifecycles.single()
        val a = Robolectric.buildActivity(Activity::class.java).get()
        val b = Robolectric.buildActivity(Activity::class.java).get()
        callbacks.onActivityStarted(a)
        callbacks.onActivityStarted(b)
        callbacks.onActivityStopped(a)
        assertEquals(listOf(MemorySignal.Foreground(true)), seen)
        callbacks.onActivityStopped(b)
        assertEquals(listOf(MemorySignal.Foreground(true), MemorySignal.Foreground(false)), seen)
    }

    @Test fun screenOpenBeforeTheListenerStillReportsLeaving() {
        calls.visible = true
        platform.listen { seen += it }
        calls.lifecycles.single().onActivityStopped(Robolectric.buildActivity(Activity::class.java).get())
        assertEquals(listOf(MemorySignal.Foreground(false)), seen)
    }

    // --- versões e encerramentos ---

    @Test fun limitationsFollowTheAndroidVersion() {
        calls.reports = false
        platform.exits()
        val sdk = Build.VERSION.SDK_INT
        val c = platform.capabilities()
        assertEquals(if (sdk >= 30) Support.SUPPORTED else Support.UNSUPPORTED, c.exitReasons)
        assertEquals(sdk >= 34, AndroidMemoryPlatform.TRIM_REDUCED in c.limitations)
        assertEquals(sdk >= 30, AndroidMemoryPlatform.KILLS_UNREPORTED in c.limitations)
        assertEquals(sdk < 30, "Motivo do encerramento anterior: não existe nesta versão do Android" in c.limitations)
    }

    @Test fun exitCausesAreTranslated() {
        val expected = mapOf(
            ApplicationExitInfo.REASON_LOW_MEMORY to ExitCause.LOW_MEMORY, ApplicationExitInfo.REASON_SIGNALED to ExitCause.SIGNALED,
            ApplicationExitInfo.REASON_CRASH to ExitCause.CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE to ExitCause.NATIVE_CRASH,
            ApplicationExitInfo.REASON_ANR to ExitCause.NOT_RESPONDING, ApplicationExitInfo.REASON_USER_REQUESTED to ExitCause.USER,
            ApplicationExitInfo.REASON_USER_STOPPED to ExitCause.USER, ApplicationExitInfo.REASON_UNKNOWN to ExitCause.OTHER,
        )
        assertEquals(expected, expected.mapValues { AndroidMemoryPlatform.cause(it.key) })
    }

    @Test fun clockAdvancesAndSampleUsesIt() {
        val before = MemoryClock.monotonicNs()
        val at = platform.sample(SampleDepth.QUICK).atNs
        assertTrue(at in before..MemoryClock.monotonicNs())
        assertFalse(MemoryClock.wallMs() < 0)
    }
}
