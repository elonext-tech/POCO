package com.elonext.poco.instant

import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.AudioStream
import com.elonext.poco.instant.contracts.CommandDefinition
import com.elonext.poco.instant.contracts.CommandPack
import com.elonext.poco.instant.contracts.ExecutorKind
import com.elonext.poco.instant.contracts.InputSource
import com.elonext.poco.instant.contracts.InstantRequest
import com.elonext.poco.instant.contracts.MediaCommand
import com.elonext.poco.instant.contracts.SystemPanel
import com.elonext.poco.instant.contracts.VolumeChange
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstantEngineTest {
    private fun volume(change: VolumeChange) = Action.Volume(AudioStream.MEDIA, change)

    @Test
    fun `os comandos obrigatorios chegam a acao certa`() = runBlocking {
        val b = Bench()
        val expected = linkedMapOf(
            "Abre o Zap." to Action.OpenApp(WHATSAPP), "Abre WhatsApp." to Action.OpenApp(WHATSAPP),
            "Abre FF." to Action.OpenApp(FREE_FIRE), "Abre Free Fire." to Action.OpenApp(FREE_FIRE),
            "Abre Instagram." to Action.OpenApp(INSTAGRAM), "Abre YouTube." to Action.OpenApp(YOUTUBE),
            "Abre a câmera." to Action.OpenPanel(SystemPanel.CAMERA), "Abre configurações." to Action.OpenPanel(SystemPanel.SETTINGS),
            "Liga a lanterna." to Action.Flashlight(true), "Desliga a lanterna." to Action.Flashlight(false),
            "Aumenta o volume." to volume(VolumeChange.Step(1)), "Baixa o volume." to volume(VolumeChange.Step(-1)),
            "Coloca o volume em 30%." to volume(VolumeChange.Percent(30)),
            "Pausa a música." to Action.Media(MediaCommand.PAUSE), "Próxima música." to Action.Media(MediaCommand.NEXT),
            "Coloca um temporizador de cinco minutos." to Action.Timer(300),
        )
        for ((text, action) in expected) {
            b.executor.done.clear()
            assertEquals(text, InstantState.DISPATCHED, b.say(text).state)
            assertEquals(text, listOf(action), b.executor.done.toList())
        }
        b.executor.done.clear()
        assertEquals("São 14h05.", b.say("Que horas são?").response)
        assertEquals("Hoje é quarta-feira, 23 de dezembro de 2026.", b.say("Qual é a data de hoje?").response)
        assertEquals("Dá 300.", b.say("Calcula 25 vezes 12.").response)
        assertEquals("Dá 30.", b.say("Quanto é 15% de 200?").response)
        val missing = b.say("Abre um aplicativo inexistente.")
        assertEquals(InstantState.UNAVAILABLE to ActionReason.APP_NOT_INSTALLED, missing.state to missing.error?.reason)
        assertEquals("Não há nada em andamento para cancelar.", b.say("Cancela o comando anterior.").response)
        assertEquals(InstantState.IGNORED, b.say("Não abre o WhatsApp.").state)
        assertTrue(b.executor.done.isEmpty())
    }

    @Test
    fun `a resposta acompanha o resultado e nunca antecipa o sucesso`() = runBlocking {
        val b = Bench()
        assertEquals("Abrindo o WhatsApp.", b.say("abre o zap").response)
        b.executor.answer = { ActionResult(ActionState.CONFIRMED, observed = 33) }
        assertTrue(b.say("volume em 30%").response.contains("33%"))
        b.executor.answer = { ActionResult(ActionState.UNAVAILABLE, ActionReason.VOLUME_FIXED) }
        val refused = b.say("aumenta o volume")
        assertEquals(InstantState.UNAVAILABLE, refused.state)
        assertEquals("Este aparelho não permite mudar esse volume.", refused.response)
        b.executor.blocked = ActionResult(ActionState.UNAVAILABLE, ActionReason.BACKGROUND_RESTRICTED)
        b.executor.done.clear()
        assertEquals(InstantErrorCode.ACTION, b.say("abre o zap").error?.code)
        assertTrue(b.executor.done.isEmpty())
    }

    @Test
    fun `sensivel espera confirmacao unica com prazo e proibido nunca passa`() = runBlocking {
        val b = Bench()
        val asked = b.say("manda mensagem no zap pro João dizendo já cheguei")
        assertEquals(InstantState.NEEDS_CONFIRMATION, asked.state)
        assertTrue(b.executor.done.isEmpty())
        assertEquals(InstantState.DISPATCHED, b.engine.confirm(asked.confirmation!!).state)
        assertTrue(b.executor.done.single() is Action.OpenLink)
        assertEquals(InstantErrorCode.CONFIRMATION_EXPIRED, b.engine.confirm(asked.confirmation).error?.code)

        b.executor.done.clear()
        b.say("manda mensagem no zap pro João dizendo já cheguei")
        b.clock.advance(21_000)
        assertFalse(b.say("sim").state == InstantState.DISPATCHED)
        b.say("manda mensagem no zap pro João dizendo já cheguei")
        assertEquals(InstantState.CANCELLED, b.say("não").state)
        assertFalse(b.say("sim").state == InstantState.DISPATCHED)
        val old = b.say("manda mensagem no zap pro João dizendo já cheguei").confirmation!!
        b.say("que horas são")
        assertEquals(InstantState.REFUSED, b.engine.confirm(old).state)
        assertEquals(InstantState.REFUSED, b.say("qual é a minha senha").state)
        assertEquals(InstantState.REFUSED, b.say("desbloqueia o celular").state)
        assertEquals(InstantErrorCode.NOT_IMPLEMENTED, b.say("faz um pix de 50 reais").error?.code)
        assertTrue(b.executor.done.isEmpty())
    }

    @Test
    fun `contexto resolve o outro o mais e o repete e nunca repete o sensivel`() = runBlocking {
        val b = Bench(FakeApps(WHATSAPP, BUSINESS, FREE_FIRE))
        assertEquals(InstantErrorCode.NO_CONTEXT, b.say("repete").error?.code)
        assertEquals(InstantErrorCode.NO_CONTEXT, b.say("aumenta mais").error?.code)
        b.say("abre o whatsapp")
        b.say("agora abre o outro")
        b.say("aumenta o volume da chamada")
        b.say("aumenta mais")
        b.say("repete")
        val up = Action.Volume(AudioStream.CALL, VolumeChange.Step(1))
        assertEquals(listOf(Action.OpenApp(WHATSAPP), Action.OpenApp(BUSINESS), up, up, up), b.executor.done.toList())
        b.engine.confirm(b.say("manda mensagem no zap pro João dizendo já cheguei").confirmation!!)
        b.executor.done.clear()
        b.say("repete")
        assertEquals("repete o último comando simples, nunca a mensagem", listOf<Action>(up), b.executor.done.toList())
        b.clock.advance(121_000)
        assertEquals(InstantErrorCode.NO_CONTEXT, b.say("repete").error?.code)
        b.say("aumenta o volume")
        b.engine.forget()
        assertEquals(InstantErrorCode.NO_CONTEXT, b.say("repete").error?.code)
    }

    @Test
    fun `o mesmo pedido executa uma vez e a repeticao intencional executa de novo`() = runBlocking {
        val b = Bench()
        val results = List(20) { async { b.say("liga a lanterna", "fala-1") } }.awaitAll()
        assertEquals(1, b.executor.done.size)
        assertEquals(19, results.count { it.error?.code == InstantErrorCode.DUPLICATE })
        b.hear("aumenta o volume"); b.hear("aumenta o volume")
        assertEquals(2, b.executor.done.size)
        b.clock.advance(900)
        b.hear("aumenta o volume")
        b.say("aumenta o volume"); b.say("aumenta o volume")
        assertEquals(5, b.executor.done.size)
        assertEquals(InstantState.IGNORED, b.engine.handle(InstantRequest("abre o zap", source = InputSource.SPEECH, final = false)).state)
        assertEquals(5, b.executor.done.size)
    }

    @Test
    fun `hipoteses da voz ajudam mas uma negacao entre elas impede`() = runBlocking {
        val b = Bench()
        assertEquals(InstantState.DISPATCHED, b.hear("bzz grr trr", null, "liga a lanterna").state)
        b.executor.done.clear()
        assertEquals(InstantState.NEEDS_CLARIFICATION, b.hear("abre o whatsapp", null, "não abre o whatsapp").state)
        assertEquals(InstantState.NEEDS_CLARIFICATION, b.engine.handle(InstantRequest("abre o zap", source = InputSource.SPEECH, transcriptionConfidence = 0.2f)).state)
        assertTrue(b.executor.done.isEmpty())
    }

    @Test
    fun `cancelar interrompe a acao em curso`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val b = Bench(executor = FakeExecutor(before = { started.complete(Unit); awaitCancellation() }))
        val running = async { b.say("abre o zap") }
        started.await()
        assertEquals(InstantState.CANCELLED, b.say("cancela o comando anterior").state)
        assertEquals(InstantState.CANCELLED, running.await().state)
        assertTrue(b.executor.done.isEmpty())
        b.executor.before = {}
        assertEquals("a vaga volta", InstantState.DISPATCHED, b.say("abre o zap").state)
    }

    @Test
    fun `cancelamento de quem chama e repassado e libera a vaga`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val b = Bench(executor = FakeExecutor(before = { started.complete(Unit); awaitCancellation() }))
        val job = launch { b.say("abre o zap"); error("não deveria chegar aqui") }
        started.await(); job.cancelAndJoin()
        b.executor.before = {}
        assertEquals(InstantState.DISPATCHED, b.say("abre o zap").state)
    }

    @Test
    fun `executor travado termina por prazo`() = runBlocking {
        val b = Bench(executor = FakeExecutor(before = { awaitCancellation() }), config = InstantConfig(actionTimeoutMs = 50))
        val result = b.say("abre o zap")
        assertEquals(InstantState.FAILED to InstantError(InstantErrorCode.TIMEOUT, ActionReason.TIMEOUT), result.state to result.error)
    }

    @Test
    fun `respeita a admissao do poco engine`() = runBlocking {
        val host = FakeHost(ResourcePolicy.CONSERVATIVE)
        val b = Bench(host = host)
        val slot = host.governor.admit(WorkRequest("outro pilar", WorkPriority.USER_VISIBLE, 1)) as AutoCloseable
        assertEquals(InstantErrorCode.BUSY, b.say("abre o zap").error?.code)
        slot.close()
        assertEquals(InstantState.DISPATCHED, b.say("abre o zap").state)
    }

    @Test
    fun `varias opcoes sao perguntadas e a escolha abre a certa`() = runBlocking {
        val b = Bench(FakeApps(com.elonext.poco.instant.contracts.InstalledApp("a.a", "Bloco de Notas"), com.elonext.poco.instant.contracts.InstalledApp("b.b", "Bloco de Notas")))
        val asked = b.say("abre o bloco de notas")
        assertEquals(InstantState.NEEDS_CLARIFICATION, asked.state)
        assertEquals(2, asked.options.size)
        assertEquals(InstantState.DISPATCHED, b.say("o segundo").state)
        assertEquals("b.b", (b.executor.done.single() as Action.OpenApp).app.packageName)
    }

    @Test
    fun `cache some quando o aplicativo muda e nao guarda texto livre nem sensivel`() = runBlocking {
        val b = Bench()
        b.say("abre o zap"); b.say("abre o zap")
        assertTrue(b.engine.diagnostics().events.last().cached)
        b.apps.change(INSTAGRAM)
        assertEquals("nunca abre o que foi removido", ActionReason.APP_NOT_INSTALLED, b.say("abre o zap").error?.reason)
        b.apps.change(WHATSAPP)
        assertEquals(InstantState.DISPATCHED, b.say("abre o zap").state)
        repeat(2) { b.say("procura vídeo de gol no youtube") }
        assertFalse(b.engine.diagnostics().events.last().cached)
        repeat(2) { b.say("manda mensagem no zap pro João dizendo já cheguei") }
        assertFalse(b.engine.diagnostics().events.last().cached)
    }

    @Test
    fun `comando e apelido novos entram sem reconstruir o nucleo`() = runBlocking {
        val b = Bench()
        b.engine.addAlias("verdinho", "whatsapp")
        assertEquals(InstantState.DISPATCHED, b.say("abre o verdinho").state)
        val pack = CommandPack(1, commands = listOf(CommandDefinition("casa.brilho", listOf("mexer no brilho"), executor = ExecutorKind.PANEL, arguments = mapOf("panel" to "DISPLAY"))))
        b.engine.addCommands(pack)
        assertEquals(InstantState.DISPATCHED, b.say("quero mexer no brilho").state)
        assertEquals(Action.OpenPanel(SystemPanel.DISPLAY), b.executor.done.last())
        assertEquals("o apelido continua valendo", InstantState.DISPATCHED, b.say("abre o verdinho").state)
    }

    @Test
    fun `so o pedido complexo chega ao especialista`() = runBlocking {
        val neural = FakeSpecialist { "texto" }
        val knowledge = FakeSpecialist { error("quebrou") }
        val b = Bench(neural = neural, knowledge = knowledge)
        listOf("abre o zap", "liga a lanterna", "quanto é 2 mais 2", "não abre o zap", "aumenta o volume").forEach { b.say(it) }
        assertTrue(neural.asked.isEmpty() && knowledge.asked.isEmpty())
        val written = b.say("escreve um texto sobre a chuva")
        assertEquals(Handler.NEURAL_ENGINE to "texto", written.handler to written.response)
        assertEquals(InstantErrorCode.SPECIALIST_FAILED, b.say("quem descobriu o Brasil").error?.code)
        assertEquals(InstantErrorCode.SPECIALIST_UNAVAILABLE, Bench().say("quem descobriu o Brasil").error?.code)
        assertEquals(InstantErrorCode.SPECIALIST_UNAVAILABLE, Bench(neural = FakeSpecialist("sem modelo")).say("escreve um texto sobre a chuva").error?.code)
    }

    @Test
    fun `criar o motor nao le nem registra nada e encerrar libera tudo`() = runBlocking {
        val b = Bench()
        assertEquals(0, b.apps.reads + b.apps.observers)
        assertNull(b.engine.warmUp())
        assertEquals("aquecer só lê o catálogo de comandos", 0, b.apps.reads + b.apps.observers)
        b.say("abre o zap")
        assertEquals(1, b.apps.observers)
        b.engine.close()
        assertEquals(0, b.apps.observers)
        assertEquals(InstantErrorCode.ENGINE_CLOSED, b.say("abre o zap").error?.code)
        assertEquals(1, b.executor.done.size)
        assertEquals(0, b.apps.observers)
    }

    @Test
    fun `diagnostico nao contem o que o usuario disse e pode ser apagado`() = runBlocking {
        val spoken = ArrayList<String>()
        val b = Bench(speech = { spoken += it })
        val secrets = listOf("Fulano", "987654321", "segredo", "WhatsApp", "zap")
        b.say("abre o zap"); b.say("disca 987654321"); b.say("procura segredo no youtube"); b.say("manda mensagem pro Fulano"); b.say("abre o segredo")
        val export = b.engine.exportDiagnostics()
        secrets.forEach { assertFalse(it, export.contains(it, ignoreCase = true)) }
        assertTrue(export.contains("app.open") && export.contains("RECOGNITION"))
        assertEquals(5, spoken.size)
        repeat(200) { b.say("que horas são") }
        assertEquals(InstantLimits.of(b.host.policy.value).history, b.engine.diagnostics().events.size)
        b.engine.forget()
        assertEquals(0, b.engine.diagnostics().handled)
    }

    @Test
    fun `resultado traz tempo por etapa`() = runBlocking {
        val result = Bench().say("abre o zap")
        assertEquals(setOf(Stage.RECOGNITION, Stage.RESOLUTION, Stage.AUTHORIZATION, Stage.DISPATCH, Stage.RESPONSE), result.stagesNs.keys)
        assertTrue(result.totalNs >= result.stagesNs.values.sum())
        assertNotNull(result.requestId)
    }

    @Test
    fun `entrada hostil nao executa nada`() = runBlocking {
        val b = Bench()
        listOf("", "   ", "\u0000\u0007", "😀".repeat(50), "a".repeat(100_000), "abre ".repeat(20_000), "'; rm -rf / #", "intent:#Intent;end", "{app}", "<abrir> {app}").forEach { b.say(it) }
        assertTrue(b.executor.done.toString(), b.executor.done.isEmpty())
    }
}
