package com.elonext.poco.voice.audio

import com.elonext.poco.voice.audio.EchoDecision.DOUBTFUL
import com.elonext.poco.voice.audio.EchoDecision.ECHO
import com.elonext.poco.voice.audio.EchoDecision.USER
import com.elonext.poco.voice.contracts.CaptureEffects
import com.elonext.poco.voice.contracts.EffectState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoAndInterruptionTest {
    private val reply = "Posso abrir a câmera ou a galeria. Qual das duas você prefere usar agora?"

    /** Resposta de 5 s tocada em 10 s. */
    private fun spoken(text: String = reply, ms: Long = 5_000) = EchoGuard().apply { started(text, 10_000); ended(10_000 + ms) }
    private fun assertVerdict(decision: EchoDecision, reason: EchoReason, v: EchoVerdict) { assertEquals(reason, v.reason); assertEquals(decision, v.decision) }

    @Test fun `resposta falada pelo ELONEXT nao vira comando, contra TTS reconhecido como comando`() {
        assertVerdict(ECHO, EchoReason.SPOKEN_TEXT, spoken().judge("posso abrir a camera ou a galeria qual das duas você prefere usar agora", 10_050, 15_200))
        // Reconhecedor erra letras e uma palavra do meio.
        assertVerdict(ECHO, EchoReason.SPOKEN_TEXT, spoken().judge("posso abrir a câmara ou a galera qual das duas você prefere usar agora", 10_100, 15_300))
        assertVerdict(ECHO, EchoReason.SPOKEN_TEXT, spoken("Pronto.", 600).judge("pronto", 10_050, 10_700))
        assertVerdict(ECHO, EchoReason.SPOKEN_TEXT, spoken("Abrindo a câmera.", 1_200).judge("abrindo a câmera", 10_050, 11_300))
    }

    /** Transcrição real do Kroko para uma resposta lida pelo Supertonic, em 24/12/2026. */
    @Test fun `palavras juntadas pelo reconhecedor continuam sendo eco`() {
        assertVerdict(ECHO, EchoReason.SPOKEN_TEXT, spoken("Abre o jogo FF ou o Free Fire Max?", 2_600).judge("Abre um jogo FFO Free Fire Max", 10_150, 12_750))
        assertEquals(USER, spoken("Abre o jogo FF ou o Free Fire Max?", 2_600).judge("abre o WhatsApp", 11_400, 12_750).decision)
    }

    @Test fun `pedaco da resposta no momento certo e eco, mesmo com a fala ainda tocando`() {
        val known = EchoGuard().apply { started(reply, 10_000, expectedMs = 5_000) }
        assertVerdict(ECHO, EchoReason.SPOKEN_TEXT, known.judge("posso abrir a câmera ou", 10_050, 11_700))
        val estimated = EchoGuard().apply { started(reply, 10_000) }
        assertVerdict(ECHO, EchoReason.SPOKEN_TEXT, estimated.judge("posso abrir a câmera ou", 10_050, 11_700))
    }

    @Test fun `comando logo depois da resposta vale, mesmo com as mesmas palavras`() {
        assertVerdict(USER, EchoReason.AFTER_SPEECH, spoken().judge("abrir a câmera", 15_200, 16_200))
        assertVerdict(USER, EchoReason.NOT_SPEAKING, spoken().judge("a câmera", 16_000, 16_700))
        assertVerdict(USER, EchoReason.AFTER_SPEECH, spoken("Quer abrir a câmera?", 1_400).judge("quer abrir a câmera", 11_450, 12_600))
        // Palavra curta dentro da cauda, igual ao fim da resposta: pergunta, não descarta.
        assertVerdict(DOUBTFUL, EchoReason.SHARED_WORDS, spoken().judge("agora", 15_050, 15_400))
    }

    @Test fun `comando por cima da resposta nunca e chamado de eco`() {
        assertEquals(USER, spoken().judge("abra a galeria", 13_000, 14_000).decision)
        assertEquals(USER, spoken().judge("abrir a câmera", 13_300, 14_300).decision)
        assertVerdict(USER, EchoReason.DIFFERENT_WORDS, spoken().judge("pare de falar", 12_000, 12_900))
        assertVerdict(USER, EchoReason.OTHER_MOMENT, spoken().judge("abrir a câmera", 11_900, 12_900))
        for (start in 10_000L..15_500L step 100) for (command in listOf("a câmera", "galeria", "cancelar", "abre a câmera", "liga a lanterna")) {
            val v = spoken().judge(command, start, start + 700)
            assertTrue("$command em $start: $v", v.decision != ECHO)
        }
    }

    @Test fun `eco misturado com comando devolve o comando`() {
        val v = spoken("Abrindo a câmera frontal", 1_600).judge("abrindo a câmera frontal toca uma música", 10_050, 13_000)
        assertVerdict(USER, EchoReason.MIXED, v)
        assertEquals("toca uma música", v.withoutEcho)
        val one = spoken("Abrindo a câmera frontal", 1_600).judge("abrindo a câmera frontal pare", 10_050, 12_100)
        assertVerdict(DOUBTFUL, EchoReason.MIXED, one)
        assertEquals("pare", one.withoutEcho)
        assertFalse(v.toString().contains("música"))
    }

    @Test fun `resposta interrompida nao explica o que nao chegou a tocar`() {
        val guard = EchoGuard().apply { started(reply, 10_000, expectedMs = 5_000); ended(11_000, completed = false) }
        assertEquals(USER, guard.judge("prefere usar agora", 10_900, 11_400).decision)
        assertTrue(guard.audible(11_300)); assertFalse(guard.audible(11_600))
    }

    @Test fun `eco que atravessa duas falas seguidas e reconhecido`() {
        val guard = EchoGuard().apply { started("Abrindo a câmera.", 10_000); ended(11_200); started("Diga se quiser gravar um vídeo.", 11_250); ended(13_400) }
        assertVerdict(ECHO, EchoReason.SPOKEN_TEXT, guard.judge("abrindo a câmera diga se quiser gravar um vídeo", 10_050, 13_500))
    }

    @Test fun `memoria do eco e limitada e nada reconhecido volta como duvida`() {
        val guard = EchoGuard()
        assertEquals(USER, guard.judge("abre a câmera", 0, 900).decision)
        repeat(1_000) { guard.started("fala numero $it", it * 1_000L); guard.ended(it * 1_000L + 900) }
        assertFalse(guard.audible(900_000)); assertTrue(guard.audible(999_100))
        assertVerdict(DOUBTFUL, EchoReason.NOTHING_RECOGNIZED, guard.judge(" ... ", 999_100, 999_200))
        guard.clear(); assertFalse(guard.audible(999_100))
    }

    // Interrupção

    private val echoOn = CaptureEffects(echoCanceller = EffectState.ON)

    @Test fun `voz sustentada por cima interrompe e devolve o comeco da fala`() {
        val d = BargeInDetector().apply { begin(echoOn) }
        repeat(40) { assertNull(d.accept(Sounds.frame(it, Sounds.vowel(512, 0.004f)), 0.7f)) }
        var hit: BargeIn? = null
        var at = 40
        while (hit == null && at < 60) { hit = d.accept(Sounds.frame(at, Sounds.vowel(512, 0.05f)), 0.95f); at++ }
        assertNotNull(hit)
        assertTrue("em menos de 300 ms", at - 40 <= 9)
        val positions = hit!!.frames.map { it.position / 512 }
        assertTrue("guarda mais de 300 ms antes da fala", positions.first() <= 30)
        assertEquals((positions.first() until at).toList(), positions)
        assertNull("avisa uma vez", d.accept(Sounds.frame(at, Sounds.vowel(512, 0.05f)), 0.95f))
    }

    @Test fun `eco residual, ruido forte e estalos nao interrompem`() {
        val echo = BargeInDetector().apply { begin(echoOn) }
        // Sobra de eco com cara de voz, oscilando 3 dB.
        repeat(600) { assertNull(echo.accept(Sounds.frame(it, Sounds.vowel(512, if (it % 7 < 3) 0.014f else 0.01f)), 0.95f)) }
        val noise = BargeInDetector().apply { begin(echoOn) }
        repeat(600) { assertNull(noise.accept(Sounds.frame(it, Sounds.noise(512, if (it > 50) 0.2f else 0.001f, it)), 0.2f)) }
        val clicks = BargeInDetector().apply { begin(echoOn) }
        repeat(600) { assertNull(clicks.accept(Sounds.frame(it, Sounds.vowel(512, if (it % 10 < 3) 0.2f else 0.001f)), if (it % 10 < 3) 0.99f else 0.01f)) }
    }

    @Test fun `sem cancelador ligado de fato a conversa e em turnos`() {
        for (state in listOf(EffectState.OFF, EffectState.FAILED, EffectState.UNSUPPORTED)) {
            val d = BargeInDetector().apply { begin(CaptureEffects(echoCanceller = state)) }
            assertEquals(ConversationMode.HALF_DUPLEX, d.mode)
            repeat(100) { assertNull(d.accept(Sounds.frame(it, Sounds.vowel(512, 0.2f)), 1f)) }
        }
        assertEquals(ConversationMode.DUPLEX, ConversationMode.of(echoOn))
    }

    @Test fun `cada resposta comeca sem heranca da anterior`() {
        val d = BargeInDetector().apply { begin(echoOn) }
        repeat(30) { d.accept(Sounds.frame(it, Sounds.vowel(512, 0.3f)), 0.9f) }
        d.begin(echoOn)
        repeat(12) { d.accept(Sounds.frame(it, FloatArray(512)), 0f) }
        assertNotNull((12 until 30).firstNotNullOfOrNull { d.accept(Sounds.frame(it, Sounds.vowel(512, 0.05f)), 0.9f) })
    }
}
