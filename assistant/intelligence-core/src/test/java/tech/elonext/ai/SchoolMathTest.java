package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.*;
import java.io.File;
import java.nio.file.Files;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;

/** What module 12 still lacked: hours in other places, physics by its formulas, chances, and a chart in the spreadsheet. */
class SchoolMathTest {
    private Intelligence ai;

    @BeforeEach void start() {
        long now = ZonedDateTime.of(2026, 12, 22, 10, 0, 0, 0, ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli();
        ai = new Intelligence(JdbcDb.memory(), () -> now, () -> ZoneId.of("America/Sao_Paulo"));
        FakeLlm llm = new FakeLlm(); llm.installed = false; ai.setLlmProvider(llm);
    }
    private void says(String[][] all) {
        for (String[] c : all) {
            String t = ai.handle(Request.text(c[0]), null).text;
            assertTrue(t.contains(c[1]), c[0] + " → " + t);
        }
    }

    @Test void hoursInOtherPlaces() {
        says(new String[][] {
            {"que horas são em Tóquio?", "22:00"}, {"que horas são agora em Portugal", "13:00"}, {"se aqui são 15h, que horas são em Londres?", "18:00"},
            {"15h em Brasília é que horas em Nova York?", "13:00"}, {"diferença de fuso entre São Paulo e Paris", "4 horas à frente"},
            {"qual o fuso horário da Índia", "UTC+5:30"}, {"que horas são em Manaus", "09:00"}, {"que horas são na Austrália", "vários fusos"},
            {"22h aqui são que horas no Japão", "10:00 do dia seguinte"},
        });
    }

    @Test void physicsByTheUnits() {
        says(new String[][] {
            {"qual a força para acelerar 10 kg a 2 m/s²", "20 N"}, {"qual a energia cinética de um corpo de 2 kg a 36 km/h", "100 J"}, {"um corpo de 5 kg a 10 m de altura tem que energia potencial?", "490 J"},
            {"um resistor de 10 ohms com 220 volts puxa quanta corrente?", "22 A"}, {"qual a potência de um aparelho de 220 V que puxa 10 A", "2200 W"},
            {"qual a densidade de um objeto de 200 g e 100 cm³", "2 g/cm³"}, {"quanto gasta um chuveiro de 5500 W ligado 30 minutos por dia em um mês", "82,5 kWh"},
        });
        for (String s : new String[] {"qual a força de 10 kg", "quanto gasta um carro", "uma lâmpada de 60 W e outra de 9 W, qual gasta mais?", "minha força acabou às 10 h"})
            assertFalse(ai.handle(Request.text(s), null).text.contains("A conta:"), s);
    }

    @Test void chancesAndCounting() {
        says(new String[][] {
            {"probabilidade de cair cara 3 vezes seguidas", "1/8, 12,5%"}, {"qual a chance de tirar 6 no dado duas vezes seguidas", "1/36, cerca de 2,78%"}, {"qual a probabilidade de sair um número par no dado", "1/2, 50%"},
            {"qual a chance de tirar uma bola azul de uma caixa com 3 azuis e 7 vermelhas", "3/10, 30%"}, {"quantas combinações de 6 números em 60", "50.063.860"}, {"de quantas formas posso arrumar 5 livros na prateleira", "120"},
        });
        assertFalse(ai.handle(Request.text("qual a chance de chover amanhã"), null).text.contains("A chance é"));
    }

    @Test void theChartGoesBesideTheTable() throws Exception {
        for (String kind : new String[] {"barras", "linhas", "pizza"}) {
            DocumentMaker.Ask a = DocumentMaker.parse("faz um gráfico de " + kind + " com arroz 20, feijão 12, macarrão 8,5", LocalDate.of(2026, 12, 22));
            assertNotNull(a.doc, kind);
            DocumentMaker.Made m = DocumentMaker.make(a.doc, a.format);
            assertTrue(m.check.chart, kind);
            assertTrue(DocumentMaker.describe(m).endsWith("e o gráfico ao lado"), DocumentMaker.describe(m));
            File out = new File("build/reports/elx/grafico-" + kind + ".xlsx");
            out.getParentFile().mkdirs();
            Files.write(out.toPath(), m.bytes);
        }
        DocumentMaker.Ask none = DocumentMaker.parse("faz um gráfico com nome, cidade: Ana, Recife; Bia, Natal", LocalDate.of(2026, 12, 22));
        assertTrue(DocumentMaker.describe(DocumentMaker.make(none.doc, none.format)).contains("sem gráfico"));
    }
}
