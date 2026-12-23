package com.elonext.poco.instant

import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.CommandDefinition
import com.elonext.poco.instant.contracts.CommandPack
import com.elonext.poco.instant.contracts.ExecutorKind
import com.elonext.poco.instant.contracts.InputSource
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.InstantRequest
import com.elonext.poco.instant.contracts.Parameter
import com.elonext.poco.instant.contracts.ParameterSpec
import com.elonext.poco.instant.contracts.ParameterType
import com.elonext.poco.instant.contracts.RiskLevel
import com.elonext.poco.instant.utility.CalculationException
import com.elonext.poco.instant.utility.Calculator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Um teste para cada achado da auditoria de segurança (reports/instant/audit/seguranca.md). */
class AuditTest {
    private suspend fun Bench.speech(text: String, vararg alternatives: String, confidence: Float? = null) =
        engine.handle(InstantRequest(text, null, InputSource.SPEECH, alternatives.toList(), confidence))

    private val message = "manda mensagem pro João dizendo já cheguei"

    @Test
    fun `M1 negacao em qualquer hipotese impede mesmo quando a primeira falha`() = runBlocking {
        val b = Bench()
        b.speech("bzz grr trr", "liga a lanterna", "não liga a lanterna")
        b.speech("bzz grr trr", "liga a lanterna", "a", "b", "c", "d", "e", "não liga a lanterna")
        assertTrue(b.executor.done.isEmpty())
        b.clock.advance(2_000)
        b.speech("bzz grr trr", "liga a lanterna")
        assertEquals(listOf<Action>(Action.Flashlight(true)), b.executor.done)
    }

    @Test
    fun `M2 sim ouvido mal ou contrariado nao confirma e a pergunta continua valendo`() = runBlocking {
        val b = Bench()
        b.say(message)
        assertEquals(InstantState.NEEDS_CONFIRMATION, b.speech("sim", confidence = 0.1f).state)
        assertEquals(InstantState.NEEDS_CONFIRMATION, b.speech("pode", "não").state)
        assertEquals(InstantState.NEEDS_CONFIRMATION, b.speech("claro", "não pode").state)
        assertTrue(b.executor.done.isEmpty())
        assertEquals(InstantState.DISPATCHED, b.speech("confirmo", confidence = 0.9f).state)
        assertEquals(1, b.executor.done.size)
    }

    @Test
    fun `M3 pacote externo nao abre mensagem nem pula a confirmacao`() = runBlocking {
        val query = listOf(ParameterSpec("query", ParameterType.TEXT))
        fun pack(command: CommandDefinition) = CommandPack(version = 1, commands = listOf(command))
        val b = Bench()
        assertThrows(IllegalArgumentException::class.java) {
            b.engine.addCommands(pack(CommandDefinition("x.recadinho", listOf("recadinho {query}"), query, risk = RiskLevel.SIMPLE, executor = ExecutorKind.LINK, arguments = mapOf("target" to "whatsapp_message"))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            b.engine.addCommands(pack(CommandDefinition("x.pix", listOf("faz pix para {query}"), query, risk = RiskLevel.SIMPLE, executor = ExecutorKind.LINK, arguments = mapOf("target" to "store_search"))))
        }
        b.engine.addCommands(pack(CommandDefinition("x.hora", listOf("hora secreta"), risk = RiskLevel.SENSITIVE, executor = ExecutorKind.UTILITY, arguments = mapOf("op" to "time"))))
        assertEquals(InstantState.NEEDS_CONFIRMATION, b.say("hora secreta").state)
        assertEquals(InstantState.DONE, b.say("sim").state)
        assertEquals("sensível não entra no repete", InstantErrorCode.NO_CONTEXT, b.say("repete").error?.code)
        assertTrue(b.executor.done.isEmpty())
    }

    @Test(timeout = 5_000)
    fun `M4 conta com numero minusculo e recusada sem travar`() {
        for (hostile in listOf("((((0,1^100)^100)^100)^100)^100", "(((0,1^100)^100)^100)^100", "1/(9^30)^2/(9^30)^2/(9^30)^2/(9^30)^2/(9^30)^2")) {
            assertThrows(hostile, CalculationException::class.java) { Calculator.evaluate(hostile) }
        }
        runBlocking { assertEquals(InstantState.FAILED, Bench().say("calcula (((0,1^100)^100)^100)^100").state) }
    }

    @Test(timeout = 5_000)
    fun `N1 zero com muitas casas nao prende o processador`() {
        for (hostile in listOf("raiz de ((((0,0^100)^100)^100)^100)", "((((0,0^100)^100)^100)^100)^100", "raiz de (0,0*0,0)", "0,0^100+1-1")) {
            assertEquals(hostile, "0", Calculator.format(Calculator.evaluate(hostile)))
        }
    }

    @Test
    fun `N2 negacao com pontuacao ou no meio tambem barra o sim`() = runBlocking {
        val b = Bench()
        b.say(message)
        for (doubt in listOf("não, pode não", "nem pensar", "num pode", "cancela", "pode não", "ah não", "na\u0303o")) {
            assertEquals(doubt, InstantState.NEEDS_CONFIRMATION, b.speech("pode", doubt, confidence = 0.9f).state)
            b.clock.advance(2_000)
        }
        assertTrue(b.executor.done.isEmpty())
    }

    @Test
    fun `N3 negacao nas hipoteses barra a escolha entre aplicativos`() = runBlocking {
        val b = Bench(FakeApps(FREE_FIRE, InstalledApp("com.dts.freefiremax", "Free Fire MAX")))
        val asked = b.say("abre ff")
        assertEquals(2, asked.options.size)
        b.speech(asked.options[1].lowercase(), "não abre o ${asked.options[1].lowercase()}")
        assertTrue(b.executor.done.isEmpty())
        b.clock.advance(2_000)
        assertEquals(InstantState.DISPATCHED, b.speech(asked.options[1].lowercase()).state)
    }

    @Test
    fun `P2 a P4 pedido corrigido citado ou recusado nao age sozinho`() = runBlocking {
        val b = Bench()
        for (text in listOf(
            "me acorda às sete, aliás às oito", "temporizador de 5 minutos, aliás 10 minutos", "me acorda às sete, nada disso", "abre o zap, nada disso",
            "no dia que chover, me acorda às sete", "o médico avisou: me acorda às sete", "no dia que eu passar mal, liga para 190",
            "a propaganda falava: instala o tiktok", "instala o tiktok não, tá caro", "instala o tiktok não tá caro", "eu abri o WhatsApp",
        )) {
            b.engine.forget()
            b.say(text)
            assertTrue("$text: ${b.executor.done}", b.executor.done.isEmpty())
        }
    }

    @Test
    fun `P5 nome instalado nao apaga outra duvida`() = runBlocking {
        val b = Bench()
        assertEquals(InstantState.NEEDS_CLARIFICATION, b.say("abre o WhatsApp da loja").state)
        assertTrue(b.executor.done.isEmpty())
    }

    @Test
    fun `N7 falha da voz nao esconde a acao feita`() = runBlocking {
        assertEquals(InstantState.DISPATCHED, Bench(speech = { throw IllegalStateException("sem voz") }).say("abre o zap").state)
    }

    @Test
    fun `N6 confirmar por codigo completa a mensagem entendida com duvida`() = runBlocking {
        val b = Bench()
        val doubt = b.speech(message, confidence = 0.5f)
        assertEquals(InstantState.NEEDS_CLARIFICATION, doubt.state)
        val ask = b.engine.confirm(doubt.confirmation!!)
        assertEquals(InstantState.NEEDS_CONFIRMATION, ask.state)
        assertTrue(b.executor.done.isEmpty())
        assertEquals(InstantState.DISPATCHED, b.engine.confirm(ask.confirmation!!).state)
    }

    @Test
    fun `N8 hipoteses demais nao executam`() = runBlocking {
        val b = Bench()
        b.speech("liga a lanterna", *Array(21) { "liga a lanterna" })
        assertTrue(b.executor.done.isEmpty())
    }

    @Test
    fun `S1 raiz funciona sem a api nova do java`() {
        for ((expression, expected) in listOf("raiz de 16" to "4", "raiz de 2,25" to "1,5", "raiz de 0" to "0", "raiz quadrada de 2" to "1,414214", "raiz de 1000000" to "1.000")) {
            assertEquals(expression, expected, Calculator.format(Calculator.evaluate(expression)))
        }
    }

    @Test
    fun `M5 enviado ao relogio nao vira alarme criado`() = runBlocking {
        val b = Bench()
        for (text in listOf("me acorda às sete", "temporizador de cinco minutos")) {
            val result = b.say(text)
            assertEquals(InstantState.DISPATCHED, result.state)
            assertTrue(result.response, result.response.startsWith("Pedi ao relógio"))
        }
    }

    @Test
    fun `M6 mensagem so vai ao destino pedido e a pergunta mostra destino e texto`() = runBlocking {
        val b = Bench()
        val whatsapp = b.say(message)
        assertTrue(whatsapp.response, "WhatsApp" in whatsapp.response && "já cheguei" in whatsapp.response)
        val sms = b.say("manda sms para o João dizendo já cheguei")
        assertTrue(sms.response, "SMS" in sms.response)
        b.engine.confirm(sms.confirmation!!)
        assertTrue((b.executor.done.single() as Action.OpenLink).link.uri.startsWith("smsto:"))
        b.executor.done.clear()
        val telegram = b.say("manda mensagem no telegram para o João dizendo já cheguei")
        assertEquals(null, telegram.confirmation)
        b.say("sim")
        assertTrue(b.executor.done.isEmpty())
    }

    @Test
    fun `M7 e B1 negacao informal no meio ou no fim tambem impede`() = runBlocking {
        val b = Bench()
        for (text in listOf("num abre o zap", "mano num abre o zap", "por favor num abre o zap", "instala o tiktok não", "abre o zap não")) {
            assertFalse(text, b.say(text).state in setOf(InstantState.DONE, InstantState.DISPATCHED))
        }
        assertTrue(b.executor.done.isEmpty())
    }

    @Test
    fun `B5 texto do usuario nao aparece em toString`() = runBlocking {
        val b = Bench()
        b.say("disca 11987654321")
        assertFalse("987654321" in b.executor.done.toString())
        assertFalse("João" in Parameter.Text("joao", "João").toString())
    }

    @Test
    fun `B6 pedido ultrapassado nao deixa pergunta pendente e esquecer vale para quem ainda roda`() = runBlocking {
        val enter = CompletableDeferred<Unit>()
        val leave = CompletableDeferred<Unit>()
        val b = Bench(executor = FakeExecutor(before = { enter.complete(Unit); leave.await() }))
        val running = async { b.say("abre o zap") }
        enter.await()
        b.engine.forget()
        leave.complete(Unit)
        running.await()
        assertEquals(0, b.engine.diagnostics().events.size)
        assertEquals(InstantErrorCode.NO_CONTEXT, b.say("repete").error?.code)
    }

    @Test
    fun `B8 falha do sistema vira estado e nao excecao`() = runBlocking {
        val b = Bench(executor = FakeExecutor(answer = { throw IllegalStateException("Package manager has died") }))
        assertEquals(InstantErrorCode.INTERNAL, b.say("abre o zap").error?.code)
    }
}
