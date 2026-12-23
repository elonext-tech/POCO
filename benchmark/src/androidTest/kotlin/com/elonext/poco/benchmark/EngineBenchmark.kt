package com.elonext.poco.benchmark

import androidx.benchmark.junit4.BenchmarkRule
import androidx.benchmark.junit4.measureRepeated
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.engine.PocoEngineFactory
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Só vale como desempenho de POCO quando executado em um POCO físico. */
@RunWith(AndroidJUnit4::class)
class EngineBenchmark {
    @get:Rule val rule = BenchmarkRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun freshDetection() {
        val engine = PocoEngineFactory.create(context)
        rule.measureRepeated { runBlocking { engine.initialize(forceRefresh = true) } }
    }

    @Test fun cachedProfile() {
        val engine = PocoEngineFactory.create(context)
        runBlocking { engine.initialize() }
        rule.measureRepeated { runBlocking { engine.initialize() } }
    }

    @Test fun dotProductPerRuntime() {
        val a = ByteArray(4096) { it.toByte() }
        val fastest = PocoEngineFactory.providers(context).runtimes.last()
        rule.measureRepeated { fastest.dotI8(a, a) }
    }
}
