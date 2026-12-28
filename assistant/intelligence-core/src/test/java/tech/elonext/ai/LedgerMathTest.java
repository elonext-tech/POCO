package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.agent.LooseCommands;
import tech.elonext.ai.language.Normalizer;
import tech.elonext.ai.reasoning.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Accounts with implicit units, countdowns, ages by month, and phone orders followed by their reason. Development phrases by this team. */
class LedgerMathTest {
    private final Normalizer n = new Normalizer();
    private String math(String q) { MathSolver.Answer a = MathSolver.solve(n.normalize(MathSolver.readable(q))); return a == null ? null : a.text.split("\n")[0]; }

    @Test void everydayAccounts() {
        String[][] c = {
            {"comprei 4 quilos de batata a 6 reais e 3 de alho a 9,50, quanto deu?", "Dá R$ 52,50."},
            {"levei 2 pão a 1,50, 1 leite a 5 e 3 café a 4 reais, deu quanto?", "Dá R$ 20,00."},
            {"cobro 50 no corte e 30 na barba, fiz 5 corte e 3 barba, quanto deu?", "Dá R$ 340,00."},
            {"vendi 10 bezerros com 7 arrobas cada um, a 300 reais a arroba, dá quanto?", "Dá R$ 21.000,00."},
            {"um terreno de 100 metros por 300 metros dá quantos hectares?", "São 3 hectares."},
            {"um muro de 8 por 2,50 dá quantos metros quadrados?", "São 20 m²."},
            {"24 gols em 16 jogos dá qual média?", "A média é 1,5 por jogo."},
            {"diesel a 6 e coloquei 50 litros, quanto paguei?", "Dá R$ 300,00."},
            {"ganho 150 a diária, trabalhei 12 dias e já peguei 400 de vale, quanto falta receber?", "Dá R$ 1.400,00."},
            {"tenho 3 caixas com 24 garrafas cada e já vendi 30 garrafas, quantas faltam?", "Faltam 42."},
            {"a conta deu 200 reais mais 10% de serviço, dividido por 4 pessoas, quanto cada um paga?", "Cada um paga R$ 55,00."},
            {"comissão de 5% sobre uma venda de R$ 12.000,00: qual é o valor?", "Dá R$ 600,00."},
            {"eu tinha 40 bolinhas, perdi 12 e ganhei 5, fiquei com quantas?", "Fica com 33."},
            {"quantos anos se passaram entre a Independência, em 1822, e a Abolição, em 1888?", "Foram 66 anos."},
            {"fiz 4 provas e tirei 5, 6,5, 8 e 9, qual foi a média?", "A média é cerca de 7,13."},
            {"num quintal há 7 patos e 3 cachorros. Quantas patas há ao todo?", "São 26."},
            {"assento 40 azulejos por hora, quantos azulejos em 5 horas e meia?", "Dá 220."},
            {"guardo 200 reais por mês, quanto terei em 2 anos e meio?", "Dá R$ 6.000,00."},
            {"5 amigos dividiram uma conta de 250 reais e deixaram 10% de gorjeta. Quanto cada um pagou?", "Cada um paga R$ 55,00."},
            {"uma van leva 12 pessoas por viagem. Quantas viagens são necessárias para levar 40 pessoas?", "São 4, porque a última vai incompleta."},
            {"li 30% de um livro de 200 páginas, quantas páginas faltam?", "Faltam 140."},
            {"qual o IMC de quem pesa 81 kg e mede 1,80 m?", "O IMC é 25."}};
        List<String> wrong = new ArrayList<>();
        for (String[] x : c) if (!x[1].equals(math(x[0]))) wrong.add(x[0] + " → " + math(x[0]));
        assertTrue(wrong.isEmpty(), String.join("\n", wrong));
    }

    /** A number without a role, or a word that changes the sum, leaves no answer of this kind. */
    @Test void whatIsMissingIsNotInvented() {
        for (String q : new String[] {
            "comprei 4 quilos de batata a 6 reais e 3 de alho, quanto deu?",
            "cobro 50 no corte e 30 na barba, fiz 5 corte e 3 sobrancelha, quanto deu?",
            "ganho 150 a diária, já peguei 400 de vale, quanto falta receber?",
            "fiz 4 provas e tirei 5, 6,5 e 8, qual foi a média?", "num quintal há 7 patos, 3 cachorros e 2 lagartixas, quantas patas há?",
            "um muro de 8 por 2,50 com 3 janelas dá quantos metros quadrados?"}) assertNull(math(q), q);
    }

    @Test void countdownsAndAges() {
        ZonedDateTime now = ZonedDateTime.of(2026, 12, 22, 10, 0, 0, 0, ZoneId.of("America/Sao_Paulo"));
        assertEquals("Faltam 3 dias (sexta-feira, 25 de dezembro de 2026).", DateReasoner.exact(n.normalize("falta quantos dias pro natal?"), now));
        assertEquals("Faltam 10 dias (sexta-feira, 1 de janeiro de 2027).", DateReasoner.exact(n.normalize("quantos dias faltam para o ano novo?"), now));
        assertEquals("60 anos, completados em maio deste ano.", DateReasoner.exact(n.normalize("nasci em maio de 1966, tô com quantos anos agora?"), now));
        assertTrue(DateReasoner.exact(n.normalize("nasci em dezembro de 1990, quantos anos eu tenho?"), now).startsWith("36 anos se"));
        assertNull(DateReasoner.answer(n.normalize("que dia é o aniversário da minha irmã?"), now));
        assertTrue(DateReasoner.answer(n.normalize("que dia é hoje?"), now).startsWith("Hoje é terça-feira"));
    }

    @Test void ordersFollowedByTheirReason() {
        Map<String, String> apps = new HashMap<>(); apps.put("WhatsApp", "com.whatsapp");
        String[][] c = {{"ativa o bluetooth pra eu ouvir música no carro", "bluetooth"}, {"desliga o wifi que tá muito lento", "wifi"}, {"reduza o brilho da tela", "brilho"},
            {"aumenta a claridade da tela que no sol num vejo nada", "brilho"}};
        for (String[] x : c) {
            DeviceCommands.Command k = DeviceCommands.parse(n.normalize(x[0]));
            if (k == null) k = LooseCommands.parse(x[0], n::normalize, apps, LocalTime.of(10, 0));
            assertNotNull(k, x[0]); assertEquals(DeviceCommands.Kind.SETTINGS, k.kind, x[0]); assertEquals(x[1], k.arg("panel"), x[0]);
        }
        assertEquals(DeviceCommands.Kind.CAMERA, DeviceCommands.parse(n.normalize("liga a câmera pra eu tirar foto da minha filha")).kind);
        assertEquals("com.whatsapp", DeviceCommands.matchApp("uatizap", apps).pkg);
        assertNull(LooseCommands.parse("desliga o bluetooth que o vizinho deixou ligado amanhã", n::normalize, apps, LocalTime.of(10, 0)));
    }
}
