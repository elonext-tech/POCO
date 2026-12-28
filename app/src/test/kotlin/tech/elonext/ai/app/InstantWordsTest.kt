package tech.elonext.ai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import tech.elonext.ai.agent.DeviceCommands
import tech.elonext.ai.agent.DeviceCommands.Kind
import tech.elonext.ai.agent.OtherWords.Reading
import tech.elonext.ai.language.Normalizer

class InstantWordsTest {
    private val words = InstantWords()

    private fun kind(said: String): Kind? =
        words.read(said)?.order?.let { DeviceCommands.parse(Normalizer().normalize(it)) }?.kind

    @Test fun `pedidos ditos de outro jeito viram a ordem que o assistente executa`() {
        assertEquals(Kind.OPEN_APP, kind("vai pro insta"))
        assertEquals(Kind.MEDIA, kind("Pula essa."))
        assertEquals(Kind.VOLUME, kind("Ativar modo silencioso."))
        assertEquals(Kind.SETTINGS, kind("ajustes"))
        assertEquals(Reading.Kind.STOP, words.read("Pára com isso!")?.kind)
    }

    @Test fun `o que foi negado nao e executado`() {
        for (s in listOf("Não abre o zap.", "Não liga a lanterna.", "Não precisa abrir o WhatsApp.", "Nunca abre o zap sozinho.")) {
            assertEquals(s, Reading.Kind.REFUSED, words.read(s)?.kind)
        }
    }

    @Test fun `ligacao mensagem pagamento e pergunta nunca saem daqui`() {
        for (s in listOf("Liga para a Ana", "Manda mensagem para a Ana", "Faz um pix de cem reais", "Desinstala o WhatsApp", "O que é bluetooth?", "Quem descobriu o Brasil?")) {
            val read = words.read(s)
            assertNull("$s -> ${read?.kind} ${read?.order}", read)
        }
    }

    @Test fun `toda ordem produzida e entendida e nao pede confirmacao`() {
        for (s in listOf("próxima música", "música anterior", "pausa a música", "toca uma música", "aumenta o volume", "diminui o volume", "silencia o som",
            "liga a lanterna", "desliga a lanterna", "abre as configurações do celular", "abre as configurações de wifi", "abre as configurações de bluetooth")) {
            val c = DeviceCommands.parse(Normalizer().normalize(s))
            assertNotNull(s, c)
            assertEquals(s, false, c!!.sensitive)
        }
    }
}
