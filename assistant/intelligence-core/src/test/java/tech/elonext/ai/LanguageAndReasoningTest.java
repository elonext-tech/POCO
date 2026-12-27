package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.language.*;
import tech.elonext.ai.reasoning.*;
import tech.elonext.ai.util.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LanguageAndReasoningTest {
    final Normalizer n = new Normalizer();

    @Test void normalizesSlangAndAccents() {
        assertEquals("voce pode me ajudar hoje porque estou sem tempo", n.normalize("Vc pode me ajudar hj pq tô sem tempo?"));
        assertEquals("risos que legal", n.normalize("kkkkk q legal"));
        assertEquals("abrir whatsapp", n.normalize("abrir o zap".replace(" o ", " ")));
        n.learn("mozão", "minha esposa");
        assertEquals("ligar para minha esposa", n.normalize("ligar para mozão"));
        n.unlearn("mozao");
        assertEquals("ligar para mozao", n.normalize("ligar para mozão"));
    }

    @Test void detectsLanguages() {
        LanguageDetector d = new LanguageDetector();
        assertEquals("pt", d.detect("Qual é a previsão para amanhã? Eu não sei o que fazer").language);
        assertEquals("en", d.detect("What is the weather like tomorrow? I do not know").language);
        assertEquals("fr", d.detect("Je ne sais pas ce que vous voulez dire avec cette question").language);
        assertEquals("ht", d.detect("Mwen pa konnen kijan pou m fe sa, tanpri ede mwen").language);
        assertEquals("und", d.detect("123 456").language);
    }

    @Test void spelledNumbersAndTimes() {
        assertEquals("25 mais 1200", Entities.digits("vinte e cinco mais mil e duzentos"));
        assertEquals("escreva um poema", Entities.digits("escreva um poema"));
        assertEquals("1 hora", Entities.digits("uma hora"));
        assertEquals(LocalTime.of(19, 30), Entities.clock(Entities.digits("as sete e meia da noite")));
        assertEquals(LocalTime.of(7, 15), Entities.clock("acordar as 7:15"));
        assertEquals(LocalTime.NOON, Entities.clock("ao meio dia"));
        assertEquals(600_000L, Entities.inDurationMs("me lembra em dez minutos"));
        LocalDate today = LocalDate.of(2026, 12, 20); // a Sunday
        assertEquals(today.plusDays(1), Entities.date("amanha", today));
        assertEquals(today.plusDays(2), Entities.date("depois de amanha", today));
        assertEquals(LocalDate.of(2026, 12, 25), Entities.date("25 de dezembro", today));
        assertEquals(LocalDate.of(2027, 5, 3), Entities.date("3 de maio", today));
        assertEquals(LocalDate.of(2026, 12, 25), Entities.date("sexta", today));
        ZonedDateTime now = ZonedDateTime.of(2026, 12, 20, 20, 0, 0, 0, ZoneId.of("America/Sao_Paulo"));
        assertEquals(ZonedDateTime.of(2026, 12, 21, 7, 0, 0, 0, now.getZone()), Entities.when("amanha as 7", now));
        assertEquals(now.plusMinutes(30), Entities.when("em 30 minutos", now));
    }

    @Test void exactMath() {
        assertEquals("4", MathEngine.solve(n.normalize("quanto é 2 mais 2?")).formatted());
        assertEquals("11", MathEngine.solve(n.normalize("resolva 3 mais 4 vezes 2")).formatted());
        assertEquals("45", MathEngine.solve(n.normalize("calcule 15 por cento de 300")).formatted());
        assertEquals("1.024", MathEngine.solve(n.normalize("2 elevado a 10")).formatted());
        assertEquals("12", MathEngine.solve(n.normalize("raiz quadrada de 144")).formatted());
        assertEquals("2,5", MathEngine.solve(n.normalize("quanto é 10 dividido por 4")).formatted());
        assertEquals("0,3", MathEngine.evaluate("0.1 + 0.2").formatted());   // no binary floating-point error
        assertEquals("343", MathEngine.evaluate("7**3").formatted());   // ToolCallingIT 2026-12-22: the models write powers as in Python
        assertEquals("120", MathEngine.solve(n.normalize("fatorial de 5")).formatted());
        assertEquals("-2", MathEngine.solve(n.normalize("quanto é 7 menos 9")).formatted());
        assertEquals("1,41421356237", MathEngine.solve(n.normalize("raiz de 2")).formatted());
        assertThrows(ArithmeticException.class, () -> MathEngine.evaluate("1 / 0"));
        assertNull(MathEngine.solve(n.normalize("me conta uma piada")));
        assertNull(MathEngine.solve(n.normalize("escreva um poema sobre 2 gatos")));
    }

    @Test void unitConversion() {
        assertEquals("10 km = 6,21371192237 milhas", UnitConverter.convert(n.normalize("converta 10 km em milhas")).formatted());
        assertEquals("86", MathEngine.format(UnitConverter.convert(n.normalize("30 celsius para fahrenheit")).value));
        assertEquals("180", MathEngine.format(UnitConverter.convert(n.normalize("quantos minutos tem 3 horas")).value));
        assertEquals("2.000", MathEngine.format(UnitConverter.convert(n.normalize("converter 2 litros para mililitros")).value));
        assertNull(UnitConverter.convert(n.normalize("10 km em quilos")));
    }

    @Test void dates() {
        ZonedDateTime now = ZonedDateTime.of(2026, 12, 20, 14, 5, 0, 0, ZoneId.of("America/Sao_Paulo"));
        assertEquals("Agora são 14:05.", DateReasoner.answer(n.normalize("que horas são?"), now));
        assertEquals("Faltam 5 dias (sexta-feira, 25 de dezembro de 2026).", DateReasoner.answer(n.normalize("quantos dias faltam para o natal"), now));
        assertTrue(DateReasoner.answer(n.normalize("que dia é hoje"), now).startsWith("Hoje é domingo, 20 de dezembro de 2026"));
        assertEquals("Fevereiro de 2026 tem 28 dias.", DateReasoner.answer(n.normalize("quantos dias tem fevereiro"), now));
    }

    @Test void jsonRoundTripAndLimits() {
        Map<String, Object> m = Json.object("{\"a\":[1,2.5,\"x\\u00e9\\n\",true,null],\"b\":{\"c\":-3}}");
        assertEquals("{\"a\":[1,2.5,\"xé\\n\",true,null],\"b\":{\"c\":-3}}", Json.write(m));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\":1,}"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("[1] x"));
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 100; i++) deep.append('[');
        assertThrows(IllegalArgumentException.class, () -> Json.parse(deep.toString()));
    }

    @Test void foldKeepsOffsets() {
        String s = "Minha Cor Favorita é AZUL-Céu";
        assertEquals(s.length(), Text.foldSameLength(s).length());
        assertEquals("minha cor favorita e azul-ceu", Text.foldSameLength(s));
    }
}
