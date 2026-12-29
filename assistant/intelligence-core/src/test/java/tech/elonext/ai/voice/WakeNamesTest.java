package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Several activation names, the two-letter "IT" among them. Transcripts, not audio: the recognizer is not exercised here. */
class WakeNamesTest {
    final WakeWord w = WakeWord.fromList(null);

    void wakes(String said, String command) {
        WakeWord.Match m = w.find(said);
        assertTrue(m.found, said);
        assertEquals(command, m.command, said);
    }

    @Test
    void everyNameWakesAndKeepsTheCommand() {
        wakes("IT, abre FF", "abre FF");
        wakes("Elonext, abre Zap", "abre Zap");
        wakes("Elonext, olha pra mim", "olha pra mim");
        wakes("Jarvis, que horas são?", "que horas são?");
        wakes("Javis que horas são?", "que horas são?");
        wakes("IT continua o que estava fazendo", "continua o que estava fazendo");
        wakes("Oi, Jarvis, bom dia", "bom dia");
        wakes("Ei, IT, me lembra do remédio", "me lembra do remédio");
        wakes("Jarvis", "");
        wakes("IT.", "");
        for (String s : new String[]{"Járvis", "Jarvi", "Jarves", "Garvis", "Djarvis", "Jáves", "Jarviz"}) wakes(s + ", abre o Zap", "abre o Zap");
    }

    @Test
    void itIsAcceptedInTheSpellingsRecognizersReturn() {
        for (String s : new String[]{"it", "It", "IT", "ity", "Aiti", "I.T.", "I T", "Ei ti", "Ai ti", "E ti", "É ti", "Iti", "Eiti"}) wakes(s + ", abre o Zap", "abre o Zap");
        for (String s : new String[]{"it", "Aiti", "Ai ti", "I T", "ity"}) wakes(s + " abre o Zap", "abre o Zap");
    }

    @Test
    void ordinarySpeechDoesNotWakeAnyName() throws Exception {
        List<String> said = new ArrayList<>(), wrong = new ArrayList<>();
        for (String l : Files.readAllLines(Paths.get(WakeNamesTest.class.getResource("/voice/wake-negatives.txt").toURI()), StandardCharsets.UTF_8))
            if (!l.isEmpty() && !l.startsWith("#")) said.add(l);
        assertTrue(said.size() >= 200, "falas " + said.size());
        for (String s : said) if (w.find(s).found) wrong.add(s + " → " + w.find(s));
        System.out.println("wake: " + said.size() + " falas comuns, " + wrong.size() + " falsos positivos " + wrong);
        // Known limit: "ele next" is how a recognizer also writes "Elonext"; it cannot be told apart by text.
        wrong.removeIf(s -> s.startsWith("ele next "));
        assertEquals(Collections.emptyList(), wrong);
    }

    /** Requests of the development sets, said without a name: none may wake the assistant. */
    @Test
    void requestsWithoutTheNameDoNotWake() throws Exception {
        Path dir = Files.isDirectory(Paths.get("test-fixtures")) ? Paths.get("test-fixtures") : Paths.get("../test-fixtures");
        List<String> wrong = new ArrayList<>(); int n = 0;
        for (String f : new String[]{"essencial-perguntas.tsv", "tool-routing.tsv", "semantic-cache-dev.tsv", "reasoning-bench.tsv", "rag-bench.tsv", "memory-taxonomy-dev.tsv", "translation-dev.tsv"})
            for (String l : Files.readAllLines(dir.resolve(f), StandardCharsets.UTF_8)) {
                if (l.startsWith("#")) continue;
                for (String c : l.split("\t")) if (c.contains(" ")) { n++; if (w.find(c).found) wrong.add(c); }
            }
        System.out.println("wake: " + n + " frases de desenvolvimento, " + wrong.size() + " falsos positivos " + wrong);
        assertTrue(n > 300, "frases " + n);
        assertEquals(Collections.emptyList(), wrong);
    }

    @Test
    void theStoredPreferenceAcceptsOneNameOrAList() {
        assertEquals(Arrays.asList("Elonext", "IT", "Jarvis", "Javis"), WakeWord.names(null));
        assertEquals(WakeWord.names(null), WakeWord.names("  "));
        assertEquals(Collections.singletonList("Aurora"), WakeWord.names("Aurora"));
        assertEquals(Arrays.asList("Aurora", "it"), WakeWord.names(" Aurora , it,, aurora;IT "));
        WakeWord old = WakeWord.fromList("Elonext");
        assertTrue(old.find("Elonext, que horas são").found);
        assertFalse(old.find("Jarvis, que horas são").found);
        assertFalse(old.find("IT, que horas são").found);
        assertTrue(WakeWord.fromList("IT").find("it, que horas são").found);
    }

    /** What the app's recognizer wrote when a voice said "Elonext, …" (SpokenCommandsIT). */
    @Test void theNameHeardWithTheLTurnedIntoU() {
        WakeWord w = WakeWord.fromList(null);
        assertEquals("abre o WhatsApp.", w.find("Eu Neste, abre o WhatsApp.").command);
        assertEquals("que dia é hoje?", w.find("Euneste, que dia é hoje?").command);
        assertEquals("abaixe o som.", w.find("Eu honesto, abaixe o som.").command);
        assertEquals("me lembra de comprar pão amanhã às 8.", w.find("Pelo honeste, me lembra de comprar pão amanhã às 8.").command);
        for (String no : new String[] {"Eu neste momento não posso", "Eu, neste caso, ia embora", "É honesto. Manda mensagem para o João", "Eu honestamente não sei", "Eu honesto não faria isso"})
            assertFalse(w.find(no).found, no);
        assertFalse(WakeWord.fromList("Aurora").find("Euneste, que dia é hoje?").found, "só vale para o nome Elonext");
    }

    /** What the recognizer really wrote for "IT" said by five voices: words of their own, so only a whole order after them makes them the name. */
    @Test
    void badlyWrittenItCountsOnlyBeforeAWholeOrder() {
        java.util.function.Predicate<String> order = t -> t.toLowerCase().matches("(?:liga a lanterna|aumenta o volume|que horas são|abre o (?:zap|ff))[?!.]*");
        for (String s : new String[] {"Haiti, liga a lanterna!", "Haiti aumenta o volume.", "Ei, Haiti, que horas são?", "E T. Abre o zap.", "E Tês liga a lanterna.", "Aeti, abre o FF.", "A te liga a lanterna."}) {
            assertTrue(w.find(s, order).found, s);
            assertFalse(w.find(s).found && !s.startsWith("E T."), "sem a conferência do pedido: " + s);
        }
        assertEquals("liga a lanterna!", w.find("Haiti, liga a lanterna!", order).command);
        for (String s : new String[] {"Haiti", "Haiti, que país lindo", "O Haiti liga a lanterna", "E te ligo amanhã", "E até que horas são", "E ter que horas são?", "A tia, que horas são?", "Eu vou, a te liga a lanterna"})
            assertFalse(w.find(s, order).found, s);
        assertFalse(WakeWord.fromList("Jarvis").find("Haiti, liga a lanterna", order).found, "sem IT na lista, não vale");
        assertTrue(w.maybe("Haiti, liga a lanterna"));
    }
}
