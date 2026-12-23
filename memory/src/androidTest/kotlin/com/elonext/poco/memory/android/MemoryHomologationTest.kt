package com.elonext.poco.memory.android

import android.os.Build
import android.os.Bundle
import android.os.SharedMemory
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.memory.MemoryController
import com.elonext.poco.memory.benchmark.MemoryBenchmark
import com.elonext.poco.memory.benchmark.MemoryCostReport
import com.elonext.poco.memory.benchmark.ModelCycleReport
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.TaskClass
import com.elonext.poco.memory.resource.NativeResources
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

internal data class CycleReport(val cycles: Int, val bytesEach: Long, val rssBeforeKb: Long, val rssPeakKb: Long, val rssGrowthKb: Long, val rssLowestKb: Long, val rssAfterKb: Long, val leaks: Int, val heldBytes: Long) {
    fun json() = """{"cycles":$cycles,"bytesEach":$bytesEach,"rssBeforeKb":$rssBeforeKb,"rssPeakKb":$rssPeakKb,"rssGrowthKb":$rssGrowthKb,"rssLowestKb":$rssLowestKb,"rssAfterKb":$rssAfterKb,"leaks":$leaks,"heldBytes":$heldBytes}"""
}

/**
 * Smart RAM completo sobre o Android real, com memória nativa de verdade. Sem argumentos dura poucos segundos; o roteiro
 * `tools/homologation/memory_physical.py` pede mais ciclos e guarda o resultado.
 */
class MemoryHomologationTest {
    private val arguments: Bundle = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val virtual = Build.HARDWARE.lowercase().let { "ranchu" in it || "goldfish" in it } || Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("arm") != true

    private fun MemoryController.rssKb(): Long = checkNotNull(measure().rssBytes) / 1024

    @Test
    fun custoDoSmartRamMedidoNoAparelho() {
        val environment = if (virtual) MeasurementEnvironment.EMULATOR else MeasurementEnvironment.PHYSICAL_DEVICE
        SmartRamFactory.create(context).use { ram ->
            ram.start()
            val report = MemoryBenchmark(ram, MemoryClock, environment) { ram.measure().rssBytes?.div(1024) }.run(2_000)
            emit("COST", Json.encodeToString(MemoryCostReport.serializer(), report))
            emit("DIAG", ram.diagnostics.export().replace("\n", ""))
            assertEquals(environment, report.environment)
            assertEquals(0L, ram.allocations.heldBytes)
        }
    }

    @Test
    fun ciclosDeMemoriaNativaDevolvemTudo(): Unit = runBlocking {
        val cycles = arguments.getString("cycles")?.toInt() ?: 10
        SmartRamFactory.create(context, com.elonext.poco.memory.MemoryConfig(processSampleGapMs = 0)).use { ram ->
            ram.start()
            // Em aparelho apertado o teto é menor; o teste usa o que o orçamento permite.
            val bytes = (ram.limits().budgetBytes / 2).coerceAtMost(32L shl 20)
            assertTrue("orçamento de $bytes bytes no nível ${ram.state.value.level}", bytes >= 1L shl 20)
            val task = if (TaskClass.CONVERSATION in ram.limits().tasks) TaskClass.CONVERSATION else TaskClass.VOICE
            NativeResources(ram.broker, clock = MemoryClock).use { native ->
                // Leitura logo antes e logo depois de ocupar o bloco: a sobra de testes anteriores pode ser devolvida pelo Android a qualquer momento.
                suspend fun cycle(): Pair<Long, Long> {
                    val handle = native.open("ciclo", bytes, task, { SharedMemory.create("ciclo", bytes.toInt()).let { it to it.mapReadWrite() } }) { (memory, map) -> SharedMemory.unmap(map); memory.close() }
                    return handle.use { (_, map) -> val empty = ram.rssKb(); touch(map); empty to ram.rssKb() }.also { handle.close() }
                }
                cycle() // aquece classes e bibliotecas
                val before = ram.rssKb()
                var peak = 0L
                var growth = 0L
                var lowest = before
                repeat(cycles) {
                    val (empty, full) = cycle()
                    peak = maxOf(peak, full)
                    growth = maxOf(growth, full - empty)
                    lowest = minOf(lowest, ram.rssKb())
                }
                val report = CycleReport(cycles, bytes, before, peak, growth, lowest, ram.rssKb(), native.leaks().size, ram.allocations.heldBytes)
                emit("CYCLE", report.json())
                assertTrue("$report", report.rssGrowthKb >= bytes / 1024 / 2)
                assertTrue("$report", report.rssAfterKb < report.rssLowestKb + bytes / 1024 / 2)
                assertEquals(0, report.leaks)
                assertEquals(0L, report.heldBytes)

                val timed = MemoryBenchmark(ram, MemoryClock, if (virtual) MeasurementEnvironment.EMULATOR else MeasurementEnvironment.PHYSICAL_DEVICE).model(
                    minOf(cycles, 20), 3,
                    { native.open("modelo", bytes, task, { SharedMemory.create("modelo", bytes.toInt()).let { it to it.mapReadWrite() } }) { (memory, map) -> SharedMemory.unmap(map); memory.close() } },
                    { handle -> handle.use { (_, map) -> touch(map) } }, { it.close() },
                )
                emit("MODEL", Json.encodeToString(ModelCycleReport.serializer(), timed))
                assertTrue("$timed", checkNotNull(timed.peak.pssKb) > 0 && checkNotNull(timed.peak.javaUsedKb) > 0 && checkNotNull(timed.peak.nativeKb) > 0)
                assertTrue("$timed", checkNotNull(timed.afterLast.rssKb) < checkNotNull(timed.afterFirst.rssKb) + bytes / 1024 / 2)
                assertEquals(0L, timed.heldBytesAfter)
            }
        }
    }

    @Test
    fun nivelRealECicloDeVida() {
        val ram = SmartRamFactory.create(context)
        ram.start()
        val state = ram.state.value
        assertTrue("$state", state.running && state.sample != null)
        assertTrue(state.limits.budgetBytes <= checkNotNull(state.sample?.physicalBytes) / 5)
        val command = ram.broker.tryReserve(MemoryRequest("comando", 64 * 1024, TaskClass.LOCAL_COMMAND, MemoryKind.TENSOR))
        assertTrue(command is MemoryGrant.Lease)
        ram.stop()
        assertTrue(ram.state.value.level.severity >= MemoryLevel.UNKNOWN.severity)
        ram.close()
        // Outra instância faz o papel do processo reiniciado: só recebe sugestão, nada é carregado.
        SmartRamFactory.create(context).use { next ->
            val restored = checkNotNull(next.start())
            assertEquals(true, restored.cleanStop)
            assertEquals(0L, next.allocations.heldBytes)
        }
    }

    private fun touch(map: ByteBuffer) { var i = 0; while (i < map.capacity()) { map.put(i, 1); i += 4096 } }

    /** Em linhas curtas: o logcat corta mensagens longas. */
    private fun emit(kind: String, json: String) = json.chunked(3_000).forEachIndexed { i, part -> Log.i("PocoMemory", "$kind $i $part") }
}
