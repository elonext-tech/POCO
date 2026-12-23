package com.elonext.poco.instant.sample

import android.app.Activity
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Debug
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.elonext.poco.engine.PocoEngineFactory
import com.elonext.poco.instant.InstantResult
import com.elonext.poco.instant.android.InstantResponseFactory
import com.elonext.poco.instant.benchmark.InstantBenchmark
import com.elonext.poco.instant.benchmark.InstantMeasurement
import com.elonext.poco.instant.contracts.InstantRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileDescriptor
import java.io.PrintWriter

/** Tela mínima para testes: um campo de texto e a resposta. Não é a interface do ELONEXT. */
class InstantActivity : Activity() {
    // Sobrevive a sair da tela: abrir outro aplicativo é justamente o que se testa.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val app get() = application as SampleApplication
    private lateinit var output: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        output = TextView(this).apply { textSize = 18f }
        val input = EditText(this).apply {
            hint = "Abre o zap"
            setSingleLine()
            setOnEditorActionListener { view, _, _ -> ask(view.text.toString()); view.text = ""; true }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(input); addView(output)
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                v.setPadding(24, insets.systemWindowInsetTop, 24, insets.systemWindowInsetBottom)
                insets
            }
        })
        // Na medição, o primeiro pedido precisa encontrar o motor sem uso.
        val measuring = intent.getBooleanExtra("benchmark", false)
        scope.launch { app.poco.initialize(); if (!measuring) app.instant.warmUp() }
        if (savedInstanceState == null) homologate(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        homologate(intent)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun ask(text: String, number: Int? = null) = scope.launch {
        val result = app.instant.handle(InstantRequest(text))
        output.text = result.response
        if (number != null) report(number, result)
    }

    /** Só o atalho protegido por DUMP entrega comandos de fora; o ícone do aplicativo ignora os extras. */
    private fun homologate(intent: Intent) {
        // Voltar pelos aplicativos recentes entrega o mesmo pedido outra vez.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.component?.className != "com.elonext.poco.instant.sample.Homologation") return
        val number = intent.getIntExtra("n", 0)
        if (intent.getBooleanExtra("benchmark", false)) measure(number)
        else intent.getStringExtra("command")?.let { command -> onceFocused { ask(command, number) } }
    }

    /** O pedido real sempre vem com o assistente na tela; medir antes disso testaria outra situação. */
    private fun onceFocused(block: () -> Unit) {
        pending = block
        flush()
    }
    private var pending: (() -> Unit)? = null
    private var inFront = false

    /** onNewIntent chega com a tela ainda pausada, às vezes sem ter perdido o foco. */
    private fun flush() {
        if (inFront && hasWindowFocus()) pending?.let { pending = null; it() }
    }

    override fun onResume() { super.onResume(); inFront = true; flush() }
    override fun onPause() { inFront = false; super.onPause() }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        flush()
    }

    private fun report(number: Int, r: InstantResult) {
        val stages = r.stagesNs.entries.joinToString(",") { "\"${it.key}\":${it.value / 1000}" }
        Log.i(TAG, """RESULT $number {"state":"${r.state}","command":${r.commandId?.let { "\"$it\"" }},"error":${r.error?.let { "\"${it.reason ?: it.code}\"" }},"stagesUs":{$stages},"totalUs":${r.totalNs / 1000}}""")
        Log.i(TAG, "SAID $number ${r.response}")
    }

    private fun measure(number: Int) = scope.launch {
        val audio = getSystemService(AudioManager::class.java)
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        try {
            val snapshot = app.poco.initialize()
            measured = withContext(Dispatchers.Default) {
                InstantBenchmark(
                    PocoEngineFactory.measurementContext(snapshot),
                    { InstantResponseFactory.create(applicationContext, app.poco, app.executor) },
                    peakResidentKb = ::peak,
                ).run(COMMANDS, rounds = 40, lookups = listOf("abre o aplicativo inexistente"))
            }
            Log.i(TAG, "RESULT $number {\"state\":\"MEASURED\"}")
        } finally {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0)
        }
    }

    private fun peak(): Long? = try {
        File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmHWM:") }?.filter(Char::isDigit)?.toLongOrNull()
    } catch (_: java.io.IOException) {
        Debug.getPss()
    }

    override fun dump(prefix: String, fd: FileDescriptor?, writer: PrintWriter, args: Array<out String>?) {
        if (args?.contains("--instant-evidence") != true) return super.dump(prefix, fd, writer, args)
        measured?.let { writer.println("POCO_EVIDENCE benchmark " + JSON.encodeToString(InstantMeasurement.serializer(), it)) }
        writer.println("POCO_EVIDENCE diagnostics " + app.instant.exportDiagnostics().replace("\n", ""))
    }

    private var measured: InstantMeasurement? = null

    private companion object {
        const val TAG = "PocoInstantSample"
        val JSON = Json { encodeDefaults = true }

        /** Comandos sem efeito visível duradouro; o volume volta ao valor anterior. */
        val COMMANDS = listOf("que horas são", "calcula 25 vezes 12", "quanto é 15% de 200", "coloca o volume em 30%", "aumenta o volume", "abaixa o volume")
    }
}
