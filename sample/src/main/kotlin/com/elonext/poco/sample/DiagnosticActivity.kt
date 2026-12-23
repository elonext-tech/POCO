package com.elonext.poco.sample

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.elonext.poco.core.EngineSnapshot
import com.elonext.poco.core.PocoEngine
import com.elonext.poco.core.benchmark.BoundedBenchmark
import com.elonext.poco.core.benchmark.Measurement
import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.diagnostics.DiagnosticEngine
import com.elonext.poco.core.diagnostics.DiagnosticReport
import com.elonext.poco.core.runtime.BasicCpuRuntime
import com.elonext.poco.core.runtime.RuntimeProvider
import com.elonext.poco.core.validation.CheckResult
import com.elonext.poco.core.validation.ValidationReport
import com.elonext.poco.engine.PocoEngineFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Arquivo único de evidência: o ambiente da medição acompanha todos os dados. */
@Serializable
class HomologationEvidence(
    val context: MeasurementContext,
    val elapsedMs: Double,
    val snapshot: EngineSnapshot,
    val report: DiagnosticReport,
    val validation: ValidationReport?,
    val measurements: List<Measurement>,
)

/** Tela mínima para homologação física. Não é a interface do ELONEXT. */
class DiagnosticActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var output: TextView
    private var json: String? = null
    private var monitor: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        output = TextView(this).apply {
            setTextColor(Color.WHITE); typeface = Typeface.MONOSPACE; textSize = 12f
            setTextIsSelectable(true); text = getString(R.string.loading)
        }
        val diagnose = Button(this).apply { text = getString(R.string.diagnose); setOnClickListener { askConsent() } }
        val share = Button(this).apply { text = getString(R.string.share); setOnClickListener { share() } }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(diagnose); addView(share)
            addView(ScrollView(context).apply { addView(output) }, LinearLayout.LayoutParams(-1, 0, 1f))
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                v.setPadding(24, insets.systemWindowInsetTop, 24, insets.systemWindowInsetBottom)
                insets
            }
        }
        setContentView(column)
        // Homologação por ADB: am start -n com.elonext.poco.diagnostic/com.elonext.poco.sample.Homologation
        // Esse atalho exige a permissão DUMP, que só o shell tem; os demais passam pelo consentimento na tela.
        run(full = savedInstanceState == null && intent.component?.className == HOMOLOGATION)
    }

    override fun onStart() {
        super.onStart()
        monitor = scope.launch(Dispatchers.Default) {
            engine().snapshot.first { it != null }
            PocoEngineFactory.providers(applicationContext).systemState.states().collect { engine().onSystemState(it) }
        }
    }

    override fun onStop() {
        monitor?.cancel()
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun engine(): PocoEngine = instance ?: synchronized(LOCK) {
        instance ?: PocoEngineFactory.create(applicationContext).also { instance = it }
    }

    private fun askConsent() {
        AlertDialog.Builder(this).setTitle(R.string.consent_title).setMessage(R.string.consent_text)
            .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.run) { _, _ -> run(true) }.show()
    }

    private fun run(full: Boolean) {
        output.text = getString(R.string.loading)
        scope.launch {
            val started = System.nanoTime()
            val snapshot = if (full) engine().diagnose(userAuthorized = true).valueOrNull() else engine().initialize()
            val elapsed = (System.nanoTime() - started) / 1e6
            if (snapshot == null) return@launch
            val measurements = if (full) withContext(Dispatchers.Default) { measure(snapshot) } else emptyList()
            val report = DiagnosticEngine.report(snapshot)
            val validation = engine().validate()
            json = report.toJson()
            val text = buildString {
                appendLine("%s em %.0f ms".format(snapshot.origin, elapsed))
                append(report.toText())
                validation?.components?.forEach { appendLine("${it.component.id} ${it.component.title}: ${it.result}") }
                measurements.forEach { appendLine("${it.name}: mediana ${it.medianNs} ns, P95 ${it.p95Ns} ns [${it.context.environment}]") }
                snapshot.timingsMs.forEach { (k, v) -> appendLine("%s: %.1f ms".format(k, v)) }
            }
            output.text = text
            withContext(Dispatchers.IO) {
                val evidence = HomologationEvidence(PocoEngineFactory.measurementContext(snapshot), elapsed, snapshot, report, validation, measurements)
                getExternalFilesDir(null)?.resolve("poco-homologation.json")?.writeText(FORMAT.encodeToString(evidence))
            }
            val failed = validation?.failures?.size ?: 0
            val passed = validation?.components?.count { it.result == CheckResult.PASS } ?: 0
            android.util.Log.i("PocoDiagnostic", "DONE full=$full origin=${snapshot.origin} ms=${elapsed.toInt()} validationPass=$passed validationFail=$failed")
        }
    }

    /** Medição curta e sob demanda do perfil em cache e da operação de diagnóstico. */
    private fun measure(snapshot: EngineSnapshot): List<Measurement> {
        val bench = BoundedBenchmark(PocoEngineFactory.measurementContext(snapshot, mapOf("bateria" to "${snapshot.state.batteryPercent}", "térmico" to "${snapshot.state.thermal}")), warmup = 200, iterations = 1_000, budgetMs = 5_000)
        val a = ByteArray(4096) { it.toByte() }
        val b = ByteArray(4096) { (it * 3).toByte() }
        val runtimes: List<RuntimeProvider> = PocoEngineFactory.providers(applicationContext).runtimes
        return runtimes.map { r -> bench.measure("dot-i8/${r.backend}") { r.dotI8(a, b) } } +
            bench.measure("snapshot em memória") { engine().snapshot.value } +
            bench.measure("referência Kotlin") { BasicCpuRuntime.dotI8(a, b) }
    }

    private fun share() {
        val content = json ?: return
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_TEXT, content), getString(R.string.share)))
    }

    private companion object {
        const val HOMOLOGATION = "com.elonext.poco.sample.Homologation"
        val LOCK = Any()
        val FORMAT = Json { encodeDefaults = true }

        @Volatile var instance: PocoEngine? = null
    }
}
