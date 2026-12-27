package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.knowledge.FactTables;
import tech.elonext.ai.language.Normalizer;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exact facts: the tables themselves, the ways of asking, and the look-alike questions that must not get a fact. */
class FactTablesTest {
    private static String ask(String q) { String a = FactTables.answer(new Normalizer().normalize(q)); return a == null ? FactTables.answer(q) : a; }

    private static List<String[]> table(String name) throws IOException {
        List<String[]> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(FactTables.class.getResourceAsStream("/tech/elonext/ai/knowledge/essencial/" + name), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) if (!l.startsWith("#")) out.add(l.split("\t", -1));
        }
        return out;
    }

    @Test void tablesAreComplete() throws Exception {
        assertEquals(196, table("paises.tsv").size(), "193 da ONU, Vaticano, Palestina e Taiwan");
        assertEquals(27, table("estados.tsv").size());
        assertEquals(118, table("elementos.tsv").size());
        assertTrue(table("siglas.tsv").size() >= 100);
        for (String[] c : table("paises.tsv")) {
            assertEquals(8, c.length, c[0]);
            for (int i : new int[] {0, 3, 4, 5, 6}) assertFalse(c[i].isEmpty(), c[0]);
            for (String what : new String[] {"capital", "moeda", "idioma"}) assertNotNull(ask("qual " + what + " de " + c[0]), c[0] + " " + what);
            assertNotNull(ask("em que continente fica " + c[0]), c[0]);
        }
        for (String[] e : table("estados.tsv")) assertTrue(ask("capital de " + e[0]).contains(e[3]), e[0]);
        for (String[] s : table("siglas.tsv")) assertTrue(ask("o que significa a sigla " + s[0]).contains(s[1]), s[0]);
    }

    @Test void waysOfAsking() {
        String[][] qa = {
            {"vc sabe qual a capital da mongólia", "Ulan Bator"}, {"capital de moçambique msm?", "Maputo"}, {"qual é a capital do Piauí", "Teresina"}, {"capital do estado do mato grosso do sul", "Campo Grande"},
            {"q moeda se usa no vietnã", "dong"}, {"dinheiro da turquia", "lira turca"}, {"na polônia usa qual moeda", "zloty"}, {"que língua se fala no suriname", "holandês"}, {"que idioma falam na áustria", "alemão"},
            {"em que continente fica o nepal", "Ásia"}, {"o quênia fica em que continente", "África"}, {"em qual região fica Goiás", "Centro-Oeste"}, {"onde fica a islândia", "Europa"},
            {"Bucareste é capital de quê", "Romênia"}, {"que país tem como capital Quito?", "Equador"}, {"Recife é a capital de que estado", "Pernambuco"}, {"capital e moeda do peru", "Lima"}, {"capital e moeda do peru", "sol"},
            {"Toronto é a capital do canadá?", "Não. A capital do Canadá é Ottawa"}, {"Oslo é a capital da noruega?", "Sim."}, {"qual a sigla do Maranhão", "MA"}, {"PB é qual estado", "Paraíba"},
            {"símbolo do ferro", "Fe"}, {"qual o símbolo químico do potássio", "é K"}, {"número atômico do carbono", "é 6"}, {"Ag é símbolo de quê", "prata"}, {"qual elemento tem o número atômico 79", "ouro"},
            {"oq significa a sigla IPVA", "Veículos Automotores"}, {"o que quer dizer INSS", "Seguro Social"}, {"IBGE é a sigla de quê", "Geografia e Estatística"}, {"a sigla IOF significa o que", "Operações Financeiras"},
            {"capital de taiwan", "China o considera"}, {"capital da holanda", "Amsterdã"}, {"capital dos eua", "Washington"},
        };
        for (String[] x : qa) { String a = ask(x[0]); assertTrue(a != null && a.contains(x[1]), x[0] + " → " + a); }
        assertTrue(FactTables.explain("o que e cnpj").contains("Pessoa Jurídica"));
    }

    @Test void lookAlikesGetNoFact() {
        for (String q : ("qual o capital inicial da empresa|capital de giro|capital social da minha empresa|moeda de troca|moeda da sorte|a cor do céu em Marte|minha capital preferida|qual a nossa moeda|capital da moda|primeira capital do brasil"
                + "|qual a moeda antiga da frança|capital do japão em 1800|quantos habitantes tem a capital da itália|quem é o presidente da capital|qual a melhor capital do nordeste|a língua do gato|língua presa|qual o continente mais frio"
                + "|sigla do meu time|o que significa sonhar com dinheiro|o que significa saudade|símbolo da paz|símbolo do palmeiras|elemento surpresa|abre o mapa do chile|toca musica do brasil|lembra de comprar moeda|onde fica o banheiro|onde fica a farmácia"
                + "|hotel na capital do chile|passagem para portugal|quanto está o iene|cotação da moeda do japão|região do joelho|capital").split("\\|"))
            assertNull(ask(q), q + " → " + ask(q));
    }

    @Test void theOwnersWordsComeFirst() throws Exception {
        long[] now = {1_800_000_000_000L};
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> now[0], () -> java.time.ZoneId.of("America/Sao_Paulo"));
        assertEquals("A capital do Quênia é Nairóbi.", ai.handle(Request.text("capital do quênia?"), null).text);
        ai.handle(Request.text("CDI = centro de distribuição de Itu"), null);
        now[0] += 1000;
        assertTrue(ai.handle(Request.text("o que significa CDI?"), null).text.toLowerCase(Locale.ROOT).contains("itu"));
    }
}
