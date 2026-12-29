package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tech.elonext.ai.core.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.*;

/** The real public sources, only when asked for: -Delx.live=true. */
@EnabledIfSystemProperty(named = "elx.live", matches = "true")
class DayNewsLiveIT {
    private static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "ELONEXT/0.18 tech.elonext.ai");
        if (c.getResponseCode() != 200) throw new IOException("a fonte respondeu " + c.getResponseCode());
        try (InputStream in = c.getInputStream()) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
    }

    @Test void theSourcesAnswerInTheShapeThatIsRead() throws Exception {
        Intelligence ai = new Intelligence(JdbcDb.memory(), System::currentTimeMillis, () -> ZoneId.of("America/Sao_Paulo"));
        ai.day.setWeb(DayNewsLiveIT::get);
        ai.day.setOnline(true); ai.day.setCity("Campinas");
        for (String q : new String[] {"como está o tempo", "previsão do tempo para amanhã em São Paulo", "me atualiza sobre o mundo", "notícias de economia", "notícias de esportes", "notícias de política", "notícias de saúde",
                "notícias de educação", "notícias de justiça", "notícias de ciência", "notícias de cultura"}) {
            String a = ai.handle(Request.text(q), null).text;
            System.out.println("## " + q + "\n" + a);
            assertFalse(a.contains("onsegui") || a.contains("Não achei a cidade"), q + ": " + a);
            assertTrue(a.contains("MET Norway") || a.contains("Agência Brasil") || a.contains("ONU News") || a.contains("últimas 48 horas"), a);
        }
    }
}
