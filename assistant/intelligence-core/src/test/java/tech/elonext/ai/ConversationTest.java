package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.agent.Reminders;
import tech.elonext.ai.context.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.memory.Memory;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

/** Continuous conversation: references, follow-ups, corrections, change of subject and contextual disambiguation. */
class ConversationTest {
    static final ZoneId SP = ZoneId.of("America/Sao_Paulo");
    AtomicLong clock = new AtomicLong(ZonedDateTime.of(2026, 12, 20, 14, 0, 0, 0, SP).toInstant().toEpochMilli());   // a Sunday
    Intelligence ai;
    FakeLlm llm = new FakeLlm();

    @BeforeEach void setUp() {
        ai = new Intelligence(JdbcDb.memory(), clock::get, () -> SP);
        ai.setLlmProvider(llm);
    }

    Response ask(String text) { clock.addAndGet(4000); return ai.handle(Request.text(text), null); }

    // ---------------------------------------------------------------- mentions (unit)

    @Test void genderComesOnlyFromTheSpeakersWords() {
        assertEquals("[Ana/FEMALE[0,23)]", Mentions.extract("Minha irmã se chama Ana.").toString());
        List<Mentions.Mention> m = Mentions.extract("Lembre que meu irmão Pedro mora em Recife");
        assertEquals("Pedro", m.get(0).name);
        assertEquals(Mentions.Gender.MALE, m.get(0).gender);
        assertEquals(Mentions.Gender.UNKNOWN, Mentions.extract("Ana mora em Recife.").get(0).gender, "no cue, no guess from the name");
        assertEquals(Mentions.Gender.FEMALE, Mentions.extract("Qual é o aniversário da Ana?").get(0).gender);
        assertEquals("de", Mentions.extract("Qual é o aniversário da Ana?").get(0).prep);
        assertEquals("minha chefe", Mentions.extract("minha chefe é muito exigente").get(0).name);
        assertEquals("Júlia", Mentions.extract("a nova vizinha se chama júlia").get(0).name);
        assertEquals("Santos Dumont", Mentions.extract("Quando Santos Dumont nasceu?").get(0).name, "a capitalized opener is not part of the name");
        assertTrue(Mentions.extract("Quem é você? Lembre que hoje é sexta.").isEmpty());
    }

    @Test void mentionsRenderWithTheRightContraction() {
        Mentions.Mention ana = Mentions.extract("a Ana").get(0), mae = Mentions.extract("minha mãe").get(0), bare = Mentions.named("Ana", Mentions.Gender.UNKNOWN, false);
        assertEquals("da Ana", ana.after("de"));
        assertEquals("na Ana", ana.after("em"));
        assertEquals("para a Ana", ana.after("para"));
        assertEquals("da minha mãe", mae.after("de"));
        assertEquals("minha mãe", mae.after(""));
        assertEquals("de Ana", bare.after("de"));
    }

    // ---------------------------------------------------------------- references

    @Test void pronounsInAMemoryCommandAreResolvedBeforeSaving() {
        ask("Lembre que minha irmã se chama Ana");
        Response r = ask("lembre que ela gosta de girassóis");
        assertEquals(Response.Route.MEMORY, r.route, r.text);
        assertEquals("lembre que Ana gosta de girassóis", r.understood);
        assertTrue(r.text.contains("Ana gosta de girassóis"), r.text);
        Response q = ask("do que a Ana gosta?");
        // Answered straight from the note it is fully covered by, or by the model with the note as labelled data.
        assertTrue(q.text.contains("girassóis") || llm.lastPrompt.contains("Ana gosta de girassóis"), q.text);
    }

    @Test void pronounsReachTheModelResolvedAndExpireAfterAPause() {
        llm.answer = "Santos Dumont foi um inventor brasileiro.";
        ask("quem foi Santos Dumont?");
        llm.answer = "Nasceu em 1873.";
        Response r = ask("quando ele nasceu?");
        assertEquals("quando Santos Dumont nasceu?", r.understood);
        assertTrue(llm.lastPrompt.contains("quando Santos Dumont nasceu?"), "the model receives the completed question");
        clock.addAndGet(Dialogue.WINDOW_MS + 1);
        assertNull(ask("e onde ele morou?").understood, "after a pause references no longer apply");
    }

    @Test void theSamePronounIsNotResolvedAcrossClients() {
        Set<String> chat = Collections.singleton(Request.CHAT);
        ai.handle(new Request("1", "Lembre que meu chefe se chama Paulo", "com.exemplo.app", "s1", true, 64, chat), null);
        Response r = ask("quando ele volta de férias?");
        assertNull(r.understood, "an external app's conversation never leaks into the owner's");
    }

    @Test void ambiguousPronounAsksBeforeSavingAndTheAnswerResolvesIt() {
        ask("Minha irmã Ana e minha mãe Maria vêm jantar no sábado");
        long before = ai.memory.size();
        Response q = ask("lembre que ela não come carne");
        assertEquals(Response.Route.CLARIFY, q.route);
        assertEquals("Quando você diz \"ela\", é Ana ou Maria?", q.text);
        assertEquals(before, ai.memory.size(), "nothing is saved while the reference is ambiguous");
        Response saved = ask("a Maria");
        assertEquals(Response.Route.MEMORY, saved.route, saved.text);
        assertTrue(saved.text.contains("Maria não come carne"), saved.text);
        assertEquals(before + 1, ai.memory.size());
    }

    @Test void aClarificationCanBeDeclined() {
        ask("Minha irmã Ana e minha mãe Maria vêm jantar no sábado");
        long before = ai.memory.size();
        ask("lembre que ela é vegetariana");
        assertEquals("Tudo bem, deixei de lado.", ask("deixa pra lá").text);
        assertEquals(before, ai.memory.size());
    }

    // ---------------------------------------------------------------- follow-ups

    @Test void ellipticalFollowUpsReuseThePreviousRequest() {
        assertEquals("Hoje é domingo, 20 de dezembro de 2026.", ask("que dia é hoje?").text);
        Response tomorrow = ask("e amanhã?");
        assertEquals("que dia é amanhã?", tomorrow.understood);
        assertEquals("Será segunda-feira, 21 de dezembro de 2026.", tomorrow.text);

        assertTrue(ask("converta 10 km em milhas").text.startsWith("10 km = 6,21"));
        Response meters = ask("e em metros?");
        assertEquals("10 km = 10.000 metros.", meters.text);
        assertEquals("25 km = 25.000 metros.", ask("e 25 km?").text);

        assertEquals("O resultado é 45.", ask("quanto é 15% de 300").text);
        assertEquals("O resultado é 75.", ask("e de 500?").text);
        assertEquals("O resultado é 225.", ask("e vezes 3?").text);
        assertEquals("O resultado é 450.", ask("e o dobro?").text);
        assertEquals("O resultado é 455.", ask("quanto é isso mais 5").text);
        assertEquals(0, llm.loads, "all of it stayed deterministic");
    }

    @Test void followUpOnANameKeepsThePreposition() {
        ask("lembre que o aniversário da Ana é 3 de maio");
        ask("lembre que o aniversário do Pedro é 9 de julho");
        Response ana = ask("qual é o aniversário da Ana?");
        assertTrue(ana.text.contains("3 de maio"), ana.text);
        Response pedro = ask("e do Pedro?");
        assertEquals("qual é o aniversário do Pedro?", pedro.understood);
        assertTrue(pedro.text.contains("9 de julho"), pedro.text);
    }

    @Test void aSentenceThatOnlyStartsWithEIsNotAFollowUp() {
        ask("que dia é hoje?");
        assertNull(ask("E aí, tudo bem?").understood);
    }

    // ---------------------------------------------------------------- indirect requests (pragmatics)

    /** Capability 28: a complaint about the phone's own screen or sound asks for the fix; the same words about anything else do not. */
    @Test void complaintsAboutThePhoneAreRequests() {
        String[][] asks = {
            {"a tela tá muito clara", "diminui o brilho"}, {"nossa, a tela está clara demais", "diminui o brilho"}, {"minha tela ta muito escura", "aumenta o brilho"},
            {"não tô enxergando a tela", "aumenta o brilho"}, {"o som tá alto demais", "abaixa o volume"}, {"o volume está muito alto!", "abaixa o volume"},
            {"o som do celular tá baixo", "aumenta o volume"}, {"não tô ouvindo nada", "aumenta o volume"}, {"mal estou ouvindo você", "aumenta o volume"}, {"não estou ouvindo direito", "aumenta o volume"}};
        for (String[] a : asks) { SpeechActs.Direct d = SpeechActs.direct(a[0]); assertNotNull(d, a[0]); assertEquals(a[1], d.text, a[0]); assertNotNull(tech.elonext.ai.agent.DeviceCommands.parse(d.text), d.text); }
        for (String q : new String[] {"a tela do cinema é muito clara", "o som da festa do vizinho tá alto", "a tela tá clara porque é um filme de dia", "não tô ouvindo nada do que ele fala na reunião",
                "o som está alto?", "por que a tela tá escura?", "o preço tá muito alto", "a imagem do santo é forte", "o volume de vendas está baixo", "a tela não tá clara"})
            assertNull(SpeechActs.direct(q), q);
    }

    @Test void indirectRequestsAreCarriedOutAsRequests() {
        Response remind = ask("poderia me lembrar de ligar pro João amanhã às 10?");
        assertEquals("me lembre de ligar pro João amanhã às 10", remind.understood);
        assertTrue(remind.text.startsWith("Lembrete criado: ligar pro João —"), "the wrapper stays out of the title: " + remind.text);
        Response math = ask("dá pra você me dizer quanto é 15% de 300?");
        assertEquals("quanto é 15% de 300?", math.understood);
        assertEquals("O resultado é 45.", math.text);
        assertEquals("O resultado é 45.", ask("você sabe quanto é 15% de 300?").text);
        assertEquals("Será segunda-feira, 21 de dezembro de 2026.", ask("será que você consegue me dizer que dia é amanhã?").text);
        Response saved = ask("eu gostaria que você lembrasse que meu portão é verde");
        assertEquals(Response.Route.MEMORY, saved.route, saved.text);
        long count = ai.memory.size();
        Response forgot = ask("você poderia esquecer que meu portão é verde?");
        assertTrue(forgot.text.startsWith("Pronto, esqueci"), forgot.text);
        assertEquals(count - 1, ai.memory.size());
        assertEquals(0, llm.loads, "all of it stayed deterministic");
    }

    @Test void questionsAboutAbilityStayQuestions() {
        for (String q : new String[] {"você sabe cozinhar?", "você consegue falar inglês?", "você consegue lembrar do meu aniversário?",
                "você pode avisar a Ana que eu chego tarde?", "você pode me ajudar?", "pode ser amanhã?"})
            assertNull(SpeechActs.direct(q), q);
        assertEquals("me avise quando der 18h", SpeechActs.direct("você pode me avisar quando der 18h?").text);
        assertEquals("que horas são?", SpeechActs.direct("Você poderia me dizer que horas são, por favor?").text);
        assertEquals("vai chover amanhã?", SpeechActs.direct("você sabe se vai chover amanhã?").text);
        assertEquals("cancele o lembrete do dentista", SpeechActs.direct("tem como cancelar o lembrete do dentista?").text);
        assertEquals("me lembre de tomar o remédio às 8", SpeechActs.direct("eu quero que você me lembre de tomar o remédio às 8").text);
        assertEquals("saiba que eu prefiro café sem açúcar", SpeechActs.direct("eu queria que você soubesse que eu prefiro café sem açúcar").text);
    }

    // ---------------------------------------------------------------- corrections

    @Test void aCorrectionReplacesTheReminderInsteadOfAddingOne() {
        Response first = ask("me lembre de pagar a conta de luz amanhã às 9");
        assertTrue(first.text.contains("às 09:00"), first.text);
        Response fixed = ask("não, às 10");
        assertEquals("me lembre de pagar a conta de luz amanhã às 10", fixed.understood);
        assertTrue(fixed.text.startsWith("Corrigido. Lembrete criado: pagar a conta de luz"), fixed.text);
        assertTrue(fixed.text.contains("às 10:00"), fixed.text);
        List<Reminders.Item> pending = ai.reminders.pending();
        assertEquals(1, pending.size(), "the 9 o'clock reminder was cancelled");
        assertEquals(ZonedDateTime.of(2026, 12, 21, 10, 0, 0, 0, SP).toInstant().toEpochMilli(), (long) pending.get(0).due);

        Response friday = ask("na verdade é sexta");
        assertTrue(friday.text.contains("sexta-feira, 25 de dezembro de 2026 às 10:00"), friday.text);
        assertEquals(1, ai.reminders.pending().size());
    }

    @Test void aCorrectionOfAFreeNoteReplacesTheNote() {
        ask("lembre que a reunião com a Ana é na quinta");
        long count = ai.memory.size();
        Response fixed = ask("não, é na sexta");
        assertTrue(fixed.text.startsWith("Corrigido."), fixed.text);
        assertEquals(count, ai.memory.size(), "the wrong note was replaced, not kept beside the right one");
        boolean hasFriday = false, hasThursday = false;
        for (Memory m : ai.memory.list(null, 20)) { hasFriday |= m.text.contains("sexta"); hasThursday |= m.text.contains("quinta"); }
        assertTrue(hasFriday && !hasThursday);
    }

    @Test void negativeRepliesThatFitNoSlotAreNotCorrections() {
        ask("me lembre de regar as plantas amanhã às 8");
        Response r = ask("Não, obrigado");
        assertFalse(r.text.startsWith("Corrigido"), r.text);
        assertEquals(1, ai.reminders.pending().size());
    }

    // ---------------------------------------------------------------- cancelling and forgetting "isso"

    @Test void cancellingAReminderNeverCreatesOne() {
        ask("me lembre de ligar para o dentista amanhã às 11");
        ask("me lembre de comprar pão amanhã às 7");
        Response r = ask("cancela o lembrete do dentista");
        assertTrue(r.text.startsWith("Cancelei o lembrete: ligar para o dentista"), r.text);
        assertTrue(r.tools.get(0).contains("COMPLETED"), "verified by reading the reminder back");
        assertEquals(1, ai.reminders.pending().size());
        assertEquals("comprar pão", ai.reminders.pending().get(0).title);
        Response justMade = ask("me lembre de tomar água às 16");
        assertTrue(justMade.text.startsWith("Lembrete criado"), justMade.text);
        assertTrue(ask("cancela isso").text.startsWith("Cancelei o lembrete: tomar água"));
        assertEquals(1, ai.reminders.pending().size());
        ask("me lembre de regar as plantas amanhã às 8");
        Response plural = ask("apaga meus lembretes");
        assertEquals(Response.Route.CLARIFY, plural.route, plural.text);
        assertEquals(2, ai.reminders.pending().size(), "nothing is cancelled without saying which");
    }

    @Test void forgetThatRightAfterSavingForgetsExactlyThat() {
        ask("lembre que minha cor favorita é azul");
        ask("lembre que o portão é verde");
        long count = ai.memory.size();
        Response r = ask("esquece isso");
        assertTrue(r.text.startsWith("Pronto, esqueci: "), r.text);
        assertTrue(r.text.contains("portão"), r.text);
        assertEquals(count - 1, ai.memory.size());
        assertEquals("Sua cor favorita é azul.", ask("qual é minha cor favorita?").text);
    }

    // ---------------------------------------------------------------- change of subject

    @Test void aChangeOfSubjectDropsEarlierReferences() {
        ask("Lembre que minha irmã se chama Ana");
        Response ack = ask("mudando de assunto");
        assertEquals("Claro. Sobre o que você quer falar?", ack.text);
        Response r = ask("lembre que ela adora café");
        assertNull(r.understood, "\"ela\" no longer points to Ana");
        Response combined = ask("mudando de assunto, que horas são?");
        assertEquals("Agora são 14:00.", combined.text);
    }

    // ---------------------------------------------------------------- the API the protocol named

    @Test void contextEngineResolveReferenceUsesTheSameRules() {
        ContextEngine c = new ContextEngine(8);
        c.add("user", "Minha irmã se chama Ana", 1);
        c.noteMentions(Mentions.extract("Minha irmã se chama Ana"), 1);
        assertEquals("Ana", c.resolveReference("ela"));
        assertEquals("Ana", c.resolveReference("dela"));
        assertNull(c.resolveReference("ele"));
        c.add("user", "E a Maria também vem", 2);
        c.noteMentions(Mentions.extract("E a Maria também vem"), 2);
        assertEquals("Maria", c.resolveReference("ela"), "the most recent turn wins when it has one candidate");
    }
}
