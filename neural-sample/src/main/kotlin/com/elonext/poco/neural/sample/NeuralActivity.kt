package com.elonext.poco.neural.sample

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.engine.PocoEngineFactory
import com.elonext.poco.neural.NeuralEngine
import com.elonext.poco.neural.android.LiteRtCpuBackend
import com.elonext.poco.neural.android.NeuralEngineFactory
import com.elonext.poco.neural.benchmark.NeuralBenchmark
import com.elonext.poco.neural.benchmark.NeuralMeasurement
import com.elonext.poco.neural.contracts.InferenceRequest
import com.elonext.poco.neural.contracts.NeuralResult
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.store.ModelLoader
import com.elonext.poco.neural.store.ModelRepository
import com.elonext.poco.neural.tensor.toFloats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.FileDescriptor
import java.io.PrintWriter

/** Prova de que o pacote minificado executa modelos reais, e ferramenta da homologação física. Não é a interface do ELONEXT. */
class NeuralActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var output: TextView

    /** Uma linha por documento, `nome json`; null até a medição completa terminar. */
    @Volatile private var evidence: List<String>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        output = TextView(this).apply { setTextColor(Color.WHITE); typeface = Typeface.MONOSPACE; textSize = 12f; setTextIsSelectable(true) }
        val measure = Button(this).apply { text = getString(R.string.measure); setOnClickListener { askConsent() } }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(measure)
            addView(ScrollView(context).apply { addView(output) }, LinearLayout.LayoutParams(-1, 0, 1f))
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                v.setPadding(24, insets.systemWindowInsetTop, 24, insets.systemWindowInsetBottom)
                insets
            }
        })
        run(full = savedInstanceState == null && intent.component?.className == "com.elonext.poco.neural.sample.Homologation")
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Entrega as medições a `dumpsys activity`, que exige a permissão DUMP, só do shell. O Android 11 não deixa
     * o adb ler a pasta do aplicativo, e um aparelho de usuário não tem `adb root`.
     */
    override fun dump(prefix: String, fd: FileDescriptor?, writer: PrintWriter, args: Array<out String>?) {
        if (args?.contains("--neural-evidence") != true) return super.dump(prefix, fd, writer, args)
        evidence?.forEach { writer.println("POCO_EVIDENCE $it") } ?: writer.println("POCO_EVIDENCE_PENDING")
    }

    private fun askConsent() {
        AlertDialog.Builder(this).setTitle(R.string.consent_title).setMessage(R.string.consent_text)
            .setPositiveButton(R.string.run) { _, _ -> run(full = true) }.setNegativeButton(R.string.cancel, null).show()
    }

    /** Sem [full] nenhum driver de acelerador é tocado. */
    private fun run(full: Boolean) {
        scope.launch {
            output.text = try {
                withContext(Dispatchers.Default) { check(full) }
            } catch (e: Exception) {
                "FALHA ${e.javaClass.simpleName}: ${e.message}"
            }
            // A tela é a mesma informação do log; nenhuma entrada ou saída de modelo é registrada.
            output.text.lines().forEach { Log.i("PocoNeuralSample", it) }
        }
    }

    private suspend fun check(full: Boolean): String {
        val poco = PocoEngineFactory.create(applicationContext)
        var snapshot = poco.initialize()
        if (full) { poco.diagnose(userAuthorized = true); snapshot = poco.snapshot.value ?: snapshot }
        val repository = NeuralEngineFactory.assets(this, folder = "")
        val lines = mutableListOf<String>()
        NeuralEngineFactory.create(applicationContext, poco, repository).use { engine ->
            for (m in engine.models()) lines += verify(engine, m.id, repository)
            if (full) {
                for (m in engine.models()) engine.calibrate(m.id).forEach { c ->
                    lines += "CALIBRADO ${c.modelId} ${c.engine} aceito=${c.precision.accepted} mediana=${c.medianNs} ${c.precision.reason}"
                }
                val measured = measure(engine, PocoEngineFactory.measurementContext(snapshot))
                measured.forEach { lines += "MEDIDO ${it.modelId} ${it.engine} mediana=${it.medianNs} p95=${it.p95Ns} carga=${it.loadNs} efetivo=${it.placement.effective} ${it.context.environment}" }
                evidence = listOf(
                    "neural-diagnostics.json " + Json.parseToJsonElement(engine.diagnostics().toJson()),
                    "neural-benchmark.json " + Json.encodeToString(ListSerializer(NeuralMeasurement.serializer()), measured),
                )
            }
        }
        val failed = lines.count { it.startsWith("ERRO") }
        return (lines + if (failed == 0) "APROVADO ${lines.count { it.startsWith("OK") }} modelos" else "REPROVADO $failed").joinToString("\n")
    }

    /** Compara cada resposta com a do interpretador oficial. */
    private suspend fun verify(engine: NeuralEngine, id: String, repository: ModelRepository): String {
        val model = ModelLoader(repository).let { loader -> loader.load(loader.manifests().first { it.id == id }) }
        var report = ""
        for (case in model.references) {
            val inputs = model.graph.inputSpecs.mapIndexed { i, spec -> Tensor(spec, case.inputs[i]) }
            when (val r = engine.run(InferenceRequest(inputs, modelId = id))) {
                is NeuralResult.Failure -> return "ERRO $id ${r.error}"
                is NeuralResult.Success -> {
                    val expected = Tensor(model.graph.outputSpecs[0], case.outputs[0]).toFloats()
                    val got = r.outputs[0].toFloats()
                    if (got.indices.maxBy { got[it] } != expected.indices.maxBy { expected[it] }) return "ERRO $id classe diferente da referência"
                    report = "motor=${r.report.attempts.last().engine} efetivo=${r.report.placement?.effective}"
                }
            }
        }
        return "OK $id ${model.references.size} casos $report"
    }

    /** Cada medição passa pela admissão do POCO Engine. A CPU sem XNNPACK entra só aqui, para a comparação. */
    private suspend fun measure(engine: NeuralEngine, context: MeasurementContext): List<NeuralMeasurement> {
        engine.registry.register(LiteRtCpuBackend(useXnnpack = false))
        val status = engine.registry.status().filter { it.availability.available }
        return engine.models().flatMap { m ->
            status.filter { m.id !in it.rejectedModels }.mapNotNull { b ->
                try {
                    engine.measure(m.id, b.engine, NeuralBenchmark(context))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("PocoNeuralSample", "${b.engine}/${m.id}: ${e.message}")
                    null
                }
            }
        }
    }
}
