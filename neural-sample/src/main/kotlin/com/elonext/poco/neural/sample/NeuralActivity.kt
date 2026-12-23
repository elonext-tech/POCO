package com.elonext.poco.neural.sample

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.elonext.poco.core.EngineSnapshot
import com.elonext.poco.engine.PocoEngineFactory
import com.elonext.poco.neural.NeuralEngine
import com.elonext.poco.neural.android.AndroidProbes
import com.elonext.poco.neural.android.LiteRtCpuBackend
import com.elonext.poco.neural.android.NeuralEngineFactory
import com.elonext.poco.neural.benchmark.NeuralBenchmark
import com.elonext.poco.neural.benchmark.NeuralMeasurement
import com.elonext.poco.neural.benchmark.ThermalProbe
import com.elonext.poco.neural.contracts.InferenceRequest
import com.elonext.poco.neural.contracts.NeuralResult
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.reference.ReferenceCpuBackend
import com.elonext.poco.neural.store.ModelLoader
import com.elonext.poco.neural.store.ModelRepository
import com.elonext.poco.neural.tensor.toFloats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.FileDescriptor
import java.io.PrintWriter

/** Prova de que o pacote minificado executa modelos reais, e ferramenta da homologação física. Não é a interface do ELONEXT. */
class NeuralActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var output: TextView

    /** Uma linha por documento, `nome json`; null até a medição completa terminar. */
    @Volatile private var evidence: List<String>? = null

    /** Na homologação, a tela apagada ou outro aplicativo na frente muda os núcleos usados e invalida a medição inteira. */
    private var homologation = false
    @Volatile private var resumed = false
    @Volatile private var interrupted = false

    /** Medição que não saiu: sem isto a linha apenas sumiria do relatório. */
    private class Missed(val engine: String, val modelId: String, val error: String) {
        fun json() = JsonObject(mapOf("engine" to JsonPrimitive(engine), "modelId" to JsonPrimitive(modelId), "error" to JsonPrimitive(error)))
    }

    /** Carga prolongada por motor, para consumo e temperatura; 0 dispensa. */
    private var sustainMs = 0L

    /** Muda a ordem dos motores a cada repetição: uma ordem fixa favoreceria sempre o mesmo. */
    private var round = 0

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
        homologation = intent.component?.className == "com.elonext.poco.neural.sample.Homologation"
        if (homologation) {
            // Os ajustes só valem pelo atalho que exige a permissão do shell.
            sustainMs = intent.getIntExtra("sustain_seconds", 0).coerceIn(0, 300) * 1_000L
            round = intent.getIntExtra("round", 0).coerceIn(0, 100)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        run(full = savedInstanceState == null && homologation)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
    }

    override fun onPause() {
        resumed = false
        interrupted = true
        super.onPause()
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
                withContext(Dispatchers.Default) {
                    if (homologation) {
                        checkNotNull(withTimeoutOrNull(10_000) { while (!resumed) delay(100); true }) { "a tela está apagada ou bloqueada" }
                        interrupted = false
                    }
                    val report = check(full)
                    if (homologation && (interrupted || !resumed)) { evidence = null; error("o aplicativo saiu da frente durante a medição") }
                    report
                }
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
                val (measured, missed) = measure(engine, snapshot)
                measured.forEach { lines += "MEDIDO ${it.modelId} ${it.engine} mediana=${it.medianNs} p95=${it.p95Ns} carga=${it.loadNs} efetivo=${it.placement.effective} ${it.context.environment}" }
                evidence = listOf(
                    "neural-diagnostics.json " + Json.parseToJsonElement(engine.diagnostics().toJson()),
                    "neural-benchmark.json " + Json.encodeToString(ListSerializer(NeuralMeasurement.serializer()), measured),
                    "neural-failures.json " + JsonArray(missed.map { it.json() }),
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

    /** Cada medição passa pela admissão do POCO Engine. Os motores de comparação entram só aqui: sem XNNPACK e sem rotina ARM. */
    private suspend fun measure(engine: NeuralEngine, snapshot: EngineSnapshot): Pair<List<NeuralMeasurement>, List<Missed>> {
        engine.registry.register(LiteRtCpuBackend(useXnnpack = false))
        engine.registry.register(ReferenceCpuBackend(name = "referencia-basica"))
        val status = engine.registry.status().filter { it.availability.available }
        val order = (round % status.size).let { status.drop(it) + status.take(it) }
        val probes = AndroidProbes(this)
        val energy = probes.energy(snapshot)
        val conditions = mutableMapOf("rodada" to "$round")
        if (sustainMs > 0) idleMilliwatts { energy.consumedMwh() }?.let { conditions["repousoMw"] = "%.0f".format(java.util.Locale.ROOT, it) }
        val context = probes.environment(snapshot, conditions)
        // O mesmo modelo em todos os motores; o maior dá a carga mais próxima do uso real.
        val heaviest = engine.models().maxBy { it.sizeBytes }.id
        val missed = mutableListOf<Missed>()
        val initial = probes.thermal().batteryCelsius
        val measured = engine.models().flatMap { m ->
            order.filter { m.id !in it.rejectedModels }.mapNotNull { b ->
                try {
                    val sustained = if (m.id == heaviest) sustainMs else 0
                    if (sustained > 0) coolDown(initial) { probes.thermal().batteryCelsius }
                    engine.measure(m.id, b.engine, NeuralBenchmark(context, energy = energy, thermal = ThermalProbe(probes::thermal), sustainedMs = sustained))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("PocoNeuralSample", "${b.engine}/${m.id}: ${e.message}")
                    missed += Missed(b.engine, m.id, "${e.message}")
                    null
                }
            }
        }
        return measured to missed
    }

    /** Cada motor parte da mesma temperatura, com tolerância de 1 °C; depois de dois minutos segue, e a leitura inicial fica no relatório. */
    private suspend fun coolDown(initial: Double?, read: () -> Double?) {
        if (initial != null) withTimeoutOrNull(120_000) { while ((read() ?: initial) > initial + 1) delay(2_000) }
    }

    /** Potência com a tela acesa e nada rodando: sem ela, o consumo da tela pareceria custo da inferência. */
    private suspend fun idleMilliwatts(consumed: () -> Double?): Double? {
        val first = consumed() ?: return null
        var last = first
        var steps = 0
        repeat((sustainMs / 1_000).toInt()) {
            delay(1_000)
            val now = consumed() ?: return null
            if (now > last) steps++
            last = now
        }
        // A mesma resolução mínima da carga prolongada.
        return ((last - first) * 3.6e6 / sustainMs).takeIf { steps >= 3 }
    }
}
