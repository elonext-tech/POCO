package com.elonext.poco.instant

import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.instant.benchmark.InstantBenchmark
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.CommandDefinition
import com.elonext.poco.instant.contracts.CommandPack
import com.elonext.poco.instant.contracts.ExecutorKind
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.Interpretation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lacunas apontadas pela auditoria do pilar: cada teste exercita o que o critério promete. */
class CriteriaTest {
    private val sentences = mapOf(
        "app.open" to "abre o zap", "panel.settings" to "abre configurações", "panel.camera" to "abre a câmera", "panel.wifi" to "desliga o wi-fi",
        "panel.bluetooth" to "liga o bluetooth", "panel.alarms" to "mostra os alarmes", "panel.sound" to "abre as configurações de som",
        "panel.display" to "abre as configurações de tela", "panel.battery" to "abre as configurações de bateria", "light.on" to "liga a lanterna",
        "light.off" to "desliga a lanterna", "volume.up" to "aumenta o volume", "volume.down" to "abaixa o volume", "volume.set" to "volume em 30%",
        "volume.mute" to "silencia o som", "volume.unmute" to "tira do mudo", "media.play" to "toca a música", "media.pause" to "pausa a música",
        "media.next" to "próxima música", "media.previous" to "música anterior", "timer.set" to "temporizador de cinco minutos", "alarm.set" to "me acorda às sete",
        "phone.dial" to "disca 190", "link.youtube_search" to "procura gols no youtube", "link.maps_search" to "procura farmácia no mapa",
        "link.store_search" to "procura xadrez na play store", "util.time" to "que horas são", "util.date" to "que dia é hoje", "util.calc" to "25 vezes 12",
        "util.convert" to "quantos metros tem 3 km", "util.days_until" to "quantos dias faltam para o natal",
        "util.days_between" to "quantos dias entre 1 de maio e 3 de maio", "control.cancel" to "cancela",
    )

    @Test
    fun `IR-022_3 todo comando implementado responde com frase propria`() = runBlocking {
        val simple = com.elonext.poco.instant.registry.CommandRegistry.bundled().commands.filter { it.executor != ExecutorKind.NONE && !it.id.startsWith("context.") && it.id != "message.send" }
        assertEquals(simple.map { it.id }.toSet(), sentences.keys)
        for (state in listOf(ActionState.DISPATCHED, ActionState.CONFIRMED)) {
            val b = Bench(executor = FakeExecutor(answer = { ActionResult(state, observed = 30) }))
            for ((id, text) in sentences) {
                val result = b.say(text)
                assertEquals(text, id, result.commandId)
                assertTrue("$text: ${result.response}", result.state in setOf(InstantState.DONE, InstantState.DISPATCHED, InstantState.CANCELLED, InstantState.IGNORED) && result.response.length > 1 && result.response !in setOf("Certo.", com.elonext.poco.instant.response.ResponseEngine.NOT_IMPLEMENTED) && '{' !in result.response)
            }
        }
    }

    @Test
    fun `IR-006_1 todo comando registra os campos e a pergunta de duvida`() {
        val commands = com.elonext.poco.instant.registry.CommandRegistry.bundled().commands
        assertEquals(commands.size, commands.map { it.id }.toSet().size)
        for (c in commands) {
            assertTrue(c.id, c.id.isNotBlank() && c.phrases.isNotEmpty() && c.minSdk >= 27 && c.responses.isNotEmpty() && c.responses.values.none { it.isBlank() })
            val slots = c.responses.values.flatMap { Regex("""\{(\w+)\}""").findAll(it).map { m -> m.groupValues[1] } } - "observed"
            assertTrue("${c.id} $slots", c.parameters.map { it.name }.containsAll(slots))
            // Sem isto, a dúvida mostrava o identificador: Quis dizer "on"?
            if (c.executor != ExecutorKind.NONE) assertTrue(c.id, c.responses["ask"].orEmpty().endsWith("?"))
        }
        val light = commands.single { it.id == "light.on" }
        assertEquals("Quer que eu ligue a lanterna?", com.elonext.poco.instant.response.ResponseEngine.didYouMean(light, emptyMap()))
    }

    @Test
    fun `IR-009_2 ligar wifi e bluetooth informa que falta a pessoa`() = runBlocking {
        val b = Bench(executor = FakeExecutor(answer = { ActionResult(ActionState.NEEDS_USER, ActionReason.OPENED_SYSTEM_SCREEN) }))
        for (text in listOf("desliga o bluetooth", "liga o wi-fi")) {
            val result = b.say(text)
            assertEquals(InstantState.NEEDS_USER, result.state)
            assertTrue(result.response, "só deixa você" in result.response)
        }
    }

    @Test
    fun `IR-022_2 aberto so depois da prova`() = runBlocking {
        assertEquals("Abrindo o WhatsApp.", Bench().say("abre o zap").response)
        assertEquals("WhatsApp aberto.", Bench(executor = FakeExecutor(answer = { ActionResult(ActionState.CONFIRMED) })).say("abre o zap").response)
    }

    @Test
    fun `IR-008_1 desativado e ausente tem respostas proprias`() = runBlocking {
        val off = Bench(FakeApps(WHATSAPP.copy(enabled = false))).say("abre o zap")
        assertEquals(ActionReason.APP_DISABLED to "O WhatsApp está desativado no celular.", off.error?.reason to off.response)
        val absent = Bench(FakeApps()).say("abre o zap")
        assertEquals(ActionReason.APP_NOT_INSTALLED to "O WhatsApp não está instalado.", absent.error?.reason to absent.response)
    }

    @Test
    fun `IR-009_3 versao antiga do android e informada`() = runBlocking {
        val pack = CommandPack(version = 1, commands = listOf(CommandDefinition("x.nova", listOf("tela do futuro"), executor = ExecutorKind.PANEL, arguments = mapOf("panel" to "WIFI"), minSdk = 99)))
        val b = Bench(packs = listOf(pack))
        assertEquals(ActionReason.UNSUPPORTED_VERSION, b.say("tela do futuro").error?.reason)
        assertTrue(b.executor.done.isEmpty())
    }

    @Test
    fun `IR-002_2 o mesmo texto da sempre o mesmo resultado`() {
        fun engine() = com.elonext.poco.instant.registry.CommandRegistry.bundled().let {
            com.elonext.poco.instant.intent.FastIntentEngine(it, com.elonext.poco.instant.language.AliasDictionary.bundled())
        }
        val (one, other) = engine() to engine()
        for (text in sentences.values + listOf("abre o free fair", "xyz abc", "não abre o zap")) {
            val first: Interpretation = one.interpret(text)
            repeat(20) { assertEquals(text, first, one.interpret(text)) }
            assertEquals(text, first, other.interpret(text))
        }
    }

    @Test
    fun `IR-004_1 siglas e apelidos obrigatorios`() = runBlocking {
        val b = Bench(FakeApps(WHATSAPP, FREE_FIRE, INSTAGRAM, YOUTUBE))
        for ((alias, app) in mapOf("zap" to WHATSAPP, "FF" to FREE_FIRE, "insta" to INSTAGRAM, "YT" to YOUTUBE)) {
            b.executor.done.clear()
            b.say("abre $alias")
            assertEquals(alias, app, (b.executor.done.single() as Action.OpenApp).app)
        }
        assertEquals("panel.settings", b.say("abre config").commandId)
    }

    @Test
    fun `IR-019_2 apelido novo e catalogo novo valem com o cache cheio`() = runBlocking {
        val b = Bench()
        repeat(2) { assertEquals("app.open", b.say("abre o insta").commandId) }
        assertTrue(b.engine.diagnostics().events.last().cached)
        b.engine.addAlias("insta", "youtube")
        b.executor.done.clear()
        b.say("abre o insta")
        assertEquals(YOUTUBE, (b.executor.done.single() as Action.OpenApp).app)
    }

    @Test
    fun `IR-020_1 e IR-018_3 criar o motor nao le nada e em repouso nao ha thread propria`() = runBlocking {
        var reads = 0
        val content = object : AbstractList<CommandDefinition>() {
            override val size: Int get() { reads++; return 0 }
            override fun get(index: Int): CommandDefinition = error("vazio")
        }
        val packs = listOf(CommandPack(version = 1, commands = content))
        reads = 0
        fun threads() = Thread.getAllStackTraces().keys.map { it.name }.filterNot { it.startsWith("DefaultDispatcher") }.toSet()
        val before = threads()
        val b = Bench(packs = packs)
        assertEquals("catálogo e aplicativos só no primeiro uso", 0 to 0, reads to b.apps.reads)
        b.say("abre o zap")
        assertTrue(reads > 0)
        assertEquals(emptySet<String>(), threads() - before - "kotlinx.coroutines.DefaultExecutor")
    }

    @Test
    fun `IR-024 etapas separadas e lista de ausentes medida`() = runBlocking {
        val executor = FakeExecutor(answer = { ActionResult(ActionState.CONFIRMED, observed = 1).provenAfter(500) })
        val run = InstantBenchmark(MeasurementContext(MeasurementEnvironment.HOST_JVM, "teste", "teste", "0"), { Bench(executor = executor).engine }, FakeClock())
            .run(listOf("aumenta o volume", "que horas são"), rounds = 3, lookups = listOf("abre o aplicativo inexistente"))
        assertEquals(0, run.failures)
        assertEquals(9, run.total.samples)
        assertEquals(setOf(Stage.RECOGNITION, Stage.RESOLUTION, Stage.AUTHORIZATION, Stage.DISPATCH, Stage.CONFIRMATION, Stage.RESPONSE), run.stages.keys)
        assertEquals(3, run.stages.getValue(Stage.RESOLUTION).samples)
        assertEquals(0.5, run.stages.getValue(Stage.CONFIRMATION).p50Us, 1e-9)
        assertTrue(run.coldStartUs > 0 && run.warmStartUs > 0)
        assertFalse(run.representsPhysicalPoco)
    }

    @Test
    fun `IR-025_1 diagnostico traz erros recusas e compatibilidade`() = runBlocking {
        val b = Bench(FakeApps())
        b.say("abre o zap"); b.say("qual a minha senha"); b.say("xyz abc")
        val report = b.engine.exportDiagnostics()
        for (expected in listOf(InstantErrorCode.ACTION.name, "APP_NOT_INSTALLED", InstantErrorCode.FORBIDDEN.name, InstantErrorCode.NOT_UNDERSTOOD.name)) assertTrue("$expected em $report", expected in report)
        assertFalse("senha" in report || "xyz" in report)
        assertTrue(report, "unsupported" in report && "\"handler\"" in report)
        b.executor.blocked = ActionResult(ActionState.UNAVAILABLE, ActionReason.NO_HARDWARE)
        assertEquals(ActionReason.NO_HARDWARE.name, b.engine.diagnostics().unsupported["light.on"])
        b.executor.blocked = ActionResult(ActionState.UNAVAILABLE, ActionReason.BACKGROUND_RESTRICTED)
        assertTrue(b.engine.diagnostics().unsupported.isEmpty())
    }
}
