package com.elonext.poco.memory.android

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.memory.contracts.MemorySignal
import com.elonext.poco.memory.contracts.SampleDepth
import com.elonext.poco.memory.contracts.Support
import com.elonext.poco.memory.contracts.TrimKind
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Confere a coerência das respostas do aparelho, sem supor valores. */
@RunWith(AndroidJUnit4::class)
class MemoryDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val platform = AndroidMemoryPlatform(context)

    @After fun close() = platform.close()

    @Test fun systemReadingMatchesTheActivityManager() {
        val s = platform.sample(SampleDepth.QUICK)
        val info = ActivityManager.MemoryInfo().also(context.getSystemService(ActivityManager::class.java)::getMemoryInfo)
        assertEquals(info.totalMem, s.physicalBytes)
        assertEquals(info.threshold, s.thresholdBytes)
        assertTrue(s.availableBytes!! in 1..info.totalMem)
        assertTrue(s.javaUsedBytes!! in 1..s.javaMaxBytes!!)
        assertTrue(s.nativeAllocatedBytes!! > 0)
        assertNull("PSS só a pedido", s.pssBytes)
        assertEquals(Support.SUPPORTED, platform.capabilities().systemMemory)
        assertTrue(platform.memoryClassMb!! > 0)
    }

    @Test fun processReadingIsReal() {
        val s = platform.sample(SampleDepth.PROCESS)
        assertTrue(s.pssBytes!! > 0)
        assertTrue("RSS inclui as páginas compartilhadas por inteiro", s.rssBytes!! >= s.pssBytes!!)
        assertEquals(Support.SUPPORTED, platform.capabilities().processMemory)
    }

    @Test fun listenerRegistersAndIsRemoved() {
        val application = context.applicationContext as android.app.Application
        val seen = mutableListOf<MemorySignal>()
        val handle = platform.listen { seen += it }
        assertNotNull(handle)
        instrumentation.runOnMainSync { application.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) }
        assertTrue(MemorySignal.Trim(TrimKind.UI_HIDDEN) in seen)
        handle!!.close()
        val before = seen.size
        instrumentation.runOnMainSync { application.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) }
        assertEquals(before, seen.size)
    }

    @Test fun exitHistoryAnswersWhereItExists() {
        platform.exits()
        assertEquals(if (Build.VERSION.SDK_INT >= 30) Support.SUPPORTED else Support.UNSUPPORTED, platform.capabilities().exitReasons)
    }

    @Test fun storeSurvivesANewInstance() {
        val directory = File(context.cacheDir, "memory-device-test").apply { assertTrue("pasta privada indisponível: $this", isDirectory || mkdirs()) }
        try {
            FileStateStore({ directory }).save(byteArrayOf(1, 2, 3))
            val next = FileStateStore({ directory })
            assertArrayEquals(byteArrayOf(1, 2, 3), next.load())
            next.clear()
            assertNull(next.load())
        } finally {
            directory.deleteRecursively()
        }
    }
}
