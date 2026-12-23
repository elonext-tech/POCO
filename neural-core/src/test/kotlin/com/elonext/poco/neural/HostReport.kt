package com.elonext.poco.neural

import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.neural.benchmark.NeuralBenchmark
import com.elonext.poco.neural.benchmark.NeuralMeasurement
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.Precision
import com.elonext.poco.neural.precision.PrecisionReport
import com.elonext.poco.neural.precision.PrecisionValidator
import com.elonext.poco.neural.quantization.QuantizationAnalyzer
import com.elonext.poco.neural.quantization.VariantReport
import com.elonext.poco.neural.reference.ReferenceCpuBackend
import com.elonext.poco.neural.store.BundledModelRepository
import com.elonext.poco.neural.store.ModelLoader
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Confere as seis variantes reais e, com -Ppoco.neural.report=true, grava os relatórios de reports/neural/host. */
class HostReport {
    private val json = Json { prettyPrint = true; encodeDefaults = true }

    @Test fun `variantes reais aprovadas, medidas e comparadas com a origem`() {
        val folder = File(System.getProperty("poco.models.dir"))
        val loader = ModelLoader(BundledModelRepository { File(folder, it).inputStream() })
        val models: List<LoadedModel> = loader.manifests().map(loader::load)
        val cpu = ReferenceCpuBackend()
        val precision: Map<String, PrecisionReport> = models.associate { m -> m.manifest.id to cpu.open(m, com.elonext.poco.neural.contracts.SessionOptions()).use { PrecisionValidator.evaluate(m, it) } }
        assertTrue(precision.toString(), precision.values.all { it.accepted })
        val variants: List<VariantReport> = QuantizationAnalyzer.analyze(models)
        assertTrue(variants.map { it.precision }.containsAll(listOf(Precision.INT8, Precision.INT4, Precision.FLOAT16)))
        if (System.getProperty("poco.neural.report") != "true") return
        val context = MeasurementContext(MeasurementEnvironment.HOST_JVM, "", "", NeuralInfo.VERSION, mapOf("java" to System.getProperty("java.version"), "arch" to System.getProperty("os.arch"), "cores" to "${Runtime.getRuntime().availableProcessors()}"))
        val measured: List<NeuralMeasurement> = models.map { NeuralBenchmark(context, warmup = 500, iterations = 500).measure(it, cpu) }
        val out = File(System.getProperty("poco.reports.dir"), "host").apply { mkdirs() }
        File(out, "benchmark.json").writeText(json.encodeToString(ListSerializer(NeuralMeasurement.serializer()), measured) + "\n")
        File(out, "quantization.json").writeText(json.encodeToString(ListSerializer(VariantReport.serializer()), variants) + "\n")
        File(out, "precision.json").writeText(json.encodeToString(MapSerializer(String.serializer(), PrecisionReport.serializer()), precision) + "\n")
    }
}
