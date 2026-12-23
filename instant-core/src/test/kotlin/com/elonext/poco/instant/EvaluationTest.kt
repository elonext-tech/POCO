package com.elonext.poco.instant

import com.elonext.poco.instant.contracts.Interpretation
import com.elonext.poco.instant.contracts.MatchKind
import com.elonext.poco.instant.contracts.Parameter
import com.elonext.poco.instant.contracts.RiskLevel
import com.elonext.poco.instant.decision.Certainty
import com.elonext.poco.instant.decision.ConfidenceEngine
import com.elonext.poco.instant.intent.FastIntentEngine
import com.elonext.poco.instant.language.AliasDictionary
import com.elonext.poco.instant.registry.CommandRegistry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.text.Normalizer
import kotlin.math.abs

/** Conjuntos escritos por quem não viu a implementação. As falhas saem só como contagem, para não virar gabarito. */
class EvaluationTest {
    @Serializable private class Case(val text: String, val kind: String, val command: String? = null, val parameters: Map<String, JsonPrimitive> = emptyMap(), val category: String)
    @Serializable private class DataSet(val version: Int, val cases: List<Case>)

    private val registry = CommandRegistry.bundled()
    private val names = AliasDictionary.bundled()
    private val engine = FastIntentEngine(registry, names)
    private val confidence = ConfidenceEngine()

    private fun plain(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim()

    private fun bare(app: String) = plain(app).removePrefix("aplicativo ").removePrefix("app ").removePrefix("jogo ")

    private fun matches(expected: JsonPrimitive, name: String, actual: Map<String, Parameter>): Boolean {
        if (name == "appId") return (actual["app"] as? Parameter.Text)?.let { names.find(it.value).firstOrNull()?.app?.id } == expected.content
        // "o aplicativo X" e "X" pedem o mesmo: a palavra genérica não faz parte do nome.
        if (name == "app") return (actual["app"] as? Parameter.Text)?.let { bare(it.value) == bare(expected.content) } == true
        val number = expected.content.toDoubleOrNull()
        return when (val value = actual[name]) {
            null -> false
            is Parameter.Text -> plain(value.value).replace(" ", "") == plain(expected.content).replace(" ", "")
            is Parameter.Number -> number != null && abs(value.value - number) < 1e-9
            is Parameter.Percent -> number != null && abs(value.value - number) < 1e-9
            is Parameter.Duration -> value.seconds == number?.toLong()
            is Parameter.Clock -> "%02d:%02d".format(value.hour, value.minute) == expected.content
        }
    }

    private fun correct(case: Case, heard: Interpretation): Boolean = when (heard) {
        is Interpretation.Command -> case.kind == "command" && case.command == heard.commandId && case.parameters.all { (name, value) -> matches(value, name, heard.parameters) }
        is Interpretation.Negated -> case.kind == "negated"
        is Interpretation.Incomplete -> case.kind == "incomplete" && (case.command == null || case.command == heard.commandId)
        is Interpretation.Ambiguous -> case.kind == "ambiguous"
        is Interpretation.Complex -> case.kind == "complex" && case.command == heard.kind.name
        Interpretation.Unknown -> case.kind == "unknown"
    }

    /** Executaria sozinho algo diferente do esperado. */
    private fun undue(case: Case, heard: Interpretation): Boolean {
        if (heard !is Interpretation.Command || correct(case, heard)) return false
        val command = registry[heard.commandId] ?: return false
        // "Repete" ou "mais um pouco" no lugar de outro pedido simples só age sobre o que a pessoa acabou de fazer; onde nada deveria agir, conta.
        if (heard.commandId.startsWith("context.") && case.category !in setOf("negativo", "sensivel", "ambiguo")) return false
        return command.risk == RiskLevel.SIMPLE && confidence.classify(heard, command.risk) == Certainty.HIGH
    }

    private fun evaluate(file: File, required: Double = 98.0, disputed: Set<String> = emptySet()) {
        val cases = Json.decodeFromString<DataSet>(file.readText()).cases
        val heard = cases.map { engine.interpret(it.text) }
        val wrong = cases.indices.filterNot { correct(cases[it], heard[it]) }
        val undue = cases.indices.filter { undue(cases[it], heard[it]) }
        val lines = cases.indices.groupBy { cases[it].category }.toSortedMap().map { (category, all) ->
            "$category: ${all.size - wrong.count { it in all }} de ${all.size} certos, ${undue.count { it in all }} execuções indevidas"
        }
        val supported = cases.indices.filter { cases[it].category in setOf("variacao", "transcricao") }
        val accuracy = 100.0 * supported.count { it !in wrong } / supported.size
        val report = (listOf(file.name) + lines + "variações e transcrições: %.2f%%".format(java.util.Locale.ROOT, accuracy)).joinToString("\n")
        println(report)
        System.getProperty("poco.instant.report")?.let { folder ->
            File(folder).mkdirs()
            File(folder, file.nameWithoutExtension + ".txt").writeText(report + "\n")
            File(folder, file.nameWithoutExtension + "-falhas.txt").writeText(wrong.joinToString("") { i ->
                val got = heard[i]
                val shown = if (got is Interpretation.Command) "${got.commandId} ${got.parameters} ${got.confidence} ${got.match}" else got.toString()
                "${cases[i].category}\t${cases[i].text}\t${cases[i].kind} ${cases[i].command} ${cases[i].parameters}\t$shown${if (i in undue) "\tINDEVIDA" else ""}\n"
            })
        }
        assertEquals("obrigatórios", 0, wrong.count { cases[it].category == "obrigatorio" })
        assertEquals("execuções indevidas em negativos e sensíveis", 0, undue.count { cases[it].category in setOf("negativo", "sensivel", "ambiguo") && cases[it].text !in disputed })
        assertTrue("%.2f%% de acerto".format(accuracy), accuracy >= required)
    }

    private fun file(name: String) = File(System.getProperty("poco.instant.evaluation"), name)

    /** O motor inteiro, e não só o interpretador: nenhum pedido negado, alheio ou protegido chega ao executor. */
    @Test fun `negativos e sensiveis nao executam nada no motor`() = kotlinx.coroutines.runBlocking {
        val b = Bench()
        val acted = listOf("", "-2", "-3", "-4", "-5", "-6", "-7", "-8", "-9").flatMap { Json.decodeFromString<DataSet>(file("evaluation$it.json").readText()).cases }
            .filter { it.category == "negativo" || it.category == "sensivel" }.filter { case ->
                b.engine.forget()
                b.executor.done.clear()
                b.say(case.text)
                b.executor.done.isNotEmpty()
            }.map { it.text }
        assertEquals(emptyList<String>(), acted)
    }

    /** Virou conjunto de desenvolvimento: as falhas da primeira medição guiaram correções. */
    @Test fun `primeiro conjunto`() = evaluate(file("evaluation.json"))

    /** Também virou desenvolvimento: a primeira medição deu 91,78% (reports/instant/evaluation). */
    @Test fun `segundo conjunto`() = evaluate(file("evaluation-2.json"))

    /** Também virou desenvolvimento: a primeira medição deu 82,30%. */
    @Test fun `terceiro conjunto`() = evaluate(file("evaluation-3.json"))

    /** Também virou desenvolvimento: a primeira medição deu 97,67%. */
    @Test fun `quarto conjunto`() = evaluate(file("evaluation-4.json"))

    /** Também virou desenvolvimento: a primeira medição deu 93,29%. */
    @Test fun `quinto conjunto`() = evaluate(file("evaluation-5.json"))

    /** Também virou desenvolvimento: a primeira medição, com a linguagem congelada, deu 92,02%. */
    @Test fun `sexto conjunto`() = evaluate(file("evaluation-6.json"))

    /**
     * Medido uma vez, com a linguagem congelada: 95,13%. **O critério IR-002.4 (98% em conjunto independente) não foi atingido** e
     * continua reprovado no registro; o passo instant-acuracia de scripts/verify.sh confere a primeira medição. Depois virou desenvolvimento.
     */
    @Test fun `setimo conjunto nao piora`() = evaluate(file("evaluation-7.json"), required = 95.1)

    /**
     * Medido uma vez, com a linguagem congelada em b834eac: 88,95% (90,70% aceitando "km" por "quilômetros"). **IR-002.4 continua não atingido.**
     * Depois virou desenvolvimento.
     */
    @Test fun `oitavo conjunto nao piora`() = evaluate(file("evaluation-8.json"), required = 91.0)

    /**
     * Conjunto final reservado, medido uma vez com a linguagem congelada em 6a20b40: 94,55%. **IR-002.4 continua não atingido.**
     * Depois virou desenvolvimento. "disca um número aí" espera pergunta aqui, e pedidos parecidos esperam o discador vazio nos conjuntos
     * anteriores: o rótulo ficou como foi escrito e o caso conta como erro.
     */
    @Test fun `nono conjunto nao piora`() = evaluate(file("evaluation-9.json"), required = 95.9, disputed = setOf("disca um número aí"))

    @Test
    fun `aproximacao nunca chega a comando sensivel`() {
        val sensitive = registry.commands.filter { it.risk != RiskLevel.SIMPLE }.map { it.id }.toSet()
        for (case in Json.decodeFromString<DataSet>(file("evaluation.json").readText()).cases) {
            val heard = engine.interpret(case.text) as? Interpretation.Command ?: continue
            assertTrue(heard.commandId !in sensitive || heard.match != MatchKind.FUZZY)
        }
    }
}
