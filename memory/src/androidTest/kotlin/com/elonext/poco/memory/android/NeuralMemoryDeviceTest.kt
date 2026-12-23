package com.elonext.poco.memory.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.memory.contracts.TaskClass
import com.elonext.poco.memory.model.MappedModelRepository
import com.elonext.poco.memory.tensor.TensorPool
import com.elonext.poco.memory.tensor.TensorResult
import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.Precision
import com.elonext.poco.neural.contracts.Tolerance
import com.elonext.poco.neural.store.ModelRepository
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

/** O que a JVM do computador não prova: buffers, alinhamento e mapeamento no Android real. */
@RunWith(AndroidJUnit4::class)
class NeuralMemoryDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun poolReusesAndNeverLeaksEvenWhenAlignmentIsUnsupported() = SmartRamFactory.create(context).use { ram ->
        ram.start()
        TensorPool({ 1L shl 20 }, ram.broker) { ByteBuffer.allocateDirect(it) }.use { pool ->
            val task = if (TaskClass.CONVERSATION in ram.limits().tasks) TaskClass.CONVERSATION else TaskClass.VOICE
            repeat(50) { (pool.acquire(64 * 1024, ElementType.FLOAT32, task = task) as TensorResult.Ready).lease.close() }
            val before = ram.allocations.heldBytes
            try {
                (pool.acquire(4 * 1024, ElementType.FLOAT32, 64, task) as TensorResult.Ready).lease.close()
            } catch (e: UnsupportedOperationException) {
                assertEquals("recusa não deixa reserva", before, ram.allocations.heldBytes)
            }
        }
        assertEquals(0L, ram.allocations.heldBytes)
    }

    @Test fun modelIsMappedAndVerifiedFromPrivateStorage() {
        val directory = File(context.noBackupFilesDir, "mapped-test").apply { assertTrue("pasta privada indisponível: $this", isDirectory || mkdirs()) }
        try {
            val bytes = ByteArray(256 * 1024) { (it * 31).toByte() }
            File(directory, "m.tflite").writeBytes(bytes)
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val manifest = manifest(bytes.size.toLong(), sha)
            val fallback = object : ModelRepository {
                override fun manifests() = listOf(manifest)
                override fun model(manifest: ModelManifest): ByteBuffer = error("não devia copiar")
                override fun references(manifest: ModelManifest): ByteBuffer = error("não usado")
            }
            val mapped = MappedModelRepository(directory, fallback).model(manifest)
            assertTrue(mapped.isDirect && mapped.isReadOnly)
            assertArrayEquals(bytes, ByteArray(mapped.remaining()).also(mapped::get))
        } finally {
            directory.deleteRecursively()
        }
    }
}

private fun manifest(size: Long, sha256: String) = ModelManifest(
    "m", "1", "t", Precision.FLOAT32, "tflite", "m.tflite", size, sha256, "m.ref", "0".repeat(64), "MIT", "teste", memoryMb = 1, tolerance = Tolerance(0f, 0f, 1f),
)
