package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.DayNews;

import java.io.IOException;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The pages here are written in the shape of the public formats (RSS 2.0, MET locationforecast 2.0, Wikipedia summary); the live sources are checked apart. */
class DayBriefingTest {
    private static final ZoneId SP = ZoneId.of("America/Sao_Paulo");
    private final long[] now = {ZonedDateTime.of(2026, 12, 29, 7, 30, 0, 0, SP).toInstant().toEpochMilli()};
    private final List<String> asked = new ArrayList<>();
    private final Map<String, String> pages = new HashMap<>();
    private Intelligence ai;

    private static String item(String title, String url, String date) { return "<item><title><![CDATA[" + title + "]]></title><link>" + url + "</link><pubDate>" + date + "</pubDate></item>"; }

    @BeforeEach void start() throws Exception {
        ai = new Intelligence(JdbcDb.memory(), () -> now[0], () -> SP);
        pages.put("ultimasnoticias", "<rss><channel>" + item("Governo anuncia plano para a Amazônia &amp; Cerrado", "https://agenciabrasil.ebc.com.br/a", "Tue, 29 Dec 2026 06:10:00 -0300")
            + item("Cúpula reúne presidentes", "https://agenciabrasil.ebc.com.br/internacional/noticia/c", "Tue, 29 Dec 2026 07:00:00 -0300") + item("Notícia velha", "https://agenciabrasil.ebc.com.br/v", "Fri, 25 Dec 2026 06:10:00 -0300") + item("Sem data", "https://agenciabrasil.ebc.com.br/s", "") + "</channel></rss>");
        pages.put("internacional", "<rss>" + item("Conferência do clima termina com acordo global", "https://agenciabrasil.ebc.com.br/i", "Mon, 28 Dec 2026 20:00:00 -0300") + "</rss>");
        pages.put("news.un.org", "<rss>" + item("Acordo global encerra conferência do clima", "https://news.un.org/pt/x", "Mon, 28 Dec 2026 22:00:00 +0000") + "</rss>");
        pages.put("summary/Lisboa", "{\"title\":\"Lisboa\",\"coordinates\":{\"lat\":38.7078,\"lon\":-9.1366}}");
        StringBuilder b = new StringBuilder("{\"properties\":{\"meta\":{\"updated_at\":\"2026-12-29T09:00:00Z\"},\"timeseries\":[");
        for (int h = 10; h < 60; h++) {
            Instant t = Instant.parse("2026-12-29T00:00:00Z").plusSeconds(h * 3600L);
            boolean rain = h >= 19 && h < 22;      // 16h a 18h em São Paulo
            b.append(h == 10 ? "" : ",").append("{\"time\":\"").append(t).append("\",\"data\":{\"instant\":{\"details\":{\"air_temperature\":").append(h == 17 ? 29.6 : 20.2)
                .append("}},\"next_1_hours\":{\"summary\":{\"symbol_code\":\"").append(rain ? "rain" : "partlycloudy_day").append("\"},\"details\":{\"precipitation_amount\":").append(rain ? 2.0 : 0.0).append("}}}}");
        }
        pages.put("api.met.no", b.append("]}}").toString());
        ai.day.setWeb(url -> {
            asked.add(url);
            for (Map.Entry<String, String> e : pages.entrySet()) if (url.contains(e.getKey())) return e.getValue();
            throw new IOException("sem conexão com a internet");
        });
    }

    private String say(String s) { now[0] += 1000; return ai.handle(Request.text(s), null).text; }

    @Test void bomDiaUsaSoOCelularAteODonoPermitir() {
        String r = say("Bom dia, IT");
        assertTrue(r.startsWith("Bom dia.") && r.contains("Lembretes") && r.contains("pode incluir clima e notícias"), r);
        assertEquals(Collections.emptyList(), asked);
        say("pode incluir clima e notícias"); say("minha cidade é Campinas");
        r = say("bom dia");
        assertTrue(r.contains("Hoje em Campinas (SP)") && r.contains("Governo anuncia plano para a Amazônia & Cerrado (Agência Brasil, hoje às 06:10)"), r);
        assertFalse(r.contains("Notícia velha") || r.contains("Sem data"), r);
        assertTrue(say("tira o clima e as notícias do resumo").startsWith("Tirei"));
        assertFalse(ai.day.online());
    }

    @Test void oClimaTemFonteDataEHoraDaChuva() {
        assertTrue(say("como está o tempo").contains("De qual cidade?"));
        assertEquals("Hoje em Campinas (SP): sol entre nuvens, de 20 a 30 graus, chuva prevista a partir das 16h. Fonte: MET Norway, atualizado hoje às 06:00.", say("vai chover hoje em Campinas?"));
        assertTrue(asked.contains("https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=-22.91&lon=-47.07"), asked.toString());
        assertTrue(say("previsão do tempo para amanhã em Campinas").startsWith("Amanhã em Campinas (SP): sol entre nuvens, 20 graus, sem chuva prevista."));
    }

    @Test void cidadesDoBrasilSemPerguntarANinguemEDeForaPelaWikipedia() {
        assertTrue(say("previsão do tempo em São Paulo").startsWith("Hoje em São Paulo (SP)"));
        assertTrue(say("previsão do tempo em Bom Jesus PI").startsWith("Hoje em Bom Jesus (PI)"));
        assertTrue(asked.stream().noneMatch(u -> u.contains("wikipedia")), asked.toString());
        assertTrue(say("previsão do tempo em Lisboa").startsWith("Hoje em Lisboa: "));
        assertTrue(asked.contains("https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=38.71&lon=-9.14"), asked.toString());
    }

    @Test void previsaoAntigaOuSemRedeNaoViraResposta() {
        now[0] += 3 * 86_400_000L;
        assertTrue(say("vai chover em Campinas").contains("não consegui a previsão"));
        pages.clear();
        now[0] += 3_600_000L;
        String r = say("me atualiza sobre o mundo");
        assertTrue(r.contains("Não consegui as notícias agora (sem conexão com a internet)"), r);
    }

    @Test void duasFontesDoMesmoFatoApareceUmaVez() {
        String r = say("me atualiza sobre o mundo");
        assertTrue(r.contains("(Agência Brasil e ONU News, ontem às 20:00)"), r);
        assertFalse(r.contains("Acordo global encerra") || r.contains("Cúpula"), r);
    }

    @Test void noticiasAvancamVoltamEAbrem() {
        assertTrue(say("abre essa notícia").startsWith("Peça as notícias primeiro"));
        assertTrue(say("notícias").startsWith("• "));
        assertTrue(ai.day.hasNews());
        String first = say("próxima notícia"), second = say("notícia seguinte");
        assertTrue(first.startsWith("1 de 2. "), first);
        assertTrue(second.startsWith("2 de 2. ") && !second.substring(8).equals(first.substring(8)), second);
        assertTrue(say("próxima notícia").startsWith("Essa foi a última"));
        assertEquals(first, say("notícia anterior"));
        assertTrue(say("notícia anterior").startsWith("Essa é a primeira"));
        assertTrue(say("abre a quinta notícia").contains("só 2"));
        assertTrue(say("abre a segunda notícia").startsWith("Não consigo abrir"));     // no phone in this test
        now[0] += 31 * 60_000L;
        assertFalse(ai.day.hasNews());
    }

    @Test void assuntoAcompanhadoAvisaUmaVezEForaDoSilencio() {
        assertTrue(say("me avise quando houver novidades sobre Amazônia").startsWith("Vou acompanhar Amazônia"));
        assertTrue(say("o que você está acompanhando").contains("Amazônia"));
        long day = now[0];
        now[0] = day + 17 * 3_600_000L;
        assertNull(ai.day.nextNews());                   // 0h30: silêncio
        now[0] = day + 3_600_000L;
        assertTrue(ai.day.nextNews().startsWith("Amazônia: Governo anuncia"));
        assertNull(ai.day.nextNews());
        assertTrue(say("para de acompanhar a Amazônia").startsWith("Parei"));
        assertEquals(0, ai.day.subjects().size());
    }

    @Test void boaNoiteFechaODiaEMostraAmanha() {
        now[0] += 14 * 3_600_000L;
        ai.reminders.create("pagar a luz", now[0] - 3_600_000L, "teste");
        long id = ai.reminders.create("levar o cachorro", now[0] - 7_200_000L, "teste");
        ai.reminders.complete(id);
        ai.reminders.create("dentista", now[0] + 12 * 3_600_000L, "teste");
        String r = say("Boa noite, IT");
        assertTrue(r.contains("Concluído hoje: levar o cachorro.") && r.contains("Ficou 1 lembrete de hoje em aberto.") && r.contains("Amanhã. Seu dia, quarta, 30/12") && r.contains("dentista"), r);
        assertFalse(r.contains("• atrasado"), r);
    }

    @Test void oRestoDaConversaContinuaIgual() {
        ai.day.setWeb(null);
        assertEquals("Bom dia! Em que posso ajudar?", say("bom dia"));
        assertEquals(0, asked.size());
    }

    @Test void asFrasesDoDono() {
        ai.reminders.create("Dentista", now[0] + 3 * 3600_000L, "teste");
        for (String s : new String[]{"o que temos para hoje?", "o que a gente tem pra hoje?", "organiza meu dia", "organize o meu dia"}) assertTrue(say(s).contains("Dentista"), s + ": " + say(s));
        assertTrue(say("aprenda essa informação").startsWith("Qual?"));
        say("aprenda essa informação: o portão da garagem abre com o controle azul");
        assertTrue(say("como abre o portão da garagem?").contains("controle azul"), say("como abre o portão da garagem?"));
        assertEquals("Fico quieto. É só me chamar.", say("cala a boca"));
        assertEquals("Tudo bem, cancelado.", say("cancela"));
        assertTrue(say("você dorme?").contains("cochilo") && say("quem manda aqui?").startsWith("Você manda"));
        tech.elonext.ai.context.Personality p = ai.personality(); p.humor = 0; ai.setPersonality(p);
        assertTrue(say("você dorme?").startsWith("Não.") && say("quem manda aqui?").startsWith("Você. "));
    }
}
