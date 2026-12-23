package com.elonext.poco.neural.android

import com.elonext.poco.neural.backend.Calibration
import com.elonext.poco.neural.precision.PrecisionReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileCalibrationStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `arquivo ausente, corrompido ou enorme vale como sem medicao`() {
        val file = File(folder.root, "c.json"); val store = FileCalibrationStore(file)
        assertTrue(store.load().isEmpty())
        for (text in listOf("", "{", "[1]", "[{\"engine\":3}]", "x".repeat(1_000_001))) { file.writeText(text); assertTrue(store.load().isEmpty()) }
    }

    @Test fun `diretorio sem escrita nao derruba o engine`() {
        FileCalibrationStore(File(folder.root, "nao/existe/c.json")).save(emptyList())
    }

    @Test fun `grava, substitui e le de volta`() {
        val file = File(folder.root, "c.json"); val store = FileCalibrationStore(file)
        val one = Calibration("e", "m", "a".repeat(64), "teste", PrecisionReport(1, 0f, 0f, 1f, finite = true, accepted = true, "ok"), 5)
        store.save(listOf(one)); store.save(listOf(one, one.copy(modelId = "n")))
        assertEquals(listOf("m", "n"), FileCalibrationStore(file).load().map { it.modelId })
        assertEquals(one, store.load()[0]); assertEquals(listOf("c.json"), folder.root.list()!!.toList())
    }
}
