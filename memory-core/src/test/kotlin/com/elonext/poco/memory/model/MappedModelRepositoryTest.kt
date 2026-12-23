package com.elonext.poco.memory.model

import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.Precision
import com.elonext.poco.neural.contracts.Tolerance
import com.elonext.poco.neural.store.ModelRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.file.Files
import java.security.MessageDigest

class MappedModelRepositoryTest {
    @get:Rule val folder = TemporaryFolder()
    private val content = ByteArray(100_000) { (it * 31).toByte() }
    private val copy: ByteBuffer = ByteBuffer.allocateDirect(1)
    private var copies = 0

    private val fallback = object : ModelRepository {
        override fun manifests() = listOf(manifest())
        override fun model(manifest: ModelManifest): ByteBuffer { copies++; return copy }
        override fun references(manifest: ModelManifest): ByteBuffer = copy
    }

    private fun manifest(file: String = "m.tflite", size: Long = content.size.toLong()) = ModelManifest(
        "m", "1", "t", Precision.FLOAT32, "tflite", file, size,
        MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }, "m.ref", "0".repeat(64), "MIT", "teste",
        memoryMb = 1, tolerance = Tolerance(0f, 0f, 1f),
    )

    private fun repository(source: MappedSource? = null, directory: File? = folder.root) = MappedModelRepository(directory, fallback, source)
    private fun stream(bytes: ByteArray) = java.io.FileInputStream(File.createTempFile("asset", null, folder.root).apply { writeBytes(bytes) })
    /** O modelo no meio de um arquivo maior, como um asset dentro do APK. */
    private fun region(bytes: ByteArray) = FileRegion(stream(ByteArray(33) + bytes + ByteArray(7)), 33, bytes.size.toLong())
    private fun untrusted(block: () -> Unit) {
        assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, assertThrows(NeuralException::class.java) { block() }.error.code)
        assertEquals("conteúdo recusado nunca vai para o carregamento alternativo", 0, copies)
    }

    @Test fun `arquivo e servido como mapa somente leitura sem copia`() {
        File(folder.root, "m.tflite").writeBytes(content)
        val repository = repository()
        val bytes = repository.model(manifest())
        assertTrue(bytes is MappedByteBuffer && bytes.isDirect && bytes.isReadOnly)
        assertEquals(ByteOrder.LITTLE_ENDIAN, bytes.order())
        assertEquals(0, bytes.position())
        assertEquals(ByteBuffer.wrap(content), bytes)
        assertEquals(0, copies)
        assertTrue(repository.notes.isEmpty())
        assertEquals(listOf(manifest()), repository.manifests())
        assertSame(copy, repository.references(manifest()))
    }

    @Test fun `arquivo alterado truncado ou maior e recusado`() {
        val file = File(folder.root, "m.tflite")
        file.writeBytes(content.copyOf().also { it[50_000]++ })
        untrusted { repository().model(manifest()) }
        file.writeBytes(content.copyOf(content.size - 1))
        untrusted { repository().model(manifest()) }
        file.writeBytes(content + 0)
        untrusted { repository().model(manifest()) }
    }

    @Test fun `caminho ou link para fora do diretorio e recusado`() {
        val inside = folder.newFolder("modelos")
        val outside = File(folder.root, "fora.tflite").apply { writeBytes(content) }
        listOf("../fora.tflite", outside.path, "a..b", "", "x/y").forEach { name -> untrusted { repository(directory = inside).model(manifest(name)) } }
        Files.createSymbolicLink(File(inside, "m.tflite").toPath(), outside.toPath())
        untrusted { repository(directory = inside).model(manifest()) }
    }

    @Test fun `sem mapa possivel vale o carregamento do pilar 02 com motivo`() {
        val sources = listOf(
            MappedSource { null }, MappedSource { throw IOException("x") }, MappedSource { throw IllegalStateException("x") },
            MappedSource { throw OutOfMemoryError("x") }, MappedSource { FileRegion(stream(content), -1, 10) },
        )
        sources.forEach {
            val repository = repository(it)
            assertSame(copy, repository.model(manifest()))
            assertEquals(repository.notes.toString(), 2, repository.notes.size)
        }
        assertEquals(sources.size, copies)
        val repository = repository(MappedSource { null }, directory = null)
        repeat(100) { repository.model(manifest()) }
        assertEquals("motivos têm teto", 32, repository.notes.size)
    }

    @Test fun `origem externa passa pela mesma conferencia`() {
        val bytes = repository(MappedSource { region(content) }).model(manifest())
        assertTrue(bytes is MappedByteBuffer && bytes.isDirect && bytes.isReadOnly)
        assertEquals(ByteBuffer.wrap(content), bytes)
        untrusted { repository(MappedSource { region(content.copyOf().also { it[0]++ }) }).model(manifest()) }
        untrusted { repository(MappedSource { region(content.copyOf(10)) }).model(manifest()) }
    }
}
