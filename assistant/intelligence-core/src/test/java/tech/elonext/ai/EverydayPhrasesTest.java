package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** The phrases the owner asked to work, written the way people type, with no model installed (JVM, not the device). */
class EverydayPhrasesTest {
    private final JdbcDb db = JdbcDb.memory();
    private Intelligence ai = open();
    private Intelligence open() { return new Intelligence(db, System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo")); }
    private Response ask(String q) { Response r = ai.handle(Request.text(q), null); System.out.println(q + "  →  " + r.toString().replace('\n', ' ')); return r; }
    private void says(String q, String part) { Response r = ask(q); assertTrue(r.text.toLowerCase(Locale.ROOT).contains(part.toLowerCase(Locale.ROOT)), q + " → " + r.text); }

    @Test void meaningOfAWordIsAnsweredAndTeachesNothing() {
        for (String[] c : new String[][]{{"O que significa vdd?", "\"verdade\""}, {"o que significa blz", "\"beleza\""}, {"oq significa tmj?", "\"tamo junto\""}, {"vc sabe o que quer dizer pq?", "\"porque\""}, {"o que quer dizer ngm?", "\"ninguém\""}})
            says(c[0], c[1]);
        assertTrue(ai.learning.list(10).isEmpty(), "nothing is learned from a question");
        assertEquals(Response.Route.CLARIFY, ask("o que significa bnhj?").route);
        says("aprenda que bnhj significa banheiro", "Aprendido");
        says("o que significa bnhj?", "\"banheiro\"");
        says("Quanto é 25 vezes 4?", "100");
    }

    @Test void aQuestionWordTaughtByAnOldVersionIsDroppedOnLoad() {
        db.insert("INSERT INTO learned_skills(kind, key, payload, status, source, created, confidence) VALUES (?,?,?,?,?,?,?)", "vocabulary", "o que", "verdade", "active", "usuário:app", 1L, 0.9);
        ai = open();
        says("o que significa vdd?", "\"verdade\"");
        assertEquals(0, db.count("SELECT COUNT(*) FROM learned_skills WHERE key = 'o que' AND status = 'active'"));
    }

    @Test void factAboutTheOwnerIsKeptOnceAndForgottenOnce() {
        ask("Lembre que meu time favorito é o Bahia.");
        for (String q : new String[]{"Qual é meu time favorito?", "qual o meu time favorito", "qual meu time msm?", "meu time favorito?"}) says(q, "Bahia");
        ask("lembra que meu time favorito vitória");
        says("Qual é meu time favorito?", "vitória");
        assertEquals(1, ai.memory.size());
        says("esquece meu time favorito", "esqueci");
        assertFalse(ask("Qual é meu time favorito?").text.contains("itória"));
        assertEquals(0, ai.memory.size());
    }

    @Test void theFactSurvivesClosingTheApp() {
        ask("Lembre que meu time favorito é o Bahia.");
        ai = open();
        says("Qual é meu time favorito?", "Bahia");
    }

    @Test void shortMessagesAreUnderstood() {
        says("vc ta ai?", "Estou aqui");
        for (String q : new String[]{"Vdd", "Blz", "ok"}) says(q, "Certo");
        says("Tô indo", "Até mais");
        says("Cancela.", "cancelado");
        says("valeu", "Por nada");
        for (String q : new String[]{"Pq?", "Qnd começa?"}) { ai = open(); assertEquals(Response.Route.CLARIFY, ask(q).route, q); }
    }

    @Test void spokenRepliesAreTurnedOnByAsking() {
        List<Boolean> set = new ArrayList<>();
        ai.setSpokenReplies(set::add);
        says("Me responde por voz.", "voz alta");
        says("responde só por texto", "por escrito");
        assertEquals(Arrays.asList(true, false), set);
    }

    @Test void reminderTitleHasNoLeftoverOfTheTime() {
        for (String q : new String[]{"me lembra de beber água às 15h", "me lembra de beber água às 15h30", "me lembra de beber água às 15 horas", "me lembra de beber água às 15:30"}) {
            Response r = ask(q);
            assertTrue(r.text.contains("beber água — "), r.text);
        }
    }

    @Test void clockSumsAndDatesNeedNoModel() {
        says("quanto é vinte e cinco vezes quatro", "100");
        says("15% de 200", "30");
        says("quanto é 7 dividido por 2", "3,5");
        says("converte 10 km em metros", "10");
        for (String q : new String[]{"Que horas são?", "que dia é amanhã?", "qual seu nome?", "quem te criou?", "bom dia"}) assertFalse(ask(q).text.contains("Nenhum modelo"), q);
    }
}
