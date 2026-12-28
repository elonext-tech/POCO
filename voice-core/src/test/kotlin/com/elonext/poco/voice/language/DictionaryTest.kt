package com.elonext.poco.voice.language

import com.elonext.poco.voice.FREE_FIRE
import com.elonext.poco.voice.WHATSAPP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DictionaryTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `cadastro alteracao e remocao persistem`() {
        val dir = File(folder.root, "voz")
        val first = PronunciationDictionary(FileVoiceStorage(dir))
        assertEquals(PronunciationChange.Saved, first.save(Pronunciation("Junho", setOf("junio", "júnio"), "Júnho")))
        val second = PronunciationDictionary(FileVoiceStorage(dir))
        assertEquals(setOf("junio"), second.all.single { it.name == "Junho" }.heardAs)
        assertEquals("oi Junho, tudo bem", SpokenLanguage(dictionary = { second }).prepare("oi junio, tudo bem").text)
        assertEquals(PronunciationChange.Saved, second.save(Pronunciation("Junho", setOf("jun ho"))))
        assertTrue(second.remove("junho"))
        assertFalse(second.remove("junho"))
        assertTrue(PronunciationDictionary(FileVoiceStorage(dir)).all.none { it.name == "Junho" })
        assertFalse(File(dir, "pronuncias.novo").exists())
    }

    @Test fun `ELONEXT e IT tem variacoes e it sozinho nao muda`() {
        val language = SpokenLanguage(dictionary = { PronunciationDictionary() })
        assertEquals("ELONEXT, abre o zap", language.prepare("elo next, abre o zap").text)
        assertEquals("chama o IT", language.prepare("chama o ai ti").text)
        assertEquals("Assisti It, a coisa", language.prepare("Assisti It, a coisa").text)
        assertEquals("vai ti embora", "vai ti embora", language.prepare("vai ti embora").text)
        assertEquals("élo néquist", PronunciationDictionary().spoken()["ELONEXT"])
    }

    @Test fun `colisao e recusada com explicacao e nada muda`() {
        val own = PronunciationDictionary()
        val before = own.all
        fun problem(vararg heard: String) = (own.save(Pronunciation("Robô", heard.toSet())) as PronunciationChange.Refused).also { assertTrue(it.detail.isNotBlank()) }.problem
        assertEquals(PronunciationProblem.EXISTING_APP, problem("zap"))
        assertEquals(PronunciationProblem.COMMAND_WORD, problem("abre tudo"))
        assertEquals(PronunciationProblem.COMMON_WORD, problem("casa"))
        for (reply in listOf("Sim!", "confirmo", "pode sim", "isso mesmo", "ok", "claro")) {
            assertEquals(PronunciationProblem.COMMAND_WORD, (own.save(Pronunciation(reply, setOf("dudu"))) as PronunciationChange.Refused).problem)
        }
        assertEquals(PronunciationProblem.COMMAND_WORD, problem("nunca mais"))
        assertEquals(PronunciationProblem.COMMAND_WORD, problem("não quero"))
        assertEquals(PronunciationProblem.COMMAND_WORD, (own.save(Pronunciation("abre o zap", setOf("dudu"))) as PronunciationChange.Refused).problem)
        assertEquals(PronunciationProblem.OTHER_NAME, problem("elonex"))
        assertEquals(PronunciationProblem.EMPTY, (own.save(Pronunciation("!!", emptySet())) as PronunciationChange.Refused).problem)
        assertEquals(before, own.all)
    }

    @Test fun `dicionario antigo nao pode transformar negacao em comando`() {
        val store = FileVoiceStorage(folder.root)
        store.write("pronuncias", """[{"name":"abre o zap","heardAs":["nunca mais"]}]""".encodeToByteArray())
        val own = PronunciationDictionary(store)
        assertTrue(own.recovered)
        assertEquals("nunca mais", SpokenLanguage(dictionary = { own }).prepare("nunca mais").text)
    }

    @Test fun `arquivo estragado volta ao padrao e avisa`() {
        val store = FileVoiceStorage(folder.root)
        store.write("pronuncias", "{estragado".encodeToByteArray())
        val own = PronunciationDictionary(store)
        assertTrue(own.recovered)
        assertEquals(PronunciationDictionary.DEFAULTS, own.all)
    }

    @Test fun `vocabulario so tem o que existe e nomes exigem autorizacao`() {
        val words = ContextualVocabulary()
        words.apps(listOf(WHATSAPP, FREE_FIRE.copy(enabled = false)))
        assertTrue(words.entries().any { it.first == "zap" })
        assertTrue("aplicativo desativado não entra", words.entries().none { it.first == "FF" })
        assertTrue(words.exists("zap"))
        assertFalse(words.exists("efe efe"))
        assertFalse(words.people(listOf("Maria")))
        assertTrue(words.entries().none { it.second == VocabularySource.PERSON })
        words.allowPeople(true)
        assertTrue(words.people(listOf("Maria")))
        assertTrue(words.entries().any { it.first == "Maria" })
        words.allowPeople(false)
        assertTrue(words.entries().none { it.first == "Maria" })
        assertEquals(5, ContextualVocabulary(limit = 5).phrases().size)
    }
}
