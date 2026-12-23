package com.elonext.poco.neural

import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.Precision
import com.elonext.poco.neural.contracts.ReferenceCase
import com.elonext.poco.neural.contracts.Tolerance
import com.elonext.poco.neural.model.ModelValidator
import com.elonext.poco.neural.model.ReferenceSets
import com.elonext.poco.neural.model.TfliteParser
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

@Serializable
internal data class TestCatalog(val schemaVersion: Int, val version: String, val models: List<ModelManifest>)

/** Modelos reais de models/ e modelos de um operador gerados por tools/models/build_op_goldens.py. */
internal object TestModels {
    val dir = File(System.getProperty("poco.models.dir"))
    val catalog: TestCatalog = Json.decodeFromString(File(dir, "catalog.json").readText())

    fun direct(bytes: ByteArray): ByteBuffer = ByteBuffer.allocateDirect(bytes.size).put(bytes).apply { flip() }
    fun bytes(id: String): ByteArray = File(dir, "$id.tflite").readBytes()

    fun load(manifest: ModelManifest): LoadedModel {
        val bytes = direct(File(dir, manifest.file).readBytes())
        val graph = ModelValidator.validate(manifest, bytes)
        return LoadedModel(manifest, bytes, graph, ReferenceSets.parse(direct(File(dir, manifest.references).readBytes()), graph))
    }

    fun load(id: String): LoadedModel = load(catalog.models.single { it.id == id })

    val operators: List<String> = resource("index.txt").decodeToString().trim().lines()

    /** Grafo sem catálogo: o manifesto só existe para satisfazer o contrato. */
    fun wrap(graph: ModelGraph, bytes: ByteArray, references: List<ReferenceCase> = emptyList()): LoadedModel = LoadedModel(
        ModelManifest("teste", "1", "teste", Precision.FLOAT32, "tflite", "", bytes.size.toLong(), "", "", "", "", "", memoryMb = 1, tolerance = Tolerance(0f, 0f, 0f)),
        ByteBuffer.wrap(bytes), graph, references,
    )

    fun operator(name: String): LoadedModel {
        val bytes = resource("$name.tflite")
        val graph = TfliteParser.parse(direct(bytes))
        return wrap(graph, bytes, ReferenceSets.parse(direct(resource("$name.ref")), graph))
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun resource(name: String): ByteArray = checkNotNull(javaClass.getResourceAsStream("/ops/$name")) { name }.use { it.readBytes() }
}

internal fun expectError(code: NeuralErrorCode, block: () -> Unit): NeuralException =
    assertThrows(NeuralException::class.java) { block() }.also { assertEquals(it.message, code, it.error.code) }
